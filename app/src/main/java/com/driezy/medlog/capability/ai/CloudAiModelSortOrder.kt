package com.driezy.medlog.capability.ai

/** User-selectable ordering modes for discovered Cloud AI models. */
enum class CloudAiModelSortOrder {
    /** Recommended: selected model first, then image+JSON capable, larger context, alphabetical. */
    RECOMMENDED,

    /** Alphabetical A → Z by display name / ID. */
    NAME_ASC,

    /** Reverse alphabetical Z → A by display name / ID. */
    NAME_DESC,

    /** Largest context window first, falling back to A → Z. */
    CONTEXT_DESC,

    /** Image-input (vision) models first, then A → Z. */
    VISION_FIRST,
}

/**
 * Pure, deterministic filter + sort pipeline for discovered Cloud AI models (SSOT for UI and tests).
 */
fun filterAndSortCloudModels(
    models: List<CloudAiDiscoveredModel>,
    query: String = "",
    visionOnly: Boolean = false,
    sortOrder: CloudAiModelSortOrder = CloudAiModelSortOrder.RECOMMENDED,
    selectedModelId: String = "",
): List<CloudAiDiscoveredModel> {
    val trimmedQuery = query.trim().lowercase()
    val filtered = models.filter { model ->
        val matchesVision = !visionOnly || model.supportsImageInput
        val matchesQuery = trimmedQuery.isEmpty() ||
            model.id.lowercase().contains(trimmedQuery) ||
            model.displayName.lowercase().contains(trimmedQuery) ||
            model.description?.lowercase()?.contains(trimmedQuery) == true
        matchesVision && matchesQuery
    }

    val comparator: Comparator<CloudAiDiscoveredModel> = when (sortOrder) {
        CloudAiModelSortOrder.RECOMMENDED -> compareByDescending<CloudAiDiscoveredModel> {
            selectedModelId.isNotBlank() && it.id == selectedModelId
        }
            .thenByDescending { it.supportsImageInput }
            .thenByDescending { it.supportsJsonInstruction }
            .thenByDescending { it.supportsText }
            .thenByDescending { it.contextWindow ?: -1L }
            .thenBy { it.displayName.lowercase() }
            .thenBy { it.id.lowercase() }

        CloudAiModelSortOrder.NAME_ASC -> compareBy<CloudAiDiscoveredModel> { it.displayName.lowercase() }
            .thenBy { it.id.lowercase() }

        CloudAiModelSortOrder.NAME_DESC -> compareByDescending<CloudAiDiscoveredModel> { it.displayName.lowercase() }
            .thenByDescending { it.id.lowercase() }

        CloudAiModelSortOrder.CONTEXT_DESC -> compareByDescending<CloudAiDiscoveredModel> { it.contextWindow ?: -1L }
            .thenBy { it.displayName.lowercase() }
            .thenBy { it.id.lowercase() }

        CloudAiModelSortOrder.VISION_FIRST -> compareByDescending<CloudAiDiscoveredModel> { it.supportsImageInput }
            .thenByDescending { it.supportsJsonInstruction }
            .thenBy { it.displayName.lowercase() }
            .thenBy { it.id.lowercase() }
    }

    return filtered.sortedWith(comparator)
}
