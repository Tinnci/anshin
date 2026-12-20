package com.driezy.medlog.data.model

/**
 * 药品数据库实体（只读，来自 JSON 资产，不存储在 Room DB）
 */
data class Drug(
    val name: String,
    val category: String, // 顶级分类，如"消化道及代谢"
    val fullPath: String = "", // 主分类路径（第一条路径）
    val allPaths: List<String> = emptyList(), // 全部分类路径（复方/多效药可能有多条）
    val isTcm: Boolean = false,
    val initial: String = "#", // 拼音首字母 (A-Z or #)
    val aliases: List<String> = emptyList(),
    val semanticTags: List<String> = emptyList(),
    val isCompound: Boolean = false,
    val localizedNames: Map<String, String> = emptyMap(),
    val isSuggestionStarter: Boolean = false,
    val pinyinAbbr: String = "",
) {
    /** 预小写化，用于高性能搜索 */
    val nameLower: String = name.lowercase()
    val categoryLower: String = category.lowercase()
    val aliasesLower: List<String> = aliases.map { it.lowercase() }
    val semanticTagsLower: List<String> = semanticTags.map { it.lowercase() }
    val allPathsLower: List<String> = allPaths.map { it.lowercase() }
    val pinyinAbbrLower: String = pinyinAbbr.lowercase()
    private val localizedNamesLower = localizedNames.values.map { it.lowercase() }
    private val searchNames = listOf(nameLower) + aliasesLower + localizedNamesLower

    fun localizedName(language: String): String = localizedNames[language] ?: name

    fun hasLocalizedName(language: String): Boolean = language == "zh" || language in localizedNames

    internal fun alternateNameMatching(query: String, language: String): String? {
        val displayed = localizedName(language)
        if (query.isBlank() || displayed.contains(query, ignoreCase = true)) return null
        return sequenceOf(name).plus(localizedNames.values).plus(aliases)
            .firstOrNull { it.contains(query, ignoreCase = true) }
    }

    internal fun nameSuggestionRank(query: String, language: String): Int {
        val localName = localizedName(language).takeIf { hasLocalizedName(language) }?.lowercase()
        val isAbbrQuery = query.length >= 2 && query.all { it.isLetter() && it.code < 128 }
        return when {
            localName == query -> 5
            query in searchNames -> 4
            localName?.startsWith(query) == true -> 3
            isAbbrQuery && pinyinAbbrLower == query -> 3
            searchNames.any { it.startsWith(query) } -> 2
            isAbbrQuery && pinyinAbbrLower.startsWith(query) -> 2
            searchNames.any { it.contains(query) } -> 1
            else -> 0
        }
    }

    internal fun tagSuggestionRank(query: String): Int = when {
        semanticTagsLower.any { it == query } -> 2
        semanticTagsLower.any { it.contains(query) } -> 1
        else -> 0
    }

    /** 精确/包含匹配（保留向后兼容） */
    fun matches(query: String): Boolean {
        if (query.isEmpty()) return true
        val q = query.lowercase()
        return categoryLower.contains(q) ||
            fullPath.lowercase().contains(q) ||
            allPathsLower.any { it.contains(q) } ||
            searchNames.any { it.contains(q) } ||
            (q.length >= 2 && pinyinAbbrLower.startsWith(q)) ||
            semanticTagsLower.any { it.contains(q) }
    }

    /**
     * 模糊 + 语义相关性评分（0.0 ~ 1.0）
     *
     * 得分层级（由高到低）：
     *   1.00 - 名称完全相等
     *   0.92 - 名称前缀匹配
     *   0.80 - 名称包含
     *   0.88 - 别名完全相等
     *   0.78 - 别名前缀匹配
     *   0.68 - 别名包含
     *   0.72 - 标签完全相等（语义：如"降糖""高血压"）
     *   0.62 - 标签包含
     *   0.55 - 分类包含
     *   0.45 - 全分类路径包含
     *   0.XX - 名称的 bigram 相似度（模糊匹配）
     *   0.00 - 无匹配
     */
    fun relevanceScore(query: String): Float {
        if (query.isBlank()) return 0f
        val q = query.lowercase().trim()

        if (nameLower == q) return 1.00f
        if (nameLower.startsWith(q)) return 0.92f
        if (nameLower.contains(q)) return 0.80f
        if (q in localizedNamesLower) return 1.00f
        if (localizedNamesLower.any { it.startsWith(q) }) return 0.92f
        if (localizedNamesLower.any { it.contains(q) }) return 0.80f

        if (aliasesLower.any { it == q }) return 0.88f
        if (aliasesLower.any { it.startsWith(q) }) return 0.78f
        if (q.length >= 2 && pinyinAbbrLower == q) return 0.76f
        if (aliasesLower.any { it.contains(q) }) return 0.68f
        if (q.length >= 2 && pinyinAbbrLower.startsWith(q)) return 0.66f

        // 语义搜索：按标签匹配（如"降压""降糖""消炎"）
        if (semanticTagsLower.any { it == q }) return 0.72f
        if (semanticTagsLower.any { it.contains(q) }) return 0.62f

        if (categoryLower.contains(q)) return 0.55f
        if (fullPath.lowercase().contains(q)) return 0.45f
        if (allPathsLower.any { it.contains(q) }) return 0.40f

        // 模糊匹配：字符 bigram 相似度（中文同样使用 2-gram 并提高阈值，避免单字噪声）
        val isCjk = nameLower.any { it.code > 0x00FF } || q.any { it.code > 0x00FF }
        val minScore = if (isCjk) 0.34f else 0.25f
        val bigram = bigramSimilarity(nameLower, q)
        if (bigram >= minScore) return bigram * 0.60f

        return 0f
    }
}

/**
 * Sørensen-Dice 系数的字符 bigram 实现
 * 仅当任一字符串长度不足 2 时才退化为 1-gram，避免中文单字（药/片/安/糖）误召回。
 */
private fun bigramSimilarity(a: String, b: String): Float {
    if (a.isEmpty() || b.isEmpty()) return 0f
    val n = if (minOf(a.length, b.length) < 2) 1 else 2
    val aSet = a.windowed(n, 1, partialWindows = false).toSet().ifEmpty { setOf(a) }
    val bSet = b.windowed(n, 1, partialWindows = false).toSet().ifEmpty { setOf(b) }
    val intersection = aSet.intersect(bSet).size
    return (2.0f * intersection) / (aSet.size + bSet.size)
}
