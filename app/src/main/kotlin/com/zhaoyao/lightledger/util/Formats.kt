package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.i18n.AppLanguage
import com.zhaoyao.lightledger.i18n.Lang
import com.zhaoyao.lightledger.i18n.monthLabel
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

val ZONE: ZoneId = ZoneId.systemDefault()

/** 123456 -> "1234.56" */
fun centsToPlain(cents: Long): String {
    val neg = cents < 0
    val abs = kotlin.math.abs(cents)
    return (if (neg) "-" else "") + (abs / 100) + "." + (abs % 100).toString().padStart(2, '0')
}

/** 123456 -> "¥1,234.56" */
fun centsToYuan(cents: Long): String {
    val neg = cents < 0
    val abs = kotlin.math.abs(cents)
    val whole = abs / 100
    val frac = (abs % 100).toString().padStart(2, '0')
    val grouped = whole.toString().reversed().chunked(3).joinToString(",").reversed()
    return (if (neg) "-" else "") + "¥" + grouped + "." + frac
}

/** "12.5" / "¥1,234.56" / "=1,234.56" / "CNY 8.80" -> cents（v1.32：清洗引号 / 等号 / 全角空格并防止溢出） */
fun parseYuanToCents(text: String): Long? {
    val cleaned = text.removePrefix("\uFEFF").trim()
        .replace("−", "-")
        .replace("¥", "").replace("￥", "")
        .replace(",", "").replace("，", "")
        .replace("元", "")
        .replace("CNY", "", ignoreCase = true).replace("RMB", "", ignoreCase = true)
        .replace("\"", "").replace("'", "").replace("=", "")
        .filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u3000' }
    if (cleaned.isEmpty()) return null
    return try {
        val cents = BigDecimal(cleaned).multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP)
        if (cents < BigDecimal(Long.MIN_VALUE) || cents > BigDecimal(Long.MAX_VALUE)) return null
        cents.toLong()
    } catch (_: Exception) {
        null
    }
}

/** 从支付通知文案里提取金额（v1.26：支持 ¥1,234.50 千分位，避免只截到逗号前的数字） */
private val NOTIFY_AMOUNT_YUAN_RE = Regex("(?:¥|￥|人民币)?\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)\\s*元")
private val NOTIFY_AMOUNT_SYMBOL_RE = Regex("(?:¥|￥)\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)")
private val NOTIFY_PAY_CONTEXT_RE = Regex("(已支付|支付成功|付款成功|已付款|成功付款|付款金额|实付|支付|付款|消费|支出|扣款|转账)")
private val NOTIFY_DISCOUNT_CONTEXT_RE = Regex("(优惠|立减|满减|红包|抵扣|返现|折扣|券|省|奖励|赠|抽奖|中奖|代金)")

private data class AmountCandidate(val start: Int, val end: Int, val cents: Long)

/**
 * v1.31：通知里可能同时有「红包 / 优惠」金额和实付金额（例如「使用5元红包，实付25元」
 * 「支付成功，立减1元，实付11元」），以前一律取第一个金额会记错。
 * 现在优先取靠近「实付 / 已支付 / 转账 / 消费」等关键词、且不紧挨着「优惠 / 立减 / 红包」的金额。
 */
fun parseNotificationAmount(text: String): Long? {
    val candidates = ArrayList<AmountCandidate>()
    for (re in listOf(NOTIFY_AMOUNT_YUAN_RE, NOTIFY_AMOUNT_SYMBOL_RE)) {
        for (m in re.findAll(text)) {
            val cents = parseYuanToCents(m.groupValues[1]) ?: continue
            val start = m.range.first
            if (candidates.none { it.start == start }) {
                candidates.add(AmountCandidate(start, m.range.last + 1, cents))
            }
        }
    }
    if (candidates.isEmpty()) return null
    candidates.sortBy { it.start }

    fun lastKeywordDistance(prefix: String, re: Regex): Int? {
        val m = re.findAll(prefix).lastOrNull() ?: return null
        return prefix.length - (m.range.last + 1)
    }

    fun isDiscount(c: AmountCandidate): Boolean {
        val prefix = text.substring(maxOf(0, c.start - 12), c.start)
        val suffix = text.substring(c.end, minOf(text.length, c.end + 4))
        val discDist = lastKeywordDistance(prefix, NOTIFY_DISCOUNT_CONTEXT_RE)
        val payDist = lastKeywordDistance(prefix, NOTIFY_PAY_CONTEXT_RE)
        // v1.31：如果紧挨金额的是「实付 / 已支付 / 付款…」等支付词，即使前 3 个字里出现「红包 / 优惠」
        // （例如「红包，实付25元」）也不能把实付金额当成优惠金额排除
        val prefixDisc = discDist != null && discDist <= 3 && (payDist == null || discDist < payDist)
        val suffixDisc = NOTIFY_DISCOUNT_CONTEXT_RE.containsMatchIn(suffix.take(3))
        return prefixDisc || suffixDisc
    }

    val nonDiscount = candidates.filterNot(::isDiscount)
    val pool = if (nonDiscount.isNotEmpty()) nonDiscount else candidates

    data class Scored(val candidate: AmountCandidate, val distance: Int)

    // v1.32：除了金额前面的「已支付 / 实付 / 消费」，也识别金额紧跟的「的支出 / 消费 / 付款…」
    // （支付宝真实通知就是「你有一笔3.54元的支出，点击领1元话费券」这种金额在关键词前面的写法）
    fun postPayDistance(c: AmountCandidate): Int? {
        val suffix = text.substring(c.end, minOf(text.length, c.end + 5))
        val m = NOTIFY_PAY_CONTEXT_RE.find(suffix) ?: return null
        return m.range.first
    }

    val withPayContext = pool.mapNotNull { c ->
        val prefix = text.substring(maxOf(0, c.start - 12), c.start)
        val preDist = lastKeywordDistance(prefix, NOTIFY_PAY_CONTEXT_RE)
        val postDist = postPayDistance(c)
        when {
            postDist != null -> Scored(c, postDist)
            preDist != null && preDist <= 8 -> Scored(c, preDist + 1)
            else -> null
        }
    }
    val chosen = withPayContext.minWithOrNull(compareBy<Scored> { it.distance }.thenBy { it.candidate.start })?.candidate
        ?: pool.first()
    return chosen.cents
}

/** 数字键盘算式求值：支持 + 和 -，例如 "12+8" -> 20；不合法返回 null */
fun evalAmountExpression(expr: String): BigDecimal? {
    var s = expr.trim().replace("＋", "+").replace("－", "-").replace("×", "*").replace("÷", "/")
    while (s.isNotEmpty() && (s.last() == '+' || s.last() == '-' || s.last() == '.')) s = s.dropLast(1)
    if (s.isEmpty()) return null
    if (!s.matches(Regex("[0-9+\\-.]+"))) return null
    var total = BigDecimal.ZERO
    var i = 0
    var sign = 1
    var any = false
    while (i < s.length) {
        val ch = s[i]
        if (ch == '+') { sign = 1; i++; continue }
        if (ch == '-') { sign = -1; i++; continue }
        val start = i
        while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
        val numStr = s.substring(start, i)
        val v = numStr.toBigDecimalOrNull() ?: return null
        total = total.add(v.multiply(BigDecimal(sign)))
        sign = 1
        any = true
    }
    return if (any) total else null
}

fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZONE).toLocalDate()

fun Long.toLocalDateTime(): LocalDateTime = Instant.ofEpochMilli(this).atZone(ZONE).toLocalDateTime()

fun LocalDate.startMillis(): Long = atStartOfDay(ZONE).toInstant().toEpochMilli()

fun LocalDate.endMillis(): Long = plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli()

fun YearMonth.startMillis(): Long = atDay(1).startMillis()

fun YearMonth.endMillis(): Long = plusMonths(1).atDay(1).startMillis()

fun monthKeyOf(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("yyyy-MM"))

fun monthKeyOf(millis: Long): String = monthKeyOf(millis.toLocalDate())

fun parseMonthKey(key: String): YearMonth = YearMonth.parse(key, DateTimeFormatter.ofPattern("yyyy-MM"))

fun YearMonth.toCn(): String = when (Lang.current) {
    AppLanguage.ZH_CN, AppLanguage.ZH_TW -> "${year}年${monthValue}月"
    AppLanguage.JA -> "${year}年${monthValue}月"
    AppLanguage.KO -> "${year}년 ${monthValue}월"
    AppLanguage.EN -> "${monthLabel(monthValue, Lang.current)} $year"
    AppLanguage.RU, AppLanguage.FR -> "${monthLabel(monthValue, Lang.current)} $year"
}

fun weekStart(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

fun weekdayCn(date: LocalDate): String {
    val idx = date.dayOfWeek.value - 1
    return when (Lang.current) {
        AppLanguage.ZH_CN -> "周" + "一二三四五六日"[idx]
        AppLanguage.ZH_TW -> "週" + "一二三四五六日"[idx]
        AppLanguage.EN -> listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[idx]
        AppLanguage.KO -> listOf("월", "화", "수", "목", "금", "토", "일")[idx]
        AppLanguage.JA -> listOf("月", "火", "水", "木", "金", "土", "日")[idx]
        AppLanguage.RU -> listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")[idx]
        AppLanguage.FR -> listOf("Lun", "Mar", "Mer", "Jeu", "Ven", "Sam", "Dim")[idx]
    }
}

fun formatDateHeader(date: LocalDate): String {
    val wd = weekdayCn(date)
    return when (Lang.current) {
        AppLanguage.ZH_CN -> "${date.monthValue}月${date.dayOfMonth}日 $wd"
        AppLanguage.ZH_TW -> "${date.monthValue}月${date.dayOfMonth}日 $wd"
        AppLanguage.EN -> "${monthLabel(date.monthValue, Lang.current)} ${date.dayOfMonth} · $wd"
        AppLanguage.KO -> "${date.monthValue}월 ${date.dayOfMonth}일 ($wd)"
        AppLanguage.JA -> "${date.monthValue}月${date.dayOfMonth}日($wd)"
        AppLanguage.RU -> "${date.dayOfMonth} ${monthLabel(date.monthValue, Lang.current)}, $wd"
        AppLanguage.FR -> "${date.dayOfMonth} ${monthLabel(date.monthValue, Lang.current)}, $wd"
    }
}

fun formatTime(millis: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(millis.toLocalDateTime())

private val DATE_TIME_REGEX = Regex(
    "(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})日?" +
        "(?:[\\s\\u00A0\\u3000T]+(\\d{1,2})\\s*[:：时]\\s*(\\d{1,2})(?:\\s*[:：分]\\s*(\\d{1,2}))?)?"
)

/**
 * 宽松解析日期时间：支持 2026-12-22 08:15:23、2026/12/22 8:15、2026年12月22日 等写法，
 * 以及 Excel 单元格里的日期序列号（如 46378.3437）。
 */
fun parseDateTimeMillis(text: String): Long? {
    val t = text.trim().trim('"', '\'', '\t')
    if (t.isEmpty()) return null
    DATE_TIME_REGEX.find(t)?.let { m ->
        try {
            val y = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            val d = m.groupValues[3].toInt()
            val h = m.groupValues[4].toIntOrNull() ?: 0
            val mi = m.groupValues[5].toIntOrNull() ?: 0
            val s = m.groupValues[6].toIntOrNull() ?: 0
            return LocalDateTime.of(y, mo, d, h, mi, s).atZone(ZONE).toInstant().toEpochMilli()
        } catch (_: Exception) {
            return null
        }
    }
    // Excel 1900 日期系统序列号（1970 年 ≈ 25569，2100 年 ≈ 73415）
    val serial = t.toDoubleOrNull()
    if (serial != null && serial > 20000 && serial < 80000) {
        val days = serial.toLong()
        val secs = Math.round((serial - days) * 86400).toInt()
        val date = LocalDate.of(1899, 12, 30).plusDays(days).atStartOfDay().plusSeconds(secs.toLong())
        return date.atZone(ZONE).toInstant().toEpochMilli()
    }
    return null
}