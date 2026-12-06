package com.tiegongji.core.time

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 时钟抽象：解析与展示都通过它拿"现在"，便于单测注入固定时间。
 */
interface TjClock {
    fun nowMillis(): Long
    fun zone(): ZoneId
}

object SystemTjClock : TjClock {
    override fun nowMillis(): Long = System.currentTimeMillis()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

object Time {
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val DATETIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月")

    private val IMPORT_DATE_TIME_FORMATS = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy/MM/dd HH:mm",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyyMMddHHmmss",
    ).map { DateTimeFormatter.ofPattern(it) }

    fun toLocalDate(millis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    fun toLocalDateTime(millis: Long, zone: ZoneId): LocalDateTime =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()

    fun toMillis(dt: LocalDateTime, zone: ZoneId): Long =
        dt.atZone(zone).toInstant().toEpochMilli()

    fun monthStart(ym: YearMonth, zone: ZoneId): Long =
        ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun monthEndExclusive(ym: YearMonth, zone: ZoneId): Long =
        ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun dayStart(millis: Long, zone: ZoneId): Long =
        toLocalDate(millis, zone).atStartOfDay(zone).toInstant().toEpochMilli()

    fun formatDate(millis: Long, zone: ZoneId): String = toLocalDate(millis, zone).format(DATE_FMT)

    fun formatTime(millis: Long, zone: ZoneId): String = toLocalDateTime(millis, zone).format(TIME_FMT)

    fun formatDateTime(millis: Long, zone: ZoneId): String =
        toLocalDateTime(millis, zone).format(DATETIME_FMT)

    fun formatMonth(ym: YearMonth): String = ym.format(MONTH_FMT)

    private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** "12月06日 周六" */
    fun formatDayLabel(millis: Long, zone: ZoneId): String {
        val date = toLocalDate(millis, zone)
        return "${date.monthValue}月${"%02d".format(date.dayOfMonth)}日 ${WEEKDAYS[date.dayOfWeek.value - 1]}"
    }

    fun currentMonth(clock: TjClock): YearMonth = YearMonth.now(clock.zone())

    fun currentMonth(nowMillis: Long, zone: ZoneId): YearMonth =
        YearMonth.from(toLocalDate(nowMillis, zone))

    /** 导入用：解析 "2026-12-06 12:34:56" 等常见格式 */
    fun parseDateTime(raw: String): LocalDateTime? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        for (fmt in IMPORT_DATE_TIME_FORMATS) {
            try {
                return LocalDateTime.parse(text, fmt)
            } catch (_: Exception) {
                // try next
            }
        }
        return null
    }

    fun parseDateTimeToMillis(raw: String, zone: ZoneId): Long? =
        parseDateTime(raw)?.let { toMillis(it, zone) }
}
