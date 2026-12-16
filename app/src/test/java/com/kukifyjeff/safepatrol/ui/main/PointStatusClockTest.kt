package com.kukifyjeff.safepatrol.ui.main

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

class PointStatusClockTest {
    @Test
    fun refreshesOnlyForDataTimeAndShiftChanges() {
        val originalZone = TimeZone.getDefault()
        try {
            val zone = ZoneId.of("Asia/Shanghai")
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val start = ZonedDateTime.parse("2026-12-01T10:29:59+08:00[Asia/Shanghai]")
                .toInstant().toEpochMilli()
            val clock = PointStatusClock()
            assertEquals(ClockChange.NONE, clock.tick(start, 0, zone))
            assertEquals(ClockChange.ROUND, clock.tick(start + 1_000, 1_000, zone))
            assertEquals(ClockChange.NONE, clock.tick(start + 61_000, 61_000, zone))
            clock.nextRecordTimestamp = start + 63_000
            assertEquals(ClockChange.RELOAD, clock.tick(start + 63_000, 63_000, zone))
            assertEquals(ClockChange.NONE, clock.tick(start + 64_000, 64_000, zone))
            assertEquals(ClockChange.RELOAD, clock.tick(start + 60_000, 65_000, zone))
            assertEquals(ClockChange.RELOAD, clock.tick(start + 600_000, 66_000, zone))
            assertEquals(ClockChange.RELOAD, clock.tick(start + 601_000, 67_000, ZoneId.of("UTC")))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    @Test
    fun reloadsAtShiftBoundary() {
        val originalZone = TimeZone.getDefault()
        try {
            val zone = ZoneId.of("Asia/Shanghai")
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val before = ZonedDateTime.parse("2026-12-02T00:29:59+08:00[Asia/Shanghai]")
                .toInstant().toEpochMilli()
            val clock = PointStatusClock()
            assertEquals(ClockChange.NONE, clock.tick(before, 0, zone))
            assertEquals(ClockChange.RELOAD, clock.tick(before + 1_000, 1_000, zone))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }
}
