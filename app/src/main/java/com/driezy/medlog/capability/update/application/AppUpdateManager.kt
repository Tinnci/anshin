package com.driezy.medlog.capability.update.application

import android.content.Intent
import com.driezy.medlog.capability.update.model.AppUpdateDownloadState
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.capability.update.model.AppUpdateState
import com.driezy.medlog.data.repository.UpdatePreferences
import com.driezy.medlog.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppUpdateManager @Inject constructor(
    private val checkAppUpdateUseCase: CheckAppUpdateUseCase,
    private val updatePreferences: UpdatePreferences,
    private val apkDownloader: ApkUpdateDownloader,
    private val notifier: UpdateDownloadNotifier,
    private val clock: Clock,
    @param:ApplicationScope private val appScope: CoroutineScope,
) {
    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private val _downloadState = MutableStateFlow<AppUpdateDownloadState>(AppUpdateDownloadState.Idle)
    val downloadState: StateFlow<AppUpdateDownloadState> = _downloadState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private val _installEvents = Channel<String>(Channel.BUFFERED)
    val installEvents: Flow<String> = _installEvents.receiveAsFlow()

    @Volatile
    private var downloadJob: Job? = null

    suspend fun checkForUpdates(isUserInitiated: Boolean = true): AppUpdateState {
        _updateState.value = AppUpdateState.Checking
        if (!isDownloadBusy()) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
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
        if (now - lastCheck < CHECK_INTERVAL_MS) return

        val result = checkAppUpdateUseCase(channel = prefState.updateChannel)
        result.onSuccess { info ->
            updatePreferences.updateLastUpdateCheckTime(now)
            if (info.isUpdateAvailable) {
                _updateState.value = AppUpdateState.UpdateAvailable(info)
                _showUpdateDialog.value = true
            }
        }
    }

    /**
     * Starts an application-scoped APK download so progress survives dialog dismissal
     * and Activity recreation.
     */
    fun startDownload(updateInfo: AppUpdateInfo) {
        if (isDownloadBusy()) return
        val job = appScope.launch {
            runDownload(updateInfo)
        }
        downloadJob = job
        job.invokeOnCompletion {
            if (downloadJob === job) {
                downloadJob = null
            }
        }
    }

    suspend fun downloadUpdate(updateInfo: AppUpdateInfo): Result<File> {
        if (isDownloadBusy()) {
            return Result.failure(IllegalStateException("Update download already in progress."))
        }
        return runDownload(updateInfo)
    }

    private suspend fun runDownload(updateInfo: AppUpdateInfo): Result<File> {
        val version = updateInfo.latestVersion
        _downloadState.value = AppUpdateDownloadState.Downloading(
            downloadedBytes = 0L,
            totalBytes = updateInfo.fileSize,
            bytesPerSecond = 0L,
            etaSeconds = null,
        )
        notifier.showDownloading(
            version = version,
            downloadedBytes = 0L,
            totalBytes = updateInfo.fileSize,
            bytesPerSecond = 0L,
            etaSeconds = null,
            force = true,
        )

        return try {
            val result = apkDownloader.downloadAndVerify(
                updateInfo = updateInfo,
                onProgress = { progress ->
                    _downloadState.value = AppUpdateDownloadState.Downloading(
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = progress.totalBytes,
                        bytesPerSecond = progress.bytesPerSecond,
                        etaSeconds = progress.etaSeconds,
                    )
                    notifier.showDownloading(
                        version = version,
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = progress.totalBytes,
                        bytesPerSecond = progress.bytesPerSecond,
                        etaSeconds = progress.etaSeconds,
                    )
                },
                onVerifying = {
                    _downloadState.value = AppUpdateDownloadState.Verifying
                    notifier.showVerifying(version)
                },
            )
            result.fold(
                onSuccess = { file ->
                    _downloadState.value = AppUpdateDownloadState.ReadyToInstall(file.absolutePath)
                    notifier.showReadyToInstall(version, file)
                    _installEvents.trySend(file.absolutePath)
                },
                onFailure = { error ->
                    val message = error.localizedMessage ?: "Download failed"
                    _downloadState.value = AppUpdateDownloadState.Failed(message)
                    notifier.showFailed(version, message)
                },
            )
            result
        } catch (ce: CancellationException) {
            _downloadState.value = AppUpdateDownloadState.Idle
            notifier.cancel()
            throw ce
        }
    }

    fun cancelDownload() {
        val activeJob = downloadJob
        downloadJob = null
        activeJob?.cancel()
        if (_downloadState.value is AppUpdateDownloadState.Downloading ||
            _downloadState.value is AppUpdateDownloadState.Verifying
        ) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
        notifier.cancel()
    }

    fun canRequestPackageInstalls(): Boolean = apkDownloader.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent = apkDownloader.createUnknownSourcesSettingsIntent()

    fun createInstallIntent(apkFile: File): Intent = apkDownloader.createInstallIntent(apkFile)

    fun resetUpdateState() {
        cancelDownload()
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
        if (!isDownloadBusy() && _downloadState.value !is AppUpdateDownloadState.ReadyToInstall) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
    }

    private fun isDownloadBusy(): Boolean = _downloadState.value is AppUpdateDownloadState.Downloading ||
        _downloadState.value is AppUpdateDownloadState.Verifying

    companion object {
        private const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    }
}
