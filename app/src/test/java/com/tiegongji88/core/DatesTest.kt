package com.tiegongji88.core

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DatesTest {

    @Test
    fun `月份区间左闭右开且连续`() {
        val dec = YearMonth.of(2026, 12)
        val range = Dates.monthRange(dec)
        val nextRange = Dates.monthRange(dec.plusMonths(1))
        // 12月的右边界正好是1月的左边界，不重不漏
        assertEquals(nextRange.first, range.last + 1)
    }

    @Test
    fun `跨年月份衔接`() {
        val dec = YearMonth.of(2026, 12)
        val jan = YearMonth.of(2027, 1)
        assertEquals(Dates.monthRange(jan).first, Dates.monthRange(dec).last + 1)
    }

    @Test
    fun `二月天数正确`() {
        val feb2026 = YearMonth.of(2026, 2)
        val range = Dates.monthRange(feb2026)
        val start = Dates.fromEpochMillis(range.first)
        val endExclusive = Dates.fromEpochMillis(range.last + 1)
        assertEquals(LocalDate.of(2026, 2, 1), start)
        assertEquals(LocalDate.of(2026, 3, 1), endExclusive)
    }

    @Test
    fun `闰年二月`() {
        val feb2028 = YearMonth.of(2028, 2)
        val range = Dates.monthRange(feb2028)
        assertEquals(LocalDate.of(2028, 3, 1), Dates.fromEpochMillis(range.last + 1))
    }

    @Test
    fun `日期毫秒往返`() {
        val date = LocalDate.of(2026, 12, 13)
        assertEquals(date, Dates.fromEpochMillis(Dates.toEpochMillis(date)))
    }

    @Test
    fun `月末最后一天仍属本月`() {
        val dec = YearMonth.of(2026, 12)
        val range = Dates.monthRange(dec)
        val lastDayMillis = Dates.toEpochMillis(LocalDate.of(2026, 12, 31))
        assertTrue(lastDayMillis in range)
    }

    @Test
    fun `下月第一天不属本月`() {
        val dec = YearMonth.of(2026, 12)
        val range = Dates.monthRange(dec)
        val nextMonthMillis = Dates.toEpochMillis(LocalDate.of(2027, 1, 1))
        assertTrue(nextMonthMillis !in range)
    }

    @Test
    fun `月份显示`() {
        assertEquals("2026年12月", Dates.formatMonth(YearMonth.of(2026, 12)))
    }

    @Test
    fun `日期显示`() {
        assertEquals("12月13日", Dates.formatDay(LocalDate.of(2026, 12, 13)))
    }
}