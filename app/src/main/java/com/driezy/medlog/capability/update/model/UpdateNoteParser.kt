package com.driezy.medlog.capability.update.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

enum class UpdateNoteCategory {
    FEATURE,
    PERFORMANCE,
    SECURITY,
    UI,
    FIX,
    OTHER,
}

data class UpdateNoteCard(
    val category: UpdateNoteCategory,
    val title: String?,
    val items: List<String>,
    val versionBadge: String? = null,
    val itemVersions: List<String?> = emptyList(),
    val collapsedFixCount: Int = 0,
    val visual: UpdateVisualDto? = null,
)

/** Maps known categories to built-in zero-network Compose micro-demos when no explicit visual is declared. */
fun inferDefaultDemoKey(category: UpdateNoteCategory): String? = when (category) {
    UpdateNoteCategory.PERFORMANCE -> DEMO_KEY_MIRROR_RACING
    UpdateNoteCategory.SECURITY -> DEMO_KEY_SECURITY_VERIFY
    UpdateNoteCategory.UI -> DEMO_KEY_WHATS_NEW_CAROUSEL
    UpdateNoteCategory.FEATURE -> DEMO_KEY_PALETTE_MOTION
    else -> null
}

const val DEMO_KEY_UPDATER_SPEED = "updater_speed"
const val DEMO_KEY_MIRROR_RACING = "mirror_racing"
const val DEMO_KEY_SECURITY_VERIFY = "security_verify"
const val DEMO_KEY_WHATS_NEW_CAROUSEL = "whats_new_carousel"
const val DEMO_KEY_PALETTE_MOTION = "palette_motion"
const val DEMO_KEY_BP_WAVEFORM = "bp_waveform"
const val DEMO_KEY_INTERACTION_RADAR = "interaction_radar"
const val DEMO_KEY_SMART_SCAN = "smart_scan"
const val DEMO_KEY_TRAVEL_TIMEZONE = "travel_timezone"
const val DEMO_KEY_STREAK_CELEBRATION = "streak_celebration"
const val DEMO_KEY_VOICE_WAVE = "voice_wave"
const val DEMO_KEY_SWIPE_GESTURE = "swipe_gesture"

val ALL_SUPPORTED_DEMO_KEYS: Set<String> = setOf(
    DEMO_KEY_UPDATER_SPEED,
    DEMO_KEY_MIRROR_RACING,
    DEMO_KEY_SECURITY_VERIFY,
    DEMO_KEY_WHATS_NEW_CAROUSEL,
    DEMO_KEY_PALETTE_MOTION,
    DEMO_KEY_BP_WAVEFORM,
    DEMO_KEY_INTERACTION_RADAR,
    DEMO_KEY_SMART_SCAN,
    DEMO_KEY_TRAVEL_TIMEZONE,
    DEMO_KEY_STREAK_CELEBRATION,
    DEMO_KEY_VOICE_WAVE,
    DEMO_KEY_SWIPE_GESTURE,
)

data class WhatsNewState(
    val version: String,
    val cards: List<UpdateNoteCard>,
    val releaseUrl: String? = null,
    val fromVersion: String? = null,
    val releaseCount: Int = 1,
    val isTruncated: Boolean = false,
    val compareUrl: String? = null,
)

private const val CACHED_NOTES_JSON_PREFIX = "v1json:"
private val cacheJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

fun encodeCachedReleaseNotes(notes: List<CachedReleaseNote>): String =
    CACHED_NOTES_JSON_PREFIX + cacheJson.encodeToString(notes)

/** Decodes cross-version cached notes, staying backwards-compatible with plain markdown cache entries. */
fun decodeCachedReleaseNotes(raw: String, fallbackVersion: String, fallbackUrl: String = ""): List<CachedReleaseNote> {
    if (raw.isBlank()) return emptyList()
    if (raw.startsWith(CACHED_NOTES_JSON_PREFIX)) {
        val payload = raw.removePrefix(CACHED_NOTES_JSON_PREFIX)
        return runCatching { cacheJson.decodeFromString<List<CachedReleaseNote>>(payload) }
            .getOrDefault(emptyList())
    }
    val normalized = normalizeVersionTag(fallbackVersion)
    if (normalized.isEmpty()) return emptyList()
    return listOf(CachedReleaseNote(version = normalized, notes = raw, releaseUrl = fallbackUrl))
}

/**
 * Determines whether the post-update What's New carousel should be shown for [currentVersion].
 *
 * Brand-new installs (`hasSeenWelcome == false` or blank [lastSeenVersion]) record the version
 * silently instead of interrupting onboarding.
 */
fun shouldShowWhatsNew(lastSeenVersion: String, currentVersion: String, hasSeenWelcome: Boolean): Boolean {
    if (!hasSeenWelcome) return false
    val last = normalizeVersionTag(lastSeenVersion)
    val current = normalizeVersionTag(currentVersion)
    if (last.isEmpty() || current.isEmpty()) return false
    if (last.equals(current, ignoreCase = true)) return false
    val lastSemVer = SemVer.parseOrNull(last)
    val currentSemVer = SemVer.parseOrNull(current)
    return if (lastSemVer != null && currentSemVer != null) {
        currentSemVer > lastSemVer
    } else {
        true
    }
}

/**
 * Returns true when an upgrade is strictly a single patch bump (e.g. `1.32.0 -> 1.32.1`),
 * which can stay quiet instead of interrupting the user with a full carousel sheet.
 */
fun isPatchOnlyUpgrade(fromVersion: String, toVersion: String, releaseCount: Int): Boolean {
    if (releaseCount > 1) return false
    val from = SemVer.parseOrNull(normalizeVersionTag(fromVersion)) ?: return false
    val to = SemVer.parseOrNull(normalizeVersionTag(toVersion)) ?: return false
    return to.major == from.major && to.minor == from.minor && to.patch > from.patch
}

fun buildCompareUrl(fromVersion: String?, toVersion: String): String? {
    val from = fromVersion?.let(::normalizeVersionTag)?.takeIf { it.isNotEmpty() } ?: return null
    val to = normalizeVersionTag(toVersion).takeIf { it.isNotEmpty() } ?: return null
    if (from.equals(to, ignoreCase = true)) return null
    return "https://github.com/Tinnci/anshin/compare/v$from...v$to"
}

fun normalizeVersionTag(raw: String): String = raw.trim().removePrefix("v").removePrefix("V")

/**
 * Aggregates one or more release notes into concise carousel cards.
 *
 * Strategy:
 * - Single release: prefer structured `highlights` when present, otherwise parse markdown notes.
 * - 2–3 releases: keep per-version cards (tagged with `v<version>`) unless total exceeds [maxCards].
 * - 4+ releases (or overflow): merge across versions by semantic category with deduplication,
 *   per-item version badges, collapsed minor bug-fix counts, and a hard cap at [maxCards].
 */
fun aggregateCrossVersionNotes(
    releases: List<CachedReleaseNote>,
    languageTag: String = Locale.getDefault().toLanguageTag(),
    maxCards: Int = DEFAULT_MAX_AGGREGATED_CARDS,
    maxItemsPerCard: Int = DEFAULT_MAX_ITEMS_PER_CARD,
): List<UpdateNoteCard> {
    if (releases.isEmpty()) return emptyList()
    val sorted = releases.sortedWith(
        compareByDescending<CachedReleaseNote> { SemVer.parseOrNull(normalizeVersionTag(it.version)) }
            .thenByDescending { it.version },
    )
    return if (sorted.size == 1) {
        val single = sorted.first()
        cardsFromHighlights(listOf(single), languageTag, maxCards, maxItemsPerCard)
            .ifEmpty { parseUpdateNotes(single.notes, maxItemsPerCard).take(maxCards) }
    } else {
        val perVersion = if (sorted.size <= PER_VERSION_CARD_THRESHOLD) {
            buildPerVersionCards(sorted, languageTag, maxItemsPerCard).takeIf { it.size in 1..maxCards }
        } else {
            null
        }
        perVersion ?: buildMergedCategoryCards(sorted, languageTag, maxCards, maxItemsPerCard)
    }
}

private fun buildPerVersionCards(
    sortedReleases: List<CachedReleaseNote>,
    languageTag: String,
    maxItemsPerCard: Int,
): List<UpdateNoteCard> = sortedReleases.flatMap { release ->
    val tag = "v${normalizeVersionTag(release.version)}"
    val structured = cardsFromHighlights(listOf(release), languageTag, maxCards = 2, maxItemsPerCard = maxItemsPerCard)
    val base = structured.ifEmpty { parseUpdateNotes(release.notes, maxItemsPerCard).take(2) }
    base.map { card -> card.copy(versionBadge = tag) }
}

private data class VersionedHighlightEntry(
    val category: UpdateNoteCategory,
    val text: String,
    val versionTag: String,
    val visual: UpdateVisualDto? = null,
)

private fun cardsFromHighlights(
    releases: List<CachedReleaseNote>,
    languageTag: String,
    maxCards: Int,
    maxItemsPerCard: Int,
): List<UpdateNoteCard> {
    val entries = releases.flatMap { release ->
        val tag = "v${normalizeVersionTag(release.version)}"
        release.highlights
            .sortedByDescending { it.priorityRank() }
            .mapNotNull { highlight ->
                val text = highlight.localizedText(languageTag)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                VersionedHighlightEntry(highlight.toCategory(), text, tag, highlight.visual)
            }
    }
    if (entries.isEmpty()) return emptyList()
    return mergeVersionedEntries(entries, includeItemVersions = releases.size > 1, maxCards, maxItemsPerCard)
}

private fun buildMergedCategoryCards(
    sortedReleases: List<CachedReleaseNote>,
    languageTag: String,
    maxCards: Int,
    maxItemsPerCard: Int,
): List<UpdateNoteCard> {
    val allEntries = mutableListOf<VersionedHighlightEntry>()
    for (release in sortedReleases) {
        val tag = "v${normalizeVersionTag(release.version)}"
        val fromHighlights = release.highlights
            .sortedByDescending { it.priorityRank() }
            .mapNotNull { highlight ->
                val text = highlight.localizedText(languageTag)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                VersionedHighlightEntry(highlight.toCategory(), text, tag, highlight.visual)
            }
        if (fromHighlights.isNotEmpty()) {
            allEntries.addAll(fromHighlights)
        } else {
            parseUpdateNotes(release.notes, maxItemsPerCard = Int.MAX_VALUE).forEach { card ->
                card.items.forEach { item ->
                    allEntries.add(VersionedHighlightEntry(card.category, item, tag, card.visual))
                }
            }
        }
    }
    if (allEntries.isEmpty()) return emptyList()
    return mergeVersionedEntries(allEntries, includeItemVersions = true, maxCards, maxItemsPerCard)
}

private fun mergeVersionedEntries(
    rawEntries: List<VersionedHighlightEntry>,
    includeItemVersions: Boolean,
    maxCards: Int,
    maxItemsPerCard: Int,
): List<UpdateNoteCard> {
    val seen = LinkedHashSet<String>()
    val grouped = LinkedHashMap<UpdateNoteCategory, MutableList<VersionedHighlightEntry>>()
    for (entry in rawEntries) {
        val cleanText = stripConventionalPrefix(entry.text)
        val dedupeKey = cleanText.lowercase().replace(WHITESPACE_REGEX, " ").trim()
        if (dedupeKey.isNotEmpty() && seen.add(dedupeKey)) {
            grouped.getOrPut(entry.category) { mutableListOf() }.add(entry.copy(text = cleanText))
        }
    }

    val orderedCategories = listOf(
        UpdateNoteCategory.FEATURE,
        UpdateNoteCategory.PERFORMANCE,
        UpdateNoteCategory.SECURITY,
        UpdateNoteCategory.UI,
        UpdateNoteCategory.FIX,
        UpdateNoteCategory.OTHER,
    )
    val cards = mutableListOf<UpdateNoteCard>()
    for (category in orderedCategories) {
        val entries = grouped[category].orEmpty()
        if (entries.isNotEmpty()) {
            val isFixOverflow = includeItemVersions && category == UpdateNoteCategory.FIX && entries.size > 3
            val visible = if (isFixOverflow) entries.take(3) else entries.take(maxItemsPerCard)
            val collapsedFixes = if (isFixOverflow) entries.size - 3 else 0
            val cardVisual = entries.firstNotNullOfOrNull { it.visual }
            cards.add(
                UpdateNoteCard(
                    category = category,
                    title = null,
                    items = visible.map { it.text },
                    itemVersions = if (includeItemVersions) visible.map { it.versionTag } else emptyList(),
                    collapsedFixCount = collapsedFixes,
                    visual = cardVisual,
                ),
            )
        }
    }
    return cards.take(maxCards)
}

/**
 * Parses GitHub Release markdown notes into bite-sized carousel cards suitable for a post-update
 * sheet, automatically stripping download tables, build metadata, and inline markdown noise.
 */
fun parseUpdateNotes(rawMarkdown: String, maxItemsPerCard: Int = DEFAULT_MAX_ITEMS_PER_CARD): List<UpdateNoteCard> {
    if (rawMarkdown.isBlank()) return emptyList()
    val relevantLines = extractChangelogSectionLines(rawMarkdown)
    val sectionDrafts = groupLinesIntoSections(relevantLines)
    val cards = sectionDrafts.flatMap { draft ->
        buildCardsForDraft(draft, maxItemsPerCard.coerceAtLeast(1))
    }
    return cards.take(MAX_CAROUSEL_CARDS)
}

private data class SectionDraft(val title: String?, val items: MutableList<String> = mutableListOf())

private fun extractChangelogSectionLines(rawMarkdown: String): List<String> {
    val lines = stripDetailsBlocks(rawMarkdown.lineSequence().map { it.trim() }.toList())
    val result = mutableListOf<String>()
    var inIgnoredSection = false
    var reachedEndRule = false
    var index = 0
    while (index < lines.size && !reachedEndRule) {
        val line = lines[index]
        val heading = HEADING_REGEX.matchEntire(line)?.groupValues?.get(2)?.trim()
        when {
            HORIZONTAL_RULE_REGEX.matches(line) -> if (result.isNotEmpty()) reachedEndRule = true
            heading != null -> {
                val ignored = isIgnoredSectionHeading(heading)
                val generic = isGenericChangelogHeading(heading)
                inIgnoredSection = ignored && !generic
                if (!ignored && !generic) result.add(line)
            }
            !inIgnoredSection && shouldKeepContentLine(line) -> result.add(line)
        }
        index++
    }
    return result
}

private fun stripDetailsBlocks(lines: List<String>): List<String> {
    val kept = mutableListOf<String>()
    var inDetails = false
    for (line in lines) {
        val lower = line.lowercase()
        when {
            lower.startsWith("<details") -> inDetails = true
            lower.startsWith("</details") -> inDetails = false
            !inDetails -> kept.add(line)
        }
    }
    return kept
}

private fun shouldKeepContentLine(line: String): Boolean {
    if (line.isEmpty() || line.startsWith("|")) return false
    val lower = line.lowercase()
    return !lower.startsWith("**full changelog") && !lower.startsWith("full changelog:")
}

private fun isIgnoredSectionHeading(heading: String): Boolean {
    val lower = heading.lowercase()
    return IGNORED_HEADING_KEYWORDS.any { it in lower }
}

private fun isGenericChangelogHeading(heading: String): Boolean {
    val lower = heading.lowercase()
    return GENERIC_CHANGELOG_HEADINGS.any { it in lower }
}

private fun groupLinesIntoSections(lines: List<String>): List<SectionDraft> {
    val drafts = mutableListOf<SectionDraft>()
    var current = SectionDraft(title = null)
    for (line in lines) {
        val headingMatch = HEADING_REGEX.matchEntire(line)
        if (headingMatch != null) {
            if (current.items.isNotEmpty()) drafts.add(current)
            val cleanTitle = cleanMarkdownText(headingMatch.groupValues[2])
            current = SectionDraft(title = cleanTitle.takeIf { it.isNotEmpty() })
        } else {
            val cleaned = cleanBulletLine(line)
            if (cleaned.isNotEmpty()) {
                current.items.add(cleaned)
            }
        }
    }
    if (current.items.isNotEmpty()) drafts.add(current)
    return drafts
}

private fun buildCardsForDraft(draft: SectionDraft, maxItemsPerCard: Int): List<UpdateNoteCard> {
    if (draft.title != null) {
        val category = classifyCategory(draft.title)
        return draft.items.chunked(maxItemsPerCard).map { chunk ->
            UpdateNoteCard(category = category, title = draft.title, items = chunk)
        }
    }
    val grouped = LinkedHashMap<UpdateNoteCategory, MutableList<String>>()
    for (item in draft.items) {
        val category = classifyCategory(item)
        val display = stripConventionalPrefix(item)
        grouped.getOrPut(category) { mutableListOf() }.add(display)
    }
    return grouped.entries.flatMap { (category, items) ->
        items.chunked(maxItemsPerCard).map { chunk ->
            UpdateNoteCard(category = category, title = null, items = chunk)
        }
    }
}

internal fun classifyCategory(text: String): UpdateNoteCategory {
    val lower = text.lowercase()
    return when {
        hasAnyKeyword(lower, SECURITY_KEYWORDS) -> UpdateNoteCategory.SECURITY
        hasAnyKeyword(lower, PERFORMANCE_KEYWORDS) -> UpdateNoteCategory.PERFORMANCE
        hasAnyKeyword(lower, UI_KEYWORDS) -> UpdateNoteCategory.UI
        hasAnyKeyword(lower, FIX_KEYWORDS) -> UpdateNoteCategory.FIX
        hasAnyKeyword(lower, FEATURE_KEYWORDS) -> UpdateNoteCategory.FEATURE
        else -> UpdateNoteCategory.OTHER
    }
}

private fun hasAnyKeyword(lower: String, keywords: List<String>): Boolean = keywords.any { keyword ->
    if (keyword.all { it.isLetter() && it.code < 128 }) {
        Regex("""\b${Regex.escape(keyword)}\b""").containsMatchIn(lower)
    } else {
        keyword in lower
    }
}

private fun cleanBulletLine(line: String): String {
    val withoutBullet = BULLET_PREFIX_REGEX.replace(line, "")
    val withoutLeadingHash = COMMIT_HASH_PREFIX_REGEX.replace(withoutBullet, "")
    val withoutTrailingHash = TRAILING_HASH_REGEX.replace(withoutLeadingHash, "")
    val withoutTrailingPr = TRAILING_PR_REGEX.replace(withoutTrailingHash, "")
    return cleanMarkdownText(withoutTrailingPr)
}

private fun cleanMarkdownText(raw: String): String = raw
    .replace(MARKDOWN_LINK_REGEX, "$1")
    .replace(INLINE_CODE_REGEX, "$1")
    .replace(BOLD_ITALIC_REGEX, "$1")
    .replace(WHITESPACE_REGEX, " ")
    .trim()

private fun stripConventionalPrefix(line: String): String {
    val stripped = CONVENTIONAL_PREFIX_REGEX.replace(line, "").trim()
    return stripped.ifEmpty { line }
}

private const val DEFAULT_MAX_ITEMS_PER_CARD = 4
private const val DEFAULT_MAX_AGGREGATED_CARDS = 6
private const val PER_VERSION_CARD_THRESHOLD = 3
private const val MAX_CAROUSEL_CARDS = 8

private val HORIZONTAL_RULE_REGEX = Regex("""^-{3,}$|^\*{3,}$|^_{3,}$""")
private val HEADING_REGEX = Regex("""^(#{1,4})\s+(.+)$""")
private val BULLET_PREFIX_REGEX = Regex("""^(?:[-*+]|\d+\.)\s+""")
private val COMMIT_HASH_PREFIX_REGEX = Regex("""^[0-9a-f]{7,10}\s+""")
private val TRAILING_HASH_REGEX = Regex("""\s+\([0-9a-fA-F]{7,10}\)$""")
private val TRAILING_PR_REGEX = Regex("""\s+\(#\d+\)$""")
private val CONVENTIONAL_PREFIX_REGEX = Regex(
    """^(?:feat|fix|perf|ui|ux|style|refactor|sec|security|docs|chore)(?:\([^)]+\))?!?:\s*""",
    RegexOption.IGNORE_CASE,
)
private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
private val INLINE_CODE_REGEX = Regex("""`([^`]+)`""")
private val BOLD_ITALIC_REGEX = Regex("""[*_]{1,2}([^*_]+)[*_]{1,2}""")
private val WHITESPACE_REGEX = Regex("""\s+""")

private val IGNORED_HEADING_KEYWORDS = listOf(
    "download",
    "下载",
    "ダウンロード",
    "다운로드",
    "build information",
    "构建信息",
    "ビルド情報",
    "빌드 정보",
    "checksum",
    "sha256",
)

private val GENERIC_CHANGELOG_HEADINGS = listOf(
    "what's changed",
    "changelog",
    "release notes",
    "更新内容",
    "更新日志",
    "変更内容",
    "변경 사항",
)

private val SECURITY_KEYWORDS = listOf(
    "sec",
    "security",
    "signature",
    "sha256",
    "checksum",
    "verify",
    "安全",
    "校验",
    "签名",
    "署名",
    "보안",
    "서명",
)
private val PERFORMANCE_KEYWORDS = listOf(
    "perf",
    "performance",
    "speed",
    "faster",
    "eta",
    "mirror",
    "resume",
    "性能",
    "加速",
    "速度",
    "续传",
    "优化",
    "高速",
    "最適化",
    "軽量",
    "快適",
    "省电",
    "流畅",
    "성능",
    "속도",
    "최적화",
)
private val UI_KEYWORDS = listOf(
    "ui",
    "ux",
    "style",
    "theme",
    "animation",
    "carousel",
    "dialog",
    "layout",
    "界面",
    "动画",
    "样式",
    "主题",
    "交互",
    "デザイン",
    "画面",
    "表示",
    "レイアウト",
    "테마",
    "애니메이션",
    "화면",
    "레이아웃",
)
private val FIX_KEYWORDS = listOf(
    "fix",
    "bug",
    "crash",
    "error",
    "issue",
    "修复",
    "修正",
    "解决",
    "崩溃",
    "バグ",
    "수정",
    "버그",
)
private val FEATURE_KEYWORDS = listOf(
    "feat",
    "feature",
    "add",
    "new",
    "support",
    "新增",
    "添加",
    "支持",
    "新功能",
    "追加",
    "新機能",
    "추가",
    "기능",
)
