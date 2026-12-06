package com.driezy.medlog.domain

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Dynamic system-default [Clock] SSOT.
 *
 * Unlike [Clock.systemDefaultZone], which captures [ZoneId.systemDefault] once at
 * construction time and freezes it for the entire process lifetime, this clock resolves
 * [ZoneId.systemDefault] on every [getZone] call so runtime timezone changes
 * (`ACTION_TIMEZONE_CHANGED`) immediately propagate to all domain calculations.
 */
object SystemDefaultClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()

    override fun withZone(zone: ZoneId): Clock = system(zone)

    override fun instant(): Instant = Instant.now()

    override fun millis(): Long = System.currentTimeMillis()
}
