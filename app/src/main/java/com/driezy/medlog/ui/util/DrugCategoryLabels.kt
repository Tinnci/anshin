package com.driezy.medlog.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.driezy.medlog.data.local.DRUG_PATH_SEPARATOR
import com.driezy.medlog.data.local.DrugCatalogAssets
import com.driezy.medlog.data.local.DrugTaxonomy

internal class DrugCategoryLabels(private val taxonomy: DrugTaxonomy?, private val language: String) {
    fun label(path: String, isTcm: Boolean? = null): String {
        val translated = if (isTcm == null) {
            taxonomy?.western?.label(path, language) ?: taxonomy?.tcm?.label(path, language)
        } else {
            taxonomy?.tree(isTcm)?.label(path, language)
        }
        return translated ?: path
    }

    /**
     * Resolves a stored medication category back to its canonical taxonomy key when it originated
     * from the drug catalog (even if previously saved in another UI language), while leaving
     * user-customized category strings intact.
     */
    fun canonicalCategoryKey(category: String, fullPath: String, isTcm: Boolean): String {
        val topFromPath = fullPath.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.substringBefore(DRUG_PATH_SEPARATOR)
            ?.trim()
            .orEmpty()
        val tree = taxonomy?.tree(isTcm)
        val trimmedCategory = category.trim()
        return when {
            topFromPath.isEmpty() || tree == null || !tree.contains(topFromPath) -> trimmedCategory
            trimmedCategory.isEmpty() || tree.matchesAnyLabel(topFromPath, trimmedCategory) -> topFromPath
            else -> trimmedCategory
        }
    }

    fun labelForMedication(category: String, fullPath: String, isTcm: Boolean): String {
        val key = canonicalCategoryKey(category, fullPath, isTcm)
        return label(key, isTcm)
    }

    fun matchesCategoryPath(path: String, isTcm: Boolean, query: String): Boolean {
        val tree = taxonomy?.tree(isTcm) ?: return false
        var node = path
        while (node.isNotEmpty()) {
            if (tree.label(node, language)?.contains(query, ignoreCase = true) == true) return true
            node = node.substringBeforeLast(DRUG_PATH_SEPARATOR, "")
        }
        return false
    }

    fun medicationPath(path: String, isTcm: Boolean): String {
        val parts = path.split(DRUG_PATH_SEPARATOR)
        val tree = taxonomy?.tree(isTcm) ?: return path
        if (parts.size < 2 || language == "zh" || !tree.contains(parts.first())) return path
        return parts.dropLast(1).indices.joinToString(DRUG_PATH_SEPARATOR) { index ->
            label(parts.take(index + 1).joinToString(DRUG_PATH_SEPARATOR), isTcm)
        } + DRUG_PATH_SEPARATOR + parts.last()
    }
}

@Composable
internal fun rememberDrugCategoryLabels(): DrugCategoryLabels {
    val context = LocalContext.current.applicationContext
    val language = medicationNameLanguage()
    val taxonomy = remember(context) { runCatching { DrugCatalogAssets.taxonomy(context) }.getOrNull() }
    return remember(taxonomy, language) { DrugCategoryLabels(taxonomy, language) }
}
