package com.driezy.medlog.capability.update.application

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.driezy.medlog.BuildConfig
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApkUpdateDownloader @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
) {
    suspend fun downloadAndVerify(
        updateInfo: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val downloadUrl = updateInfo.downloadUrl?.takeIf { it.endsWith(".apk", ignoreCase = true) }
                ?: throw IOException("No APK asset URL available for this release.")
            val fileName = sanitizeFileName(updateInfo.downloadFileName ?: "Anshin-v${updateInfo.latestVersion}.apk")
            val updatesDir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
            val tempFile = File(updatesDir, "$fileName.tmp")
            val finalFile = File(updatesDir, fileName)

            val userAgent = "Anshin-Android/${BuildConfig.VERSION_NAME}"
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                val request = Request.Builder()
                    .url(downloadUrl)
                    .header("User-Agent", userAgent)
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("APK download failed with HTTP ${response.code}")
                    }
                    val body = response.body
                    val totalBytes = body.contentLength().takeIf { it > 0L } ?: updateInfo.fileSize
                    body.byteStream().use { input ->
                        tempFile.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var downloaded = 0L
                            var lastReported = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                if (downloaded - lastReported >= PROGRESS_STEP_BYTES || downloaded == totalBytes) {
                                    lastReported = downloaded
                                    onProgress(downloaded, totalBytes)
                                }
                            }
                        }
                    }
                }

                onVerifying()
                val actualSha256 = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
                val sumsUrl = updateInfo.sha256SumsUrl
                if (!sumsUrl.isNullOrBlank()) {
                    val expected = fetchExpectedSha256(sumsUrl, fileName, userAgent)
                    if (expected != null && !expected.equals(actualSha256, ignoreCase = true)) {
                        throw IOException("APK SHA-256 checksum mismatch.")
                    }
                }

                updatesDir.listFiles()
                    ?.filter { it.isFile && it != tempFile && it != finalFile }
                    ?.forEach { it.delete() }
                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                finalFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    }

    fun createInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun fetchExpectedSha256(sumsUrl: String, fileName: String, userAgent: String): String? {
        val request = Request.Builder()
            .url(sumsUrl)
            .header("User-Agent", userAgent)
            .get()
            .build()
        return runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                parseExpectedSha256(response.body.string(), fileName)
            }
        }.getOrNull()
    }

    private fun sanitizeFileName(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\').ifBlank { "Anshin-update.apk" }

    internal companion object {
        private const val UPDATES_DIR = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val PROGRESS_STEP_BYTES = 64 * 1024L
    }
}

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
