package com.zhaoyao.lightledger.util

import java.time.LocalDate
import java.time.YearMonth

/** v1.37：日期 / 月份边界规则——还没到的未来月份和未来日期一律不可选、不可翻 */
object DateBounds {
    /** 翻页范围只包含「过去 + 当前」，返回最早到最晚的页数（backPages 为可回看的月/日数） */
    fun pageCount(backPages: Int): Int = backPages.coerceAtLeast(0) + 1

    /** 最新一页（当前月/今天）的下标 */
    fun latestPage(backPages: Int): Int = backPages.coerceAtLeast(0)

    fun clampPage(page: Int, backPages: Int): Int = page.coerceIn(0, latestPage(backPages))

    fun isFutureMonth(ym: YearMonth, currentYm: YearMonth): Boolean = ym.isAfter(currentYm)

    fun isFutureDate(date: LocalDate, today: LocalDate): Boolean = date.isAfter(today)

    /** 若历史状态里残留了未来日期，回落到今天 */
    fun clampNotFuture(date: LocalDate, today: LocalDate): LocalDate =
        if (isFutureDate(date, today)) today else date
}