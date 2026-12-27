package com.zhaoyao.lightledger.util

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.37：主界面 / 日历 / 记账日期都不能翻或选到未来 */
class DateBoundsV137Test {

    @Test
    fun homeMonthPagerEndsAtCurrentMonth() {
        val backYears = 60
        val backMonths = backYears * 12
        assertEquals(backMonths + 1, DateBounds.pageCount(backMonths))
        assertEquals(backMonths, DateBounds.latestPage(backMonths))
        assertEquals(backMonths, DateBounds.clampPage(backMonths + 5, backMonths))
        assertEquals(0, DateBounds.clampPage(-3, backMonths))
        assertEquals(backMonths - 1, DateBounds.clampPage(backMonths - 1, backMonths))
    }

    @Test
    fun currentMonthIsSelectableButFutureMonthIsNot() {
        val current = YearMonth.of(2026, 12)
        assertFalse(DateBounds.isFutureMonth(current, current))
        assertFalse(DateBounds.isFutureMonth(YearMonth.of(2026, 11), current))
        assertTrue(DateBounds.isFutureMonth(YearMonth.of(2027, 1), current))
        assertTrue(DateBounds.isFutureMonth(YearMonth.of(2026, 12).plusMonths(1), current))
    }

    @Test
    fun futureDateIsRejectedAndClampedBackToToday() {
        val today = LocalDate.of(2026, 12, 27)
        assertFalse(DateBounds.isFutureDate(today, today))
        assertFalse(DateBounds.isFutureDate(today.minusDays(1), today))
        assertTrue(DateBounds.isFutureDate(today.plusDays(1), today))
        assertTrue(DateBounds.isFutureDate(LocalDate.of(2027, 1, 1), today))
        assertEquals(today, DateBounds.clampNotFuture(today.plusDays(3), today))
        assertEquals(today.minusDays(2), DateBounds.clampNotFuture(today.minusDays(2), today))
    }
}