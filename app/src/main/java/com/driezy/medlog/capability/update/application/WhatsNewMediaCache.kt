package com.driezy.medlog.capability.update.application

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import com.driezy.medlog.BuildConfig
import com.driezy.medlog.capability.update.model.UpdateVisualDto
import com.driezy.medlog.capability.update.remote.AkamsMirrorDiscovery
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import com.driezy.medlog.capability.update.remote.RouteKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

sealed interface DecodedVisualMedia {
    data class StaticBitmap(val bitmap: Bitmap) : DecodedVisualMedia
    data class Animated(val drawable: Drawable) : DecodedVisualMedia
}

/**
 * Safe, bounded, LRU-evicting media cache for What's New carousel static and animated WebP images.
 *
 * All remote fetches go through [GitHubMirrorFailoverClient] (SSRF guards, HTTPS-only,
 * redirect allowlist, mirror racing) and enforce strict byte limits and optional SHA-256 checks.
 */
@Singleton
class WhatsNewMediaCache private constructor(
    private val mirrorFailoverClient: GitHubMirrorFailoverClient,
    private val cacheDirProvider: () -> File,
    private val maxCacheBytes: Long,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        mirrorFailoverClient: GitHubMirrorFailoverClient,
    ) : this(
        mirrorFailoverClient = mirrorFailoverClient,
        cacheDirProvider = { File(context.cacheDir, MEDIA_CACHE_DIR) },
        maxCacheBytes = DEFAULT_MAX_CACHE_BYTES,
    )

    internal constructor(
        mirrorFailoverClient: GitHubMirrorFailoverClient,
        cacheDir: File,
        maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    ) : this(
        mirrorFailoverClient = mirrorFailoverClient,
        cacheDirProvider = { cacheDir },
        maxCacheBytes = maxCacheBytes,
    )

    fun getCachedFile(url: String): File? {
        val canonical = AkamsMirrorDiscovery.stripMirrorPrefix(url.trim())
        if (!AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonical)) return null
        val file = File(cacheDirProvider(), cacheKeyFileName(canonical))
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    suspend fun fetchOrGetFile(
        url: String,
        expectedSha256: String? = null,
        maxBytes: Long = UpdateVisualDto.DEFAULT_VISUAL_MAX_BYTES,
    ): File? = withContext(Dispatchers.IO) {
        val canonical = AkamsMirrorDiscovery.stripMirrorPrefix(url.trim())
        if (!AkamsMirrorDiscovery.isMirrorableGitHubUrl(canonical)) return@withContext null

        val dir = cacheDirProvider().apply { mkdirs() }
        val targetFile = File(dir, cacheKeyFileName(canonical))
        if (targetFile.isFile && targetFile.length() > 0L) {
            if (verifyOptionalSha256(targetFile, expectedSha256)) {
                targetFile.setLastModified(System.currentTimeMillis())
                return@withContext targetFile
            }
            targetFile.delete()
        }

        val tempFile = File(dir, "${targetFile.name}.tmp")
        val limit = maxBytes.coerceIn(1L, UpdateVisualDto.HARD_MAX_VISUAL_BYTES)
        val userAgent = "Anshin-Android/${BuildConfig.VERSION_NAME}"
        try {
            downloadBoundedFile(canonical, tempFile, limit, userAgent)
            if (!verifyOptionalSha256(tempFile, expectedSha256)) {
                tempFile.delete()
                return@withContext null
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            evictLruIfNeeded(dir, keep = targetFile)
            targetFile
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (_: Exception) {
            tempFile.delete()
            null
        }
    }

    suspend fun loadMedia(
        url: String,
        expectedSha256: String? = null,
        maxBytes: Long = UpdateVisualDto.DEFAULT_VISUAL_MAX_BYTES,
        targetWidthPx: Int = DEFAULT_TARGET_WIDTH_PX,
        allowNetwork: Boolean = true,
        allowAnimation: Boolean = true,
    ): DecodedVisualMedia? = withContext(Dispatchers.IO) {
        val file = if (allowNetwork) {
            fetchOrGetFile(url, expectedSha256, maxBytes)
        } else {
            getCachedFile(url)
        } ?: return@withContext null
        val width = targetWidthPx.coerceAtLeast(128)
        runCatching { decodeVisualMedia(file, width, allowAnimation) }.getOrNull()
    }

    suspend fun loadBitmap(
        url: String,
        expectedSha256: String? = null,
        maxBytes: Long = UpdateVisualDto.DEFAULT_VISUAL_MAX_BYTES,
        targetWidthPx: Int = DEFAULT_TARGET_WIDTH_PX,
        allowNetwork: Boolean = true,
    ): Bitmap? = when (val media = loadMedia(url, expectedSha256, maxBytes, targetWidthPx, allowNetwork, false)) {
        is DecodedVisualMedia.StaticBitmap -> media.bitmap
        else -> null
    }

    private fun downloadBoundedFile(canonicalUrl: String, tempFile: File, limitBytes: Long, userAgent: String) {
        mirrorFailoverClient.executeWithFailover(
            targetUrl = canonicalUrl,
            userAgent = userAgent,
            routeKind = RouteKind.DOWNLOAD,
            readTimeoutSeconds = MEDIA_READ_TIMEOUT_SECONDS,
        ) { response, _ ->
            val declaredLength = response.body.contentLength()
            if (declaredLength > limitBytes) {
                throw IOException("Media exceeds maxBytes limit: $declaredLength > $limitBytes")
            }
            copyBoundedStream(response.body.byteStream(), tempFile, limitBytes)
        }
    }

    private fun copyBoundedStream(input: java.io.InputStream, tempFile: File, limitBytes: Long) {
        input.use { stream ->
            tempFile.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > limitBytes) {
                        throw IOException("Media stream exceeded maxBytes limit ($limitBytes)")
                    }
                    output.write(buffer, 0, read)
                }
                if (total == 0L) throw IOException("Empty media body")
            }
        }
    }

    private fun verifyOptionalSha256(file: File, expectedSha256: String?): Boolean {
        val normalized = expectedSha256?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return true
        val validHex = normalized.length == 64 && normalized.all { it in '0'..'9' || it in 'a'..'f' }
        if (!validHex) return false
        val actual = computeSha256(file).lowercase()
        return MessageDigest.isEqual(
            normalized.toByteArray(Charsets.US_ASCII),
            actual.toByteArray(Charsets.US_ASCII),
        )
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }

    internal fun evictLruIfNeeded(dir: File, keep: File? = null) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }.orEmpty()
        var totalSize = files.sumOf { it.length() }
        if (totalSize <= maxCacheBytes) return
        val candidates = files
            .filter { it != keep }
            .sortedBy { it.lastModified() }
        for (file in candidates) {
            if (totalSize <= maxCacheBytes) break
            val size = file.length()
            if (file.delete()) {
                totalSize -= size
            }
        }
    }

    private fun decodeVisualMedia(file: File, targetWidthPx: Int, allowAnimation: Boolean): DecodedVisualMedia? {
        if (allowAnimation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(file)
            val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                if (width > targetWidthPx) {
                    val scale = targetWidthPx.toFloat() / width.toFloat()
                    decoder.setTargetSize(targetWidthPx, (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
            if (drawable is AnimatedImageDrawable) {
                drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                return DecodedVisualMedia.Animated(drawable)
            }
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                return DecodedVisualMedia.StaticBitmap(drawable.bitmap)
            }
        }
        return decodeSampledBitmap(file, targetWidthPx)?.let(DecodedVisualMedia::StaticBitmap)
    }

    private fun decodeSampledBitmap(file: File, targetWidthPx: Int): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                if (width > targetWidthPx) {
                    val scale = targetWidthPx.toFloat() / width.toFloat()
                    decoder.setTargetSize(targetWidthPx, (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val sampleSize = computeInSampleSize(bounds.outWidth, targetWidthPx)
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }

    private fun computeInSampleSize(rawWidth: Int, targetWidth: Int): Int {
        var sample = 1
        if (rawWidth > targetWidth) {
            val halfWidth = rawWidth / 2
            while (halfWidth / sample >= targetWidth) {
                sample *= 2
            }
        }
        return sample
    }

    private fun cacheKeyFileName(canonicalUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return "$digest.img"
    }

    companion object {
        private const val MEDIA_CACHE_DIR = "whats_new_media"
        private const val MEDIA_READ_TIMEOUT_SECONDS = 15L
        private const val DEFAULT_TARGET_WIDTH_PX = 1080
        const val DEFAULT_MAX_CACHE_BYTES = 15 * 1024 * 1024L // 15 MB
    }
}

/** Reports whether the device is on a metered connection or in power-save mode. */
fun isMeteredOrPowerSave(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val pm = context.getSystemService(PowerManager::class.java)
    val metered = cm?.isActiveNetworkMetered == true
    val powerSave = pm?.isPowerSaveMode == true
    return metered || powerSave
}
