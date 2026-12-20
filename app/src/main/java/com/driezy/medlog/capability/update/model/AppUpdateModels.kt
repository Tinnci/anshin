package com.driezy.medlog.capability.update.model

import com.driezy.medlog.data.repository.UpdateChannel
import java.io.IOException

enum class UpdateErrorReason {
    CHECK_FAILED,
    NO_APK_ASSET,
    MISSING_CHECKSUM,
    CHECKSUM_FETCH_FAILED,
    CHECKSUM_MISMATCH,
    APK_CORRUPTED,
    PACKAGE_NAME_MISMATCH,
    SIGNATURE_MISSING,
    SIGNATURE_MISMATCH,
    NETWORK_FAILED,
    DOWNLOAD_ALREADY_RUNNING,
    DOWNLOAD_FAILED,
}

class NoApkAssetException(message: String) : IOException(message)

interface HasUpdateErrorReason {
    val reason: UpdateErrorReason
}

fun classifyUpdateError(error: Throwable, isCheck: Boolean = false): UpdateErrorReason = when {
    error is HasUpdateErrorReason -> error.reason
    error is NoApkAssetException -> UpdateErrorReason.NO_APK_ASSET
    error is IllegalStateException -> UpdateErrorReason.DOWNLOAD_ALREADY_RUNNING
    error is IOException -> UpdateErrorReason.NETWORK_FAILED
    isCheck -> UpdateErrorReason.CHECK_FAILED
    else -> UpdateErrorReason.DOWNLOAD_FAILED
}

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
    val manifestUrl: String? = null,
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val isPrerelease: Boolean = false,
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val version: String, val checkedAt: Long = System.currentTimeMillis()) : AppUpdateState
    data class UpdateAvailable(val updateInfo: AppUpdateInfo) : AppUpdateState
    data class Error(val message: String, val reason: UpdateErrorReason = UpdateErrorReason.CHECK_FAILED) :
        AppUpdateState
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
    data class Failed(val reason: UpdateErrorReason, val message: String = "") : AppUpdateDownloadState
}
