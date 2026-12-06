package com.driezy.medlog.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.capability.ai.CloudAiDiscoveredModel
import com.driezy.medlog.capability.ai.CloudAiModelSortOrder
import com.driezy.medlog.capability.ai.filterAndSortCloudModels
import com.driezy.medlog.data.repository.CloudAiProvider
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing

private const val INLINE_PREVIEW_MODEL_LIMIT = 3

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudAiProviderSection(uiState: SettingsUiState, onProviderChange: (CloudAiProvider) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MedLogSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
    ) {
        Text(
            text = stringResource(R.string.settings_ai_provider_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
        ) {
            CloudAiProvider.entries.forEach { provider ->
                FilterChip(
                    selected = uiState.cloudAiProvider == provider,
                    onClick = { onProviderChange(provider) },
                    label = { Text(provider.providerName) },
                    leadingIcon = if (provider in uiState.cloudAiAvailableProviders) {
                        {
                            MedLogIcon(
                                MedLogIcons.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
internal fun CloudAiModelSection(
    uiState: SettingsUiState,
    onModelSave: (String) -> Unit,
    onRefreshModels: () -> Unit,
) {
    var modelDraft by rememberSaveable(uiState.cloudAiProvider, uiState.cloudAiModel) {
        mutableStateOf(uiState.cloudAiModel)
    }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var showCustomInput by rememberSaveable { mutableStateOf(false) }
    var sortOrderName by rememberSaveable { mutableStateOf(CloudAiModelSortOrder.RECOMMENDED.name) }
    val sortOrder = remember(sortOrderName) {
        runCatching { CloudAiModelSortOrder.valueOf(sortOrderName) }.getOrDefault(CloudAiModelSortOrder.RECOMMENDED)
    }
    val canCheckModels = uiState.cloudAiProviderHasApiKey
    val discovered = uiState.cloudAiDiscoveredModels
    val activeModel = uiState.cloudAiModel.ifBlank { uiState.cloudAiProvider.defaultModel }
    val activeDiscovered = remember(discovered, activeModel) { discovered.firstOrNull { it.id == activeModel } }
    val previewModels = remember(discovered, sortOrder, activeModel) {
        filterAndSortCloudModels(
            models = discovered,
            sortOrder = sortOrder,
            selectedModelId = activeModel,
        ).take(INLINE_PREVIEW_MODEL_LIMIT)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MedLogSpacing.Large)
            .padding(bottom = MedLogSpacing.Medium),
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Medium),
    ) {
        ActiveModelSummaryBanner(
            activeModelId = activeModel,
            discoveredModel = activeDiscovered,
        )

        ModelActionButtonsRow(
            discoveredCount = discovered.size,
            canCheckModels = canCheckModels,
            isFetching = uiState.cloudAiModelDiscoveryInProgress,
            onRefreshModels = onRefreshModels,
            onOpenPicker = { showModelPicker = true },
        )

        ModelDiscoveryStatusText(uiState = uiState, canCheckModels = canCheckModels)

        if (previewModels.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
                previewModels.forEach { model ->
                    ModelPickerRowCard(
                        model = model,
                        selected = model.id == activeModel,
                        onClick = {
                            modelDraft = model.id
                            onModelSave(model.id)
                        },
                    )
                }
            }
        }

        CustomModelDisclosure(
            expanded = showCustomInput,
            modelDraft = modelDraft,
            defaultModel = uiState.cloudAiProvider.defaultModel,
            onToggle = { showCustomInput = !showCustomInput },
            onDraftChange = { modelDraft = it },
            onSave = {
                onModelSave(modelDraft.trim())
                showCustomInput = false
            },
        )
    }

    if (showModelPicker) {
        CloudAiModelPickerSheet(
            models = discovered,
            selectedModelId = activeModel,
            isRefreshing = uiState.cloudAiModelDiscoveryInProgress,
            sortOrder = sortOrder,
            onSortOrderChange = { sortOrderName = it.name },
            onRefreshModels = onRefreshModels,
            onSelectModel = { modelId ->
                modelDraft = modelId
                onModelSave(modelId)
            },
            onDismiss = { showModelPicker = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveModelSummaryBanner(activeModelId: String, discoveredModel: CloudAiDiscoveredModel?) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(MedLogSpacing.Medium),
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
        ) {
            Text(
                text = stringResource(R.string.settings_ai_model_active_label),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = discoveredModel?.displayName ?: activeModelId,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (discoveredModel != null && discoveredModel.displayName != discoveredModel.id) {
                Text(
                    text = discoveredModel.id,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (discoveredModel != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
                    verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
                ) {
                    ModelCapabilityTags(discoveredModel)
                    discoveredModel.contextWindow?.let { ctx ->
                        Text(
                            text = stringResource(R.string.settings_ai_model_context_window, ctx.formatTokenCount()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelActionButtonsRow(
    discoveredCount: Int,
    canCheckModels: Boolean,
    isFetching: Boolean,
    onRefreshModels: () -> Unit,
    onOpenPicker: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = onRefreshModels,
            enabled = canCheckModels && !isFetching,
        ) {
            if (isFetching) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(R.string.settings_ai_models_fetch))
            }
        }
        if (discoveredCount > 0) {
            OutlinedButton(
                onClick = onOpenPicker,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.settings_ai_model_browse_all, discoveredCount),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ModelDiscoveryStatusText(uiState: SettingsUiState, canCheckModels: Boolean) {
    val connected = uiState.cloudAiModelDiscoveryConnected
    Text(
        text = when {
            !canCheckModels -> stringResource(R.string.settings_ai_models_key_required)
            uiState.cloudAiModelDiscoveryInProgress -> stringResource(R.string.settings_ai_models_fetching)
            connected == true && uiState.cloudAiDiscoveredModels.isNotEmpty() ->
                pluralStringResource(
                    R.plurals.settings_ai_models_connected,
                    uiState.cloudAiDiscoveredModels.size,
                    uiState.cloudAiDiscoveredModels.size,
                )
            connected == true -> stringResource(R.string.settings_ai_models_empty)
            connected == false -> stringResource(
                R.string.settings_ai_models_failed,
                uiState.cloudAiModelDiscoveryError.orEmpty(),
            )
            else -> stringResource(R.string.settings_ai_models_not_checked)
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (connected == false) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun CustomModelDisclosure(
    expanded: Boolean,
    modelDraft: String,
    defaultModel: String,
    onToggle: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
        TextButton(onClick = onToggle) {
            MedLogIcon(
                icon = if (expanded) MedLogIcons.ExpandLess else MedLogIcons.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.settings_ai_model_custom_toggle),
                modifier = Modifier.padding(start = MedLogSpacing.Tiny),
            )
        }
        AnimatedVisibility(visible = expanded) {
            OutlinedTextField(
                value = modelDraft,
                onValueChange = onDraftChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_ai_model_label)) },
                supportingText = {
                    Text(stringResource(R.string.settings_ai_model_hint, defaultModel))
                },
                trailingIcon = {
                    TextButton(onClick = onSave) {
                        Text(stringResource(R.string.common_save))
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCapabilityTags(model: CloudAiDiscoveredModel) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
    ) {
        if (model.supportsText) {
            ModelCapabilityTag(text = stringResource(R.string.settings_ai_model_capability_text))
        }
        if (model.supportsImageInput) {
            ModelCapabilityTag(text = stringResource(R.string.settings_ai_model_capability_image))
        }
        if (model.supportsJsonInstruction) {
            ModelCapabilityTag(text = stringResource(R.string.settings_ai_model_capability_json))
        }
        if (!model.supportsText && !model.supportsImageInput) {
            ModelCapabilityTag(text = stringResource(R.string.settings_ai_model_capability_other))
        }
    }
}

@Composable
private fun ModelCapabilityTag(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = MedLogSpacing.Small, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

internal fun Long.formatTokenCount(): String = toString()
    .reversed()
    .chunked(3)
    .joinToString(",")
    .reversed()
