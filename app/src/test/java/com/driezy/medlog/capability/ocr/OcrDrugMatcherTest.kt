package com.driezy.medlog.capability.ocr

import com.driezy.medlog.data.model.Drug
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrDrugMatcherTest {

    private val catalog = listOf(
        Drug(
            name = "阿司匹林",
            category = "血液和造血器官",
            aliases = listOf("拜阿司匹灵", "aspirin", "acetylsalicylic acid"),
            localizedNames = mapOf("en" to "Aspirin", "ja" to "アスピリン", "ko" to "아스피린"),
            isSuggestionStarter = true,
        ),
        Drug(
            name = "阿莫西林",
            category = "系统用抗感染药",
            aliases = listOf("amoxicillin", "阿莫仙"),
            localizedNames = mapOf("en" to "Amoxicillin", "ja" to "アモキシシリン", "ko" to "아목시실린"),
        ),
        Drug(
            name = "洛索洛芬",
            category = "肌肉-骨骼系统",
            aliases = listOf("loxoprofen", "乐松", "ロキソニン"),
        ),
        Drug(
            name = "对乙酰氨基酚",
            category = "神经系统",
            aliases = listOf("tylenol", "泰诺", "타이레놀", "acetaminophen"),
            localizedNames = mapOf("en" to "Acetaminophen", "ja" to "アセトアミノフェン", "ko" to "아세트아미노펜"),
        ),
        Drug(
            name = "连花清瘟胶囊",
            category = "内科清热剂",
            isTcm = true,
        ),
    )

    @Test
    fun `matches canonical medication from noisy chinese english japanese and korean box text`() {
        assertEquals(
            "阿司匹林",
            matchDrugsFromOcrTexts(listOf("拜阿司匹灵 肠溶片 100mg×30片 OTC"), catalog, "zh").first().name,
        )
        assertEquals(
            "阿莫西林",
            matchDrugsFromOcrTexts(listOf("AMOXICILLIN CAPSULES 500mg Rx"), catalog, "en").first().name,
        )
        assertEquals(
            "洛索洛芬",
            matchDrugsFromOcrTexts(listOf("ロキソニンS 12錠"), catalog, "ja").first().name,
        )
        assertEquals(
            "对乙酰氨基酚",
            matchDrugsFromOcrTexts(listOf("타이레놀정 500mg"), catalog, "ko").first().name,
        )
    }

    @Test
    fun `matches tcm box text when present and rejects irrelevant packaging blurbs`() {
        assertEquals(
            "连花清瘟胶囊",
            matchDrugsFromOcrTexts(listOf("连花清瘟胶囊 0.35g*24粒"), catalog, "zh").first().name,
        )
        assertTrue(
            matchDrugsFromOcrTexts(listOf("生产日期 2026-01", "批准文号 国药准字H12345678"), catalog, "zh").isEmpty(),
        )
    }
}
