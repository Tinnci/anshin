package com.driezy.medlog.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.driezy.medlog.R
import com.driezy.medlog.capability.ai.CloudAiEndpointPreset
import com.driezy.medlog.data.repository.CloudAiProvider
import com.driezy.medlog.data.repository.OpenAiCompatibleCloudAuthMode
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing

private val CloudAiProvider.needsCustomEndpoint: Boolean
    get() = this != CloudAiProvider.GEMINI

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CloudAiSettingsPanel(
    uiState: SettingsUiState,
    onProviderChange: (CloudAiProvider) -> Unit,
    onModelSave: (String) -> Unit,
    onMimoBaseUrlSave: (String) -> Unit,
    onAnthropicBaseUrlSave: (String) -> Unit,
    onOpenAiBaseUrlSave: (String) -> Unit,
    onOpenAiAuthModeChange: (OpenAiCompatibleCloudAuthMode) -> Unit,
    onOpenAiProviderNameSave: (String) -> Unit,
    onEndpointPresetSelect: (CloudAiEndpointPreset) -> Unit,
    onRefreshModels: () -> Unit,
    onImageAnalysisChange: (Boolean) -> Unit,
    onHealthInsightsChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onApiKeySave: (String) -> Unit,
    onApiKeyImport: (String) -> Unit,
    onApiKeyScan: () -> Unit,
    onApiKeyClear: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    var showProviderDetails by rememberSaveable(uiState.cloudAiProvider) {
        mutableStateOf(
            uiState.cloudAiProvider == CloudAiProvider.OPENAI_COMPATIBLE &&
                uiState.openAiCompatibleBaseUrl.isBlank(),
        )
    }
    val showConfiguredControls = uiState.cloudAiProviderHasApiKey

    LaunchedEffect(uiState.cloudAiModelDiscoveryConnected, showConfiguredControls) {
        if (showConfiguredControls && uiState.cloudAiModelDiscoveryConnected == false) {
            showProviderDetails = true
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Medium),
    ) {
        // 卡片 1：服务商、API Key 与可选自定义端点
        SettingsCard(
            title = stringResource(R.string.settings_ai_connection_section_title),
            subtitle = stringResource(R.string.settings_ai_connection_section_desc),
            icon = MedLogIcons.Tune,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Medium)) {
                CloudAiProviderSection(
                    uiState = uiState,
                    onProviderChange = onProviderChange,
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
                ApiKeyManagementSection(
                    uiState = uiState,
                    onApiKeySave = onApiKeySave,
                    onApiKeyImport = onApiKeyImport,
                    onApiKeyScan = onApiKeyScan,
                    onApiKeyClear = onApiKeyClear,
                )
                AnimatedVisibility(
                    visible = uiState.cloudAiProvider.needsCustomEndpoint,
                    enter = expandVertically(motionScheme.defaultSpatialSpec()) +
                        fadeIn(motionScheme.defaultEffectsSpec()),
                    exit = shrinkVertically(motionScheme.fastSpatialSpec()) +
                        fadeOut(motionScheme.fastEffectsSpec()),
                ) {
                    Column {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
                        ProviderDetailsDisclosureRow(
                            expanded = showProviderDetails,
                            onClick = { showProviderDetails = !showProviderDetails },
                        )
                        AnimatedVisibility(
                            visible = showProviderDetails,
                            enter = expandVertically(motionScheme.defaultSpatialSpec()) +
                                fadeIn(motionScheme.defaultEffectsSpec()),
                            exit = shrinkVertically(motionScheme.fastSpatialSpec()) +
                                fadeOut(motionScheme.fastEffectsSpec()),
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = MedLogSpacing.Large)
                                    .padding(bottom = MedLogSpacing.Medium),
                            ) {
                                EndpointConfigSection(
                                    uiState = uiState,
                                    onMimoBaseUrlSave = onMimoBaseUrlSave,
                                    onAnthropicBaseUrlSave = onAnthropicBaseUrlSave,
                                    onOpenAiBaseUrlSave = onOpenAiBaseUrlSave,
                                    onOpenAiAuthModeChange = onOpenAiAuthModeChange,
                                    onOpenAiProviderNameSave = onOpenAiProviderNameSave,
                                    onEndpointPresetSelect = onEndpointPresetSelect,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 卡片 2：模型查询、排序与选择
        AnimatedVisibility(
            visible = showConfiguredControls,
            enter = expandVertically(motionScheme.defaultSpatialSpec()) +
                fadeIn(motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(motionScheme.fastSpatialSpec()) +
                fadeOut(motionScheme.fastEffectsSpec()),
        ) {
            SettingsCard(
                title = stringResource(R.string.settings_ai_model_section_title),
                subtitle = stringResource(R.string.settings_ai_model_section_desc),
                icon = MedLogIcons.AutoAwesome,
            ) {
                CloudAiModelSection(
                    uiState = uiState,
                    onModelSave = onModelSave,
                    onRefreshModels = onRefreshModels,
                )
            }
        }

        // 卡片 3：功能开关与 7 天使用统计
        AnimatedVisibility(
            visible = showConfiguredControls,
            enter = expandVertically(motionScheme.defaultSpatialSpec()) +
                fadeIn(motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(motionScheme.fastSpatialSpec()) +
                fadeOut(motionScheme.fastEffectsSpec()),
        ) {
            SettingsCard(
                title = stringResource(R.string.settings_ai_features_section_title),
                icon = MedLogIcons.Settings,
            ) {
                CloudAiFeatureToggles(
                    uiState = uiState,
                    onImageAnalysisChange = onImageAnalysisChange,
                    onHealthInsightsChange = onHealthInsightsChange,
                    onWifiOnlyChange = onWifiOnlyChange,
                )
                Column(
                    modifier = Modifier
                        .padding(horizontal = MedLogSpacing.Large)
                        .padding(top = MedLogSpacing.Small, bottom = MedLogSpacing.Medium),
                ) {
                    CloudAiUsageSummaryCard(summary = uiState.aiUsageSummary)
                }
            }
        }
    }
}

@Composable
private fun ProviderDetailsDisclosureRow(expanded: Boolean, onClick: () -> Unit) {
    ListItem(
        content = { Text(stringResource(R.string.settings_ai_provider_details_title)) },
        supportingContent = { Text(stringResource(R.string.settings_ai_provider_details_desc)) },
        leadingContent = {
            MedLogIcon(
                MedLogIcons.Tune,
                contentDescription = null,
            )
        },
        trailingContent = {
            MedLogIcon(
                if (expanded) MedLogIcons.ExpandLess else MedLogIcons.ExpandMore,
                contentDescription = null,
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                role = Role.Button,
                onClick = onClick,
            ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun CloudAiFeatureToggles(
    uiState: SettingsUiState,
    onImageAnalysisChange: (Boolean) -> Unit,
    onHealthInsightsChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
) {
    val imageAnalysisSupported = uiState.cloudAiSupportsImageInput
    SettingsSwitchRow(
        title = stringResource(R.string.settings_ai_image_title),
        subtitle = stringResource(
            if (imageAnalysisSupported) {
                R.string.settings_ai_image_subtitle
            } else {
                R.string.settings_ai_image_unsupported_subtitle
            },
        ),
        checked = uiState.cloudAiImageAnalysisEnabled && imageAnalysisSupported,
        onCheckedChange = { enabled ->
            if (imageAnalysisSupported) {
                onImageAnalysisChange(enabled)
            }
        },
        icon = MedLogIcons.DocumentScanner,
        enabled = imageAnalysisSupported,
    )
    HorizontalDivider()
    SettingsSwitchRow(
        title = stringResource(R.string.settings_ai_insights_title),
        subtitle = stringResource(R.string.settings_ai_insights_subtitle),
        checked = uiState.cloudAiHealthInsightsEnabled,
        onCheckedChange = onHealthInsightsChange,
        icon = MedLogIcons.AutoAwesome,
    )
    HorizontalDivider()
    SettingsSwitchRow(
        title = stringResource(R.string.settings_ai_wifi_only_title),
        subtitle = stringResource(R.string.settings_ai_wifi_only_subtitle),
        checked = uiState.cloudAiWifiOnly,
        onCheckedChange = onWifiOnlyChange,
        icon = MedLogIcons.CloudUpload,
    )
}
