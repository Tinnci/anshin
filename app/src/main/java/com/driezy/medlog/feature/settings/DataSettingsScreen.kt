package com.driezy.medlog.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun DataSettingsScreen(
    onBack: () -> Unit,
    onNavigateToWelcome: () -> Unit = {},
    viewModel: SettingsDataViewModel = hiltViewModel(),
) {
    val inProgress by viewModel.inProgress.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val showUpdateDialog by viewModel.showUpdateDialog.collectAsStateWithLifecycle()
    val autoCheckUpdates by viewModel.autoCheckUpdates.collectAsStateWithLifecycle()
    val updateChannel by viewModel.updateChannel.collectAsStateWithLifecycle()

    SettingsScaffold(
        mode = SettingsScreenMode.DATA,
        onBack = onBack,
        onNavigateToWelcome = onNavigateToWelcome,
        uiState = SettingsUiState(),
        onAction = viewModel::onAction,
        dataInProgress = inProgress,
        dataEffects = viewModel.effects,
        updateState = updateState,
        showUpdateDialog = showUpdateDialog,
        autoCheckUpdates = autoCheckUpdates,
        updateChannel = updateChannel,
        onCheckForUpdates = viewModel::checkForUpdates,
        onToggleAutoCheckUpdates = viewModel::setAutoCheckUpdates,
        onSelectUpdateChannel = viewModel::setUpdateChannel,
        onOpenUpdateDialog = viewModel::openUpdateDialog,
        onDismissUpdateDialog = viewModel::dismissUpdateDialog,
        onOpenWhatsNew = viewModel::openWhatsNew,
    )
}
