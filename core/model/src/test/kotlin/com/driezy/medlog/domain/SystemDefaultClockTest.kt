package com.driezy.medlog.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.util.TimeZone

class SystemDefaultClockTest {
    @Test
    fun `dynamically reflects runtime system default timezone changes`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            assertEquals(ZoneId.of("Asia/Shanghai"), SystemDefaultClock.zone)

            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            assertEquals(ZoneId.of("America/Los_Angeles"), SystemDefaultClock.zone)

            val fixedUtc = SystemDefaultClock.withZone(ZoneId.of("UTC"))
            assertEquals(ZoneId.of("UTC"), fixedUtc.zone)
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
