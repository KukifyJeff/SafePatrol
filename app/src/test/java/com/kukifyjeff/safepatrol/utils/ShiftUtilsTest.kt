package com.kukifyjeff.safepatrol.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ShiftUtilsTest {

    @Test
    fun getValueOnShiftHandlesDatesBeforeInitialDate() {
        assertEquals("戊", ShiftUtils.getValueOnShift(LocalDate.of(2025, 12, 14), "白班"))
        assertEquals("甲", ShiftUtils.getValueOnShift(LocalDate.of(2025, 12, 10), "白班"))
    }

    @Test
    fun getValueOnShiftCyclesForwardFromInitialDate() {
        assertEquals("甲", ShiftUtils.getValueOnShift(LocalDate.of(2025, 12, 15), "白班"))
        assertEquals("乙", ShiftUtils.getValueOnShift(LocalDate.of(2025, 12, 16), "白班"))
    }
}
