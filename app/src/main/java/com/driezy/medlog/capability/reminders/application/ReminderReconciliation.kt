package com.driezy.medlog.capability.reminders.application

import com.driezy.medlog.domain.ReminderReconcileReason
import com.driezy.medlog.domain.ReminderReconciler
import com.driezy.medlog.domain.ReminderReconciliationQueue
import com.driezy.medlog.domain.model.MedicationId
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** Runs an immediate projection update and always leaves a durable retry behind. */
class ReconcileRemindersUseCase @Inject constructor(
    private val reconciler: ReminderReconciler,
    private val retryQueue: ReminderReconciliationQueue,
) {
    suspend fun medication(id: MedicationId, reason: ReminderReconcileReason) {
        try {
            reconciler.reconcileMedication(id, reason)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Immediate projection failure must not fail the committed command; durable retry follows.
        }
        enqueueRetrySafely(reason)
    }

    suspend fun all(reason: ReminderReconcileReason) {
        try {
            reconciler.reconcileAll(reason)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Immediate projection failure must not fail the committed command; durable retry follows.
        }
        enqueueRetrySafely(reason)
    }

    private suspend fun enqueueRetrySafely(reason: ReminderReconcileReason) {
        try {
            retryQueue.enqueue(reason)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort retry queue; immediate failure already occurred.
        }
    }
}
