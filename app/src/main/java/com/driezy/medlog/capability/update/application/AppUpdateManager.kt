package com.driezy.medlog.capability.update.application

import android.content.Intent
import com.driezy.medlog.capability.update.model.AppUpdateDownloadState
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.capability.update.model.AppUpdateState
import com.driezy.medlog.data.repository.UpdatePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppUpdateManager @Inject constructor(
    private val checkAppUpdateUseCase: CheckAppUpdateUseCase,
    private val updatePreferences: UpdatePreferences,
    private val apkDownloader: ApkUpdateDownloader,
    private val clock: Clock,
) {
    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private val _downloadState = MutableStateFlow<AppUpdateDownloadState>(AppUpdateDownloadState.Idle)
    val downloadState: StateFlow<AppUpdateDownloadState> = _downloadState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    suspend fun checkForUpdates(isUserInitiated: Boolean = true): AppUpdateState {
        _updateState.value = AppUpdateState.Checking
        _downloadState.value = AppUpdateDownloadState.Idle
        val channel = updatePreferences.update.first().updateChannel
        val result = checkAppUpdateUseCase(channel = channel)
        val newState = result.fold(
            onSuccess = { info: AppUpdateInfo ->
                val checkedAt = clock.millis()
                updatePreferences.updateLastUpdateCheckTime(checkedAt)
                if (info.isUpdateAvailable) {
                    if (isUserInitiated) {
                        _showUpdateDialog.value = true
                    }
                    AppUpdateState.UpdateAvailable(info)
                } else {
                    AppUpdateState.UpToDate(info.currentVersion, checkedAt = checkedAt)
                }
            },
            onFailure = { error ->
                AppUpdateState.Error(error.localizedMessage ?: "Check update failed")
            },
        )
        _updateState.value = newState
        return newState
    }

    suspend fun checkSilentlyIfDue() {
        val prefState = updatePreferences.update.first()
        if (!prefState.autoCheckUpdates) return
        val lastCheck = prefState.lastUpdateCheckTime
        val now = clock.millis()
        if (now - lastCheck < 24 * 60 * 60 * 1000L) return

        val result = checkAppUpdateUseCase(channel = prefState.updateChannel)
        result.onSuccess { info ->
            updatePreferences.updateLastUpdateCheckTime(now)
            if (info.isUpdateAvailable) {
                _updateState.value = AppUpdateState.UpdateAvailable(info)
                _showUpdateDialog.value = true
            }
        }
    }

    suspend fun downloadUpdate(updateInfo: AppUpdateInfo): Result<File> {
        if (_downloadState.value is AppUpdateDownloadState.Downloading ||
            _downloadState.value is AppUpdateDownloadState.Verifying
        ) {
            return Result.failure(IllegalStateException("Update download already in progress."))
        }
        _downloadState.value = AppUpdateDownloadState.Downloading(0L, updateInfo.fileSize)
        val result = apkDownloader.downloadAndVerify(
            updateInfo = updateInfo,
            onProgress = { downloaded, total ->
                _downloadState.value = AppUpdateDownloadState.Downloading(downloaded, total)
            },
            onVerifying = {
                _downloadState.value = AppUpdateDownloadState.Verifying
            },
        )
        result.fold(
            onSuccess = { file ->
                _downloadState.value = AppUpdateDownloadState.ReadyToInstall(file.absolutePath)
            },
            onFailure = { error ->
                _downloadState.value = AppUpdateDownloadState.Failed(
                    error.localizedMessage ?: "Download failed",
                )
            },
        )
        return result
    }

    fun createInstallIntent(apkFile: File): Intent = apkDownloader.createInstallIntent(apkFile)

    fun resetUpdateState() {
        _updateState.value = AppUpdateState.Idle
        _downloadState.value = AppUpdateDownloadState.Idle
        _showUpdateDialog.value = false
    }

    fun openUpdateDialog() {
        if (_updateState.value is AppUpdateState.UpdateAvailable) {
            _showUpdateDialog.value = true
        }
    }

    fun dismissUpdateDialog() {
        _showUpdateDialog.value = false
        if (_downloadState.value !is AppUpdateDownloadState.Downloading &&
            _downloadState.value !is AppUpdateDownloadState.Verifying
        ) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
    }
}
