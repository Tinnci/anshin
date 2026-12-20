package com.driezy.medlog.capability.update.model

import java.util.Locale

fun formatUpdateFileSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}

fun formatDownloadSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0L) return ""
    val kbPerSec = bytesPerSecond / 1024.0
    return when {
        kbPerSec < 1024.0 -> String.format(Locale.US, "%.0f KB/s", kbPerSec.coerceAtLeast(1.0))
        else -> String.format(Locale.US, "%.1f MB/s", kbPerSec / 1024.0)
    }
}

sealed interface FormattedEta {
    data class Seconds(val seconds: Long) : FormattedEta
    data class MinutesSeconds(val minutes: Long, val seconds: Long) : FormattedEta
    data class HoursMinutes(val hours: Long, val minutes: Long) : FormattedEta
}

fun decomposeEtaSeconds(etaSeconds: Long?): FormattedEta? {
    val total = etaSeconds ?: return null
    if (total <= 0L) return null
    return when {
        total < 60L -> FormattedEta.Seconds(total)
        total < 3600L -> FormattedEta.MinutesSeconds(
            minutes = total / 60L,
            seconds = total % 60L,
        )
        else -> FormattedEta.HoursMinutes(
            hours = total / 3600L,
            minutes = (total % 3600L) / 60L,
        )
    }
}
