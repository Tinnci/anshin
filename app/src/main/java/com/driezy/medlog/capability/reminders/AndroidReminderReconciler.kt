package com.driezy.medlog.capability.reminders

import com.driezy.medlog.capability.reminders.application.ProgressNotificationUseCase
import com.driezy.medlog.capability.widgets.WidgetRefresher
import com.driezy.medlog.data.model.LogStatus
import com.driezy.medlog.data.repository.LogRepository
import com.driezy.medlog.data.repository.MedicationRepository
import com.driezy.medlog.data.repository.UserPreferencesRepository
import com.driezy.medlog.data.repository.reminderZone
import com.driezy.medlog.domain.ReminderReconcileReason
import com.driezy.medlog.domain.ReminderReconciler
import com.driezy.medlog.domain.model.MedicationId
import com.driezy.medlog.feature.medications.application.FuturePlanCalculator
import com.driezy.medlog.feature.medications.application.matchDoseLogsToSlots
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidReminderReconciler @Inject constructor(
    private val medications: MedicationRepository,
    private val logs: LogRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val alarmScheduler: AlarmScheduler,
    private val notificationHelper: NotificationHelper,
    private val progressNotif: ProgressNotificationUseCase,
    private val widgetRefresher: WidgetRefresher,
    private val clock: Clock,
) : ReminderReconciler {
    override suspend fun reconcileMedication(id: MedicationId, reason: ReminderReconcileReason) {
        val medication = medications.getMedicationById(id.value)
        alarmScheduler.cancelAllAlarms(id.value)
        notificationHelper.cancelAllReminderNotifications(id.value)
        if (medication != null && !medication.isArchived && !medication.isPRN) {
            schedule(medication)
        }
        refreshTodayProgress()
        widgetRefresher.refreshAll()
    }

    override suspend fun reconcileAll(reason: ReminderReconcileReason) {
        alarmScheduler.cancelAllKnownAlarms().forEach(notificationHelper::cancelAllReminderNotifications)
        medications.getAllMedications().first().forEach { medication ->
            alarmScheduler.cancelAllAlarms(medication.id)
            notificationHelper.cancelAllReminderNotifications(medication.id)
            if (!medication.isArchived && !medication.isPRN) {
                schedule(medication)
            }
        }
        refreshTodayProgress()
        widgetRefresher.refreshAll()
    }

    private suspend fun refreshTodayProgress() {
        val settings = prefsRepository.settingsFlow.first()
        if (!settings.persistentReminder) {
            progressNotif.dismiss()
            return
        }
        val zone = settings.reminderZone(clock.zone)
        val today = LocalDate.now(clock.withZone(zone))
        val allMeds = medications.getAllMedications().first()
        val allLogs = logs.getLogsForRangeOnce(
            0L,
            today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L,
        )
        val plans = FuturePlanCalculator(clock).calculate(
            allMeds,
            1,
            clock.instant(),
            zone,
            revisions = medications.observePlanRevisions().first(),
            logs = allLogs,
        )
        val handledStatuses = setOf(LogStatus.TAKEN, LogStatus.PARTIAL, LogStatus.SKIPPED)
        val pendingNames = plans.groupBy { it.medication.id }.flatMap { (id, slots) ->
            val matching = matchDoseLogsToSlots(
                slots.map { it.scheduledAt.toEpochMilli() },
                allLogs.filter {
                    it.medicationId == id &&
                        Instant.ofEpochMilli(it.scheduledTimeMs).atZone(zone).toLocalDate() == today
                },
            )
            slots.mapIndexedNotNull { index, slot ->
                if (matching[index]?.status in handledStatuses) null else slot.medication.name
            }
        }
        val total = plans.size
        val taken = (total - pendingNames.size).coerceAtLeast(0)
        progressNotif(taken = taken, total = total, pendingNames = pendingNames.distinct())
    }

    private suspend fun schedule(medication: com.driezy.medlog.data.model.Medication) {
        val recorded = logs.getLogsForMedication(medication.id, limit = Int.MAX_VALUE).first()
        val handled = recorded.filter { it.status in setOf(LogStatus.TAKEN, LogStatus.PARTIAL, LogStatus.SKIPPED) }
        val lastTaken = handled.filter {
            it.scheduledTimeMs >= medication.planEffectiveFromMs &&
                it.actualTakenTimeMs != null
        }.maxByOrNull { it.scheduledTimeMs }?.actualTakenTimeMs
        alarmScheduler.scheduleAllReminders(
            medication,
            lastTaken,
            handled.map { Instant.ofEpochMilli(it.scheduledTimeMs) }.toSet(),
        )
    }
}
