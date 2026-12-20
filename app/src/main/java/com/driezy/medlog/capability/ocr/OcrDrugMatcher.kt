package com.driezy.medlog.capability.ocr

import com.driezy.medlog.data.model.Drug

private const val MIN_CJK_SUBSTRING_LENGTH = 2
private const val MIN_ASCII_SUBSTRING_LENGTH = 4
private val DOSAGE_NOISE_REGEX = Regex(
    """\b\d+(?:\.\d+)?\s*(?:mg|mcg|ug|μg|ml|g|iu|片|粒|袋|丸|支|盒|瓶|錠|정|캡슐)(?:[×x*/]\d+[^\s]*)?""",
    RegexOption.IGNORE_CASE,
)
private val LABEL_NOISE_REGEX = Regex("""\b(?:otc|rx|usp|bp|ep)\b""", RegexOption.IGNORE_CASE)
private val SPLIT_LINE_REGEX = Regex("""[\r\n,，;；|]+""")
private val WHITESPACE_REGEX = Regex("""\s+""")

/**
 * Matches raw OCR lines from medicine packaging against the offline [Drug] catalog.
 *
 * Uses strict substring/exact-name matching across canonical names, localized names, and
 * reviewed aliases (longest match wins) so noisy box text like `"拜阿司匹灵 肠溶片 100mg×30片"`
 * surfaces the exact canonical medication without spamming false positives.
 */
fun matchDrugsFromOcrTexts(texts: List<String>, drugs: List<Drug>, language: String, limit: Int = 3): List<Drug> {
    if (texts.isEmpty() || drugs.isEmpty() || limit <= 0) return emptyList()
    val cleanedLines = texts
        .flatMap { it.split(SPLIT_LINE_REGEX) }
        .map(::cleanOcrLine)
        .filter { it.length >= MIN_CJK_SUBSTRING_LENGTH }
        .distinct()
    if (cleanedLines.isEmpty()) return emptyList()

    val bestScores = LinkedHashMap<String, Pair<Drug, Int>>()
    for (line in cleanedLines) {
        for (drug in drugs) {
            val score = scoreDrugForOcrLine(drug, line, language)
            if (score > 0) {
                val existing = bestScores[drug.name]
                if (existing == null || score > existing.second) {
                    bestScores[drug.name] = drug to score
                }
            }
        }
    }

    return bestScores.values
        .sortedWith(
            compareByDescending<Pair<Drug, Int>> { it.second }
                .thenByDescending { it.first.hasLocalizedName(language) }
                .thenByDescending { it.first.isSuggestionStarter }
                .thenBy { it.first.name.length },
        )
        .take(limit)
        .map { it.first }
}

private fun cleanOcrLine(raw: String): String = raw
    .replace(DOSAGE_NOISE_REGEX, " ")
    .replace(LABEL_NOISE_REGEX, " ")
    .replace(WHITESPACE_REGEX, " ")
    .trim()
    .lowercase()

private fun scoreDrugForOcrLine(drug: Drug, lineLower: String, language: String): Int {
    val localized = drug.localizedName(language).takeIf { drug.hasLocalizedName(language) }?.lowercase()
    val exactCandidates = buildSet {
        add(drug.nameLower)
        if (localized != null) add(localized)
        addAll(drug.aliasesLower)
        addAll(drug.localizedNames.values.map { it.lowercase() })
    }
    if (lineLower in exactCandidates) return 1_000 + lineLower.length

    var best = 0
    for (candidate in exactCandidates) {
        val minLen = if (candidate.any { it.code > 0x00FF }) MIN_CJK_SUBSTRING_LENGTH else MIN_ASCII_SUBSTRING_LENGTH
        if (candidate.length >= minLen && lineLower.contains(candidate)) {
            val base = if (candidate == drug.nameLower || candidate == localized) 500 else 400
            best = maxOf(best, base + candidate.length * 10)
        }
    }
    return best
}
