package com.driezy.medlog.capability.update.model

import com.driezy.medlog.data.repository.UpdateChannel

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val isUpdateAvailable: Boolean,
    val releaseName: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val publishedAt: String,
    val downloadUrl: String?,
    val downloadFileName: String?,
    val fileSize: Long,
    val sha256SumsUrl: String? = null,
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val isPrerelease: Boolean = false,
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val version: String, val checkedAt: Long = System.currentTimeMillis()) : AppUpdateState
    data class UpdateAvailable(val updateInfo: AppUpdateInfo) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

sealed interface AppUpdateDownloadState {
    data object Idle : AppUpdateDownloadState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long = 0L,
        val etaSeconds: Long? = null,
    ) : AppUpdateDownloadState {
        val progress: Float?
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }
    data object Verifying : AppUpdateDownloadState
    data class ReadyToInstall(val apkPath: String) : AppUpdateDownloadState
    data class Failed(val message: String) : AppUpdateDownloadState
}
