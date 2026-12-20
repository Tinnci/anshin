package com.driezy.medlog.capability.update.application

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import com.driezy.medlog.BuildConfig
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.capability.update.model.DownloadProgressTracker
import com.driezy.medlog.capability.update.model.DownloadSpeedSnapshot
import com.driezy.medlog.capability.update.model.HasUpdateErrorReason
import com.driezy.medlog.capability.update.model.NoApkAssetException
import com.driezy.medlog.capability.update.model.UpdateErrorReason
import com.driezy.medlog.capability.update.model.isApkAssetUrl
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import com.driezy.medlog.capability.update.remote.LowSpeedException
import com.driezy.medlog.capability.update.remote.ProbedMirrorRoute
import com.driezy.medlog.capability.update.remote.RequestCancellationHandle
import com.driezy.medlog.capability.update.remote.RouteKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class DownloadProgressUpdate(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
)

class ApkVerificationException(
    message: String,
    override val reason: UpdateErrorReason = UpdateErrorReason.DOWNLOAD_FAILED,
    cause: Throwable? = null,
) : IOException(message, cause),
    HasUpdateErrorReason

fun interface ApkSignatureVerifier {
    fun verify(apkFile: File)
}

@Singleton
class AndroidApkSignatureVerifier @Inject constructor(@param:ApplicationContext private val context: Context) :
    ApkSignatureVerifier {

    override fun verify(apkFile: File) {
        val pm = context.packageManager
        val flags = signingFlags()
        val archiveInfo = pm.getArchiveInfoCompat(apkFile.absolutePath, flags)
            ?: throw ApkVerificationException(
                "Downloaded APK is corrupted or cannot be parsed.",
                reason = UpdateErrorReason.APK_CORRUPTED,
            )
        val failure = validateArchiveAgainstInstalled(pm, archiveInfo, flags)
        if (failure != null) {
            throw ApkVerificationException(failure.second, reason = failure.first)
        }
    }

    private fun validateArchiveAgainstInstalled(
        pm: PackageManager,
        archiveInfo: PackageInfo,
        flags: Int,
    ): Pair<UpdateErrorReason, String>? {
        if (archiveInfo.packageName != context.packageName) {
            return UpdateErrorReason.PACKAGE_NAME_MISMATCH to
                "APK package name mismatch: expected ${context.packageName}, got ${archiveInfo.packageName}."
        }
        val installedInfo = pm.getInstalledInfoCompat(context.packageName, flags)
        val installedFingerprints = extractCertificateFingerprints(installedInfo, includeHistory = false)
        val archiveFingerprints = extractCertificateFingerprints(archiveInfo, includeHistory = true)
        return when {
            installedFingerprints.isEmpty() || archiveFingerprints.isEmpty() ->
                UpdateErrorReason.SIGNATURE_MISSING to "Unable to verify APK signing certificate."
            installedFingerprints.none { it in archiveFingerprints } ->
                UpdateErrorReason.SIGNATURE_MISMATCH to "APK signing certificate does not match the installed app."
            else -> null
        }
    }

    private fun signingFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }

    @Suppress("DEPRECATION")
    private fun PackageManager.getArchiveInfoCompat(path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            getPackageArchiveInfo(path, flags)
        }

    @Suppress("DEPRECATION")
    private fun PackageManager.getInstalledInfoCompat(packageName: String, flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            getPackageInfo(packageName, flags)
        }

    @Suppress("DEPRECATION")
    private fun extractCertificateFingerprints(info: PackageInfo, includeHistory: Boolean): Set<String> {
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (includeHistory && signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else if (includeHistory) {
                signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
            } else {
                signingInfo.apkContentsSigners
            }
        } else {
            info.signatures ?: emptyArray()
        }
        return signatures.map { sha256Hex(it.toByteArray()) }.toSet()
    }
}

@Singleton
class ApkUpdateDownloader private constructor(
    private val context: Context,
    private val mirrorFailoverClient: GitHubMirrorFailoverClient,
    private val signatureVerifier: ApkSignatureVerifier,
    private val updatesDirProvider: () -> File,
    private val nowMs: () -> Long,
    private val enableConcurrentProbe: Boolean,
    private val multipartConfig: MultipartDownloadConfig,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        mirrorFailoverClient: GitHubMirrorFailoverClient,
        signatureVerifier: AndroidApkSignatureVerifier,
    ) : this(
        context = context,
        mirrorFailoverClient = mirrorFailoverClient,
        signatureVerifier = signatureVerifier,
        updatesDirProvider = { File(context.cacheDir, UPDATES_DIR) },
        nowMs = SystemClock::elapsedRealtime,
        enableConcurrentProbe = true,
        multipartConfig = MultipartDownloadConfig(),
    )

    internal constructor(
        context: Context,
        mirrorFailoverClient: GitHubMirrorFailoverClient,
        signatureVerifier: ApkSignatureVerifier,
        updatesDir: File,
        nowMs: () -> Long = SystemClock::elapsedRealtime,
        enableConcurrentProbe: Boolean = false,
        multipartConfig: MultipartDownloadConfig = MultipartDownloadConfig(),
    ) : this(
        context = context,
        mirrorFailoverClient = mirrorFailoverClient,
        signatureVerifier = signatureVerifier,
        updatesDirProvider = { updatesDir },
        nowMs = nowMs,
        enableConcurrentProbe = enableConcurrentProbe,
        multipartConfig = multipartConfig,
    )

    suspend fun downloadAndVerify(
        updateInfo: AppUpdateInfo,
        onProgress: (DownloadProgressUpdate) -> Unit,
        onVerifying: () -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val cancellation = RequestCancellationHandle()
        val jobHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) cancellation.cancel()
        }
        try {
            val result = performDownloadAndVerify(updateInfo, cancellation, onProgress, onVerifying)
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            jobHandle?.dispose()
        }
    }

    private suspend fun performDownloadAndVerify(
        updateInfo: AppUpdateInfo,
        cancellation: RequestCancellationHandle,
        onProgress: (DownloadProgressUpdate) -> Unit,
        onVerifying: () -> Unit,
    ): File {
        val target = resolveDownloadTarget(updateInfo)
        cleanStaleFiles(target.updatesDir, keep = setOf(target.tempFile, target.stateFile, target.finalFile))

        tryReuseVerifiedApk(target, updateInfo.fileSize, cancellation, onVerifying)?.let { return it }

        val oversizedTemp = !target.stateFile.isFile &&
            updateInfo.fileSize > 0L &&
            target.tempFile.length() > updateInfo.fileSize
        if (oversizedTemp) target.tempFile.delete()

        val tracker = DownloadProgressTracker(nowMs = nowMs)
        val skipDownload = !target.stateFile.isFile &&
            updateInfo.fileSize > 0L &&
            target.tempFile.isFile &&
            target.tempFile.length() == updateInfo.fileSize
        if (!skipDownload) {
            downloadWithBestStrategy(target, updateInfo.fileSize, tracker, cancellation, onProgress)
        }

        verifyWithCleanRetry(target, updateInfo.fileSize, skipDownload, tracker, cancellation, onProgress, onVerifying)
        target.stateFile.delete()
        moveIntoPlace(target.tempFile, target.finalFile)
        return target.finalFile
    }

    private fun resolveDownloadTarget(updateInfo: AppUpdateInfo): DownloadTarget {
        val downloadUrl = updateInfo.downloadUrl?.takeIf(::isApkAssetUrl)
            ?: throw NoApkAssetException("No APK asset URL available for this release.")
        val sumsUrl = updateInfo.sha256SumsUrl?.takeIf { it.isNotBlank() }
            ?: throw ApkVerificationException(
                "Missing SHA256SUMS checksum file for this release.",
                reason = UpdateErrorReason.MISSING_CHECKSUM,
            )
        val fileName = sanitizeFileName(updateInfo.downloadFileName ?: "Anshin-v${updateInfo.latestVersion}.apk")
        val updatesDir = updatesDirProvider().apply { mkdirs() }
        return DownloadTarget(
            downloadUrl = downloadUrl,
            sumsUrl = sumsUrl,
            fileName = fileName,
            updatesDir = updatesDir,
            tempFile = File(updatesDir, "$fileName.tmp"),
            stateFile = File(updatesDir, "$fileName.chunks"),
            finalFile = File(updatesDir, fileName),
            userAgent = "Anshin-Android/${BuildConfig.VERSION_NAME}",
        )
    }

    private suspend fun tryReuseVerifiedApk(
        target: DownloadTarget,
        expectedSize: Long,
        cancellation: RequestCancellationHandle,
        onVerifying: () -> Unit,
    ): File? {
        if (!target.finalFile.isFile || !matchesExpectedSize(target.finalFile, expectedSize)) return null
        onVerifying()
        val reused = runCatching {
            verifyApk(target.finalFile, target.sumsUrl, target.fileName, target.userAgent, cancellation)
            target.finalFile
        }.getOrNull()
        if (reused == null) target.finalFile.delete()
        return reused
    }

    private suspend fun verifyWithCleanRetry(
        target: DownloadTarget,
        expectedSize: Long,
        skippedDownload: Boolean,
        tracker: DownloadProgressTracker,
        cancellation: RequestCancellationHandle,
        onProgress: (DownloadProgressUpdate) -> Unit,
        onVerifying: () -> Unit,
    ) {
        onVerifying()
        try {
            verifyApk(target.tempFile, target.sumsUrl, target.fileName, target.userAgent, cancellation)
        } catch (ve: ApkVerificationException) {
            target.tempFile.delete()
            target.stateFile.delete()
            if (!skippedDownload) throw ve
            tracker.reset(0L)
            downloadWithBestStrategy(target, expectedSize, tracker, cancellation, onProgress)
            onVerifying()
            try {
                verifyApk(target.tempFile, target.sumsUrl, target.fileName, target.userAgent, cancellation)
            } catch (retryError: ApkVerificationException) {
                target.tempFile.delete()
                target.stateFile.delete()
                throw retryError
            }
        }
    }

    private suspend fun downloadWithBestStrategy(
        target: DownloadTarget,
        expectedFileSize: Long,
        tracker: DownloadProgressTracker,
        cancellation: RequestCancellationHandle,
        onProgress: (DownloadProgressUpdate) -> Unit,
    ) {
        val probedRoutes = if (enableConcurrentProbe) {
            mirrorFailoverClient.probeDownloadMirrors(target.downloadUrl, target.userAgent, cancellation)
        } else {
            emptyList()
        }
        val preferredOrder = probedRoutes.map { it.mirrorBase }.takeIf { it.isNotEmpty() }
        val totalBytes = resolveTotalBytes(expectedFileSize, probedRoutes)
        val canUseMultipart = (!target.tempFile.exists() || target.stateFile.isFile) &&
            totalBytes >= multipartConfig.thresholdBytes &&
            probedRoutes.any { it.supportsRange }
        if (canUseMultipart) {
            val expectedEtag = probedRoutes.firstOrNull { it.supportsRange && it.etag != null }?.etag
            val multipart = MultipartApkDownloader(mirrorFailoverClient, multipartConfig, nowMs)
            val handled = multipart.download(
                spec = MultipartApkDownloader.RequestSpec(
                    downloadUrl = target.downloadUrl,
                    tempFile = target.tempFile,
                    stateFile = target.stateFile,
                    totalBytes = totalBytes,
                    expectedEtag = expectedEtag,
                    userAgent = target.userAgent,
                    routes = probedRoutes,
                ),
                tracker = tracker,
                cancellation = cancellation,
                onProgress = onProgress,
            )
            if (handled) return
        }
        target.stateFile.delete()
        downloadWithResume(
            downloadUrl = target.downloadUrl,
            tempFile = target.tempFile,
            expectedFileSize = expectedFileSize,
            userAgent = target.userAgent,
            tracker = tracker,
            cancellation = cancellation,
            preferredOrder = preferredOrder,
            onProgress = onProgress,
        )
    }

    private fun resolveTotalBytes(expectedFileSize: Long, probedRoutes: List<ProbedMirrorRoute>): Long =
        expectedFileSize.takeIf { it > 0L }
            ?: probedRoutes.firstNotNullOfOrNull { it.totalBytes?.takeIf { size -> size > 0L } }
            ?: 0L

    private fun downloadWithResume(
        downloadUrl: String,
        tempFile: File,
        expectedFileSize: Long,
        userAgent: String,
        tracker: DownloadProgressTracker,
        cancellation: RequestCancellationHandle,
        preferredOrder: List<String?>? = null,
        onProgress: (DownloadProgressUpdate) -> Unit,
    ) {
        var observedEtag: String? = null
        mirrorFailoverClient.executeWithFailover(
            targetUrl = downloadUrl,
            userAgent = userAgent,
            extraHeadersProvider = {
                val offset = tempFile.length().coerceAtLeast(0L)
                if (offset > 0L) {
                    buildMap {
                        put("Range", "bytes=$offset-")
                        observedEtag?.let { put("If-Range", it) }
                    }
                } else {
                    emptyMap()
                }
            },
            readTimeoutSeconds = GitHubMirrorFailoverClient.DOWNLOAD_READ_TIMEOUT_SECONDS,
            routeKind = RouteKind.DOWNLOAD,
            preferredOrder = preferredOrder,
            cancellation = cancellation,
        ) { response, usedMirror ->
            val etag = response.header("ETag")?.takeIf { it.isNotBlank() }
            val existingOffset = tempFile.length().coerceAtLeast(0L)
            val streamPlan = resolveStreamPlan(response, tempFile, existingOffset, expectedFileSize, observedEtag, etag)
            observedEtag = etag ?: observedEtag
            tracker.reset(streamPlan.startOffset)
            copyResponseToFile(response, tempFile, streamPlan, tracker, usedMirror, cancellation, onProgress)
        }
    }

    private fun resolveStreamPlan(
        response: Response,
        tempFile: File,
        existingOffset: Long,
        expectedFileSize: Long,
        observedEtag: String?,
        responseEtag: String?,
    ): StreamPlan {
        if (response.code == HTTP_PARTIAL_CONTENT && existingOffset > 0L) {
            val rangeHeader = response.header("Content-Range")
            val parsed = rangeHeader?.let(::parseContentRange)
            val etagMismatch = observedEtag != null && responseEtag != null && observedEtag != responseEtag
            val totalMismatch =
                expectedFileSize > 0L && parsed?.totalBytes != null && parsed.totalBytes != expectedFileSize
            if (etagMismatch || totalMismatch) {
                tempFile.delete()
                throw IOException("Remote APK changed during resume; restarting download.")
            }
            if (parsed == null || parsed.start != existingOffset) {
                throw IOException("Invalid Content-Range response for resume: $rangeHeader")
            }
            val total = parsed.totalBytes ?: expectedFileSize.takeIf { it > 0L } ?: 0L
            return StreamPlan(startOffset = existingOffset, totalBytes = total, append = true)
        }
        val contentLength = response.body.contentLength().takeIf { it > 0L } ?: expectedFileSize
        return StreamPlan(startOffset = 0L, totalBytes = contentLength, append = false)
    }

    private fun copyResponseToFile(
        response: Response,
        tempFile: File,
        plan: StreamPlan,
        tracker: DownloadProgressTracker,
        usedMirror: String?,
        cancellation: RequestCancellationHandle,
        onProgress: (DownloadProgressUpdate) -> Unit,
    ) {
        val body = response.body
        val startMs = nowMs()
        val lowSpeedGuard = LowSpeedGuard(
            nowMs = nowMs,
            windowMs = multipartConfig.lowSpeedWindowMs,
            minBytesPerSecond = multipartConfig.lowSpeedThresholdBps,
        )
        body.byteStream().use { input ->
            FileOutputStream(tempFile, plan.append).use { output ->
                val buffer = ByteArray(MultipartDownloadConfig.IO_BUFFER_SIZE)
                var downloaded = plan.startOffset
                var lastReportedBytes = downloaded
                var lastReportTimeMs = nowMs()
                onProgress(
                    DownloadProgressUpdate(
                        downloadedBytes = downloaded,
                        totalBytes = plan.totalBytes,
                        bytesPerSecond = 0L,
                        etaSeconds = null,
                    ),
                )
                while (true) {
                    cancellation.throwIfCancelled()
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    val snapshot = tracker.update(downloaded, plan.totalBytes)
                    val now = nowMs()
                    val reachedStep = downloaded - lastReportedBytes >= PROGRESS_STEP_BYTES
                    val reachedInterval = now - lastReportTimeMs >= PROGRESS_INTERVAL_MS
                    val isComplete = plan.totalBytes > 0L && downloaded >= plan.totalBytes
                    if (reachedStep || reachedInterval || isComplete) {
                        lastReportedBytes = downloaded
                        lastReportTimeMs = now
                        emitProgress(downloaded, plan.totalBytes, snapshot, onProgress)
                    }
                    val slowBps = lowSpeedGuard.recordBytes(read.toLong())
                    val canSwitch = slowBps != null &&
                        mirrorFailoverClient.hasHealthyAlternative(usedMirror, RouteKind.DOWNLOAD)
                    if (canSwitch) {
                        output.fd.sync()
                        throw LowSpeedException(
                            slowBps,
                            "Download fell below threshold ($slowBps B/s), switching mirror",
                        )
                    }
                }
                output.fd.sync()
                val elapsedMs = (nowMs() - startMs).coerceAtLeast(1L)
                val transferred = (downloaded - plan.startOffset).coerceAtLeast(0L)
                if (transferred > 0L) {
                    mirrorFailoverClient.updateDownloadThroughput(
                        mirrorBase = usedMirror,
                        bytesPerSecond = transferred * 1000L / elapsedMs,
                    )
                }
                val finalTotal = if (plan.totalBytes > 0L) plan.totalBytes else downloaded
                emitProgress(downloaded, finalTotal, tracker.update(downloaded, finalTotal), onProgress)
            }
        }
    }

    private fun emitProgress(
        downloaded: Long,
        total: Long,
        snapshot: DownloadSpeedSnapshot,
        onProgress: (DownloadProgressUpdate) -> Unit,
    ) {
        val boundedDownloaded = if (total > 0L) downloaded.coerceIn(0L, total) else downloaded.coerceAtLeast(0L)
        onProgress(
            DownloadProgressUpdate(
                downloadedBytes = boundedDownloaded,
                totalBytes = total,
                bytesPerSecond = snapshot.bytesPerSecond,
                etaSeconds = snapshot.etaSeconds,
            ),
        )
    }

    private suspend fun verifyApk(
        apkFile: File,
        sumsUrl: String,
        fileName: String,
        userAgent: String,
        cancellation: RequestCancellationHandle,
    ) {
        currentCoroutineContext().ensureActive()
        val expectedSha256 = fetchExpectedSha256(sumsUrl, fileName, userAgent, cancellation)
            ?: throw ApkVerificationException(
                "Unable to fetch or find SHA-256 checksum for $fileName.",
                reason = UpdateErrorReason.CHECKSUM_FETCH_FAILED,
            )
        val actualSha256 = computeFileSha256(apkFile, cancellation)
        val expectedBytes = expectedSha256.lowercase().toByteArray(Charsets.US_ASCII)
        val actualBytes = actualSha256.lowercase().toByteArray(Charsets.US_ASCII)
        if (!MessageDigest.isEqual(expectedBytes, actualBytes)) {
            throw ApkVerificationException(
                "APK SHA-256 checksum mismatch.",
                reason = UpdateErrorReason.CHECKSUM_MISMATCH,
            )
        }
        signatureVerifier.verify(apkFile)
    }

    private fun fetchExpectedSha256(
        sumsUrl: String,
        fileName: String,
        userAgent: String,
        cancellation: RequestCancellationHandle,
    ): String? = try {
        mirrorFailoverClient.executeWithFailover(
            targetUrl = sumsUrl,
            userAgent = userAgent,
            cancellation = cancellation,
        ) { response, _ ->
            parseExpectedSha256(response.body.string(), fileName)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        null
    }

    private fun computeFileSha256(file: File, cancellation: RequestCancellationHandle): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                cancellation.throwIfCancelled()
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHexString()
    }

    private fun moveIntoPlace(tempFile: File, finalFile: File) {
        if (finalFile.exists()) finalFile.delete()
        if (!tempFile.renameTo(finalFile)) {
            tempFile.copyTo(finalFile, overwrite = true)
            tempFile.delete()
        }
    }

    private fun cleanStaleFiles(updatesDir: File, keep: Set<File>) {
        updatesDir.listFiles()
            ?.filter { it.isFile && it !in keep }
            ?.forEach { it.delete() }
    }

    private fun matchesExpectedSize(file: File, expectedSize: Long): Boolean =
        expectedSize <= 0L || file.length() == expectedSize

    fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun createInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\').ifBlank { "Anshin-update.apk" }

    private data class DownloadTarget(
        val downloadUrl: String,
        val sumsUrl: String,
        val fileName: String,
        val updatesDir: File,
        val tempFile: File,
        val stateFile: File,
        val finalFile: File,
        val userAgent: String,
    )

    private data class StreamPlan(val startOffset: Long, val totalBytes: Long, val append: Boolean)

    internal companion object {
        private const val UPDATES_DIR = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val PROGRESS_STEP_BYTES = 64 * 1024L
        private const val PROGRESS_INTERVAL_MS = 200L
        private const val HTTP_PARTIAL_CONTENT = 206
    }
}

internal data class ContentRangeSpec(val start: Long, val end: Long, val totalBytes: Long?)

/** Parses HTTP `Content-Range: bytes <start>-<end>/<total|*>`. */
internal fun parseContentRange(header: String): ContentRangeSpec? {
    val match = CONTENT_RANGE_REGEX.matchEntire(header.trim()) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    if (start < 0L || end < start) return null
    val totalRaw = match.groupValues[3]
    val totalBytes = if (totalRaw == "*") null else totalRaw.toLongOrNull()
    if (totalBytes != null && (totalBytes <= 0L || end >= totalBytes)) return null
    return ContentRangeSpec(start = start, end = end, totalBytes = totalBytes)
}

private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

/** Parses standard `sha256sum` output (`<64-hex>  <filename>`) for [fileName]. */
internal fun parseExpectedSha256(sumsContent: String, fileName: String): String? {
    val target = fileName.trim()
    if (target.isEmpty()) return null
    for (rawLine in sumsContent.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val parts = line.split(Regex("\\s+"), limit = 2)
        if (parts.size != 2) continue
        val hash = parts[0].lowercase()
        val name = parts[1].removePrefix("*").trim()
        val isValidSha256 = hash.length == 64 && hash.all { it in '0'..'9' || it in 'a'..'f' }
        if (isValidSha256 && name.equals(target, ignoreCase = true)) {
            return hash
        }
    }
    return null
}

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

private fun ByteArray.toHexString(): String = joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
