package com.driezy.medlog.interaction

import com.driezy.medlog.data.model.InteractionSeverity
import com.driezy.medlog.data.model.Medication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 纯 JVM 单元测试：[InteractionRuleEngine]
 *
 * 覆盖：空列表、单药、已知 HIGH/MODERATE/LOW 配伍禁忌、顺序无关性、
 * 多对药品的多结果排序，以及无交叉时空结果。
 */
class InteractionRuleEngineTest {

    private lateinit var engine: InteractionRuleEngine

    @Before
    fun setup() {
        engine = InteractionRuleEngine(DrugAliasNormalizer())
    }

    // ─── 边界情况 ────────────────────────────────────────────────────────────

    @Test
    fun `empty list returns no interactions`() {
        assertTrue(engine.check(emptyList()).isEmpty())
    }

    @Test
    fun `single medication returns no interactions`() {
        val meds = listOf(med("华法林片"))
        assertTrue(engine.check(meds).isEmpty())
    }

    @Test
    fun `two completely unrelated meds return no interactions`() {
        // 维生素C + 钙片 — 两者均无规则匹配
        val meds = listOf(med("维生素C"), med("碳酸钙D3片"))
        assertTrue(engine.check(meds).isEmpty())
    }

    // ─── HIGH 相互作用 ───────────────────────────────────────────────────────

    @Test
    fun `warfarin + aspirin produces HIGH interaction`() {
        val meds = listOf(med("华法林"), med("阿司匹林"))
        val results = engine.check(meds)
        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `interaction is order-independent for warfarin and aspirin`() {
        val forward = engine.check(listOf(med("华法林"), med("阿司匹林")))
        val reversed = engine.check(listOf(med("阿司匹林"), med("华法林")))
        assertEquals(forward.size, reversed.size)
        assertEquals(forward.first().severity, reversed.first().severity)
    }

    @Test
    fun `MAOI + SSRI produces HIGH interaction`() {
        // 司来吉兰是 MAOI; 氟西汀 (fluoxetine) 是 SSRI
        val meds = listOf(med("司来吉兰"), med("氟西汀"))
        val results = engine.check(meds)
        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `metronidazole + alcohol produces HIGH interaction`() {
        val meds = listOf(med("甲硝唑"), med("酒精"))
        val results = engine.check(meds)
        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `warfarin + azithromycin produces HIGH interaction`() {
        // 阿奇霉素 (azithromycin) 抑制华法林代谢 → HIGH
        val meds = listOf(med("华法林"), med("阿奇霉素"))
        val results = engine.check(meds)
        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    // ─── MODERATE / LOW 相互作用 ─────────────────────────────────────────────

    @Test
    fun `clopidogrel + omeprazole produces MODERATE interaction`() {
        // 氯吡格雷 + 奥美拉唑 — PPI 降低氯吡格雷活化 → MODERATE
        val meds = listOf(med("氯吡格雷"), med("奥美拉唑"))
        val results = engine.check(meds)
        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.MODERATE, results.first().severity)
    }

    @Test
    fun `aspirin + ibuprofen produces LOW interaction`() {
        val meds = listOf(med("阿司匹林"), med("布洛芬"))
        val results = engine.check(meds)
        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.LOW, results.first().severity)
    }

    @Test
    fun `nitrate + sildenafil produces HIGH interaction`() {
        val results = engine.check(listOf(med("硝酸甘油"), med("西地那非")))

        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `linezolid + ssri produces HIGH interaction`() {
        val results = engine.check(listOf(med("利奈唑胺"), med("舍曲林")))

        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `allopurinol + azathioprine produces HIGH interaction`() {
        val results = engine.check(listOf(med("别嘌醇"), med("硫唑嘌呤")))

        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `ciprofloxacin + theophylline produces MODERATE interaction`() {
        val results = engine.check(listOf(med("环丙沙星"), med("茶碱")))

        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.MODERATE, results.first().severity)
    }

    // ─── 多药品、排序 ────────────────────────────────────────────────────────

    @Test
    fun `three meds with two interactions return two results`() {
        // 华法林+阿司匹林 → HIGH ; 氯吡格雷+奥美拉唑 → MODERATE
        val meds = listOf(med("华法林"), med("阿司匹林"), med("氯吡格雷"), med("奥美拉唑"))
        val results = engine.check(meds)
        // 至少 2 条（华法林 + 阿司匹林 / 氯吡格雷 + 奥美拉唑）
        assertTrue("Expected at least 2 results, got ${results.size}", results.size >= 2)
    }

    @Test
    fun `results are sorted HIGH severity first`() {
        // 混入一个 HIGH (warfarin+aspirin) 和一个 MODERATE (clopidogrel+omeprazole)
        val meds = listOf(med("华法林"), med("阿司匹林"), med("氯吡格雷"), med("奥美拉唑"))
        val results = engine.check(meds)
        assertTrue(results.size >= 2)
        // 第一个应为 HIGH
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `duplicate pairs are deduplicated`() {
        // 同样的药方被检测两次不应产生重复结果
        val meds = listOf(med("华法林"), med("阿司匹林"))
        val results = engine.check(meds)
        assertEquals(1, results.size)
    }

    @Test
    fun `drugA and drugB names are set correctly in result`() {
        val meds = listOf(med("华法林"), med("阿司匹林"))
        val result = engine.check(meds).first()
        // 华法林 匹配 groupA, 阿司匹林 匹配 groupB
        assertEquals("华法林", result.drugA)
        assertEquals("阿司匹林", result.drugB)
    }

    @Test
    fun `reviewed aliases trigger interactions for manually entered brand and chemical names`() {
        val aliasAwareEngine = InteractionRuleEngine(
            aliasNormalizer = DrugAliasNormalizer(
                mapOf(
                    "拜阿司匹灵" to "阿司匹林",
                    "acetylsalicylic acid" to "阿司匹林",
                    "advil" to "布洛芬",
                ),
            ),
        )

        val results = aliasAwareEngine.check(listOf(med("华法林"), med("拜阿司匹灵")))

        assertTrue(results.isNotEmpty())
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
        assertEquals("华法林", results.first().drugA)
        assertEquals("拜阿司匹灵", results.first().drugB)
    }

    // ─── 假阳性回归测试（基于分层抽样与全量规则审计） ────────────────────────────

    @Test
    fun `amlodipine and tacrolimus do not trigger calcium chelation false positives`() {
        val amlodipine = med(
            "氨氯地平",
            fullPath = "心血管系统 > 钙通道阻断药 > 主要对血管产生影响的选择性钙通道阻断药 > 二氢吡啶衍生物 > 氨氯地平",
        )
        val tacrolimus = med("他克莫司", fullPath = "抗肿瘤药和免疫机能调节药 > 免疫抑制剂 > 钙调磷酸酶抑制剂 > 他克莫司")
        val levofloxacin = med("左氧氟沙星")
        val levothyroxine = med("左甲状腺素")

        assertTrue(engine.check(listOf(amlodipine, levofloxacin)).isEmpty())
        assertTrue(engine.check(listOf(amlodipine, levothyroxine)).isEmpty())
        assertTrue(engine.check(listOf(tacrolimus, levofloxacin)).isEmpty())
    }

    @Test
    fun `clopidogrel does not warn on pantoprazole lansoprazole or sucralfate`() {
        val clopidogrel = med("氯吡格雷")
        val pantoprazole = med("泮托拉唑", fullPath = "消化道及代谢 > 治疗与胃酸分泌相关疾病的药物 > 质子泵抑制药 > 泮托拉唑")
        val lansoprazole = med("兰索拉唑", fullPath = "消化道及代谢 > 治疗与胃酸分泌相关疾病的药物 > 质子泵抑制药 > 兰索拉唑")
        val sucralfate = med("硫糖铝", fullPath = "消化道及代谢 > 治疗与胃酸分泌相关疾病的药物 > 硫糖铝")

        assertTrue(engine.check(listOf(clopidogrel, pantoprazole)).isEmpty())
        assertTrue(engine.check(listOf(clopidogrel, lansoprazole)).isEmpty())
        assertTrue(engine.check(listOf(clopidogrel, sucralfate)).isEmpty())
    }

    @Test
    fun `non-opioid analgesics non-metformin antidiabetics and iron chelators avoid broad false positives`() {
        val acetaminophen = med("对乙酰氨基酚", fullPath = "神经系统 > 镇痛药 > 其它解热镇痛药 > 对乙酰氨基酚")
        val diazepam = med("地西泮")
        val gliquidone = med("格列喹酮", fullPath = "消化道及代谢 > 糖尿病用药 > 格列喹酮")
        val iohexol = med("碘海醇")
        val deferoxamine = med("去铁胺", fullPath = "杂类 > 其它各种治疗用药品 > 去铁胺")
        val omeprazole = med("奥美拉唑")
        val amiodarone = med("胺碘酮")
        val ibuprofen = med("布洛芬", fullPath = "心血管系统 > 心脏病治疗药 > 其它心脏病用药 > 布洛芬")

        assertTrue(engine.check(listOf(acetaminophen, diazepam)).isEmpty())
        assertTrue(engine.check(listOf(gliquidone, iohexol)).isEmpty())
        assertTrue(engine.check(listOf(deferoxamine, omeprazole)).isEmpty())
        assertTrue(engine.check(listOf(amiodarone, ibuprofen)).isEmpty())
    }

    @Test
    fun `diagnostic kits are excluded from interaction matching`() {
        val ferritinKit = med("铁蛋白放免药盒")
        val tshKit = med("人血清促甲状腺激素免疫放射诊断试剂盒")
        assertTrue(engine.check(listOf(ferritinKit, med("奥美拉唑"))).isEmpty())
        assertTrue(engine.check(listOf(tshKit, med("碳酸钙"))).isEmpty())
        assertTrue(engine.check(listOf(med("普鲁卡因/泛酸钙"), med("左氧氟沙星"))).isEmpty())
        assertTrue(engine.check(listOf(med("氨基比林/咖啡因/甘油磷酸钙"), med("左氧氟沙星"))).isEmpty())
    }

    @Test
    fun `hidden western ingredients in TCM combos trigger interaction and duplicate warnings`() {
        val xiaokeWan = engine.check(listOf(med("消渴丸"), med("氟康唑")))
        assertEquals(1, xiaokeWan.size)
        assertEquals(InteractionSeverity.MODERATE, xiaokeWan.first().severity)

        val licoriceOpioid = engine.check(listOf(med("复方甘草片"), med("地西泮")))
        assertEquals(1, licoriceOpioid.size)
        assertEquals(InteractionSeverity.HIGH, licoriceOpioid.first().severity)

        val duplicateApap = engine.check(listOf(med("维C银翘片"), med("对乙酰氨基酚")))
        assertEquals(1, duplicateApap.size)
        assertEquals(InteractionSeverity.MODERATE, duplicateApap.first().severity)
        assertTrue(duplicateApap.first().description.contains("对乙酰氨基酚"))

        // 同一药名不应误报为重复含对乙酰氨基酚
        assertTrue(engine.check(listOf(med("对乙酰氨基酚"), med("对乙酰氨基酚"))).isEmpty())
    }

    @Test
    fun `canonicalDrugName preserves interaction detection across custom or localized display names`() {
        val customLabelAspirin = Medication(
            name = "My Morning Heart Pill",
            dose = 1.0,
            doseUnit = "tab",
            canonicalDrugName = "阿司匹林",
        )
        val warfarin = med("Blood Thinner").copy(canonicalDrugName = "华法林")

        val results = engine.check(listOf(warfarin, customLabelAspirin))
        assertEquals(1, results.size)
        assertEquals(InteractionSeverity.HIGH, results.first().severity)
    }

    @Test
    fun `interaction rule source forbids banned single-char and broad keywords`() {
        val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .first { java.io.File(it, "settings.gradle.kts").exists() }
        val ruleFile = java.io.File(root, "app/src/main/java/com/driezy/medlog/interaction/InteractionRuleEngine.kt")
        val src = ruleFile.readText()
        val rulesBlock = src.substringAfter("private val MINERAL_CHELATORS").substringBefore("@Singleton")
        val bannedLiterals = listOf(
            "\"钙\"",
            "\"铁\"",
            "\"镁\"",
            "\"铝\"",
            "\"泛酸钙\"",
            "\"治疗与胃酸分泌相关\"",
            "\"心脏病治疗\"",
            "\"糖尿病用药\"",
            "\"降糖\"",
            "\"镇痛药\"",
            "\"甲状腺\"",
        )
        for (literal in bannedLiterals) {
            assertTrue(
                "Banned broad keyword $literal found in InteractionRuleEngine rules!",
                !rulesBlock.contains(literal),
            )
        }
    }

    // ─── 辅助函数 ────────────────────────────────────────────────────────────

    /** 创建仅含 name 字段的最简 [Medication]（其余字段使用默认值）。 */
    private fun med(name: String, fullPath: String = "", category: String = "") =
        Medication(name = name, dose = 1.0, doseUnit = "片", fullPath = fullPath, category = category)
}
