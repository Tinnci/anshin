package com.driezy.medlog.capability.update.remote

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SSRF-guarded GitHub mirror failover client (SSOT across release checks, SHA256SUMS, and APK downloads).
 *
 * Strategy (aligned with MAON's MirrorFailoverTransport):
 * 1. Reuse the session's [preferredMirror] first if one already succeeded.
 * 2. Try direct GitHub HTTPS.
 * 3. Fail over across verified public-IP mirrors ([defaultMirrors] + `github.akams.cn` dynamic nodes),
 *    remembering the first working mirror as [preferredMirror] for subsequent requests.
 */
@Singleton
class GitHubMirrorFailoverClient private constructor(
    private val baseClient: OkHttpClient,
    private val defaultMirrors: List<String>,
    private val akamsBaseUrl: String,
    private val enforcePublicIpDns: Boolean,
) {
    @Inject
    constructor(okHttpClient: OkHttpClient) : this(
        baseClient = okHttpClient,
        defaultMirrors = AkamsMirrorDiscovery.DEFAULT_MIRRORS,
        akamsBaseUrl = AkamsMirrorDiscovery.AKAMS_BASE_URL,
        enforcePublicIpDns = true,
    )

    internal constructor(
        okHttpClient: OkHttpClient,
        defaultMirrors: List<String> = AkamsMirrorDiscovery.DEFAULT_MIRRORS,
        akamsBaseUrl: String = AkamsMirrorDiscovery.AKAMS_BASE_URL,
    ) : this(
        baseClient = okHttpClient,
        defaultMirrors = defaultMirrors,
        akamsBaseUrl = akamsBaseUrl,
        enforcePublicIpDns = false,
    )

    @Volatile
    var preferredMirror: String? = null
        private set

    @Volatile
    private var cachedDiscoveredMirrors: List<String>? = null

    /**
     * Executes a GET request for [targetUrl] with automatic GitHub mirror failover.
     *
     * [onResponse] is invoked with the successful HTTP response and the mirror base URL that served it
     * (`null` for direct GitHub). Any [IOException] thrown by [onResponse] (for example mid-stream read
     * failure during an APK download) triggers automatic failover to the next candidate.
     */
    fun <T> executeWithFailover(
        targetUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap(),
        onResponse: (response: Response, usedMirror: String?) -> T,
    ): T {
        val canonicalUrl = AkamsMirrorDiscovery.stripMirrorPrefix(targetUrl)
        if (!AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonicalUrl)) {
            return executeSingle(canonicalUrl, null, userAgent, extraHeaders, onResponse)
        }

        val triedMirrors = LinkedHashSet<String>()
        var lastError: Throwable? = null

        val primaryResult = tryPrimaryRoutes(canonicalUrl, userAgent, extraHeaders, triedMirrors, onResponse)
        if (primaryResult.isSuccess) return primaryResult.getOrThrow()
        lastError = primaryResult.exceptionOrNull()

        val mirrorResult = tryMirrorCandidates(canonicalUrl, userAgent, extraHeaders, triedMirrors, onResponse)
        if (mirrorResult.isSuccess) return mirrorResult.getOrThrow()
        lastError = mirrorResult.exceptionOrNull() ?: lastError

        throw (lastError as? IOException)
            ?: IOException("GitHub request failed across direct and mirror routes", lastError)
    }

    private fun <T> tryPrimaryRoutes(
        canonicalUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String>,
        triedMirrors: MutableSet<String>,
        onResponse: (Response, String?) -> T,
    ): Result<T> {
        var lastError: Throwable? = null
        val preferred = preferredMirror
        if (preferred != null) {
            triedMirrors.add(preferred)
            val attempt = tryMirror(preferred, canonicalUrl, userAgent, extraHeaders, onResponse)
            if (attempt.isSuccess) return attempt
            lastError = attempt.exceptionOrNull()
        }
        val direct = runCatching {
            executeSingle(canonicalUrl, null, userAgent, extraHeaders, onResponse)
        }
        return if (direct.isSuccess) direct else Result.failure(direct.exceptionOrNull() ?: lastError ?: IOException())
    }

    private fun <T> tryMirrorCandidates(
        canonicalUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String>,
        triedMirrors: MutableSet<String>,
        onResponse: (Response, String?) -> T,
    ): Result<T> {
        val staticCandidates = defaultMirrors.filter { triedMirrors.add(it) }.take(MAX_MIRROR_ATTEMPTS)
        val staticResult = tryMirrorList(staticCandidates, canonicalUrl, userAgent, extraHeaders, onResponse)
        if (staticResult.isSuccess) return staticResult

        val remainingBudget = MAX_MIRROR_ATTEMPTS - staticCandidates.size
        if (remainingBudget <= 0) return staticResult

        val discovered = cachedDiscoveredMirrors ?: AkamsMirrorDiscovery.discoverMirrors(
            okHttpClient = guardedClient(),
            userAgent = userAgent,
            akamsBaseUrl = akamsBaseUrl,
        ).also { cachedDiscoveredMirrors = it }

        val dynamicCandidates = discovered.filter { triedMirrors.add(it) }.take(remainingBudget)
        val dynamicResult = tryMirrorList(dynamicCandidates, canonicalUrl, userAgent, extraHeaders, onResponse)
        return if (dynamicResult.isSuccess) {
            dynamicResult
        } else {
            Result.failure(dynamicResult.exceptionOrNull() ?: staticResult.exceptionOrNull() ?: IOException())
        }
    }

    private fun <T> tryMirrorList(
        mirrors: List<String>,
        canonicalUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String>,
        onResponse: (Response, String?) -> T,
    ): Result<T> {
        var lastError: Throwable? = null
        for (mirror in mirrors) {
            val attempt = tryMirror(mirror, canonicalUrl, userAgent, extraHeaders, onResponse)
            if (attempt.isSuccess) {
                preferredMirror = mirror
                return attempt
            }
            lastError = attempt.exceptionOrNull()
        }
        return Result.failure(lastError ?: IOException("No reachable GitHub mirror candidates"))
    }

    private fun <T> tryMirror(
        mirror: String,
        canonicalUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String>,
        onResponse: (Response, String?) -> T,
    ): Result<T> = runCatching {
        val proxied = AkamsMirrorDiscovery.proxiedUrl(mirror, canonicalUrl)
        executeSingle(proxied, mirror, userAgent, extraHeaders, onResponse)
    }

    private fun <T> executeSingle(
        url: String,
        mirrorBase: String?,
        userAgent: String,
        extraHeaders: Map<String, String>,
        onResponse: (response: Response, usedMirror: String?) -> T,
    ): T {
        val client = guardedClient()
        var currentUrl = url
        var redirects = 0
        while (true) {
            val requestBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", userAgent)
                .get()
            extraHeaders.forEach { (key, value) -> requestBuilder.header(key, value) }

            val response = client.newCall(requestBuilder.build()).execute()
            if (response.isRedirect) {
                currentUrl = resolveValidatedRedirect(response, mirrorBase, redirects).toString()
                redirects++
                continue
            }

            response.use { finalResponse ->
                if (!finalResponse.isSuccessful) {
                    throw IOException("HTTP ${finalResponse.code}: ${finalResponse.message}")
                }
                return onResponse(finalResponse, mirrorBase)
            }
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

    private fun guardedClient(): OkHttpClient {
        val builder = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
        if (enforcePublicIpDns) {
            builder.dns(PublicIpDns)
        }
        return builder.build()
    }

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
        private const val MAX_MIRROR_ATTEMPTS = 4
        private const val MAX_REDIRECTS = 5
    }
}
