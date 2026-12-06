package com.driezy.medlog.capability.bpx1

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Bpx1ProtocolTest {
    @Test
    fun `normalizes common MAC and bind-key formats`() {
        assertEquals("AA:BB:CC:DD:EE:FF", Bpx1Protocol.normalizeMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", Bpx1Protocol.normalizeMac("aa bb cc dd ee ff"))
        assertTrue(Bpx1Protocol.isValidMac("aabbccddeeff"))
        assertFalse(Bpx1Protocol.isValidMac("aabbcc"))
        assertFalse(Bpx1Protocol.isValidMac("aa/bb/cc/dd/ee/ff"))
        assertFalse(Bpx1Protocol.isValidMac("aaXbbXccXddXeeXff"))
        assertEquals(
            "00112233445566778899aabbccddeeff",
            Bpx1Protocol.normalizeBindKey("00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF"),
        )
        assertEquals(16, Bpx1Protocol.decodeBindKey("00112233445566778899aabbccddeeff")?.size)
        assertNull(Bpx1Protocol.decodeBindKey("0011"))
        assertNull(Bpx1Protocol.decodeBindKey("00/11/22/33/44/55/66/77/88/99/aa/bb/cc/dd/ee/ff"))
    }

    @Test
    fun `decodes a BPX1 plaintext measurement object`() {
        val receivedAt = 1_720_000_000_000L
        val serviceData = byteArrayOf(
            0x50, 0x51, // MiBeacon v5: object + MAC + registered
            0xB8.toByte(), 0x1F, // product id 8120
            0x07, // frame counter
            0xFF.toByte(), 0xEE.toByte(), 0xDD.toByte(), 0xCC.toByte(), 0xBB.toByte(), 0xAA.toByte(),
            0x01, 0x30, 0x09, // manufacturer object id + data length
            0x00, 0x00, 0x00, 0x00, // no device time; use receive time
            0x78, 0x00, // 120 mmHg
            0x50, // 80 mmHg
            0x41, // 65 bpm
            0x03, // irregular rhythm + movement
        )

        val advertisement = Bpx1MiBeaconDecoder.decode(
            serviceData = serviceData,
            sourceMac = "AA:BB:CC:DD:EE:FF",
            bindKey = null,
            receivedAtMillis = receivedAt,
        )

        assertNotNull(advertisement)
        assertEquals(Bpx1PayloadStatus.PLAINTEXT, advertisement?.payloadStatus)
        val measurement = requireNotNull(advertisement?.measurement)
        assertEquals(120, measurement.systolic)
        assertEquals(80, measurement.diastolic)
        assertEquals(65, measurement.heartRate)
        assertEquals(receivedAt, measurement.timestampMillis)
        assertEquals(Bpx1TimestampSource.RECEIVED_FALLBACK, measurement.timestampSource)
        assertTrue(measurement.irregularHeartRhythm)
        assertTrue(measurement.movementDetected)
    }

    @Test
    fun `resolves valid unix and epoch-2000 device timestamps`() {
        val receivedAt = 1_720_000_000_000L
        val unixSeconds = (receivedAt / 1_000L) - 30L
        val unixMeasurement = requireNotNull(
            Bpx1MiBeaconDecoder.decode(
                serviceData = plaintextMeasurementFrame(rawTimeSeconds = unixSeconds),
                sourceMac = "AA:BB:CC:DD:EE:FF",
                bindKey = null,
                receivedAtMillis = receivedAt,
            )?.measurement,
        )
        assertEquals(unixSeconds * 1_000L, unixMeasurement.timestampMillis)
        assertEquals(Bpx1TimestampSource.DEVICE, unixMeasurement.timestampSource)

        val epoch2000Seconds = 946_684_800L
        val secondsSince2000 = (receivedAt / 1_000L) - epoch2000Seconds - 45L
        val epoch2000Measurement = requireNotNull(
            Bpx1MiBeaconDecoder.decode(
                serviceData = plaintextMeasurementFrame(rawTimeSeconds = secondsSince2000),
                sourceMac = "AA:BB:CC:DD:EE:FF",
                bindKey = null,
                receivedAtMillis = receivedAt,
            )?.measurement,
        )
        assertEquals((epoch2000Seconds + secondsSince2000) * 1_000L, epoch2000Measurement.timestampMillis)
        assertEquals(Bpx1TimestampSource.DEVICE, epoch2000Measurement.timestampSource)
    }

    @Test
    fun `accepts slight future clock skew and rejects implausible future or stale device clocks`() {
        val receivedAt = 1_720_000_000_000L

        val slightFutureSec = (receivedAt / 1_000L) + 120L
        val slightFuture = requireNotNull(
            Bpx1MiBeaconDecoder.decode(
                serviceData = plaintextMeasurementFrame(rawTimeSeconds = slightFutureSec),
                sourceMac = "AA:BB:CC:DD:EE:FF",
                bindKey = null,
                receivedAtMillis = receivedAt,
            )?.measurement,
        )
        assertEquals(slightFutureSec * 1_000L, slightFuture.timestampMillis)
        assertEquals(Bpx1TimestampSource.DEVICE, slightFuture.timestampSource)

        // +8 hours (e.g. local-time-encoded-as-UTC or fast RTC) must fall back to receive time.
        val eightHoursAheadSec = (receivedAt / 1_000L) + 8L * 3_600L
        val futureFallback = requireNotNull(
            Bpx1MiBeaconDecoder.decode(
                serviceData = plaintextMeasurementFrame(rawTimeSeconds = eightHoursAheadSec),
                sourceMac = "AA:BB:CC:DD:EE:FF",
                bindKey = null,
                receivedAtMillis = receivedAt,
            )?.measurement,
        )
        assertEquals(receivedAt, futureFallback.timestampMillis)
        assertEquals(Bpx1TimestampSource.RECEIVED_FALLBACK, futureFallback.timestampSource)

        // 2 years in the past (e.g. reset RTC after battery swap) must fall back to receive time.
        val twoYearsAgoSec = (receivedAt / 1_000L) - 2L * 365L * 86_400L
        val staleFallback = requireNotNull(
            Bpx1MiBeaconDecoder.decode(
                serviceData = plaintextMeasurementFrame(rawTimeSeconds = twoYearsAgoSec),
                sourceMac = "AA:BB:CC:DD:EE:FF",
                bindKey = null,
                receivedAtMillis = receivedAt,
            )?.measurement,
        )
        assertEquals(receivedAt, staleFallback.timestampMillis)
        assertEquals(Bpx1TimestampSource.RECEIVED_FALLBACK, staleFallback.timestampSource)
    }

    @Test
    fun `resolves BLE scan result observation timestamp from monotonic nanos`() {
        val clockMillis = 1_800_000_010_000L
        val elapsedNanos = 500_000_000_000L

        // Packet observed 2.5 seconds before delivery.
        assertEquals(
            clockMillis - 2_500L,
            resolveScanResultTimestampMillis(
                clockMillis = clockMillis,
                elapsedRealtimeNanos = elapsedNanos,
                scanResultTimestampNanos = elapsedNanos - 2_500_000_000L,
            ),
        )
        // Missing or invalid timestamp falls back to wall clock.
        assertEquals(
            clockMillis,
            resolveScanResultTimestampMillis(clockMillis, elapsedNanos, scanResultTimestampNanos = 0L),
        )
        assertEquals(
            clockMillis,
            resolveScanResultTimestampMillis(
                clockMillis = clockMillis,
                elapsedRealtimeNanos = elapsedNanos,
                scanResultTimestampNanos = elapsedNanos + 1_000L,
            ),
        )
        // Stale scan result (> 5 minutes) falls back to wall clock.
        assertEquals(
            clockMillis,
            resolveScanResultTimestampMillis(
                clockMillis = clockMillis,
                elapsedRealtimeNanos = elapsedNanos,
                scanResultTimestampNanos = elapsedNanos - (MAX_SCAN_RESULT_AGE_MILLIS + 1_000L) * 1_000_000L,
            ),
        )
    }

    @Test
    fun `ignores another Xiaomi product id`() {
        val serviceData = byteArrayOf(0x50, 0x50, 0x01, 0x00, 0x01)

        assertNull(
            Bpx1MiBeaconDecoder.decode(
                serviceData = serviceData,
                sourceMac = "AA:BB:CC:DD:EE:FF",
                bindKey = null,
                receivedAtMillis = 0L,
            ),
        )
    }

    @Test
    fun `decrypts a complete encrypted BPX1 MiBeacon frame`() {
        val frame = hex(
            "5851" + // MiBeacon v5: encrypted + object + MAC + registered
                "b81f" + // product id 8120
                "07" +
                "ffeeddccbbaa" + // little-endian device MAC
                "c0a5ae729ac2c18c9198c344" + // encrypted measurement object
                "010203" + // random counter bytes
                "d21d48c0", // 4-byte authentication tag
        )

        val advertisement = Bpx1MiBeaconDecoder.decode(
            serviceData = frame,
            sourceMac = "AA:BB:CC:DD:EE:FF",
            bindKey = hex("00112233445566778899aabbccddeeff"),
            receivedAtMillis = 1_720_000_000_000L,
        )

        assertEquals(Bpx1PayloadStatus.DECRYPTED, advertisement?.payloadStatus)
        assertEquals(120, advertisement?.measurement?.systolic)
        assertEquals(80, advertisement?.measurement?.diastolic)
        assertEquals(65, advertisement?.measurement?.heartRate)
    }

    @Test
    fun `AES CCM decrypts and authenticates MiBeacon-sized data`() {
        val key = hex("00112233445566778899aabbccddeeff")
        val nonce = hex("aabbccddeeff001122334455")
        val sealed = hex("93a621004b63362c72c91bcca7")
        val ciphertext = sealed.copyOfRange(0, sealed.size - 4)
        val tag = sealed.copyOfRange(sealed.size - 4, sealed.size)

        assertArrayEquals(
            hex("010203040506070809"),
            AesCcm.decrypt(key, nonce, ciphertext, byteArrayOf(0x11), tag),
        )
        assertNull(
            AesCcm.decrypt(
                key,
                nonce,
                ciphertext,
                byteArrayOf(0x11),
                tag.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() },
            ),
        )
    }

    private fun plaintextMeasurementFrame(rawTimeSeconds: Long): ByteArray = byteArrayOf(
        0x50, 0x51, // MiBeacon v5: object + MAC + registered
        0xB8.toByte(), 0x1F, // product id 8120
        0x07, // frame counter
        0xFF.toByte(), 0xEE.toByte(), 0xDD.toByte(), 0xCC.toByte(), 0xBB.toByte(), 0xAA.toByte(),
        0x01, 0x30, 0x09, // manufacturer object id + data length
        (rawTimeSeconds and 0xFF).toByte(),
        ((rawTimeSeconds ushr 8) and 0xFF).toByte(),
        ((rawTimeSeconds ushr 16) and 0xFF).toByte(),
        ((rawTimeSeconds ushr 24) and 0xFF).toByte(),
        0x78, 0x00, // 120 mmHg
        0x50, // 80 mmHg
        0x41, // 65 bpm
        0x00, // flags
    )

    private fun hex(value: String): ByteArray =
        ByteArray(value.length / 2) { index -> value.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
}
