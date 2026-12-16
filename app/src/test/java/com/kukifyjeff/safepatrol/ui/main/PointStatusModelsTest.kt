package com.kukifyjeff.safepatrol.ui.main

import com.kukifyjeff.safepatrol.utils.SlotUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.util.TimeZone

class PointStatusModelsTest {
    private fun point(freq: Int, vararg done: Boolean) = PointStatusUi(
        equipmentId = "point",
        name = "point",
        location = "",
        freqHours = freq,
        slots = done.map { SlotStatus("", it) }
    )

    @Test
    fun roundFrequenciesOnlyIncludeConfiguredSupportedValuesInOrder() {
        assertEquals(listOf(2, 4, 8), configuredRoundFrequencies(listOf(8, 2, 4, 2)))
        assertEquals(listOf(4), configuredRoundFrequencies(listOf(4, 4)))
        assertEquals(emptyList<Int>(), configuredRoundFrequencies(emptyList()))
        assertEquals(emptyList<Int>(), configuredRoundFrequencies(listOf(1, 0, 12)))
    }

    @Test
    fun unsupportedFrequenciesUseTheEightHourFallback() {
        assertEquals(2, effectiveFrequency(2))
        assertEquals(4, effectiveFrequency(4))
        assertEquals(8, effectiveFrequency(8))
        assertEquals(8, effectiveFrequency(1))
        assertEquals(8, effectiveFrequency(12))
    }

    @Test
    fun shiftFilterIgnoresFutureRoundsButIncludesEarlierMissedRounds() {
        val firstDone = point(2, true, false, false, false)
        assertFalse(firstDone.isPending(PointFilter.SHIFT_PENDING, 1))
        assertTrue(firstDone.isPending(PointFilter.SHIFT_PENDING, 2))

        val earlierMissed = point(2, false, true, false, false)
        assertTrue(earlierMissed.isPending(PointFilter.SHIFT_PENDING, 2))
        assertFalse(earlierMissed.isPending(PointFilter.ROUND_PENDING, 2))
        assertTrue(earlierMissed.isPending(PointFilter.ALL, 2))
    }

    @Test
    fun futureRoundStatusesAreHiddenUntilTheirRoundBegins() {
        val point = point(2, true, false, true, true).copy(
            slots = listOf(
                SlotStatus("first done", true),
                SlotStatus("second pending", false),
                SlotStatus("third done at 12:00", true),
                SlotStatus("fourth done at 12:00", true)
            )
        )
        val futureName: (Int) -> String = { "pending $it" }

        assertEquals(
            listOf("first done", "second pending", "pending 3", "pending 4"),
            point.slotNamesForDisplay(2, futureName)
        )
        assertEquals(
            listOf("first done", "second pending", "third done at 12:00", "pending 4"),
            point.slotNamesForDisplay(3, futureName)
        )
        assertEquals(
            listOf("first done", "second pending", "third done at 12:00", "fourth done at 12:00"),
            point.slotNamesForDisplay(4, futureName)
        )
        assertTrue(point.slots[2].done)
    }

    @Test
    fun displayedRoundsFollowDeviceTimeAndEachPointFrequency() {
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            fun at(value: String) = ZonedDateTime.parse(value).toInstant().toEpochMilli()
            val beforeFourHour = at("2026-12-01T12:29:59+08:00[Asia/Shanghai]")
            val fourHourBoundary = at("2026-12-01T12:30:00+08:00[Asia/Shanghai]")
            val before = at("2026-12-01T14:29:59+08:00[Asia/Shanghai]")
            val boundary = at("2026-12-01T14:30:00+08:00[Asia/Shanghai]")
            val twoHour = point(2, true, true, true, true).copy(
                slots = (1..4).map { SlotStatus("done $it", true) }
            )
            val fourHour = point(4, true, true).copy(
                slots = (1..2).map { SlotStatus("done $it", true) }
            )
            val eightHour = point(8, true).copy(slots = listOf(SlotStatus("done 1", true)))
            fun shown(point: PointStatusUi, time: Long) =
                point.slotNamesForDisplay(SlotUtils.getSlotIndex(point.freqHours, time)) { "pending $it" }

            assertEquals(listOf("done 1", "done 2", "done 3", "pending 4"), shown(twoHour, before))
            assertEquals(listOf("done 1", "done 2", "done 3", "done 4"), shown(twoHour, boundary))
            assertEquals(listOf("done 1", "pending 2"), shown(fourHour, beforeFourHour))
            assertEquals(listOf("done 1", "done 2"), shown(fourHour, fourHourBoundary))
            assertEquals(listOf("done 1"), shown(eightHour, before))
            assertEquals(listOf("done 1", "done 2", "done 3", "pending 4"), shown(twoHour, before))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    @Test
    fun progressCountsEachPointAtItsOwnFrequencyAndHandlesEmptyRoute() {
        val points = listOf(
            point(2, false, true, false, false),
            point(4, true, false),
            point(8, false)
        )
        val progress = currentRoundProgress(points) { if (it == 2) 2 else 1 }
        assertEquals(2, progress.completed)
        assertEquals(3, progress.total)
        assertEquals(66, progress.percentage)
        assertEquals(0, currentRoundProgress(emptyList()) { 1 }.percentage)
    }

    @Test
    fun currentRoundChangesAtShiftAndRoundBoundariesIncludingMidnight() {
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            fun at(value: String) = ZonedDateTime.parse(value).toInstant().toEpochMilli()
            val before = at("2026-12-01T10:29:59+08:00[Asia/Shanghai]")
            val after = at("2026-12-01T10:30:00+08:00[Asia/Shanghai]")
            assertEquals(1, SlotUtils.getSlotIndex(2, before))
            assertEquals(2, SlotUtils.getSlotIndex(2, after))
            assertEquals(1, SlotUtils.getSlotIndex(4, after))
            val midnight = at("2026-12-02T00:29:59+08:00[Asia/Shanghai]")
            val nextShift = at("2026-12-02T00:30:00+08:00[Asia/Shanghai]")
            assertEquals(4, SlotUtils.getSlotIndex(2, midnight))
            assertEquals(2, SlotUtils.getSlotIndex(4, midnight))
            assertEquals(1, SlotUtils.getSlotIndex(2, nextShift))
            assertEquals(1, SlotUtils.getSlotIndex(4, nextShift))
            assertEquals(1, SlotUtils.getSlotIndex(8, nextShift))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }
}
