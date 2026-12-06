package com.driezy.medlog.capability.bpx1

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import com.driezy.medlog.capability.bpx1.application.Bpx1SyncService
import com.driezy.medlog.capability.reminders.NotificationHelper
import com.driezy.medlog.capability.reminders.goAsyncSafe
import dagger.hilt.android.AndroidEntryPoint
import java.time.Clock
import java.util.UUID
import javax.inject.Inject

/**
 * Receives hardware-offloaded BLE scan [android.app.PendingIntent] broadcasts when the app is
 * backgrounded or closed, delegating decoding/import to [Bpx1SyncService] and notification
 * presentation to [NotificationHelper] (SSOT + SRP).
 */
@AndroidEntryPoint
class Bpx1BackgroundScanReceiver : BroadcastReceiver() {

    @Inject lateinit var syncService: Bpx1SyncService

    @Inject lateinit var notificationHelper: NotificationHelper

    @Inject lateinit var clock: Clock

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_SCAN_RESULT -> handleScanResult(intent)
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> rearmIfEnabled()
            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (state == BluetoothAdapter.STATE_ON) {
                    rearmIfEnabled()
                }
            }
        }
    }

    private fun rearmIfEnabled() {
        goAsyncSafe {
            syncService.rearmBackgroundScan()
        }
    }

    private fun handleScanResult(intent: Intent) {
        val results = extractScanResults(intent)
        if (results.isEmpty()) return

        goAsyncSafe {
            for (result in results) {
                val serviceData = result.scanRecord?.getServiceData(MIBEACON_PARCEL_UUID) ?: continue
                val receivedAtMillis = resolveScanResultTimestampMillis(
                    clockMillis = clock.millis(),
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(),
                    scanResultTimestampNanos = result.timestampNanos,
                )
                val imported = syncService.processBackgroundAdvertisement(
                    sourceAddress = result.device.address,
                    serviceData = serviceData,
                    receivedAtMillis = receivedAtMillis,
                )
                if (imported != null) {
                    notificationHelper.showBpx1ImportedNotification(
                        systolic = imported.systolic,
                        diastolic = imported.diastolic,
                        heartRate = imported.heartRate,
                    )
                }
            }
        }
    }

    private fun extractScanResults(intent: Intent): List<ScanResult> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)
                .orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<ScanResult>(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT)
                .orEmpty()
        }

    companion object {
        const val ACTION_SCAN_RESULT = "com.driezy.medlog.action.BPX1_BG_SCAN_RESULT"
        private val MIBEACON_PARCEL_UUID: ParcelUuid =
            ParcelUuid(UUID.fromString(Bpx1Protocol.MIBEACON_SERVICE_UUID))
    }
}
