package com.driezy.medlog.capability.update.application

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class UpdateDownloadCancelReceiver : BroadcastReceiver() {

    @Inject
    lateinit var appUpdateManager: AppUpdateManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_CANCEL_DOWNLOAD) {
            appUpdateManager.cancelDownload()
        }
    }

    companion object {
        const val ACTION_CANCEL_DOWNLOAD = "com.driezy.medlog.action.CANCEL_UPDATE_DOWNLOAD"
    }
}
