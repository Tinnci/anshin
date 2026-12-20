package com.driezy.medlog.capability.update

import com.driezy.medlog.capability.update.model.UpdateErrorReason
import com.driezy.medlog.capability.update.model.UpdateNoteCategory
import com.driezy.medlog.capability.update.model.classifyCategory
import com.driezy.medlog.capability.update.model.classifyUpdateError
import com.driezy.medlog.capability.update.model.parseUpdateNotes
import com.driezy.medlog.capability.update.model.shouldShowWhatsNew
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpdateNoteParserTest {

    @Test
    fun shouldShowWhatsNewRespectsOnboardingAndSemVer() {
        assertFalse(shouldShowWhatsNew(lastSeenVersion = "1.0.0", currentVersion = "1.1.0", hasSeenWelcome = false))
        assertFalse(shouldShowWhatsNew(lastSeenVersion = "", currentVersion = "1.1.0", hasSeenWelcome = true))
        assertFalse(shouldShowWhatsNew(lastSeenVersion = "1.1.0", currentVersion = "v1.1.0", hasSeenWelcome = true))
        assertFalse(shouldShowWhatsNew(lastSeenVersion = "1.2.0", currentVersion = "1.1.0", hasSeenWelcome = true))
        assertTrue(shouldShowWhatsNew(lastSeenVersion = "1.1.0", currentVersion = "1.2.0", hasSeenWelcome = true))
        assertTrue(shouldShowWhatsNew(lastSeenVersion = "v1.1.0", currentVersion = "v1.1.1", hasSeenWelcome = true))
    }

    @Test
    fun parseUpdateNotesStripsDownloadAndBuildTablesAndGroupsByCategory() {
        val raw = """
            ## 更新内容 / What's changed

            - a1b2c3d feat(update): add download **speed** and `ETA` display
            - perf(update): concurrent 32KB mirror probing and Range resume
            - sec(update): fail-closed SHA-256 and APK signature verification
            - fix(ui): resolve dialog overlap on small screens
            - [Full guide](https://example.com/guide)

            ---
            ## 下载 / Downloads

            | APK 变体 | 适用设备 |
            |---|---|
            | `arm64-v8a` | Most phones |

            ---
            ## 构建信息 / Build information

            | Field | Value |
            |---|---|
            | versionName | `1.32.0` |
        """.trimIndent()

        val cards = parseUpdateNotes(raw)
        assertTrue(cards.isNotEmpty())
        val allItems = cards.flatMap { it.items }
        assertFalse(allItems.any { it.contains("arm64-v8a") })
        assertFalse(allItems.any { it.contains("versionName") })
        assertTrue(allItems.any { it.contains("add download speed and ETA display") })
        assertTrue(allItems.any { it == "Full guide" })

        val categories = cards.map { it.category }.toSet()
        assertTrue(UpdateNoteCategory.PERFORMANCE in categories)
        assertTrue(UpdateNoteCategory.SECURITY in categories)
        assertTrue(UpdateNoteCategory.UI in categories)
    }

    @Test
    fun parseUpdateNotesSplitsLongSectionsAndPreservesHeadingTitles() {
        val raw = """
            ### 新功能
            - 新增条目一
            - 新增条目二
            - 新增条目三
            - 新增条目四
            - 新增条目五
        """.trimIndent()

        val cards = parseUpdateNotes(raw, maxItemsPerCard = 3)
        assertEquals(2, cards.size)
        assertEquals("新功能", cards[0].title)
        assertEquals(3, cards[0].items.size)
        assertEquals(2, cards[1].items.size)
        assertEquals(UpdateNoteCategory.FEATURE, cards[0].category)
    }

    @Test
    fun parseUpdateNotesHandlesBlankInputAndSemanticKeywords() {
        assertTrue(parseUpdateNotes("   \n\t  ").isEmpty())
        assertEquals(UpdateNoteCategory.SECURITY, classifyCategory("校验 APK 签名与 SHA256"))
        assertEquals(UpdateNoteCategory.PERFORMANCE, classifyCategory("下载加速与断点续传"))
        assertEquals(UpdateNoteCategory.UI, classifyCategory("新增轮播动画界面"))
        assertEquals(UpdateNoteCategory.UI, classifyCategory("更新画面レイアウトを調整"))
        assertEquals(UpdateNoteCategory.UI, classifyCategory("업데이트 화면 레이아웃 개선"))
        assertEquals(UpdateNoteCategory.PERFORMANCE, classifyCategory("ダウンロードを高速・最適化"))
        assertEquals(UpdateNoteCategory.FIX, classifyCategory("修复闪退问题"))
        assertEquals(UpdateNoteCategory.FEATURE, classifyCategory("支持多渠道更新"))
        assertEquals(UpdateNoteCategory.OTHER, classifyCategory("日常代码整理"))
    }

    @Test
    fun parseUpdateNotesStripsTrailingHashPrAndDetailsBlocks() {
        val raw = """
            ### Features
            - feat(update): add mirror racing (#52) (abc1234)

            <details>
            <summary>Maintenance & Dependencies</summary>
            - build(deps): bump hilt from 2.60.1 to 2.61 (#49) (f2cebf6)
            </details>

            **Full Changelog / 完整变更**: https://github.com/Tinnci/anshin/compare/v1.31.0...v1.32.0
        """.trimIndent()

        val cards = parseUpdateNotes(raw)
        val items = cards.flatMap { it.items }
        assertEquals(1, items.size)
        assertFalse(items.first().contains("abc1234"))
        assertFalse(items.first().contains("#52"))
        assertFalse(items.any { it.contains("hilt") })
        assertFalse(items.any { it.contains("Full Changelog") })
    }

    @Test
    fun classifyUpdateErrorMapsExceptionTypesToLocalizedReasons() {
        assertEquals(
            UpdateErrorReason.NETWORK_FAILED,
            classifyUpdateError(IOException("timeout")),
        )
        assertEquals(
            UpdateErrorReason.DOWNLOAD_ALREADY_RUNNING,
            classifyUpdateError(IllegalStateException("busy")),
        )
        assertEquals(
            UpdateErrorReason.CHECK_FAILED,
            classifyUpdateError(RuntimeException("parse"), isCheck = true),
        )
        assertEquals(
            UpdateErrorReason.DOWNLOAD_FAILED,
            classifyUpdateError(RuntimeException("other"), isCheck = false),
        )
    }
}
