package com.driezy.medlog.capability.update

import android.content.Context
import com.driezy.medlog.capability.update.application.ApkUpdateDownloader
import com.driezy.medlog.capability.update.application.ApkVerificationException
import com.driezy.medlog.capability.update.application.DownloadProgressUpdate
import com.driezy.medlog.capability.update.application.parseContentRange
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.capability.update.model.DownloadProgressTracker
import com.driezy.medlog.capability.update.model.FormattedEta
import com.driezy.medlog.capability.update.model.decomposeEtaSeconds
import com.driezy.medlog.capability.update.model.formatDownloadSpeed
import com.driezy.medlog.capability.update.model.formatUpdateFileSize
import com.driezy.medlog.capability.update.model.isApkAssetUrl
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import com.driezy.medlog.capability.update.remote.RequestCancellationHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class UpdateProgressAndResumeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun isApkAssetUrlHandlesQueryFragmentsAndCase() {
        assertTrue(isApkAssetUrl("https://github.com/Tinnci/anshin/releases/download/v1.0/Anshin.apk"))
        assertTrue(isApkAssetUrl("https://example.com/Anshin.APK?token=abc&sig=xyz"))
        assertTrue(isApkAssetUrl("https://example.com/app.apk#section"))
        assertFalse(isApkAssetUrl("https://github.com/Tinnci/anshin/releases/tag/v1.0"))
        assertFalse(isApkAssetUrl("https://example.com/file.apk.sha256"))
        assertFalse(isApkAssetUrl(null))
        assertFalse(isApkAssetUrl("   "))
    }

    @Test
    fun progressTrackerSmoothsSpeedAndComputesEta() {
        val clock = AtomicLong(1_000L)
        val tracker = DownloadProgressTracker(nowMs = clock::get, smoothingFactor = 0.5)

        // Before sample window completes, speed and ETA stay unset.
        clock.set(1_100L)
        val early = tracker.update(downloadedBytes = 100_000L, totalBytes = 1_000_000L)
        assertEquals(0L, early.bytesPerSecond)
        assertNull(early.etaSeconds)

        // First complete window: 1 MB in 1s = 1_000_000 B/s, 9 MB left => 9s.
        clock.set(2_000L)
        val first = tracker.update(downloadedBytes = 1_000_000L, totalBytes = 10_000_000L)
        assertEquals(1_000_000L, first.bytesPerSecond)
        assertEquals(9L, first.etaSeconds)

        // Second window: 3 MB in 1s => EMA = 0.5 * 3M + 0.5 * 1M = 2M B/s, 6 MB left => 3s.
        clock.set(3_000L)
        val second = tracker.update(downloadedBytes = 4_000_000L, totalBytes = 10_000_000L)
        assertEquals(2_000_000L, second.bytesPerSecond)
        assertEquals(3L, second.etaSeconds)

        // Unknown totalBytes reports speed without ETA.
        val unknownTotal = tracker.update(downloadedBytes = 4_000_000L, totalBytes = 0L)
        assertEquals(2_000_000L, unknownTotal.bytesPerSecond)
        assertNull(unknownTotal.etaSeconds)

        // Completion yields 0s ETA.
        val done = tracker.update(downloadedBytes = 10_000_000L, totalBytes = 10_000_000L)
        assertEquals(0L, done.etaSeconds)
    }

    @Test
    fun formattersProduceExpectedValues() {
        assertEquals("", formatUpdateFileSize(0L))
        assertEquals("512 KB", formatUpdateFileSize(512 * 1024L))
        assertEquals("2.5 MB", formatUpdateFileSize((2.5 * 1024 * 1024).toLong()))

        assertEquals("", formatDownloadSpeed(0L))
        assertEquals("1 KB/s", formatDownloadSpeed(500L))
        assertEquals("512 KB/s", formatDownloadSpeed(512 * 1024L))
        assertEquals("3.5 MB/s", formatDownloadSpeed((3.5 * 1024 * 1024).toLong()))

        assertNull(decomposeEtaSeconds(null))
        assertNull(decomposeEtaSeconds(0L))
        assertEquals(FormattedEta.Seconds(45L), decomposeEtaSeconds(45L))
        assertEquals(FormattedEta.MinutesSeconds(2L, 5L), decomposeEtaSeconds(125L))
        assertEquals(FormattedEta.HoursMinutes(1L, 30L), decomposeEtaSeconds(5400L))
    }

    @Test
    fun parseContentRangeValidatesBoundsAndFormat() {
        val full = parseContentRange("bytes 100-199/500")
        assertEquals(100L, full?.start)
        assertEquals(199L, full?.end)
        assertEquals(500L, full?.totalBytes)

        val wildcard = parseContentRange("bytes 0-9/*")
        assertEquals(0L, wildcard?.start)
        assertEquals(9L, wildcard?.end)
        assertNull(wildcard?.totalBytes)

        assertNull(parseContentRange("items 0-9/10"))
        assertNull(parseContentRange("bytes 200-100/500"))
        assertNull(parseContentRange("bytes 0-500/500"))
    }

    @Test
    fun downloadResumesPartialTempFileViaRangeAndVerifiesSignatureAndHash() = runTest {
        val payload = "hello-resumed-apk-payload-0123456789".toByteArray()
        val expectedHash = sha256Hex(payload)
        val fileName = "Anshin-v2.0.0-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v2.0.0/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v2.0.0/SHA256SUMS"
        val updatesDir = tempFolder.newFolder("updates-resume")
        val partialBytes = payload.copyOfRange(0, 10)
        File(updatesDir, "$fileName.tmp").writeBytes(partialBytes)

        val seenRanges = mutableListOf<String?>()
        val signatureVerified = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    when (req.url.toString()) {
                        apkUrl -> {
                            val range = req.header("Range")
                            seenRanges.add(range)
                            assertEquals("bytes=10-", range)
                            val remainder = payload.copyOfRange(10, payload.size)
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(206)
                                .message("Partial Content")
                                .header("Content-Range", "bytes 10-${payload.lastIndex}/${payload.size}")
                                .body(remainder.toResponseBody("application/octet-stream".toMediaType()))
                                .build()
                        }
                        sumsUrl -> textResponse(req, "$expectedHash  $fileName\n")
                        else -> error("Unexpected url: ${req.url}")
                    }
                },
            )
            .build()

        val downloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = GitHubMirrorFailoverClient(okHttp, defaultMirrors = emptyList()),
            signatureVerifier = { signatureVerified.incrementAndGet() },
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
        )
        val progressEvents = mutableListOf<DownloadProgressUpdate>()
        val result = downloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = { progressEvents.add(it) },
            onVerifying = {},
        )

        assertTrue(result.isSuccess)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
        assertEquals(listOf("bytes=10-"), seenRanges)
        assertEquals(1, signatureVerified.get())
        assertEquals(10L, progressEvents.first().downloadedBytes)
        assertEquals(payload.size.toLong(), progressEvents.last().downloadedBytes)
    }

    @Test
    fun downloadOverwritesWhenServerIgnoresRangeWith200() = runTest {
        val payload = "full-fresh-apk-body".toByteArray()
        val expectedHash = sha256Hex(payload)
        val fileName = "Anshin-v2.0.1-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v2.0.1/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v2.0.1/SHA256SUMS"
        val updatesDir = tempFolder.newFolder("updates-200")
        File(updatesDir, "$fileName.tmp").writeBytes("stale-prefix".toByteArray())

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    when (req.url.toString()) {
                        apkUrl -> bytesResponse(req, payload)
                        sumsUrl -> textResponse(req, "$expectedHash  $fileName\n")
                        else -> error("Unexpected url: ${req.url}")
                    }
                },
            )
            .build()

        val downloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = GitHubMirrorFailoverClient(okHttp, defaultMirrors = emptyList()),
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
        )
        val result = downloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )

        assertTrue(result.isSuccess)
        assertEquals(payload.toList(), result.getOrThrow().readBytes().toList())
    }

    @Test
    fun downloadFailsClosedWhenChecksumMissingOrMismatchOrSignatureInvalid() = runTest {
        val payload = "apk-content".toByteArray()
        val fileName = "Anshin-v2.1.0-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v2.1.0/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v2.1.0/SHA256SUMS"
        val updatesDir = tempFolder.newFolder("updates-fail-closed")

        // 1. Missing SHA256SUMS URL
        val noSumsDownloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = GitHubMirrorFailoverClient(OkHttpClient(), defaultMirrors = emptyList()),
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
        )
        val missingSumsResult = noSumsDownloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sha256SumsUrl = null),
            onProgress = {},
            onVerifying = {},
        )
        assertTrue(missingSumsResult.isFailure)
        assertTrue(missingSumsResult.exceptionOrNull() is ApkVerificationException)

        // 2. Checksum mismatch deletes temp file
        val badHash = "0".repeat(64)
        val mismatchClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    when (req.url.toString()) {
                        apkUrl -> bytesResponse(req, payload)
                        sumsUrl -> textResponse(req, "$badHash  $fileName\n")
                        else -> error("Unexpected url: ${req.url}")
                    }
                },
            )
            .build()
        val mismatchDownloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = GitHubMirrorFailoverClient(mismatchClient, defaultMirrors = emptyList()),
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
        )
        val mismatchResult = mismatchDownloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )
        assertTrue(mismatchResult.isFailure)
        assertTrue(mismatchResult.exceptionOrNull() is ApkVerificationException)
        assertFalse(File(updatesDir, "$fileName.tmp").exists())

        // 3. Signature failure deletes temp file
        val goodHash = sha256Hex(payload)
        val validHashClient = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    when (req.url.toString()) {
                        apkUrl -> bytesResponse(req, payload)
                        sumsUrl -> textResponse(req, "$goodHash  $fileName\n")
                        else -> error("Unexpected url: ${req.url}")
                    }
                },
            )
            .build()
        val badSigDownloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = GitHubMirrorFailoverClient(validHashClient, defaultMirrors = emptyList()),
            signatureVerifier = { throw ApkVerificationException("bad signature") },
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
        )
        val badSigResult = badSigDownloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )
        assertTrue(badSigResult.isFailure)
        assertTrue(badSigResult.exceptionOrNull() is ApkVerificationException)
        assertFalse(File(updatesDir, "$fileName.tmp").exists())
    }

    @Test
    fun mirrorDiscoveryRetriesAfterCooldownWhenPreviousAttemptReturnedEmpty() {
        val clock = AtomicLong(1_000L)
        val discoveryCalls = AtomicInteger(0)
        val akamsBase = "https://akams.test"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v2.2.0/Anshin.apk"

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url == apkUrl -> throw IOException("direct blocked")
                        url.trimEnd('/') == akamsBase -> {
                            val call = discoveryCalls.incrementAndGet()
                            if (call == 1) {
                                throw IOException("temporary akams error")
                            }
                            textResponse(req, """<script src="/_next/static/chunks/app.js"></script>""")
                        }
                        url == "$akamsBase/_next/static/chunks/app.js" ->
                            textResponse(req, """const x=[{label:"contribute",value:"mirror.test"}];""")
                        url == "https://mirror.test/$apkUrl" -> textResponse(req, "ok")
                        else -> error("Unexpected url: $url")
                    }
                },
            )
            .build()

        val client = GitHubMirrorFailoverClient(
            okHttpClient = okHttp,
            defaultMirrors = emptyList(),
            akamsBaseUrl = akamsBase,
            nowMs = clock::get,
        )

        // First call fails and enters cooldown.
        assertTrue(runCatching { client.executeWithFailover(apkUrl, "Test/1.0") { r, _ -> r.body.string() } }.isFailure)
        assertEquals(1, discoveryCalls.get())

        // Still inside cooldown => does not hit akams again.
        clock.addAndGet(60_000L)
        assertTrue(runCatching { client.executeWithFailover(apkUrl, "Test/1.0") { r, _ -> r.body.string() } }.isFailure)
        assertEquals(1, discoveryCalls.get())

        // After cooldown => retries discovery and succeeds.
        clock.addAndGet(GitHubMirrorFailoverClient.DISCOVERY_RETRY_COOLDOWN_MS)
        val body = client.executeWithFailover(apkUrl, "Test/1.0") { r, _ -> r.body.string() }
        assertEquals("ok", body)
        assertEquals(2, discoveryCalls.get())
    }

    @Test
    fun downloadReusesAlreadyVerifiedFinalApkWithoutRedownloading() = runTest {
        val payload = "verified-cached-apk".toByteArray()
        val expectedHash = sha256Hex(payload)
        val fileName = "Anshin-v2.4.0-arm64-v8a.apk"
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v2.4.0/$fileName"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v2.4.0/SHA256SUMS"
        val updatesDir = tempFolder.newFolder("updates-reuse")
        File(updatesDir, fileName).writeBytes(payload)

        val apkRequests = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    when (req.url.toString()) {
                        apkUrl -> {
                            apkRequests.incrementAndGet()
                            bytesResponse(req, payload)
                        }
                        sumsUrl -> textResponse(req, "$expectedHash  $fileName\n")
                        else -> error("Unexpected url: ${req.url}")
                    }
                },
            )
            .build()

        val downloader = ApkUpdateDownloader(
            context = mock<Context>(),
            mirrorFailoverClient = GitHubMirrorFailoverClient(okHttp, defaultMirrors = emptyList()),
            signatureVerifier = {},
            updatesDir = updatesDir,
            nowMs = System::currentTimeMillis,
        )
        val result = downloader.downloadAndVerify(
            updateInfo = sampleInfo(apkUrl, fileName, payload.size.toLong(), sumsUrl),
            onProgress = {},
            onVerifying = {},
        )

        assertTrue(result.isSuccess)
        assertEquals(0, apkRequests.get())
    }

    @Test
    fun cancellationStopsFailoverWithoutTryingMirrors() {
        val requests = AtomicInteger(0)
        val handle = RequestCancellationHandle()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { _ ->
                    requests.incrementAndGet()
                    handle.cancel()
                    throw IOException("socket closed")
                },
            )
            .build()
        val client = GitHubMirrorFailoverClient(
            okHttpClient = okHttp,
            defaultMirrors = listOf("https://mirror1.test", "https://mirror2.test"),
        )
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v2.3.0/Anshin.apk"

        val thrown = runCatching {
            client.executeWithFailover(apkUrl, "Test/1.0", cancellation = handle) { r, _ -> r.body.string() }
        }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
        assertEquals(1, requests.get())
    }

    private fun sampleInfo(downloadUrl: String, fileName: String, fileSize: Long, sha256SumsUrl: String?) =
        AppUpdateInfo(
            currentVersion = "1.0.0",
            latestVersion = "2.0.0",
            isUpdateAvailable = true,
            releaseName = "v2.0.0",
            releaseNotes = "",
            releaseUrl = "https://github.com/Tinnci/anshin/releases/tag/v2.0.0",
            publishedAt = "",
            downloadUrl = downloadUrl,
            downloadFileName = fileName,
            fileSize = fileSize,
            sha256SumsUrl = sha256SumsUrl,
        )

    private fun bytesResponse(request: okhttp3.Request, bytes: ByteArray): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(bytes.toResponseBody("application/octet-stream".toMediaType()))
        .build()

    private fun textResponse(request: okhttp3.Request, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body.toResponseBody("text/plain".toMediaType()))
        .build()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
