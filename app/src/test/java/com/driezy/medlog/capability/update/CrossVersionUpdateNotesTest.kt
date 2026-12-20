package com.driezy.medlog.capability.update

import com.driezy.medlog.capability.update.model.CachedReleaseNote
import com.driezy.medlog.capability.update.model.UpdateHighlightDto
import com.driezy.medlog.capability.update.model.UpdateNoteCategory
import com.driezy.medlog.capability.update.model.aggregateCrossVersionNotes
import com.driezy.medlog.capability.update.model.buildCompareUrl
import com.driezy.medlog.capability.update.model.decodeCachedReleaseNotes
import com.driezy.medlog.capability.update.model.encodeCachedReleaseNotes
import com.driezy.medlog.capability.update.model.isPatchOnlyUpgrade
import com.driezy.medlog.capability.update.remote.GitHubReleaseClient
import com.driezy.medlog.capability.update.remote.GitHubReleaseDto
import com.driezy.medlog.data.repository.UpdateChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossVersionUpdateNotesTest {

    @Test
    fun selectReleasesInRangeFiltersChannelDraftAndBoundsAndDetectsTruncation() {
        val releases = listOf(
            GitHubReleaseDto(tagName = "v1.34.0-rc1", prerelease = true, htmlUrl = "https://e/rc"),
            GitHubReleaseDto(tagName = "v1.33.0", draft = true, htmlUrl = "https://e/draft"),
            GitHubReleaseDto(tagName = "v1.32.0", htmlUrl = "https://e/32"),
            GitHubReleaseDto(tagName = "v1.31.0", htmlUrl = "https://e/31"),
            GitHubReleaseDto(tagName = "v1.30.0", htmlUrl = "https://e/30"),
            GitHubReleaseDto(tagName = "v1.29.0", htmlUrl = "https://e/29"),
        )

        val stable = GitHubReleaseClient.selectReleasesInRange(
            releases = releases,
            fromVersionExclusive = "1.29.0",
            toVersionInclusive = "1.32.0",
            channel = UpdateChannel.STABLE,
            pageSize = 30,
        )
        assertEquals(listOf("v1.32.0", "v1.31.0", "v1.30.0"), stable.releases.map { it.tagName })
        assertFalse(stable.truncated)

        val truncated = GitHubReleaseClient.selectReleasesInRange(
            releases = releases,
            fromVersionExclusive = "1.20.0",
            toVersionInclusive = "1.34.0-rc1",
            channel = UpdateChannel.DEV,
            pageSize = 6,
        )
        assertEquals(
            listOf("v1.34.0-rc1", "v1.32.0", "v1.31.0", "v1.30.0", "v1.29.0"),
            truncated.releases.map { it.tagName },
        )
        assertTrue(truncated.truncated)
    }

    @Test
    fun aggregateCrossVersionNotesUsesPerVersionCardsForSmallJumps() {
        val notes = listOf(
            CachedReleaseNote(version = "1.31.0", notes = "- feat: add speed and ETA"),
            CachedReleaseNote(version = "1.32.0", notes = "- feat: add carousel notes"),
        )

        val cards = aggregateCrossVersionNotes(notes, languageTag = "en")
        assertEquals(2, cards.size)
        assertEquals("v1.32.0", cards[0].versionBadge)
        assertEquals("v1.31.0", cards[1].versionBadge)
    }

    @Test
    fun aggregateCrossVersionNotesMergesDeduplicatesAndCollapsesFixesForLargeJumps() {
        val notes = listOf(
            CachedReleaseNote(version = "1.32.0", notes = "- fix: crash A\n- fix: crash B\n- feat: channel selector"),
            CachedReleaseNote(version = "1.31.0", notes = "- fix: crash C\n- fix: crash D\n- perf: mirror racing"),
            CachedReleaseNote(version = "1.30.0", notes = "- fix: crash E\n- fix: crash A"),
            CachedReleaseNote(version = "1.29.0", notes = "- sec: sha256 signature verify"),
        )

        val cards = aggregateCrossVersionNotes(notes, languageTag = "en", maxCards = 6)
        assertTrue(cards.size <= 6)
        val fixCard = cards.first { it.category == UpdateNoteCategory.FIX }
        assertEquals(3, fixCard.items.size)
        assertEquals(3, fixCard.itemVersions.size)
        assertEquals(2, fixCard.collapsedFixCount)
        assertTrue(cards.any { it.category == UpdateNoteCategory.FEATURE })
        assertTrue(cards.any { it.category == UpdateNoteCategory.SECURITY })
    }

    @Test
    fun structuredHighlightsPickRequestedLocaleAndFallbackGracefully() {
        val highlight = UpdateHighlightDto(
            category = "performance",
            priority = "major",
            i18n = mapOf(
                "en" to "Concurrent mirror racing",
                "zh" to "并发镜像测速加速下载",
                "ja" to "ミラー競速で高速ダウンロード",
            ),
        )
        val notes = listOf(CachedReleaseNote(version = "1.32.0", notes = "", highlights = listOf(highlight)))

        assertEquals(
            "并发镜像测速加速下载",
            aggregateCrossVersionNotes(notes, languageTag = "zh-CN").first().items.first(),
        )
        assertEquals(
            "ミラー競速で高速ダウンロード",
            aggregateCrossVersionNotes(notes, languageTag = "ja-JP").first().items.first(),
        )
        assertEquals(
            "Concurrent mirror racing",
            aggregateCrossVersionNotes(notes, languageTag = "ko-KR").first().items.first(),
        )
    }

    @Test
    fun cacheCodecRoundTripsJsonAndStaysCompatibleWithLegacyPlainMarkdown() {
        val original = listOf(
            CachedReleaseNote(
                version = "1.32.0",
                notes = "- feat: hello",
                releaseUrl = "https://example/32",
                highlights = listOf(
                    UpdateHighlightDto(
                        category = "feature",
                        priority = "major",
                        i18n = mapOf("en" to "Hello"),
                    ),
                ),
            ),
        )
        val encoded = encodeCachedReleaseNotes(original)
        assertEquals(original, decodeCachedReleaseNotes(encoded, fallbackVersion = "1.32.0"))

        val legacy = decodeCachedReleaseNotes(
            raw = "- fix: old note",
            fallbackVersion = "v1.31.0",
            fallbackUrl = "https://example/31",
        )
        assertEquals(1, legacy.size)
        assertEquals("1.31.0", legacy.first().version)
        assertEquals("- fix: old note", legacy.first().notes)
    }

    @Test
    fun patchOnlyAndCompareUrlHelpersBehaveCorrectly() {
        assertTrue(isPatchOnlyUpgrade("1.32.0", "1.32.1", releaseCount = 1))
        assertFalse(isPatchOnlyUpgrade("1.32.0", "1.32.2", releaseCount = 2))
        assertFalse(isPatchOnlyUpgrade("1.32.0", "1.33.0", releaseCount = 1))
        assertFalse(isPatchOnlyUpgrade("1.32.0", "2.0.0", releaseCount = 1))

        assertEquals(
            "https://github.com/Tinnci/anshin/compare/v1.28.0...v1.32.0",
            buildCompareUrl("v1.28.0", "1.32.0"),
        )
        assertNull(buildCompareUrl("1.32.0", "v1.32.0"))
        assertNull(buildCompareUrl(null, "1.32.0"))
    }
}
