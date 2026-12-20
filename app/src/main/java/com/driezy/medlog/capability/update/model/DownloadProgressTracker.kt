package com.driezy.medlog.capability.update.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Checks whether [url] points to an APK asset path, ignoring query parameters and fragments. */
fun isApkAssetUrl(url: String?): Boolean {
    val raw = url?.trim().orEmpty()
    if (raw.isEmpty()) return false
    val parsed = raw.toHttpUrlOrNull()
    val path = parsed?.encodedPath ?: raw.substringBefore('#').substringBefore('?')
    return path.endsWith(".apk", ignoreCase = true)
}

data class DownloadSpeedSnapshot(val bytesPerSecond: Long, val etaSeconds: Long?)

/**
 * Tracks instantaneous and EMA-smoothed download speed plus ETA across progress callbacks.
 *
 * Designed for monotonic millisecond timestamps (e.g. `SystemClock.elapsedRealtime()` or `System.nanoTime() / 1_000_000`).
 */
class DownloadProgressTracker(private val nowMs: () -> Long, private val smoothingFactor: Double = DEFAULT_SMOOTHING) {
    private var lastSampleTimeMs: Long = nowMs()
    private var lastSampleBytes: Long = 0L
    private var smoothedBytesPerSecond: Double = 0.0
    private var hasSample: Boolean = false

    fun reset(initialBytes: Long = 0L) {
        lastSampleTimeMs = nowMs()
        lastSampleBytes = initialBytes.coerceAtLeast(0L)
        smoothedBytesPerSecond = 0.0
        hasSample = false
    }

    fun update(downloadedBytes: Long, totalBytes: Long): DownloadSpeedSnapshot {
        val currentMs = nowMs()
        val elapsedMs = currentMs - lastSampleTimeMs
        val safeBytes = downloadedBytes.coerceAtLeast(0L)
        if (elapsedMs >= MIN_SAMPLE_WINDOW_MS) {
            val deltaBytes = (safeBytes - lastSampleBytes).coerceAtLeast(0L)
            val instantSpeed = deltaBytes * 1000.0 / elapsedMs.toDouble()
            smoothedBytesPerSecond = if (!hasSample) {
                instantSpeed
            } else {
                smoothingFactor * instantSpeed + (1.0 - smoothingFactor) * smoothedBytesPerSecond
            }
            hasSample = true
            lastSampleTimeMs = currentMs
            lastSampleBytes = safeBytes
        }

        val speed = smoothedBytesPerSecond.roundToLong().coerceAtLeast(0L)
        val etaSeconds = computeEtaSeconds(safeBytes, totalBytes, smoothedBytesPerSecond)
        return DownloadSpeedSnapshot(bytesPerSecond = speed, etaSeconds = etaSeconds)
    }

    private fun computeEtaSeconds(downloadedBytes: Long, totalBytes: Long, bytesPerSecond: Double): Long? {
        if (!hasSample || totalBytes <= 0L || bytesPerSecond <= 0.0) return null
        val remaining = (totalBytes - downloadedBytes).coerceAtLeast(0L)
        if (remaining == 0L) return 0L
        return ceil(remaining / bytesPerSecond).toLong().coerceAtLeast(1L)
    }

    companion object {
        const val MIN_SAMPLE_WINDOW_MS = 250L
        const val DEFAULT_SMOOTHING = 0.35
    }
}
