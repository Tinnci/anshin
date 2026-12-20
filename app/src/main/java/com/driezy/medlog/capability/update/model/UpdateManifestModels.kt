package com.driezy.medlog.capability.update.model

import kotlinx.serialization.Serializable

@Serializable
data class UpdateVisualDto(
    val type: String = "none",
    val url: String? = null,
    val darkUrl: String? = null,
    val posterUrl: String? = null,
    val demoKey: String? = null,
    val aspectRatio: Float = DEFAULT_VISUAL_ASPECT_RATIO,
    val alt: Map<String, String> = emptyMap(),
    val sha256: String? = null,
    val maxBytes: Long = DEFAULT_VISUAL_MAX_BYTES,
) {
    val normalizedType: String
        get() = type.trim().lowercase()

    fun safeAspectRatio(): Float = aspectRatio.takeIf { it.isFinite() && it in 0.8f..3.0f }
        ?: DEFAULT_VISUAL_ASPECT_RATIO

    fun safeMaxBytes(): Long = maxBytes.takeIf { it > 0L }?.coerceAtMost(HARD_MAX_VISUAL_BYTES)
        ?: DEFAULT_VISUAL_MAX_BYTES

    /** Resolves the best static image URL (poster fallback for videos), preferring [darkUrl] in dark mode. */
    fun resolveImageUrl(isDarkTheme: Boolean): String? = when (normalizedType) {
        TYPE_IMAGE, TYPE_ANIMATED_WEBP -> {
            val preferred = if (isDarkTheme) darkUrl else url
            preferred?.takeIf(::isHttpsUrl)
                ?: url?.takeIf(::isHttpsUrl)
                ?: posterUrl?.takeIf(::isHttpsUrl)
        }
        TYPE_VIDEO -> posterUrl?.takeIf(::isHttpsUrl)
        else -> null
    }

    fun hasDedicatedDarkAsset(isDarkTheme: Boolean): Boolean = isDarkTheme &&
        (normalizedType == TYPE_IMAGE || normalizedType == TYPE_ANIMATED_WEBP) &&
        !darkUrl.isNullOrBlank() &&
        isHttpsUrl(darkUrl)

    fun localizedAlt(languageTag: String): String? {
        val baseLang = languageTag.substringBefore('-').substringBefore('_').lowercase()
        return alt[languageTag]?.takeIf { it.isNotBlank() }
            ?: alt[baseLang]?.takeIf { it.isNotBlank() }
            ?: alt["en"]?.takeIf { it.isNotBlank() }
            ?: alt["zh"]?.takeIf { it.isNotBlank() }
            ?: alt.values.firstOrNull { it.isNotBlank() }
    }

    companion object {
        const val TYPE_IMAGE = "image"
        const val TYPE_ANIMATED_WEBP = "animated_webp"
        const val TYPE_VIDEO = "video"
        const val TYPE_COMPOSE_DEMO = "compose_demo"
        const val TYPE_NONE = "none"
        const val DEFAULT_VISUAL_ASPECT_RATIO = 1.6f
        const val DEFAULT_VISUAL_MAX_BYTES = 1_572_864L // 1.5 MB
        const val HARD_MAX_VISUAL_BYTES = 2 * 1024 * 1024L // 2 MB

        private fun isHttpsUrl(raw: String): Boolean = raw.trim().startsWith("https://", ignoreCase = true)
    }
}

@Serializable
data class UpdateHighlightDto(
    val category: String = "other",
    val priority: String = "minor",
    val i18n: Map<String, String> = emptyMap(),
    val visual: UpdateVisualDto? = null,
) {
    fun localizedText(languageTag: String): String? {
        val baseLang = languageTag.substringBefore('-').substringBefore('_').lowercase()
        val exact = i18n[languageTag]?.takeIf { it.isNotBlank() }
        val base = i18n[baseLang]?.takeIf { it.isNotBlank() }
        val fallback = i18n["en"]?.takeIf { it.isNotBlank() }
            ?: i18n["zh"]?.takeIf { it.isNotBlank() }
            ?: i18n.values.firstOrNull { it.isNotBlank() }
        return exact ?: base ?: fallback
    }

    fun toCategory(): UpdateNoteCategory = when (category.trim().lowercase()) {
        "feature", "feat" -> UpdateNoteCategory.FEATURE
        "performance", "perf" -> UpdateNoteCategory.PERFORMANCE
        "security", "sec" -> UpdateNoteCategory.SECURITY
        "ui", "ux", "design" -> UpdateNoteCategory.UI
        "fix", "bugfix" -> UpdateNoteCategory.FIX
        else -> UpdateNoteCategory.OTHER
    }

    fun priorityRank(): Int = when (priority.trim().lowercase()) {
        "major" -> 3
        "minor" -> 2
        else -> 1
    }
}

@Serializable
data class UpdateManifestDto(
    val version: String = "",
    val notes: String = "",
    val releaseUrl: String = "",
    val highlights: List<UpdateHighlightDto> = emptyList(),
)

@Serializable
data class CachedReleaseNote(
    val version: String,
    val notes: String,
    val releaseUrl: String = "",
    val highlights: List<UpdateHighlightDto> = emptyList(),
)
