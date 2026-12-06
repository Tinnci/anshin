package com.driezy.medlog.capability.widgets

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * 定期刷新所有 Glance 桌面小组件的 WorkManager Worker。
 *
 * SSOT：通过注入 [WidgetRefresher] 统一刷新所有已注册小组件，不再重复维护小组件清单。
 */
@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val widgetRefresher: WidgetRefresher,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        widgetRefresher.refreshAll()
        return Result.success()
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "widget_periodic_refresh"

        /**
         * 注册 15 分钟周期刷新任务（如已存在则保留，不重复注册）。
         * 通常在 [MedLogApplication.onCreate] 中调用一次。
         */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(
                15,
                TimeUnit.MINUTES,
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
