package com.driezy.medlog.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ApiKeyManagementSection(
    uiState: SettingsUiState,
    onApiKeySave: (String) -> Unit,
    onApiKeyImport: (String) -> Unit,
    onApiKeyScan: () -> Unit,
    onApiKeyClear: () -> Unit,
) {
    var apiKeyDraft by rememberSaveable(uiState.cloudAiProvider) { mutableStateOf("") }
    var apiKeyImportDraft by rememberSaveable { mutableStateOf("") }
    var showKeyEditor by rememberSaveable(uiState.cloudAiProvider, uiState.cloudAiProviderHasApiKey) {
        mutableStateOf(!uiState.cloudAiProviderHasApiKey)
    }
    var showPasteImport by rememberSaveable { mutableStateOf(false) }
    val apiKeyImportPresentation = CloudAiApiKeyImportPresentation.from(apiKeyImportDraft)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MedLogSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
    ) {
        ApiKeyStatusHeader(
            uiState = uiState,
            showKeyEditor = showKeyEditor,
            onToggleEditor = { showKeyEditor = !showKeyEditor },
            onApiKeyClear = onApiKeyClear,
        )

        AnimatedVisibility(visible = showKeyEditor) {
            Column(verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
                ManualApiKeyInput(
                    draft = apiKeyDraft,
                    onDraftChange = { apiKeyDraft = it },
                    onSave = {
                        onApiKeySave(apiKeyDraft)
                        apiKeyDraft = ""
                        showKeyEditor = false
                    },
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
                    verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
                ) {
                    OutlinedButton(onClick = onApiKeyScan) {
                        MedLogIcon(
                            MedLogIcons.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(MedLogSpacing.Tiny))
                        Text(stringResource(R.string.settings_ai_api_key_import_scan))
                    }
                    TextButton(onClick = { showPasteImport = !showPasteImport }) {
                        Text(stringResource(R.string.settings_ai_api_key_paste_toggle))
                    }
                }
                AnimatedVisibility(visible = showPasteImport) {
                    ApiKeyImportInput(
                        draft = apiKeyImportDraft,
                        presentation = apiKeyImportPresentation,
                        onDraftChange = { apiKeyImportDraft = it },
                        onImport = {
                            onApiKeyImport(apiKeyImportDraft)
                            apiKeyImportDraft = ""
                            showPasteImport = false
                            showKeyEditor = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ApiKeyStatusHeader(
    uiState: SettingsUiState,
    showKeyEditor: Boolean,
    onToggleEditor: () -> Unit,
    onApiKeyClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.settings_ai_api_key_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (uiState.cloudAiProviderHasApiKey) {
                    stringResource(R.string.settings_ai_api_key_configured, uiState.cloudAiProvider.providerName)
                } else {
                    stringResource(R.string.settings_ai_api_key_missing, uiState.cloudAiProvider.providerName)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (uiState.cloudAiProviderHasApiKey) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (uiState.cloudAiProviderHasApiKey) {
            Row(horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny)) {
                TextButton(onClick = onToggleEditor) {
                    Text(
                        stringResource(
                            if (showKeyEditor) R.string.common_collapse else R.string.settings_ai_api_key_replace,
                        ),
                    )
                }
                TextButton(onClick = onApiKeyClear) {
                    Text(stringResource(R.string.settings_ai_api_key_clear))
                }
            }
        }
    }
}

@Composable
private fun ManualApiKeyInput(draft: String, onDraftChange: (String) -> Unit, onSave: () -> Unit) {
    OutlinedTextField(
        value = draft,
        onValueChange = onDraftChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.settings_ai_api_key_label)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        supportingText = { Text(stringResource(R.string.settings_ai_api_key_storage_hint)) },
        trailingIcon = {
            TextButton(
                onClick = onSave,
                enabled = draft.isNotBlank(),
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
    )
}

@Composable
private fun ApiKeyImportInput(
    draft: String,
    presentation: CloudAiApiKeyImportPresentation,
    onDraftChange: (String) -> Unit,
    onImport: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            isError = presentation.visualState == CloudAiApiKeyImportVisualState.UNSUPPORTED,
            label = { Text(stringResource(R.string.settings_ai_api_key_import_label)) },
            supportingText = { ApiKeyImportSupportingText(presentation) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        )
        FilledTonalButton(
            onClick = onImport,
            enabled = presentation.canImport,
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(stringResource(R.string.settings_ai_api_key_import_save))
        }
    }
}

@Composable
private fun ApiKeyImportSupportingText(presentation: CloudAiApiKeyImportPresentation) {
    when (presentation.visualState) {
        CloudAiApiKeyImportVisualState.EMPTY -> Text(stringResource(R.string.settings_ai_api_key_import_hint))
        CloudAiApiKeyImportVisualState.UNSUPPORTED -> Text(
            text = stringResource(R.string.settings_ai_api_key_import_unsupported),
            color = MaterialTheme.colorScheme.error,
        )
        CloudAiApiKeyImportVisualState.READY -> {
            val providerName = presentation.providerName.orEmpty()
            val model = presentation.model
            Text(
                text = if (model.isNullOrBlank()) {
                    stringResource(R.string.settings_ai_api_key_import_preview, providerName)
                } else {
                    stringResource(R.string.settings_ai_api_key_import_preview_with_model, providerName, model)
                },
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
