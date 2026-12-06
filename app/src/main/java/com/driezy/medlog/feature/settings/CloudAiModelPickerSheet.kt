package com.driezy.medlog.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.capability.ai.CloudAiDiscoveredModel
import com.driezy.medlog.capability.ai.CloudAiModelSortOrder
import com.driezy.medlog.capability.ai.filterAndSortCloudModels
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudAiModelPickerSheet(
    models: List<CloudAiDiscoveredModel>,
    selectedModelId: String,
    isRefreshing: Boolean,
    sortOrder: CloudAiModelSortOrder,
    onSortOrderChange: (CloudAiModelSortOrder) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var visionOnly by rememberSaveable { mutableStateOf(false) }

    val orderedModels = remember(models, searchQuery, visionOnly, sortOrder, selectedModelId) {
        filterAndSortCloudModels(
            models = models,
            query = searchQuery,
            visionOnly = visionOnly,
            sortOrder = sortOrder,
            selectedModelId = selectedModelId,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MedLogSpacing.Large)
                .padding(bottom = MedLogSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
        ) {
            ModelPickerHeader(
                totalCount = orderedModels.size,
                isRefreshing = isRefreshing,
                onRefreshModels = onRefreshModels,
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_ai_model_search_label)) },
                leadingIcon = {
                    MedLogIcon(MedLogIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            MedLogIcon(
                                MedLogIcons.Close,
                                contentDescription = stringResource(R.string.settings_ai_endpoint_search_clear),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
            )

            ModelSortAndFilterRow(
                sortOrder = sortOrder,
                visionOnly = visionOnly,
                onSortOrderChange = onSortOrderChange,
                onVisionOnlyChange = { visionOnly = it },
            )

            if (orderedModels.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_ai_model_empty_filtered),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = MedLogSpacing.Large),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    contentPadding = PaddingValues(vertical = MedLogSpacing.Tiny),
                    verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
                ) {
                    items(orderedModels, key = { it.id }) { model ->
                        ModelPickerRowCard(
                            model = model,
                            selected = model.id == selectedModelId,
                            onClick = {
                                onSelectModel(model.id)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPickerHeader(totalCount: Int, isRefreshing: Boolean, onRefreshModels: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${stringResource(R.string.settings_ai_model_picker_title)} ($totalCount)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefreshModels, enabled = !isRefreshing) {
            if (isRefreshing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(R.string.settings_ai_models_fetch))
            }
        }
    }
}

@Composable
private fun ModelSortAndFilterRow(
    sortOrder: CloudAiModelSortOrder,
    visionOnly: Boolean,
    onSortOrderChange: (CloudAiModelSortOrder) -> Unit,
    onVisionOnlyChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = visionOnly,
            onClick = { onVisionOnlyChange(!visionOnly) },
            label = { Text(stringResource(R.string.settings_ai_model_filter_vision_only)) },
        )
        CloudAiModelSortOrder.entries.forEach { order ->
            FilterChip(
                selected = sortOrder == order,
                onClick = { onSortOrderChange(order) },
                label = { Text(stringResource(order.labelRes())) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelPickerRowCard(model: CloudAiDiscoveredModel, selected: Boolean, onClick: () -> Unit) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        null
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        border = border,
    ) {
        Column(
            modifier = Modifier.padding(MedLogSpacing.Medium),
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    MedLogIcon(
                        MedLogIcons.CheckCircle,
                        contentDescription = stringResource(R.string.settings_ai_endpoint_selected),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (model.displayName != model.id) {
                Text(
                    text = model.id,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
            ) {
                ModelCapabilityTags(model)
                model.contextWindow?.let { ctx ->
                    Text(
                        text = stringResource(R.string.settings_ai_model_context_window, ctx.formatTokenCount()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            model.description?.takeIf { it.isNotBlank() }?.let { desc ->
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun CloudAiModelSortOrder.labelRes(): Int = when (this) {
    CloudAiModelSortOrder.RECOMMENDED -> R.string.settings_ai_model_sort_recommended
    CloudAiModelSortOrder.NAME_ASC -> R.string.settings_ai_model_sort_name_asc
    CloudAiModelSortOrder.NAME_DESC -> R.string.settings_ai_model_sort_name_desc
    CloudAiModelSortOrder.CONTEXT_DESC -> R.string.settings_ai_model_sort_context
    CloudAiModelSortOrder.VISION_FIRST -> R.string.settings_ai_model_sort_vision
}
