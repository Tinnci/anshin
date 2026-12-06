package com.driezy.medlog.capability.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import com.driezy.medlog.R
import com.driezy.medlog.data.repository.SettingsPreferences
import com.driezy.medlog.data.repository.ThemeMode
import com.driezy.medlog.data.repository.UserPreferencesRepository
import com.driezy.medlog.di.ApplicationScope
import com.driezy.medlog.ui.theme.MedLogDarkColorScheme
import com.driezy.medlog.ui.theme.MedLogLightColorScheme
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

const val CHANNEL_REMINDER = "med_reminder"
const val CHANNEL_LOW_STOCK = "low_stock"
const val CHANNEL_PROGRESS = "med_progress" // 持久性今日进度通知
const val CHANNEL_EARLY_REMINDER = "early_reminder" // 提前预告提醒
const val CHANNEL_FOLLOW_UP = "follow_up" // 漏服再提醒
private const val CHANNEL_BPX1_SYNC = "bpx1_background_sync" // BPX1 后台同步通知
private const val NOTIF_ID_PROGRESS = 9999
private const val NOTIF_ID_BPX1_SYNC = 4202
const val EXTRA_MED_ID = "med_id"
const val EXTRA_MED_NAME = "med_name"
const val EXTRA_TIME_INDEX = "time_index" // 提醒时间在列表中的索引
const val EXTRA_IS_EARLY = "is_early" // 是否为提前预告通知

// 漏服再提醒相关 extras
const val EXTRA_IS_FOLLOW_UP = "is_follow_up"
const val EXTRA_FOLLOW_UP_COUNT = "follow_up_count"
const val EXTRA_FOLLOW_UP_MAX_COUNT = "follow_up_max_count"
const val EXTRA_FOLLOW_UP_DELAY_MS = "follow_up_delay_ms"
const val EXTRA_SCHEDULED_MS = "scheduled_ms"

/** 提醒通知分组键 */
private const val GROUP_REMINDERS = "com.driezy.medlog.REMINDERS"

/** 打开主界面的 PendingIntent requestCode */
private const val REQUEST_OPEN_APP = 10001

/**
 * 通知显示器。
 *
 * **单一职责**：只负责创建、显示、取消通知消息。
 * 闹钟调度逻辑全部迁移到 [AlarmScheduler]。
 */
@Singleton
class NotificationHelper @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val prefsRepository: UserPreferencesRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Volatile
    private var cachedSettings = SettingsPreferences()

    /** 通知小图标着色：跟随用户主题设置，Android 12+ 优先使用系统动态色 primary。 */
    private val notificationColor: Int
        get() {
            val prefs = cachedSettings
            val darkTheme = when (prefs.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> {
                    val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    mode == Configuration.UI_MODE_NIGHT_YES
                }
            }
            return when {
                prefs.useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    context.getColor(
                        if (darkTheme) {
                            android.R.color.system_accent1_200
                        } else {
                            android.R.color.system_accent1_600
                        },
                    )
                }
                darkTheme -> MedLogDarkColorScheme.primary.toArgb()
                else -> MedLogLightColorScheme.primary.toArgb()
            }
        }

    /** 打开主界面的 PendingIntent */
    private val openAppPendingIntent: PendingIntent
        get() = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_APP,
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) ?: Intent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun NotificationCompat.Builder.asMedicationLiveUpdate(shortText: String) = this
        .setRequestPromotedOngoing(true)
        .setShortCriticalText(shortText)
        .setOngoing(true)
        .setOnlyAlertOnce(true)

    init {
        createChannels()
        scope.launch {
            prefsRepository.settingsFlow.collect { cachedSettings = it }
        }
    }

    private fun createChannels() {
        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDER,
            context.getString(R.string.reminder_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notif_ch_reminder_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 100, 250) // 双击模式
            enableLights(true)
            lightColor = notificationColor
        }
        val stockChannel = NotificationChannel(
            CHANNEL_LOW_STOCK,
            context.getString(R.string.low_stock_notification_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_ch_stock_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 150, 300) // 库存警告震动
        }
        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS,
            context.getString(R.string.notif_ch_progress_name),
            NotificationManager.IMPORTANCE_LOW, // 不打断用户操作
        ).apply {
            description = context.getString(R.string.notif_ch_progress_desc)
            setShowBadge(false)
        }
        val earlyChannel = NotificationChannel(
            CHANNEL_EARLY_REMINDER,
            context.getString(R.string.notif_ch_early_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_ch_early_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300) // 单次轻震
        }
        val followUpChannel = NotificationChannel(
            CHANNEL_FOLLOW_UP,
            context.getString(R.string.notif_ch_follow_up_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notif_ch_follow_up_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 150, 300, 150, 300) // 三连震第警示
        }
        val bpx1SyncChannel = NotificationChannel(
            CHANNEL_BPX1_SYNC,
            context.getString(R.string.bpx1_bg_sync_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        notificationManager.createNotificationChannels(
            listOf(reminderChannel, stockChannel, progressChannel, earlyChannel, followUpChannel, bpx1SyncChannel),
        )
    }
    // ─── 今日进度持久性通知（Live Activity 风格）─────────────────────────────

    /**
     * 显示/更新今日用药整体进度通知。
     * - taken == total 时自动取消固定状态，用户可手动关闭。
     * - total == 0 时移除通知。
     */
    fun showOrUpdateProgressNotification(taken: Int, total: Int, pendingNames: List<String>) {
        if (!notificationManager.areNotificationsEnabled()) return
        if (total == 0) {
            dismissProgressNotification()
            return
        }

        val allDone = taken == total
        val percent = (taken * 100) / total
        val title = if (allDone) {
            context.getString(R.string.notif_progress_done_title)
        } else {
            context.getString(R.string.notif_progress_title, taken, total)
        }
        val bigText = when {
            allDone -> context.getString(R.string.notif_progress_done_body)
            pendingNames.isNotEmpty() -> pendingNames.joinToString("、")
            else -> ""
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(title)
            .setSubText(context.getString(R.string.notif_progress_today))
            .apply {
                if (bigText.isNotEmpty()) setContentText(bigText)
                if (!allDone) {
                    setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText(context.getString(R.string.notif_progress_pending_prefix, bigText))
                            .setSummaryText(context.getString(R.string.notif_progress_percent_summary, percent)),
                    )
                }
            }
            .setProgress(total, taken, false)
            .setContentIntent(openAppPendingIntent)
            .setOnlyAlertOnce(true) // 更新进度时不再发出声音
            .setOngoing(!allDone) // 未完成时固定在通知栏
            .setAutoCancel(allDone)
            .setLocalOnly(true) // 进度通知仅显示在手机，不同步到可穿戴设备
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setTicker(
                if (allDone) {
                    context.getString(
                        R.string.notif_progress_ticker_done,
                    )
                } else {
                    context.getString(R.string.notif_progress_ticker_update)
                },
            )
            .build()

        notificationManager.notify(NOTIF_ID_PROGRESS, notification)
    }

    /** 删除今日进度通知 */
    fun dismissProgressNotification() {
        notificationManager.cancel(NOTIF_ID_PROGRESS)
    }
    // ─── 通知显示 ────────────────────────────────────────────

    fun showReminderNotification(
        medicationId: Long,
        medicationName: String,
        dose: String,
        timeIndex: Int = 0,
        scheduledTimeMs: Long,
    ) {
        if (!notificationManager.areNotificationsEnabled()) return
        val notificationId = (medicationId * 100 + timeIndex).toInt()
        val takenIntent = Intent(context, MedLogAlarmReceiver::class.java).apply {
            action = ACTION_REMINDER_TAKEN
            putExtra(EXTRA_MED_ID, medicationId)
            putExtra(EXTRA_MED_NAME, medicationName)
            putExtra(EXTRA_TIME_INDEX, timeIndex)
            putExtra(EXTRA_SCHEDULED_MS, scheduledTimeMs)
        }
        val skipIntent = Intent(context, MedLogAlarmReceiver::class.java).apply {
            action = ACTION_REMINDER_SKIP
            putExtra(EXTRA_MED_ID, medicationId)
            putExtra(EXTRA_MED_NAME, medicationName)
            putExtra(EXTRA_TIME_INDEX, timeIndex)
            putExtra(EXTRA_SCHEDULED_MS, scheduledTimeMs)
        }
        val takenPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 1,
            takenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val skipPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 2,
            skipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 锁屏公开版本：隐藏药品名称保护隐私
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(context.getString(R.string.notif_reminder_public_title))
            .setContentText(context.getString(R.string.notif_reminder_public_body))
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(context.getString(R.string.notif_reminder_title, medicationName))
            .setContentText(context.getString(R.string.notif_reminder_dose_label, dose))
            .setSubText(context.getString(R.string.notif_reminder_subtext))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.notif_reminder_big_text, dose, medicationName)),
            )
            .addAction(0, context.getString(R.string.medication_taken), takenPendingIntent)
            .addAction(0, context.getString(R.string.notif_action_skip), skipPendingIntent)
            .setContentIntent(openAppPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setGroup(GROUP_REMINDERS)
            .setAutoCancel(false)
            .setTimeoutAfter(2 * 60 * 60 * 1000L) // 2小时后自动清除
            .setTicker(context.getString(R.string.notif_reminder_ticker, medicationName))
            .asMedicationLiveUpdate(context.getString(R.string.notif_live_short_take))
            .build()

        notificationManager.notify(notificationId, notification)
    }

    // ─── 取消通知 ─────────────────────────────────────────────

    /**
     * 取消某药品的所有时间槽通知 UI。
     * 不负责取消闹钟 —— 使用 [AlarmScheduler.cancelAllAlarms]。
     */
    fun cancelAllReminderNotifications(medicationId: Long) {
        for (i in 0 until MAX_REMINDER_SLOTS) {
            val baseId = (medicationId * 100 + i).toInt()
            notificationManager.cancel(baseId)
            notificationManager.cancel(baseId + EARLY_REMINDER_CODE_OFFSET)
            notificationManager.cancel(baseId + FOLLOW_UP_CODE_OFFSET)
        }
    }

    // ─── 低库存通知 ──────────────────────────────────────────

    fun showLowStockNotification(medicationId: Long, medicationName: String, stock: Double, unit: String) {
        if (!notificationManager.areNotificationsEnabled()) return
        val openAction = NotificationCompat.Action(
            0,
            context.getString(R.string.notif_action_view_detail),
            openAppPendingIntent,
        )
        val stockStr = stock.toBigDecimal().stripTrailingZeros().toPlainString()
        val notification = NotificationCompat.Builder(context, CHANNEL_LOW_STOCK)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(context.getString(R.string.notif_stock_title, medicationName))
            .setContentText(context.getString(R.string.notif_stock_body, stockStr, unit))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.notif_stock_big_text, medicationName, stockStr, unit)),
            )
            .addAction(openAction)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setTicker(context.getString(R.string.notif_stock_ticker, medicationName))
            .build()
        notificationManager.notify((medicationId + 10000L).toInt(), notification)
    }

    /**
     * 发送"预计 N 天后用完，建议提前备货"提醒通知。
     * notifId 使用 medicationId + 20000 偏移，避免与低库存通知冲突。
     */
    fun showRefillReminderNotification(medicationId: Long, medicationName: String, daysRemaining: Int) {
        if (!notificationManager.areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_LOW_STOCK)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(context.getString(R.string.notif_refill_title, medicationName))
            .setContentText(
                context.resources.getQuantityString(R.plurals.notif_refill_body, daysRemaining, daysRemaining),
            )
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        context.resources.getQuantityString(
                            R.plurals.notif_refill_big_text,
                            daysRemaining,
                            medicationName,
                            daysRemaining,
                        ),
                    ),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        notificationManager.notify((medicationId + 20000L).toInt(), notification)
    }

    // ─── 提前预告通知 ───────────────────────────────────────────────

    /**
     * 发送"X 分钟后记得服用"预告通知。
     * @param minutesBefore 距正式服药时间的分钟数
     */
    fun showEarlyReminderNotification(
        medicationId: Long,
        medicationName: String,
        dose: String,
        minutesBefore: Int,
        timeIndex: Int = 0,
    ) {
        if (!notificationManager.areNotificationsEnabled()) return
        val notificationId = (medicationId * 100 + timeIndex).toInt() + EARLY_REMINDER_CODE_OFFSET
        val notification = NotificationCompat.Builder(context, CHANNEL_EARLY_REMINDER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(
                context.resources.getQuantityString(R.plurals.notif_early_title, minutesBefore, minutesBefore),
            )
            .setContentText(context.getString(R.string.notif_early_body, medicationName, dose))
            .setSubText(context.getString(R.string.notif_early_subtext))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        context.resources.getQuantityString(
                            R.plurals.notif_early_big_text,
                            minutesBefore,
                            minutesBefore,
                            dose,
                            medicationName,
                        ),
                    ),
            )
            .setContentIntent(openAppPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setTimeoutAfter(minutesBefore * 60_000L + 5 * 60_000L) // 超时 = 预告时间 + 5 分钟
            .setTicker(context.resources.getQuantityString(R.plurals.notif_early_ticker, minutesBefore, minutesBefore))
            .build()
        notificationManager.notify(notificationId, notification)
    }

    /**
     * 发送 BPX1 血压计后台自动导入成功通知（SSOT：复用统一渠道与小图标）。
     */
    fun showBpx1ImportedNotification(systolic: Int, diastolic: Int, heartRate: Int) {
        if (!notificationManager.areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_BPX1_SYNC)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(context.getString(R.string.bpx1_bg_sync_notif_title))
            .setContentText(
                context.getString(
                    R.string.bpx1_bg_sync_notif_body,
                    systolic,
                    diastolic,
                    heartRate,
                ),
            )
            .setContentIntent(openAppPendingIntent)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(NOTIF_ID_BPX1_SYNC, notification)
    }

    // ─── 漏服再提醒通知 ─────────────────────────────────────────

    /**
     * 展示“漏服再提醒”通知。
     * @param followUpCount 第几次再提醒（从 1 开始）
     */
    fun showFollowUpNotification(
        medicationId: Long,
        medicationName: String,
        dose: String,
        timeIndex: Int,
        followUpCount: Int,
        scheduledTimeMs: Long,
    ) {
        if (!notificationManager.areNotificationsEnabled()) return
        val notificationId = (medicationId * 100 + timeIndex).toInt() + FOLLOW_UP_CODE_OFFSET
        val takenIntent = Intent(context, MedLogAlarmReceiver::class.java).apply {
            action = ACTION_REMINDER_TAKEN
            putExtra(EXTRA_MED_ID, medicationId)
            putExtra(EXTRA_MED_NAME, medicationName)
            putExtra(EXTRA_TIME_INDEX, timeIndex)
            putExtra(EXTRA_SCHEDULED_MS, scheduledTimeMs)
        }
        val skipIntent = Intent(context, MedLogAlarmReceiver::class.java).apply {
            action = ACTION_REMINDER_SKIP
            putExtra(EXTRA_MED_ID, medicationId)
            putExtra(EXTRA_MED_NAME, medicationName)
            putExtra(EXTRA_TIME_INDEX, timeIndex)
            putExtra(EXTRA_SCHEDULED_MS, scheduledTimeMs)
        }
        val takenPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 1,
            takenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val skipPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 2,
            skipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_FOLLOW_UP)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(notificationColor)
            .setContentTitle(context.getString(R.string.notif_follow_up_title, medicationName))
            .setContentText(context.getString(R.string.notif_follow_up_body, dose))
            .setSubText(context.getString(R.string.notif_follow_up_subtext, followUpCount))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.notif_follow_up_big_text, medicationName, dose)),
            )
            .addAction(0, context.getString(R.string.medication_taken), takenPendingIntent)
            .addAction(0, context.getString(R.string.notif_action_skip), skipPendingIntent)
            .setContentIntent(openAppPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(false)
            .setTimeoutAfter(60 * 60 * 1000L) // 1 小时后自动清除
            .setTicker(context.getString(R.string.notif_follow_up_ticker, medicationName))
            .asMedicationLiveUpdate(context.getString(R.string.notif_live_short_follow_up))
            .build()
        notificationManager.notify(notificationId, notification)
    }
}
