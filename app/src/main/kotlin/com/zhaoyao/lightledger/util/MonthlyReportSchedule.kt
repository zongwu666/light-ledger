package com.zhaoyao.lightledger.util

import java.time.Instant
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * v1.42：奶蛙月度总结的纯时间计算（单元测试友好，不依赖 Android）。
 * 规则：每月最后一天 23:00 触发本月报告。
 */
object MonthlyReportSchedule {
    private val YM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

    fun yearMonthOf(now: ZonedDateTime): String = now.format(YM_FMT)

    fun triggerAt(yearMonth: String, zone: ZoneId): ZonedDateTime {
        val ym = YearMonth.parse(yearMonth, YM_FMT)
        return ym.atEndOfMonth().atTime(LocalTime.of(23, 0)).atZone(zone)
    }

    /** 下一次触发时间：本月最后一天 23:00 还没到就是它，否则下个月最后一天 23:00（不会出现 2 月 28 日 +1 月 = 3 月 28 日的 bug） */
    fun nextTrigger(now: ZonedDateTime): ZonedDateTime {
        val ym = YearMonth.from(now)
        val thisEnd = ym.atEndOfMonth().atTime(LocalTime.of(23, 0)).atZone(now.zone)
        if (now.isBefore(thisEnd)) return thisEnd
        val nextYm = ym.plusMonths(1)
        return nextYm.atEndOfMonth().atTime(LocalTime.of(23, 0)).atZone(now.zone)
    }

    /**
     * 当前时间点「已经过了截止时间、应该已经生成」的最近月份：
     * 本月最后一天 23:00 之后 → 本月；否则 → 上个月。
     */
    fun lastDueMonth(now: ZonedDateTime): String {
        val ym = YearMonth.from(now)
        val thisEnd = ym.atEndOfMonth().atTime(LocalTime.of(23, 0)).atZone(now.zone)
        return if (!now.isBefore(thisEnd)) ym.format(YM_FMT) else ym.minusMonths(1).format(YM_FMT)
    }

    fun nextTriggerMillis(nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long =
        nextTrigger(Instant.ofEpochMilli(nowMillis).atZone(zone)).toInstant().toEpochMilli()

    /** 如「2026年12月31日 23:00」 */
    fun formatTrigger(trigger: ZonedDateTime): String =
        "${trigger.year}年${trigger.monthValue}月${trigger.dayOfMonth}日 23:00"

    fun nextTriggerLabel(nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String =
        formatTrigger(nextTrigger(Instant.ofEpochMilli(nowMillis).atZone(zone)))

    /** 用于测试注入：返回某个月份是否应该补生成 */
    fun shouldCatchUp(lastDueMonth: String, armedMonth: String, lastGeneratedMonth: String): Boolean {
        if (armedMonth.isBlank()) return false
        if (lastDueMonth < armedMonth) return false
        return lastDueMonth > lastGeneratedMonth
    }
}