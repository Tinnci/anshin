package com.driezy.medlog.ui.util

import com.driezy.medlog.data.local.DrugCategoriesFile
import com.driezy.medlog.data.local.DrugCategoryNode
import com.driezy.medlog.data.local.DrugTaxonomy
import org.junit.Assert.assertEquals
import org.junit.Test

class DrugCategoryLabelsTest {
    private val taxonomy = DrugTaxonomy(
        DrugCategoriesFile(
            schemaVersion = 2,
            taxonomyId = "test",
            western = listOf(
                DrugCategoryNode(
                    name = "心血管系统",
                    labels = mapOf(
                        "en" to "Cardiovascular system",
                        "ja" to "循環器系",
                        "ko" to "심혈관계",
                    ),
                ),
            ),
            tcm = listOf(
                DrugCategoryNode(
                    name = "内科清热剂",
                    labels = mapOf(
                        "en" to "Heat-clearing formulas",
                        "ja" to "清熱剤",
                        "ko" to "청열제",
                    ),
                ),
            ),
        ),
    )

    @Test
    fun canonicalCategoryKeyMapsLocalizedCatalogCategoryBackToCanonicalKey() {
        val labelsZh = DrugCategoryLabels(taxonomy, language = "zh")
        val labelsJa = DrugCategoryLabels(taxonomy, language = "ja")

        val key = labelsZh.canonicalCategoryKey(
            category = "Cardiovascular system",
            fullPath = "心血管系统 > 抗高血压药 > 钙通道阻断药",
            isTcm = false,
        )
        assertEquals("心血管系统", key)
        assertEquals(
            "循環器系",
            labelsJa.labelForMedication(
                category = "Cardiovascular system",
                fullPath = "心血管系统 > 抗高血压药 > 钙通道阻断药",
                isTcm = false,
            ),
        )
    }

    @Test
    fun canonicalCategoryKeyPreservesUserCustomCategory() {
        val labels = DrugCategoryLabels(taxonomy, language = "en")

        val key = labels.canonicalCategoryKey(
            category = "Mom's BP pill",
            fullPath = "心血管系统 > 抗高血压药",
            isTcm = false,
        )
        assertEquals("Mom's BP pill", key)
        assertEquals(
            "Mom's BP pill",
            labels.labelForMedication(
                category = "Mom's BP pill",
                fullPath = "心血管系统 > 抗高血压药",
                isTcm = false,
            ),
        )
    }

    @Test
    fun canonicalCategoryKeyHandlesBlankCategoryUsingFullPath() {
        val labels = DrugCategoryLabels(taxonomy, language = "en")

        assertEquals(
            "内科清热剂",
            labels.canonicalCategoryKey(
                category = "",
                fullPath = "内科清热剂 > 清热解毒 > 双黄连合剂",
                isTcm = true,
            ),
        )
    }
}
