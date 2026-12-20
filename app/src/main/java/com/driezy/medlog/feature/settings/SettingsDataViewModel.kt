package com.driezy.medlog.feature.settings

import androidx.lifecycle.viewModelScope
import com.driezy.medlog.capability.update.application.AppUpdateManager
import com.driezy.medlog.capability.update.model.AppUpdateState
import com.driezy.medlog.data.repository.OnboardingPreferences
import com.driezy.medlog.data.repository.UpdateChannel
import com.driezy.medlog.data.repository.UpdatePreferences
import com.driezy.medlog.feature.settings.application.BackupRestoreUseCase
import com.driezy.medlog.ui.BaseViewModel
import com.driezy.medlog.util.AppLog
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class SettingsDataViewModel @Inject constructor(
    private val backupRestore: BackupRestoreUseCase,
    private val onboardingPreferences: OnboardingPreferences,
    private val updatePreferences: UpdatePreferences,
    private val appUpdateManager: AppUpdateManager,
) : BaseViewModel() {
    private val _inProgress = MutableStateFlow(false)
    val inProgress = _inProgress.asStateFlow()

    private val effectChannel = Channel<SettingsUiEffect>(Channel.BUFFERED)
    val effects = effectChannel.receiveAsFlow()

    val updateState = appUpdateManager.updateState
    val showUpdateDialog = appUpdateManager.showUpdateDialog
    val autoCheckUpdates = updatePreferences.update
        .map { it.autoCheckUpdates }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
    val updateChannel = updatePreferences.update
        .map { it.updateChannel }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UpdateChannel.STABLE)

    fun onAction(action: SettingsUiAction) {
        if (action !is SettingsUiAction.Data) return
        when (action) {
            is SettingsUiAction.Backup -> backup(action)
            is SettingsUiAction.Restore -> restore(action)
            SettingsUiAction.ResetWelcome -> safeLaunch { onboardingPreferences.updateHasSeenWelcome(false) }
            SettingsUiAction.ReplayGuidedTour -> safeLaunch { onboardingPreferences.updateHasSeenGuidedTour(false) }
        }
    }

    fun checkForUpdates() {
        safeLaunch {
            val result = appUpdateManager.checkForUpdates(isUserInitiated = true)
            if (result is AppUpdateState.UpToDate) {
                effectChannel.send(
                    SettingsUiEffect.Message(SettingsUiMessage.AlreadyUpToDate(result.version)),
                )
            } else if (result is AppUpdateState.Error) {
                effectChannel.send(
                    SettingsUiEffect.Message(SettingsUiMessage.ErrorDetail(result.message)),
                )
            }
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        safeLaunch {
            updatePreferences.updateAutoCheckUpdates(enabled)
        }
    }

    fun setUpdateChannel(channel: UpdateChannel) {
        safeLaunch {
            updatePreferences.updateChannel(channel)
            appUpdateManager.resetUpdateState()
        }
    }

    fun openUpdateDialog() {
        appUpdateManager.openUpdateDialog()
    }

    fun dismissUpdateDialog() {
        appUpdateManager.dismissUpdateDialog()
    }

    fun openWhatsNew() {
        appUpdateManager.openWhatsNewManual()
    }

    private fun backup(action: SettingsUiAction.Backup) {
        safeLaunch {
            _inProgress.value = true
            try {
                runCatching { backupRestore.backup(action.uri) }
                    .onSuccess {
                        effectChannel.send(SettingsUiEffect.Message(SettingsUiMessage.BackupSucceeded))
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        AppLog.e("SettingsDataVM", "Backup failed", error)
                        effectChannel.send(
                            SettingsUiEffect.Message(SettingsUiMessage.ErrorDetail(error.localizedMessage)),
                        )
                    }
            } finally {
                _inProgress.value = false
            }
        }
    }

    private fun restore(action: SettingsUiAction.Restore) {
        safeLaunch {
            _inProgress.value = true
            try {
                runCatching { backupRestore.restore(action.uri) }
                    .onSuccess {
                        effectChannel.send(SettingsUiEffect.RestartApplication)
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        AppLog.e("SettingsDataVM", "Restore failed", error)
                        val message = if (error is IllegalArgumentException) {
                            SettingsUiMessage.InvalidBackupFile
                        } else {
                            SettingsUiMessage.ErrorDetail(error.localizedMessage)
                        }
                        effectChannel.send(SettingsUiEffect.Message(message))
                    }
            } finally {
                _inProgress.value = false
            }
        }
    }
}
