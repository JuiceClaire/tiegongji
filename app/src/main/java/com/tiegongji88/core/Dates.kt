package com.tiegongji88.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 日期一律用设备本地时区，账单按「哪天发生的」归月，不用 UTC 免得跨月错账。 */
object Dates {

    fun zone(): ZoneId = ZoneId.systemDefault()

    fun today(): LocalDate = LocalDate.now(zone())

    fun currentMonth(): YearMonth = YearMonth.from(today())

    fun toEpochMillis(date: LocalDate): Long =
        date.atStartOfDay(zone()).toInstant().toEpochMilli()

    fun fromEpochMillis(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate()

    /** 某个月的起止毫秒（左闭右开），查库用。 */
    fun monthRange(month: YearMonth): LongRange {
        val start = toEpochMillis(month.atDay(1))
        val endExclusive = toEpochMillis(month.plusMonths(1).atDay(1))
        return start until endExclusive
    }

    fun formatMonth(month: YearMonth): String = "${month.year}年${month.monthValue}月"

    fun formatDay(date: LocalDate): String = "${date.monthValue}月${date.dayOfMonth}日"
}