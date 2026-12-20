package com.driezy.medlog.capability.update.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** Thrown when an active download stream stays below the minimum acceptable speed threshold. */
class LowSpeedException(val measuredBytesPerSecond: Long, message: String) : IOException(message)

/** Outcome of a lightweight 32 KB `Range` probe against a single route (`null` = direct GitHub). */
data class ProbedMirrorRoute(
    val mirrorBase: String?,
    val ttfbMs: Long,
    val bytesPerSecond: Long,
    val supportsRange: Boolean,
    val etag: String?,
    val totalBytes: Long?,
)

/**
 * Tracks cancellation state for a blocking failover call chain so coroutine cancellation
 * can immediately abort the in-flight OkHttp [Call].
 */
class RequestCancellationHandle {
    private val cancelled = AtomicBoolean(false)
    private val currentCall = AtomicReference<Call?>(null)
    private val children = mutableListOf<RequestCancellationHandle>()

    val isCancelled: Boolean
        get() = cancelled.get()

    internal fun attach(call: Call) {
        currentCall.set(call)
        if (cancelled.get()) {
            call.cancel()
        }
    }

    internal fun clear(call: Call) {
        currentCall.compareAndSet(call, null)
    }

    internal fun createChild(): RequestCancellationHandle {
        val child = RequestCancellationHandle()
        val cancelImmediately = synchronized(children) {
            if (cancelled.get()) {
                true
            } else {
                children.add(child)
                false
            }
        }
        if (cancelImmediately) child.cancel()
        return child
    }

    internal fun detachChild(child: RequestCancellationHandle) {
        synchronized(children) {
            children.remove(child)
        }
    }

    fun cancel() {
        cancelled.set(true)
        currentCall.get()?.cancel()
        val snapshot = synchronized(children) {
            children.toList().also { children.clear() }
        }
        snapshot.forEach { it.cancel() }
    }

    internal fun throwIfCancelled() {
        if (cancelled.get()) {
            throw CancellationException("Update request cancelled")
        }
    }
}

/**
 * SSRF-guarded GitHub mirror failover and speed-aware routing client
 * (SSOT across release checks, SHA256SUMS, and APK downloads).
 *
 * Strategy:
 * - Tracks per-route EWMA TTFB, throughput, failure streaks, and exponential cooldowns separately
 *   for [RouteKind.API] and [RouteKind.DOWNLOAD] (persisted via [MirrorHealthStore]).
 * - Direct GitHub competes on equal footing with mirrors; if direct recovers, it naturally outranks
 *   degraded mirrors instead of being stuck behind a stale `preferredMirror`.
 * - Supports concurrent 32 KB `Range` probing ([probeDownloadMirrors]) and low-speed cutoff failover.
 */
@Singleton
class GitHubMirrorFailoverClient private constructor(
    private val baseClient: OkHttpClient,
    private val defaultMirrors: List<String>,
    private val akamsBaseUrl: String,
    private val enforcePublicIpDns: Boolean,
    private val healthTracker: MirrorHealthTracker,
    private val nowMs: () -> Long,
) {
    @Inject
    constructor(
        okHttpClient: OkHttpClient,
        healthStore: SharedPreferencesMirrorHealthStore,
    ) : this(
        baseClient = okHttpClient,
        defaultMirrors = AkamsMirrorDiscovery.DEFAULT_MIRRORS,
        akamsBaseUrl = AkamsMirrorDiscovery.AKAMS_BASE_URL,
        enforcePublicIpDns = true,
        healthTracker = MirrorHealthTracker(store = healthStore),
        nowMs = System::currentTimeMillis,
    )

    internal constructor(
        okHttpClient: OkHttpClient,
        defaultMirrors: List<String> = AkamsMirrorDiscovery.DEFAULT_MIRRORS,
        akamsBaseUrl: String = AkamsMirrorDiscovery.AKAMS_BASE_URL,
        healthStore: MirrorHealthStore = InMemoryMirrorHealthStore(),
        nowMs: () -> Long = System::currentTimeMillis,
    ) : this(
        baseClient = okHttpClient,
        defaultMirrors = defaultMirrors,
        akamsBaseUrl = akamsBaseUrl,
        enforcePublicIpDns = false,
        healthTracker = MirrorHealthTracker(store = healthStore, nowMs = nowMs),
        nowMs = nowMs,
    )

    @Volatile
    var preferredMirror: String? = null
        private set

    fun <T> executeWithFailover(
        targetUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap(),
        extraHeadersProvider: (() -> Map<String, String>)? = null,
        readTimeoutSeconds: Long? = null,
        routeKind: RouteKind = RouteKind.API,
        preferredOrder: List<String?>? = null,
        cancellation: RequestCancellationHandle? = null,
        onResponse: (response: Response, usedMirror: String?) -> T,
    ): T {
        cancellation?.throwIfCancelled()
        val requestSpec = FailoverRequestSpec(
            userAgent = userAgent,
            staticHeaders = extraHeaders,
            dynamicHeaders = extraHeadersProvider,
            readTimeoutSeconds = readTimeoutSeconds,
            routeKind = routeKind,
            cancellation = cancellation,
        )
        val canonicalUrl = AkamsMirrorDiscovery.stripMirrorPrefix(targetUrl)
        if (!AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonicalUrl)) {
            return executeSingle(canonicalUrl, null, requestSpec, onResponse = onResponse)
        }

        val initialPool = buildInitialPool(preferredOrder, routeKind)
        val triedKeys = LinkedHashSet<String>()
        var lastError: Throwable? = null

        val primaryResult = tryCandidates(initialPool, canonicalUrl, requestSpec, triedKeys, onResponse)
        if (primaryResult.isSuccess) return primaryResult.getOrThrow()
        lastError = primaryResult.exceptionOrNull()

        val dynamicAttempt = tryDiscoveredCandidates(canonicalUrl, requestSpec, triedKeys, onResponse)
        if (dynamicAttempt.isSuccess) return dynamicAttempt.getOrThrow()
        lastError = dynamicAttempt.exceptionOrNull() ?: lastError

        throw (lastError as? IOException)
            ?: IOException("GitHub request failed across direct and mirror routes", lastError)
    }

    /** Executes a single request directly against [mirrorBase] (`null` = direct GitHub) with full safety guards. */
    fun <T> executeOnMirror(
        targetUrl: String,
        mirrorBase: String?,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap(),
        readTimeoutSeconds: Long? = DOWNLOAD_READ_TIMEOUT_SECONDS,
        routeKind: RouteKind = RouteKind.DOWNLOAD,
        cancellation: RequestCancellationHandle? = null,
        onResponse: (response: Response, usedMirror: String?) -> T,
    ): T {
        cancellation?.throwIfCancelled()
        val canonicalUrl = AkamsMirrorDiscovery.stripMirrorPrefix(targetUrl)
        val spec = FailoverRequestSpec(
            userAgent = userAgent,
            staticHeaders = extraHeaders,
            dynamicHeaders = null,
            readTimeoutSeconds = readTimeoutSeconds,
            routeKind = routeKind,
            cancellation = cancellation,
        )
        val effectiveUrl = if (mirrorBase != null && AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonicalUrl)) {
            AkamsMirrorDiscovery.proxiedUrl(mirrorBase, canonicalUrl)
        } else {
            canonicalUrl
        }
        val effectiveMirror = if (mirrorBase != null && AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonicalUrl)) {
            mirrorBase
        } else {
            null
        }
        val result = runRecordedAttempt(effectiveUrl, effectiveMirror, spec, onResponse)
        return result.getOrThrow()
    }

    /**
     * Concurrently probes top download routes with a 32 KB `Range` GET request (measuring real
     * TTFB and throughput, not just `HEAD`), returning winners ordered fastest-first.
     */
    suspend fun probeDownloadMirrors(
        targetUrl: String,
        userAgent: String,
        cancellation: RequestCancellationHandle? = null,
        maxProbes: Int = MAX_CONCURRENT_PROBES,
    ): List<ProbedMirrorRoute> {
        val canonicalUrl = AkamsMirrorDiscovery.stripMirrorPrefix(targetUrl)
        if (!AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonicalUrl)) return emptyList()

        val candidates = buildProbeCandidates(userAgent, cancellation).take(maxProbes)
        if (candidates.isEmpty()) return emptyList()

        val childHandles = candidates.map { cancellation?.createChild() ?: RequestCancellationHandle() }
        return coroutineScope {
            val deferreds = candidates.mapIndexed { index, mirror ->
                async(Dispatchers.IO) {
                    probeSingleRoute(canonicalUrl, mirror, userAgent, cancellation, childHandles[index])
                }
            }
            val winners = try {
                collectProbeWinners(deferreds, childHandles, cancellation)
            } finally {
                if (cancellation != null) {
                    childHandles.forEach { cancellation.detachChild(it) }
                }
            }
            winners.sortedWith(
                compareByDescending<ProbedMirrorRoute> { it.bytesPerSecond }
                    .thenBy { it.ttfbMs },
            )
        }
    }

    private suspend fun collectProbeWinners(
        deferreds: List<kotlinx.coroutines.Deferred<ProbedMirrorRoute?>>,
        childHandles: List<RequestCancellationHandle>,
        cancellation: RequestCancellationHandle?,
    ): List<ProbedMirrorRoute> {
        val winners = mutableListOf<ProbedMirrorRoute>()
        val pending = deferreds.toMutableList()
        var firstSuccessMs: Long? = null
        try {
            while (pending.isNotEmpty()) {
                cancellation?.throwIfCancelled()
                val completed = awaitNextProbe(pending, firstSuccessMs) ?: break
                pending.remove(completed.first)
                completed.second?.let { route ->
                    winners.add(route)
                    if (firstSuccessMs == null) firstSuccessMs = nowMs()
                }
            }
        } finally {
            childHandles.forEach { it.cancel() }
            pending.forEach { it.cancel() }
        }
        return winners
    }

    private suspend fun awaitNextProbe(
        pending: List<kotlinx.coroutines.Deferred<ProbedMirrorRoute?>>,
        firstSuccessMs: Long?,
    ): Pair<kotlinx.coroutines.Deferred<ProbedMirrorRoute?>, ProbedMirrorRoute?>? {
        val remainingGrace = firstSuccessMs?.let { (it + PROBE_GRACE_AFTER_FIRST_MS) - nowMs() }
        if (remainingGrace != null && remainingGrace <= 0L) return null
        val awaitNext: suspend () -> Pair<kotlinx.coroutines.Deferred<ProbedMirrorRoute?>, ProbedMirrorRoute?> = {
            select { pending.forEach { d -> d.onAwait { d to it } } }
        }
        return if (remainingGrace != null) withTimeoutOrNull(remainingGrace) { awaitNext() } else awaitNext()
    }

    fun recordDownloadSlow(mirrorBase: String?, measuredBytesPerSecond: Long) {
        healthTracker.recordSlowSpeed(mirrorBase, RouteKind.DOWNLOAD, measuredBytesPerSecond)
    }

    /** Updates EWMA download throughput without polluting TTFB or double-counting successes. */
    fun updateDownloadThroughput(mirrorBase: String?, bytesPerSecond: Long) {
        healthTracker.updateThroughput(mirrorBase, RouteKind.DOWNLOAD, bytesPerSecond)
        updateLegacyPreferredMirror(mirrorBase)
    }

    fun hasHealthyAlternative(excludingMirror: String?, routeKind: RouteKind = RouteKind.DOWNLOAD): Boolean {
        val pool = buildCandidatePool(includeDiscovered = true)
        return healthTracker.hasHealthyAlternative(excludingMirror, pool, routeKind)
    }

    fun rankedCandidates(routeKind: RouteKind = RouteKind.DOWNLOAD): List<String?> =
        healthTracker.rankCandidates(buildCandidatePool(includeDiscovered = true), routeKind)

    private fun buildProbeCandidates(userAgent: String, cancellation: RequestCancellationHandle?): List<String?> {
        var pool = buildCandidatePool(includeDiscovered = true)
        val nonDirect = pool.filterNotNull()
        if (nonDirect.size < MAX_CONCURRENT_PROBES) {
            val discovered = getOrDiscoverMirrors(userAgent, cancellation)
            if (discovered.isNotEmpty()) {
                pool = buildCandidatePool(includeDiscovered = true)
            }
        }
        return healthTracker.rankCandidates(pool, RouteKind.DOWNLOAD)
    }

    private fun probeSingleRoute(
        canonicalUrl: String,
        mirrorBase: String?,
        userAgent: String,
        cancellation: RequestCancellationHandle?,
        probeCallHandle: RequestCancellationHandle,
    ): ProbedMirrorRoute? {
        val url = if (mirrorBase != null) AkamsMirrorDiscovery.proxiedUrl(mirrorBase, canonicalUrl) else canonicalUrl
        val probeClient = guardedClient(
            readTimeoutSeconds = PROBE_READ_TIMEOUT_SECONDS,
            connectTimeoutSeconds = PROBE_CONNECT_TIMEOUT_SECONDS,
            callTimeoutSeconds = PROBE_CALL_TIMEOUT_SECONDS,
        )
        val startMs = nowMs()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Range", "bytes=0-${PROBE_BYTES - 1}")
            .get()
            .build()
        if (cancellation?.isCancelled == true || probeCallHandle.isCancelled) return null
        val result = runCatching {
            val response = executeWithRedirects(probeClient, request, mirrorBase, probeCallHandle)
            val bodyStartMs = nowMs()
            val ttfbMs = (bodyStartMs - startMs).coerceAtLeast(1L)
            response.use { finalResponse ->
                if (!finalResponse.isSuccessful) {
                    throw IOException("HTTP ${finalResponse.code}: ${finalResponse.message}")
                }
                readProbeMetrics(finalResponse, mirrorBase, startMs, bodyStartMs, ttfbMs)
            }
        }
        val probed = result.getOrNull()
        if (probed != null) {
            healthTracker.recordSuccess(mirrorBase, RouteKind.DOWNLOAD, probed.ttfbMs, probed.bytesPerSecond)
        } else if (cancellation?.isCancelled != true && !probeCallHandle.isCancelled) {
            healthTracker.recordFailure(mirrorBase, RouteKind.DOWNLOAD)
        }
        return probed
    }

    private fun readProbeMetrics(
        response: Response,
        mirrorBase: String?,
        startMs: Long,
        bodyStartMs: Long,
        ttfbMs: Long,
    ): ProbedMirrorRoute {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var readTotal = 0L
        response.body.byteStream().use { input ->
            while (readTotal < PROBE_BYTES) {
                val toRead = minOf(buffer.size.toLong(), PROBE_BYTES - readTotal).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read == -1) break
                readTotal += read
            }
        }
        if (readTotal <= 0L) throw IOException("Empty probe body")
        val endMs = nowMs()
        val bodyElapsedMs = endMs - bodyStartMs
        // Prefer pure body transfer time when measurable; fall back to total elapsed time for tiny in-memory reads.
        val throughputWindowMs = if (bodyElapsedMs >= 10L) bodyElapsedMs else (endMs - startMs).coerceAtLeast(1L)
        val speedBps = (readTotal * 1000L / throughputWindowMs).coerceAtLeast(1L)
        val contentRange = response.header("Content-Range")
        val totalBytes = parseProbeTotalBytes(contentRange, response.code, response.body.contentLength())
        val supportsRange = response.code == HTTP_PARTIAL_CONTENT && contentRange != null
        return ProbedMirrorRoute(
            mirrorBase = mirrorBase,
            ttfbMs = ttfbMs,
            bytesPerSecond = speedBps,
            supportsRange = supportsRange,
            etag = response.header("ETag")?.takeIf { it.isNotBlank() },
            totalBytes = totalBytes,
        )
    }

    private fun parseProbeTotalBytes(contentRange: String?, code: Int, contentLength: Long): Long? {
        if (code == HTTP_PARTIAL_CONTENT && contentRange != null) {
            val slash = contentRange.substringAfter('/', missingDelimiterValue = "")
            return slash.trim().toLongOrNull()?.takeIf { it > 0L }
        }
        return contentLength.takeIf { it > 0L }
    }

    private fun buildInitialPool(preferredOrder: List<String?>?, routeKind: RouteKind): List<String?> {
        if (!preferredOrder.isNullOrEmpty()) {
            return (preferredOrder + buildCandidatePool(includeDiscovered = true))
                .distinctBy(MirrorHealthTracker::routeKey)
                .take(MAX_TOTAL_ATTEMPTS)
        }
        val pool = buildCandidatePool(includeDiscovered = true)
        return healthTracker.rankCandidates(pool, routeKind).take(MAX_TOTAL_ATTEMPTS)
    }

    private fun buildCandidatePool(includeDiscovered: Boolean): List<String?> = buildList {
        add(null) // Direct GitHub competes fairly in health ranking.
        addAll(defaultMirrors)
        if (includeDiscovered) {
            addAll(healthTracker.getDiscoveredMirrors())
        }
    }.distinctBy(MirrorHealthTracker::routeKey)

    private fun <T> tryCandidates(
        candidates: List<String?>,
        canonicalUrl: String,
        spec: FailoverRequestSpec,
        triedKeys: MutableSet<String>,
        onResponse: (Response, String?) -> T,
    ): Result<T> {
        var lastError: Throwable? = null
        var mirrorFailures = 0
        for (mirror in candidates) {
            val key = MirrorHealthTracker.routeKey(mirror)
            val skipMirror = mirror != null && mirrorFailures >= MAX_MIRROR_ATTEMPTS
            if (!skipMirror && triedKeys.add(key)) {
                val effectiveUrl = if (mirror != null) {
                    AkamsMirrorDiscovery.proxiedUrl(mirror, canonicalUrl)
                } else {
                    canonicalUrl
                }
                val attempt = runRecordedAttempt(effectiveUrl, mirror, spec, onResponse)
                if (attempt.isSuccess) {
                    updateLegacyPreferredMirror(mirror)
                    return attempt
                }
                if (mirror != null) mirrorFailures++
                lastError = attempt.exceptionOrNull()
            }
        }
        return Result.failure(lastError ?: IOException("No reachable GitHub routes"))
    }

    private fun <T> tryDiscoveredCandidates(
        canonicalUrl: String,
        spec: FailoverRequestSpec,
        triedKeys: MutableSet<String>,
        onResponse: (Response, String?) -> T,
    ): Result<T> {
        val discovered = getOrDiscoverMirrors(spec.userAgent, spec.cancellation)
        val fresh = healthTracker
            .rankCandidates(discovered, spec.routeKind)
            .filter { MirrorHealthTracker.routeKey(it) !in triedKeys }
            .take(MAX_MIRROR_ATTEMPTS)
        if (fresh.isEmpty()) {
            return Result.failure(IOException("No additional GitHub mirror candidates"))
        }
        return tryCandidates(fresh, canonicalUrl, spec, triedKeys, onResponse)
    }

    private fun updateLegacyPreferredMirror(usedMirror: String?) {
        preferredMirror = usedMirror
    }

    private fun getOrDiscoverMirrors(userAgent: String, cancellation: RequestCancellationHandle?): List<String> {
        cancellation?.throwIfCancelled()
        val cached = healthTracker.getDiscoveredMirrors()
        if (cached.isNotEmpty()) return cached

        val now = nowMs()
        val lastAttempt = healthTracker.getLastDiscoveryAttemptMs()
        if (lastAttempt > 0L && now - lastAttempt < DISCOVERY_RETRY_COOLDOWN_MS) {
            return emptyList()
        }
        val discovered = AkamsMirrorDiscovery.discoverMirrors(
            okHttpClient = guardedClient(
                readTimeoutSeconds = PROBE_READ_TIMEOUT_SECONDS,
                connectTimeoutSeconds = PROBE_CONNECT_TIMEOUT_SECONDS,
                callTimeoutSeconds = null,
            ),
            userAgent = userAgent,
            akamsBaseUrl = akamsBaseUrl,
            budgetMs = AkamsMirrorDiscovery.DEFAULT_DISCOVERY_BUDGET_MS,
            nowMs = nowMs,
        )
        healthTracker.recordDiscoveryAttempt(discovered, now)
        return discovered
    }

    private fun <T> runRecordedAttempt(
        url: String,
        mirrorBase: String?,
        spec: FailoverRequestSpec,
        onResponse: (response: Response, usedMirror: String?) -> T,
    ): Result<T> {
        spec.cancellation?.throwIfCancelled()
        val startMs = nowMs()
        var ttfbMs = 1L
        val result = runCatching {
            executeSingle(
                url = url,
                mirrorBase = mirrorBase,
                spec = spec,
                onHeadersReceived = { ttfbMs = (nowMs() - startMs).coerceAtLeast(1L) },
                onResponse = onResponse,
            )
        }
        val error = result.exceptionOrNull()
        if (error is CancellationException) throw error
        if (error != null && spec.cancellation?.isCancelled == true) {
            throw CancellationException("Update request cancelled", error)
        }
        if (result.isSuccess) {
            healthTracker.recordSuccess(mirrorBase, spec.routeKind, ttfbMs)
        } else if (error is LowSpeedException) {
            healthTracker.recordSlowSpeed(mirrorBase, spec.routeKind, error.measuredBytesPerSecond)
        } else {
            healthTracker.recordFailure(mirrorBase, spec.routeKind)
        }
        return result
    }

    private fun <T> executeSingle(
        url: String,
        mirrorBase: String?,
        spec: FailoverRequestSpec,
        onHeadersReceived: () -> Unit = {},
        onResponse: (response: Response, usedMirror: String?) -> T,
    ): T {
        val client = guardedClient(
            readTimeoutSeconds = spec.readTimeoutSeconds,
            connectTimeoutSeconds = null,
            callTimeoutSeconds = null,
        )
        val mergedHeaders = if (spec.dynamicHeaders != null) {
            spec.staticHeaders + spec.dynamicHeaders.invoke()
        } else {
            spec.staticHeaders
        }
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", spec.userAgent)
            .get()
        mergedHeaders.forEach { (key, value) -> requestBuilder.header(key, value) }

        val response = executeWithRedirects(client, requestBuilder.build(), mirrorBase, spec.cancellation)
        onHeadersReceived()
        response.use { finalResponse ->
            if (!finalResponse.isSuccessful) {
                throw IOException("HTTP ${finalResponse.code}: ${finalResponse.message}")
            }
            return onResponse(finalResponse, mirrorBase)
        }
    }

    private fun executeWithRedirects(
        client: OkHttpClient,
        initialRequest: Request,
        mirrorBase: String?,
        cancellation: RequestCancellationHandle?,
    ): Response {
        var currentRequest = initialRequest
        var redirects = 0
        while (true) {
            cancellation?.throwIfCancelled()
            val call = client.newCall(currentRequest)
            cancellation?.attach(call)
            val response = try {
                call.execute()
            } finally {
                cancellation?.clear(call)
            }
            if (!response.isRedirect) return response
            val nextUrl = resolveValidatedRedirect(response, mirrorBase, redirects)
            currentRequest = currentRequest.newBuilder().url(nextUrl).build()
            redirects++
        }
    }

    private fun resolveValidatedRedirect(response: Response, mirrorBase: String?, redirects: Int): HttpUrl {
        val location = response.header("Location")
        val nextUrl = location?.let { response.request.url.resolve(it) }
        response.close()
        if (nextUrl == null || redirects >= MAX_REDIRECTS) {
            throw IOException("Too many or invalid redirects while fetching update")
        }
        if (!AkamsMirrorDiscovery.isAllowedRedirectTarget(nextUrl, mirrorBase)) {
            throw IOException("Blocked untrusted redirect host: ${nextUrl.host}")
        }
        return nextUrl
    }

    private fun guardedClient(
        readTimeoutSeconds: Long?,
        connectTimeoutSeconds: Long?,
        callTimeoutSeconds: Long?,
    ): OkHttpClient {
        val builder = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
        if (readTimeoutSeconds != null && readTimeoutSeconds > 0L) {
            builder.readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
        }
        if (connectTimeoutSeconds != null && connectTimeoutSeconds > 0L) {
            builder.connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
        }
        if (callTimeoutSeconds != null && callTimeoutSeconds > 0L) {
            builder.callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
        }
        if (enforcePublicIpDns) {
            builder.dns(PublicIpDns)
        }
        return builder.build()
    }

    private data class FailoverRequestSpec(
        val userAgent: String,
        val staticHeaders: Map<String, String>,
        val dynamicHeaders: (() -> Map<String, String>)?,
        val readTimeoutSeconds: Long?,
        val routeKind: RouteKind,
        val cancellation: RequestCancellationHandle?,
    )

    private object PublicIpDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val publicIps = Dns.SYSTEM.lookup(hostname).filter(AkamsMirrorDiscovery::isPublicIp)
            if (publicIps.isEmpty()) {
                throw UnknownHostException("Host $hostname resolved to no public IP addresses")
            }
            return publicIps
        }
    }

    companion object {
        private const val MAX_MIRROR_ATTEMPTS = 6
        private const val MAX_TOTAL_ATTEMPTS = 8
        private const val MAX_REDIRECTS = 5
        private const val MAX_CONCURRENT_PROBES = 8
        private const val PROBE_BYTES = 64 * 1024L
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val PROBE_CONNECT_TIMEOUT_SECONDS = 5L
        private const val PROBE_READ_TIMEOUT_SECONDS = 6L
        private const val PROBE_CALL_TIMEOUT_SECONDS = 8L
        private const val PROBE_GRACE_AFTER_FIRST_MS = 2_800L
        const val DOWNLOAD_READ_TIMEOUT_SECONDS = 45L
        const val DISCOVERY_RETRY_COOLDOWN_MS = 5 * 60 * 1000L
    }
}
