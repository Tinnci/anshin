package com.driezy.medlog.capability.bpx1.application

import com.driezy.medlog.capability.bpx1.Bpx1Measurement
import com.driezy.medlog.capability.bpx1.Bpx1Protocol
import com.driezy.medlog.capability.bpx1.Bpx1TimestampSource
import com.driezy.medlog.data.model.HealthRecord
import com.driezy.medlog.data.model.HealthRecordSource
import com.driezy.medlog.data.model.HealthType
import com.driezy.medlog.data.repository.HealthRepository
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

data class Bpx1ImportResult(val inserted: Boolean, val importedCount: Int)

/**
 * Writes BPX1 measurement packets into the shared health repository.
 *
 * A single BPX1 MiBeacon packet contains both blood pressure and heart rate.
 * The two records are deduplicated with deterministic [HealthRecord.sourceCacheKey]
 * values so repeated advertisements for the same packet do not create duplicates.
 *
 * When a packet falls back to receive time ([Bpx1TimestampSource.RECEIVED_FALLBACK]),
 * deduplication keys use the MiBeacon packet counter and a coarse time bucket with
 * boundary overlap so repeated broadcasts across seconds or scan restarts still
 * map to a single imported reading.
 */
@Singleton
class Bpx1MeasurementImporter @Inject constructor(
    private val healthRepository: HealthRepository,
    private val clock: Clock,
) {
    suspend fun isAlreadyImported(macAddress: String, measurement: Bpx1Measurement): Boolean {
        val keys = candidateBaseKeys(macAddress, measurement)
        val hasBp = keys.any { key -> healthRepository.hasSourceCacheKey("$key:bp") }
        val hasHr = keys.any { key -> healthRepository.hasSourceCacheKey("$key:hr") }
        return hasBp && hasHr
    }

    suspend fun import(macAddress: String, measurement: Bpx1Measurement): Bpx1ImportResult {
        val candidateKeys = candidateBaseKeys(macAddress, measurement)
        val primaryKey = candidateKeys.first()
        val confirmedAt = clock.millis()
        var inserted = false

        val bloodPressureKey = "$primaryKey:bp"
        if (candidateKeys.none { key -> healthRepository.hasSourceCacheKey("$key:bp") }) {
            val rowId = healthRepository.addRecord(
                HealthRecord(
                    type = HealthType.BLOOD_PRESSURE.name,
                    value = measurement.systolic.toDouble(),
                    secondaryValue = measurement.diastolic.toDouble(),
                    timestamp = measurement.timestampMillis,
                    source = HealthRecordSource.IMPORT,
                    sourceProvider = Bpx1Protocol.MODEL,
                    sourceCacheKey = bloodPressureKey,
                    confirmedAt = confirmedAt,
                ),
            )
            if (rowId > 0L) inserted = true
        }

        val heartRateKey = "$primaryKey:hr"
        if (candidateKeys.none { key -> healthRepository.hasSourceCacheKey("$key:hr") }) {
            val rowId = healthRepository.addRecord(
                HealthRecord(
                    type = HealthType.HEART_RATE.name,
                    value = measurement.heartRate.toDouble(),
                    timestamp = measurement.timestampMillis,
                    source = HealthRecordSource.IMPORT,
                    sourceProvider = Bpx1Protocol.MODEL,
                    sourceCacheKey = heartRateKey,
                    confirmedAt = confirmedAt,
                ),
            )
            if (rowId > 0L) inserted = true
        }

        return Bpx1ImportResult(
            inserted = inserted,
            importedCount = if (inserted) 1 else 0,
        )
    }

    private fun candidateBaseKeys(macAddress: String, measurement: Bpx1Measurement): List<String> {
        val compactMac = Bpx1Protocol.normalizeMac(macAddress).replace(":", "").lowercase()
        if (measurement.timestampSource == Bpx1TimestampSource.DEVICE) {
            return listOf(deviceBaseKey(compactMac, measurement))
        }
        val bucket = Math.floorDiv(measurement.timestampMillis, FALLBACK_DEDUP_BUCKET_MILLIS)
        val offsetInBucket = Math.floorMod(measurement.timestampMillis, FALLBACK_DEDUP_BUCKET_MILLIS)
        val primary = fallbackBaseKey(compactMac, bucket, measurement)
        return if (offsetInBucket < FALLBACK_BOUNDARY_OVERLAP_MILLIS) {
            listOf(primary, fallbackBaseKey(compactMac, bucket - 1L, measurement))
        } else {
            listOf(primary)
        }
    }

    private fun deviceBaseKey(compactMac: String, measurement: Bpx1Measurement): String = buildString {
        append("bpx1:")
        append(compactMac)
        append(':')
        append(measurement.timestampMillis / 1_000L)
        append(':')
        append(measurement.systolic)
        append(':')
        append(measurement.diastolic)
        append(':')
        append(measurement.heartRate)
    }

    private fun fallbackBaseKey(compactMac: String, bucket: Long, measurement: Bpx1Measurement): String = buildString {
        append("bpx1:")
        append(compactMac)
        append(":fb:")
        append(bucket)
        append(':')
        append(measurement.packetCounter)
        append(':')
        append(measurement.systolic)
        append(':')
        append(measurement.diastolic)
        append(':')
        append(measurement.heartRate)
    }

    internal companion object {
        const val FALLBACK_DEDUP_BUCKET_MILLIS = 5L * 60 * 1_000L
        const val FALLBACK_BOUNDARY_OVERLAP_MILLIS = 2L * 60 * 1_000L
    }
}
