package com.driezy.medlog.capability.update.model

import androidx.annotation.StringRes
import com.driezy.medlog.R

@StringRes
fun UpdateErrorReason.toStringRes(): Int = when (this) {
    UpdateErrorReason.CHECK_FAILED -> R.string.settings_check_update_failed
    UpdateErrorReason.NO_APK_ASSET -> R.string.update_error_no_apk_asset
    UpdateErrorReason.MISSING_CHECKSUM -> R.string.update_error_missing_checksum
    UpdateErrorReason.CHECKSUM_FETCH_FAILED -> R.string.update_error_checksum_fetch_failed
    UpdateErrorReason.CHECKSUM_MISMATCH -> R.string.update_error_checksum_mismatch
    UpdateErrorReason.APK_CORRUPTED -> R.string.update_error_apk_corrupted
    UpdateErrorReason.PACKAGE_NAME_MISMATCH -> R.string.update_error_package_mismatch
    UpdateErrorReason.SIGNATURE_MISSING -> R.string.update_error_signature_missing
    UpdateErrorReason.SIGNATURE_MISMATCH -> R.string.update_error_signature_mismatch
    UpdateErrorReason.NETWORK_FAILED -> R.string.update_error_network_failed
    UpdateErrorReason.DOWNLOAD_ALREADY_RUNNING -> R.string.update_error_already_running
    UpdateErrorReason.DOWNLOAD_FAILED -> R.string.update_error_download_failed
}
