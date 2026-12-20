package com.driezy.medlog.capability.update

import android.content.Context
import com.driezy.medlog.capability.update.application.ApkUpdateDownloader
import com.driezy.medlog.capability.update.application.ApkVerificationException
import com.driezy.medlog.capability.update.application.MultipartApkDownloader
import com.driezy.medlog.capability.update.application.MultipartDownloadConfig
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.capability.update.remote.AkamsMirrorDiscovery
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import com.driezy.medlog.capability.update.remote.InMemoryMirrorHealthStore
import com.driezy.medlog.capability.update.remote.MirrorHealthTracker
import com.driezy.medlog.capability.update.remote.ProbedMirrorRoute
import com.driezy.medlog.capability.update.remote.RouteKind
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MirrorOptimizationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun mirrorHealthTrackerSeparatesApiAndDownloadAndPersistsState() {
        val store = InMemoryMirrorHealthStore()
        val clock = AtomicLong(1_000L)
        val tracker = MirrorHealthTracker(store = store, nowMs = clock::get)

        val apiFastMirror = "https://api-fast.example"
        val apkFastMirror = "https://apk-fast.example"

        // API favors lower TTFB; DOWNLOAD favors higher throughput.
        tracker.recordSuccess(apiFastMirror, RouteKind.API, ttfbMs = 40L)
        tracker.recordSuccess(apkFastMirror, RouteKind.API, ttfbMs = 400L)
        tracker.recordSuccess(apiFastMirror, RouteKind.DOWNLOAD, ttfbMs = 40L, bytesPerSecond = 80_000L)
        tracker.recordSuccess(apkFastMirror, RouteKind.DOWNLOAD, ttfbMs = 200L, bytesPerSecond = 5_000_000L)

        val candidates = listOf(null, apiFastMirror, apkFastMirror)
        assertEquals(apiFastMirror, tracker.rankCandidates(candidates, RouteKind.API).first())
        assertEquals(apkFastMirror, tracker.rankCandidates(candidates, RouteKind.DOWNLOAD).first())

        // Failure puts node into cooldown tail, and persisted store restores rankings.
        tracker.recordFailure(apkFastMirror, RouteKind.DOWNLOAD)
        assertTrue(tracker.isInCooldown(apkFastMirror, RouteKind.DOWNLOAD))

        val reloaded = MirrorHealthTracker(store = store, nowMs = clock::get)
        assertEquals(apkFastMirror, reloaded.rankCandidates(candidates, RouteKind.DOWNLOAD).last())
        assertEquals(apiFastMirror, reloaded.rankCandidates(candidates, RouteKind.API).first())
    }

    @Test
    fun directSuccessClearsStalePreferredMirror() {
        val clock = AtomicLong(1_000L)
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v3.0.0/Anshin.apk"
        val staleMirror = "https://stale.example"
        val directAlive = java.util.concurrent.atomic.AtomicBoolean(false)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url == apkUrl && !directAlive.get() -> throw IOException("direct temporarily down")
                        url == apkUrl -> textResponse(req, "direct-ok")
                        url == "$staleMirror/$apkUrl" && !directAlive.get() -> textResponse(req, "mirror-ok")
                        url == "$staleMirror/$apkUrl" -> throw IOException("mirror now dead")
                        else -> error("unexpected $url")
                    }
                },
            )
            .build()

        val client = GitHubMirrorFailoverClient(
            okHttpClient = okHttp,
            defaultMirrors = listOf(staleMirror),
            nowMs = clock::get,
        )

        // First request fails direct and succeeds via staleMirror.
        assertEquals("mirror-ok", client.executeWithFailover(apkUrl, "Test/1.0") { r, _ -> r.body.string() })
        assertEquals(staleMirror, client.preferredMirror)

        // Later direct recovers while mirror dies; preferredMirror must be cleared.
        directAlive.set(true)
        clock.addAndGet(2 * 60_000L)
        assertEquals("direct-ok", client.executeWithFailover(apkUrl, "Test/1.0") { r, _ -> r.body.string() })
        assertNull(client.preferredMirror)
    }

    @Test
    fun akamsDiscoveryStopsWhenBudgetExhausted() {
        val clock = AtomicLong(1_000L)
        val fetched = AtomicInteger(0)
        val base = "https://akams.budget"
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    fetched.incrementAndGet()
                    clock.addAndGet(300L)
                    if (url.trimEnd('/') == base) {
                        val scripts = (1..10).joinToString("") {
                            """<script src="/_next/static/chunks/c$it.js"></script>"""
                        }
                        textResponse(req, "<html>$scripts</html>")
                    } else {
                        textResponse(req, "const empty = [];")
                    }
                },
            )
            .build()

        val nodes = AkamsMirrorDiscovery.discoverMirrors(
            okHttpClient = okHttp,
            userAgent = "Test/1.0",
            akamsBaseUrl = base,
            budgetMs = 900L,
            nowMs = clock::get,
        )
        assertTrue(nodes.isEmpty())
        assertTrue("Expected discovery to stop early, fetched=$fetched", fetched.get() < 6)
    }

    @Test
    fun concurrentProbeRanksFastestMirrorsAndSkipsBrokenOnes() = kotlinx.coroutines.runBlocking {
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v3.1.0/Anshin.apk"
        val slowMirror = "https://slow.example"
        val fastMirror = "https://fast.example"
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url == apkUrl -> errorResponse(req, 503)
                        url == "$slowMirror/$apkUrl" -> {
                            Thread.sleep(150L)
                            rangeResponse(req, ByteArray(1024) { 1 }, 0L, 10240L, "\"etag-1\"")
                        }
                        url == "$fastMirror/$apkUrl" -> {
                            rangeResponse(req, ByteArray(1024) { 2 }, 0L, 10240L, "\"etag-1\"")
                        }
                        else -> error("unexpected $url")
                    }
                },
            )
            .build()

        val client = GitHubMirrorFailoverClient(
            okHttpClient = okHttp,
            defaultMirrors = listOf(slowMirror, fastMirror),
        )
        val winners = client.probeDownloadMirrors(apkUrl, "Test/1.0", maxProbes = 4)

        assertEquals(2, winners.size)
        assertEquals(fastMirror, winners.first().mirrorBase)
        assertTrue(winners.first().supportsRange)
        assertEquals(10240L, winners.first().totalBytes)
        assertEquals("\"etag-1\"", winners.first().etag)
    }

    @Test
    fun multipartDownloadSplitsAcrossMirrorsRecoversFromChunkFailureAndVerifies() = runTest {
        val payload = ByteArray(12_000) { i -> (i % 251).toByte() }
        val expectedHash = sha256Hex(payload)
        val fileName = "Anshin-v3.2.0-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v3.2.0/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v3.2.0/SHA256SUMS"
        val mirrorA = "https://mirror-a.example"
        val mirrorB = "https://mirror-b.example"
        val etag = "\"v3.2.0\""
        val mirrorHits = ConcurrentHashMap<String, AtomicInteger>()
        val failedOnce = AtomicInteger(0)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url == sumsUrl || url == "$mirrorA/$sumsUrl" || url == "$mirrorB/$sumsUrl" ->
                            textResponse(req, "$expectedHash  $fileName\n")
                        url == apkUrl -> errorResponse(req, 502)
                        url == "$mirrorA/$apkUrl" || url == "$mirrorB/$apkUrl" -> {
                            val key = if (url.startsWith(mirrorA)) mirrorA else mirrorB
                            mirrorHits.computeIfAbsent(key) { AtomicInteger(0) }.incrementAndGet()
                            val rangeHeader = req.header("Range") ?: error("missing Range")
                            val bounds = rangeHeader.removePrefix("bytes=").split('-')
                            val start = bounds[0].toInt()
                            val end = bounds[1].toInt().coerceAtMost(payload.lastIndex)
                            // Inject one transient mid-chunk failure on mirrorB to exercise work stealing.
                            if (key == mirrorB && start >= 3_000 && failedOnce.incrementAndGet() == 1) {
                                errorResponse(req, 500)
                            } else {
                                val slice = payload.copyOfRange(start, end + 1)
                                rangeResponse(req, slice, start.toLong(), payload.size.toLong(), etag)
                            }
                        }
                        else -> error("unexpected $url")
                    }
                },
            )
            .build()

        val updatesDir = tempFolder.newFolder("updates-multipart")
        val client = GitHubMirrorFailoverClient(okHttp, defaultMirrors = listOf(mirrorA, mirrorB))
        val downloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = client,
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
            enableConcurrentProbe = true,
            multipartConfig = MultipartDownloadConfig(
                thresholdBytes = 4_000L,
                chunkSizeBytes = 3_000L,
                maxParallelMirrors = 2,
                maxChunkRetries = 3,
            ),
        )

        val result = downloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )

        assertTrue("Expected success, got: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
        assertTrue((mirrorHits[mirrorA]?.get() ?: 0) >= 2)
        assertTrue((mirrorHits[mirrorB]?.get() ?: 0) >= 2)
        assertFalse(java.io.File(updatesDir, "$fileName.chunks").exists())
    }

    @Test
    fun multipartDownloadStillFailsClosedOnTamperedChunk() = runTest {
        val payload = ByteArray(8_000) { i -> (i % 199).toByte() }
        val expectedHash = sha256Hex(payload)
        val fileName = "Anshin-v3.3.0-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v3.3.0/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v3.3.0/SHA256SUMS"
        val mirrorA = "https://evil-a.example"
        val mirrorB = "https://good-b.example"

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url.endsWith("/SHA256SUMS") -> textResponse(req, "$expectedHash  $fileName\n")
                        url == apkUrl -> errorResponse(req, 502)
                        url == "$mirrorA/$apkUrl" || url == "$mirrorB/$apkUrl" -> {
                            val bounds = req.header("Range")!!.removePrefix("bytes=").split('-')
                            val start = bounds[0].toInt()
                            val end = bounds[1].toInt().coerceAtMost(payload.lastIndex)
                            val slice = payload.copyOfRange(start, end + 1)
                            if (url.startsWith(mirrorA) && start > 0) {
                                slice[0] = (slice[0].toInt() xor 0xFF).toByte()
                            }
                            rangeResponse(req, slice, start.toLong(), payload.size.toLong(), "\"etag\"")
                        }
                        else -> error("unexpected $url")
                    }
                },
            )
            .build()

        val updatesDir = tempFolder.newFolder("updates-tamper")
        val client = GitHubMirrorFailoverClient(okHttp, defaultMirrors = listOf(mirrorA, mirrorB))
        val downloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = client,
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
            enableConcurrentProbe = true,
            multipartConfig = MultipartDownloadConfig(
                thresholdBytes = 2_000L,
                chunkSizeBytes = 2_000L,
                maxParallelMirrors = 2,
            ),
        )

        val result = downloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApkVerificationException)
        assertFalse(java.io.File(updatesDir, "$fileName.tmp").exists())
        assertFalse(java.io.File(updatesDir, "$fileName.chunks").exists())
    }

    @Test
    fun lowSpeedDownloadSwitchesToHealthyMirror() = runTest {
        val payload = ByteArray(100_000) { 7 }
        val expectedHash = sha256Hex(payload)
        val fileName = "Anshin-v3.4.0-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v3.4.0/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v3.4.0/SHA256SUMS"
        val fastMirror = "https://fast-resume.example"
        val clock = AtomicLong(0L)
        val resumedFrom = AtomicLong(-1L)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url.endsWith("/SHA256SUMS") -> textResponse(req, "$expectedHash  $fileName\n")
                        url == apkUrl -> {
                            // Advance clock inside stream reads so LowSpeedGuard sees sustained slow throughput.
                            val body = object : okhttp3.ResponseBody() {
                                private var offset = 0
                                override fun contentType() = "application/octet-stream".toMediaType()
                                override fun contentLength() = payload.size.toLong()
                                override fun source(): okio.BufferedSource = object : okio.Source {
                                    override fun read(sink: okio.Buffer, byteCount: Long): Long {
                                        val step = minOf(byteCount, 8_192L, (payload.size - offset).toLong())
                                        if (step <= 0L) return -1L
                                        clock.addAndGet(3_000L)
                                        sink.write(payload, offset, step.toInt())
                                        offset += step.toInt()
                                        return step
                                    }
                                    override fun timeout(): okio.Timeout = okio.Timeout.NONE
                                    override fun close() = Unit
                                }.buffer()
                            }
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(body)
                                .build()
                        }
                        url == "$fastMirror/$apkUrl" -> {
                            val start = req.header("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                            resumedFrom.set(start.toLong())
                            val slice = payload.copyOfRange(start, payload.size)
                            rangeResponse(req, slice, start.toLong(), payload.size.toLong(), null)
                        }
                        else -> error("unexpected $url")
                    }
                },
            )
            .build()

        val updatesDir = tempFolder.newFolder("updates-low-speed")
        val client = GitHubMirrorFailoverClient(
            okHttpClient = okHttp,
            defaultMirrors = listOf(fastMirror),
            nowMs = clock::get,
        )
        val downloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = client,
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = clock::get,
            enableConcurrentProbe = false,
            multipartConfig = MultipartDownloadConfig(
                lowSpeedWindowMs = 5_000L,
                lowSpeedThresholdBps = 500_000L,
            ),
        )

        val result = downloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )

        // Verify all tests pass including stale decay, cascading cancellation, and throughput updates.
        assertTrue(result.isSuccess)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
        assertTrue("Expected resume offset > 0, got ${resumedFrom.get()}", resumedFrom.get() > 0L)
    }

    @Test
    fun staleStatsDecayAndUpdateThroughputPreservesTtfbAndSuccessCount() {
        val clock = AtomicLong(1_000L)
        val tracker = MirrorHealthTracker(store = InMemoryMirrorHealthStore(), nowMs = clock::get)
        val oldFast = "https://old-fast.example"
        val freshNode = "https://fresh.example"

        tracker.recordSuccess(oldFast, RouteKind.DOWNLOAD, ttfbMs = 50L, bytesPerSecond = 8_000_000L)
        tracker.updateThroughput(oldFast, RouteKind.DOWNLOAD, bytesPerSecond = 4_000_000L)
        val updated = tracker.snapshot(oldFast, RouteKind.DOWNLOAD)!!
        assertEquals(50.0, updated.ewmaTtfbMs, 0.01)
        assertEquals(1, updated.totalSuccesses)

        // Fresh unmeasured node stays behind currently-fast node.
        assertEquals(oldFast, tracker.rankCandidates(listOf(freshNode, oldFast), RouteKind.DOWNLOAD).first())

        // After staleness window, old speed decays back to exploration baseline so caller order applies.
        clock.addAndGet(MirrorHealthTracker.STATS_STALE_AFTER_MS + 1_000L)
        assertEquals(freshNode, tracker.rankCandidates(listOf(freshNode, oldFast), RouteKind.DOWNLOAD).first())
    }

    @Test
    fun parentCancellationCascadesToChildHandles() {
        val parent = com.driezy.medlog.capability.update.remote.RequestCancellationHandle()
        val childA = parent.createChild()
        val childB = parent.createChild()
        assertFalse(childA.isCancelled)
        assertFalse(childB.isCancelled)

        parent.cancel()
        assertTrue(childA.isCancelled)
        assertTrue(childB.isCancelled)

        // Children created after parent cancellation start cancelled immediately.
        assertTrue(parent.createChild().isCancelled)
    }

    private fun sampleInfo(downloadUrl: String, fileName: String, fileSize: Long, sha256SumsUrl: String?) =
        AppUpdateInfo(
            currentVersion = "1.0.0",
            latestVersion = "3.0.0",
            isUpdateAvailable = true,
            releaseName = "v3.0.0",
            releaseNotes = "",
            releaseUrl = "https://github.com/Tinnci/anshin/releases/tag/v3.0.0",
            publishedAt = "",
            downloadUrl = downloadUrl,
            downloadFileName = fileName,
            fileSize = fileSize,
            sha256SumsUrl = sha256SumsUrl,
        )

    private fun rangeResponse(req: Request, bytes: ByteArray, start: Long, total: Long, etag: String?): Response {
        val builder = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(206)
            .message("Partial Content")
            .header("Content-Range", "bytes $start-${start + bytes.size - 1}/$total")
            .body(bytes.toResponseBody("application/octet-stream".toMediaType()))
        etag?.let { builder.header("ETag", it) }
        return builder.build()
    }

    private fun textResponse(req: Request, body: String): Response = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body.toResponseBody("text/plain".toMediaType()))
        .build()

    private fun errorResponse(req: Request, code: Int): Response = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("Error")
        .body("".toResponseBody("text/plain".toMediaType()))
        .build()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    @Test
    fun buildWorkerLanesDistributesAcrossOneToFourRoutes() {
        val cfg = MultipartDownloadConfig()
        fun route(base: String) = ProbedMirrorRoute(
            mirrorBase = base,
            ttfbMs = 100L,
            bytesPerSecond = 35_000L,
            supportsRange = true,
            etag = "\"e\"",
            totalBytes = 100_000_000L,
        )
        val r1 = route("https://m1.example")
        val r2 = route("https://m2.example")
        val r3 = route("https://m3.example")
        val r4 = route("https://m4.example")

        assertEquals(listOf(r1, r1, r1), MultipartApkDownloader.buildWorkerLanes(listOf(r1), cfg))
        assertEquals(listOf(r1, r2, r1, r2, r1, r2), MultipartApkDownloader.buildWorkerLanes(listOf(r1, r2), cfg))
        assertEquals(
            listOf(r1, r2, r3, r1, r2, r3),
            MultipartApkDownloader.buildWorkerLanes(listOf(r1, r2, r3), cfg),
        )
        assertEquals(
            listOf(r1, r2, r3, r4, r1, r2),
            MultipartApkDownloader.buildWorkerLanes(listOf(r1, r2, r3, r4), cfg),
        )
    }
}
