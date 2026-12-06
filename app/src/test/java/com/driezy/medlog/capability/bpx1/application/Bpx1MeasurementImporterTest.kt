package com.driezy.medlog.capability.bpx1.application

import com.driezy.medlog.capability.bpx1.Bpx1Measurement
import com.driezy.medlog.capability.bpx1.Bpx1TimestampSource
import com.driezy.medlog.data.repository.FakeHealthRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class Bpx1MeasurementImporterTest {
    private val clock = Clock.fixed(Instant.ofEpochMilli(1_800_000_000_000L), ZoneOffset.UTC)

    @Test
    fun `fallback timestamp deduplicates repeated broadcasts across seconds and bucket boundary`() = runTest {
        val repository = FakeHealthRepository()
        val importer = Bpx1MeasurementImporter(repository, clock)
        val bucketMillis = Bpx1MeasurementImporter.FALLBACK_DEDUP_BUCKET_MILLIS
        val boundary = (1_800_000_000_000L / bucketMillis) * bucketMillis

        val firstBroadcast = Bpx1Measurement(
            timestampMillis = boundary - 10_000L,
            systolic = 124,
            diastolic = 82,
            heartRate = 68,
            flags = 0,
            packetCounter = 12,
            objectId = 0x3001,
            timestampSource = Bpx1TimestampSource.RECEIVED_FALLBACK,
        )
        val sameBucketRetry = firstBroadcast.copy(timestampMillis = boundary - 2_000L)
        val crossedBoundaryRetry = firstBroadcast.copy(timestampMillis = boundary + 35_000L)

        assertFalse(importer.isAlreadyImported(MAC, firstBroadcast))
        assertEquals(Bpx1ImportResult(inserted = true, importedCount = 1), importer.import(MAC, firstBroadcast))

        assertTrue(importer.isAlreadyImported(MAC, sameBucketRetry))
        assertEquals(Bpx1ImportResult(inserted = false, importedCount = 0), importer.import(MAC, sameBucketRetry))

        assertTrue(importer.isAlreadyImported(MAC, crossedBoundaryRetry))
        assertEquals(Bpx1ImportResult(inserted = false, importedCount = 0), importer.import(MAC, crossedBoundaryRetry))

        val records = repository.getAllRecords().first()
        assertEquals(2, records.size)
        assertEquals(records[0].confirmedAt, records[1].confirmedAt)
    }

    @Test
    fun `fallback timestamp imports new measurement when packet counter increments`() = runTest {
        val repository = FakeHealthRepository()
        val importer = Bpx1MeasurementImporter(repository, clock)
        val baseTime = 1_800_000_010_000L

        val first = Bpx1Measurement(
            timestampMillis = baseTime,
            systolic = 120,
            diastolic = 80,
            heartRate = 65,
            flags = 0,
            packetCounter = 1,
            objectId = 0x3001,
            timestampSource = Bpx1TimestampSource.RECEIVED_FALLBACK,
        )
        val second = first.copy(timestampMillis = baseTime + 20_000L, packetCounter = 2)

        assertEquals(Bpx1ImportResult(inserted = true, importedCount = 1), importer.import(MAC, first))
        assertEquals(Bpx1ImportResult(inserted = true, importedCount = 1), importer.import(MAC, second))
        assertEquals(4, repository.getAllRecords().first().size)
    }

    private companion object {
        const val MAC = "AA:BB:CC:DD:EE:FF"
    }
}
