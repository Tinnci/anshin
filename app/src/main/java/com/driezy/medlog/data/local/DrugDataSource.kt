package com.driezy.medlog.data.local

import android.content.Context
import com.driezy.medlog.data.model.Drug
import com.driezy.medlog.util.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DrugDataSource @Inject constructor(@param:ApplicationContext private val context: Context) {
    suspend fun loadAllDrugs(): List<Drug> = withContext(Dispatchers.IO) {
        try {
            assembleDrugs(
                DrugCatalogAssets.catalog(context),
                DrugCatalogAssets.taxonomy(context),
                DrugCatalogAssets.names(context),
            )
        } catch (e: Exception) {
            AppLog.e("DrugDataSource", "Could not load the bundled drug catalog", e)
            emptyList()
        }
    }
}

internal fun assembleDrugs(
    catalog: DrugCatalogFile,
    taxonomy: DrugTaxonomy,
    names: Map<String, DrugNames>,
): List<Drug> = buildList {
    require(catalog.taxonomyId == taxonomy.id) { "Drug catalog and taxonomy snapshots do not match" }
    for (isTcm in listOf(false, true)) {
        val records = if (isTcm) catalog.tcm else catalog.western
        val categories = taxonomy.tree(isTcm)
        for ((name, record) in records) {
            val metadata = if (isTcm) null else names[name]
            val paths = record.categories.map { categories.path(it) + DRUG_PATH_SEPARATOR + name }
            val primaryPath = paths.first()
            add(
                Drug(
                    name = name,
                    category = primaryPath.substringBefore(DRUG_PATH_SEPARATOR),
                    fullPath = primaryPath,
                    allPaths = if (paths.size > 1) paths else emptyList(),
                    isTcm = isTcm,
                    initial = record.initial,
                    aliases = metadata?.aliases.orEmpty(),
                    semanticTags = if (isTcm) inferTcmSemanticTags(paths) else metadata?.tags.orEmpty(),
                    pinyinAbbr = metadata?.abbr.orEmpty(),
                    isCompound = name.contains('/') ||
                        name.startsWith("复方") ||
                        name.contains("复合"),
                    localizedNames = metadata?.localized.orEmpty(),
                    isSuggestionStarter = metadata?.starter == true,
                ),
            )
        }
    }
}.sortedWith(compareBy({ it.initial }, { it.name }))

private val TCM_SEMANTIC_TAG_RULES: List<Pair<List<String>, List<String>>> = listOf(
    listOf("解表", "祛暑", "清热解毒", "感冒") to listOf("感冒", "清热"),
    listOf("清热", "泻火", "解毒") to listOf("清热", "去火"),
    listOf("止咳", "化痰", "祛痰") to listOf("止咳", "化痰"),
    listOf("平喘") to listOf("平喘"),
    listOf("消导", "健胃", "消食", "理气和中") to listOf("健胃", "助消化"),
    listOf("安神", "养血宁心", "补益心脾", "疏肝解郁") to listOf("安神", "助眠"),
    listOf("活血", "化瘀", "通络") to listOf("活血", "化瘀"),
    listOf("止痛", "疗伤", "蠲痹", "祛风") to listOf("止痛", "祛风"),
    listOf("祛湿", "利湿", "清肝利胆") to listOf("祛湿"),
    listOf("补益", "益气", "养血", "滋阴", "助阳", "气血双补") to listOf("补益", "调理"),
    listOf("润下", "通腑", "泻下", "寒下") to listOf("通便"),
    listOf("固肠止泻", "止泻") to listOf("止泻"),
    listOf("明目", "眼科") to listOf("护眼", "明目"),
    listOf("咽喉", "利咽", "开音") to listOf("咽喉", "润喉"),
    listOf("鼻科", "通窍") to listOf("鼻炎", "通窍"),
    listOf("骨伤", "接骨", "补肾壮骨") to listOf("跌打", "骨伤"),
    listOf("妇科", "调经", "止带", "安胎") to listOf("妇科"),
    listOf("儿科") to listOf("儿科"),
    listOf("皮肤科", "止痒", "消痤") to listOf("皮肤", "止痒"),
    listOf("耳科", "聪耳") to listOf("耳科"),
    listOf("口腔科") to listOf("口腔"),
    listOf("止血", "消痔") to listOf("止血"),
    listOf("固肾涩精", "固脬缩尿", "固涩") to listOf("固涩"),
)

internal fun inferTcmSemanticTags(paths: List<String>): List<String> {
    if (paths.isEmpty()) return emptyList()
    val categoryText = paths.joinToString(" ") { it.substringBeforeLast(DRUG_PATH_SEPARATOR, "") }
    val tags = LinkedHashSet<String>()
    for ((triggers, labels) in TCM_SEMANTIC_TAG_RULES) {
        if (triggers.any { categoryText.contains(it) }) {
            tags.addAll(labels)
        }
    }
    return tags.toList()
}
