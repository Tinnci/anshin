package com.driezy.medlog.capability.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class CloudAiModelOrderingTest {

    private val sampleModels = listOf(
        CloudAiDiscoveredModel(
            id = "deepseek-chat",
            displayName = "DeepSeek Chat",
            supportsText = true,
            supportsImageInput = false,
            supportsJsonInstruction = true,
            contextWindow = 64_000,
            description = "Fast text reasoning model",
        ),
        CloudAiDiscoveredModel(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            supportsText = true,
            supportsImageInput = true,
            supportsJsonInstruction = true,
            contextWindow = 1_000_000,
            description = "Multimodal fast model",
        ),
        CloudAiDiscoveredModel(
            id = "claude-sonnet-4",
            displayName = "Claude Sonnet 4",
            supportsText = true,
            supportsImageInput = true,
            supportsJsonInstruction = true,
            contextWindow = 200_000,
            description = "Balanced vision and coding",
        ),
        CloudAiDiscoveredModel(
            id = "gpt-4o-mini",
            displayName = "GPT-4o Mini",
            supportsText = true,
            supportsImageInput = true,
            supportsJsonInstruction = false,
            contextWindow = 128_000,
        ),
    )

    @Test
    fun `recommended order pins selected model then prefers vision, json, and larger context`() {
        val ordered = filterAndSortCloudModels(
            models = sampleModels,
            sortOrder = CloudAiModelSortOrder.RECOMMENDED,
            selectedModelId = "deepseek-chat",
        )
        assertEquals(
            listOf("deepseek-chat", "gemini-2.5-flash", "claude-sonnet-4", "gpt-4o-mini"),
            ordered.map { it.id },
        )
    }

    @Test
    fun `name ascending and descending sort alphabetically by display name`() {
        val asc = filterAndSortCloudModels(sampleModels, sortOrder = CloudAiModelSortOrder.NAME_ASC)
        assertEquals(
            listOf("claude-sonnet-4", "deepseek-chat", "gemini-2.5-flash", "gpt-4o-mini"),
            asc.map { it.id },
        )

        val desc = filterAndSortCloudModels(sampleModels, sortOrder = CloudAiModelSortOrder.NAME_DESC)
        assertEquals(
            listOf("gpt-4o-mini", "gemini-2.5-flash", "deepseek-chat", "claude-sonnet-4"),
            desc.map { it.id },
        )
    }

    @Test
    fun `context descending orders by largest context window first`() {
        val ordered = filterAndSortCloudModels(sampleModels, sortOrder = CloudAiModelSortOrder.CONTEXT_DESC)
        assertEquals(
            listOf("gemini-2.5-flash", "claude-sonnet-4", "gpt-4o-mini", "deepseek-chat"),
            ordered.map { it.id },
        )
    }

    @Test
    fun `search query and visionOnly filter compose cleanly`() {
        val visionOnly = filterAndSortCloudModels(
            models = sampleModels,
            visionOnly = true,
            sortOrder = CloudAiModelSortOrder.NAME_ASC,
        )
        assertEquals(listOf("claude-sonnet-4", "gemini-2.5-flash", "gpt-4o-mini"), visionOnly.map { it.id })

        val searched = filterAndSortCloudModels(
            models = sampleModels,
            query = "multimodal",
            sortOrder = CloudAiModelSortOrder.NAME_ASC,
        )
        assertEquals(listOf("gemini-2.5-flash"), searched.map { it.id })
    }
}
