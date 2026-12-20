package com.driezy.medlog.capability.update.model

enum class UpdateNoteCategory {
    FEATURE,
    PERFORMANCE,
    SECURITY,
    UI,
    FIX,
    OTHER,
}

data class UpdateNoteCard(val category: UpdateNoteCategory, val title: String?, val items: List<String>)

data class WhatsNewState(val version: String, val cards: List<UpdateNoteCard>, val releaseUrl: String? = null)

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

fun normalizeVersionTag(raw: String): String = raw.trim().removePrefix("v").removePrefix("V")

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
    val lines = rawMarkdown.lineSequence().map { it.trim() }.toList()
    val result = mutableListOf<String>()
    var inIgnoredSection = false
    var reachedEndRule = false
    var index = 0
    while (index < lines.size && !reachedEndRule) {
        val line = lines[index]
        val heading = HEADING_REGEX.matchEntire(line)?.groupValues?.get(2)?.trim()
        when {
            HORIZONTAL_RULE_REGEX.matches(line) -> {
                if (result.isNotEmpty()) reachedEndRule = true
            }
            heading != null -> {
                val ignored = isIgnoredSectionHeading(heading)
                val generic = isGenericChangelogHeading(heading)
                inIgnoredSection = ignored && !generic
                if (!ignored && !generic) result.add(line)
            }
            !inIgnoredSection && line.isNotEmpty() && !line.startsWith("|") -> result.add(line)
        }
        index++
    }
    return result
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
    // Ungrouped bullets: cluster by semantic category so each card stays focused.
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
    val withoutHash = COMMIT_HASH_PREFIX_REGEX.replace(withoutBullet, "")
    return cleanMarkdownText(withoutHash)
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
private const val MAX_CAROUSEL_CARDS = 8

private val HORIZONTAL_RULE_REGEX = Regex("""^-{3,}$|^\*{3,}$|^_{3,}$""")
private val HEADING_REGEX = Regex("""^(#{1,4})\s+(.+)$""")
private val BULLET_PREFIX_REGEX = Regex("""^(?:[-*+]|\d+\.)\s+""")
private val COMMIT_HASH_PREFIX_REGEX = Regex("""^[0-9a-f]{7,10}\s+""")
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
