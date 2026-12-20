package com.driezy.medlog.capability.update.application

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.driezy.medlog.R
import com.driezy.medlog.capability.update.model.FormattedEta
import com.driezy.medlog.capability.update.model.UpdateErrorReason
import com.driezy.medlog.capability.update.model.decomposeEtaSeconds
import com.driezy.medlog.capability.update.model.formatDownloadSpeed
import com.driezy.medlog.capability.update.model.formatUpdateFileSize
import com.driezy.medlog.capability.update.model.toStringRes
import com.driezy.medlog.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UpdateDownloadNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val apkDownloader: ApkUpdateDownloader,
) {
    private val notificationManager: NotificationManagerCompat = NotificationManagerCompat.from(context)

    @Volatile
    private var lastProgressNotifyMs: Long = 0L

    @Volatile
    private var channelCreated: Boolean = false

    fun showDownloading(
        version: String,
        downloadedBytes: Long,
        totalBytes: Long,
        bytesPerSecond: Long,
        etaSeconds: Long?,
        force: Boolean = false,
    ) {
        if (!canPostNotifications()) return
        val now = SystemClock.elapsedRealtime()
        val isComplete = totalBytes > 0L && downloadedBytes >= totalBytes
        if (!force && !isComplete && now - lastProgressNotifyMs < NOTIFY_THROTTLE_MS) return
        lastProgressNotifyMs = now
        ensureChannel()

        val hasTotal = totalBytes > 0L
        val percent = if (hasTotal) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        val detailParts = buildList {
            if (hasTotal) {
                add("${formatUpdateFileSize(downloadedBytes)} / ${formatUpdateFileSize(totalBytes)}")
            }
            val speedText = formatDownloadSpeed(bytesPerSecond)
            if (speedText.isNotEmpty()) add(speedText)
            formatEtaText(etaSeconds)?.let { add(it) }
        }
        val contentText = if (detailParts.isNotEmpty()) {
            detailParts.joinToString(" · ")
        } else {
            context.getString(R.string.update_status_downloading)
        }

        val cancelIntent = Intent(context, UpdateDownloadCancelReceiver::class.java).apply {
            action = UpdateDownloadCancelReceiver.ACTION_CANCEL_DOWNLOAD
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_CANCEL,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_notif_downloading_title, version))
            .setContentText(contentText)
            .setProgress(100, percent, !hasTotal)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(0, context.getString(R.string.update_action_cancel), cancelPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        postSafely(notification)
    }

    fun showVerifying(version: String) {
        if (!canPostNotifications()) return
        ensureChannel()
        val notification = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_notif_downloading_title, version))
            .setContentText(context.getString(R.string.update_status_verifying))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        postSafely(notification)
    }

    fun showReadyToInstall(version: String, apkFile: File) {
        if (!canPostNotifications()) return
        ensureChannel()
        val tapIntent = if (apkDownloader.canRequestPackageInstalls()) {
            apkDownloader.createInstallIntent(apkFile)
        } else {
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_INSTALL,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_notif_ready_title, version))
            .setContentText(context.getString(R.string.update_notif_ready_desc))
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        postSafely(notification)
    }

    fun showFailed(version: String, reason: UpdateErrorReason) {
        if (!canPostNotifications()) return
        ensureChannel()
        val notification = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_notif_failed_title, version))
            .setContentText(context.getString(reason.toStringRes()))
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(openAppPendingIntent())
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        postSafely(notification)
    }

    fun cancel() {
        notificationManager.cancel(NOTIFICATION_ID_UPDATE)
        lastProgressNotifyMs = 0L
    }

    private fun formatEtaText(etaSeconds: Long?): String? = when (val eta = decomposeEtaSeconds(etaSeconds)) {
        null -> null
        is FormattedEta.Seconds -> context.getString(R.string.update_eta_seconds, eta.seconds)
        is FormattedEta.MinutesSeconds -> context.getString(
            R.string.update_eta_minutes_seconds,
            eta.minutes,
            eta.seconds,
        )
        is FormattedEta.HoursMinutes -> context.getString(
            R.string.update_eta_hours_minutes,
            eta.hours,
            eta.minutes,
        )
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        if (channelCreated) return
        val systemManager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_APP_UPDATES,
            context.getString(R.string.update_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.update_notif_channel_desc)
            setShowBadge(false)
        }
        systemManager.createNotificationChannel(channel)
        channelCreated = true
    }

    private fun canPostNotifications(): Boolean {
        if (!notificationManager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun postSafely(notification: android.app.Notification) {
        runCatching { notificationManager.notify(NOTIFICATION_ID_UPDATE, notification) }
    }

    companion object {
        const val CHANNEL_APP_UPDATES = "app_updates"
        private const val NOTIFICATION_ID_UPDATE = 4301
        private const val REQUEST_CODE_OPEN_APP = 4301
        private const val REQUEST_CODE_INSTALL = 4302
        private const val REQUEST_CODE_CANCEL = 4303
        private const val NOTIFY_THROTTLE_MS = 500L
    }
}
