package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** 从账单页屏幕上读到的一行流水（尚未入库） */
data class ParsedBill(
    val title: String,
    val note: String,
    val amountCents: Long,
    val type: Int,
    val timeMillis: Long,
    val timeLabel: String,
    val extId: String,
)

/**
 * 纯逻辑：把「账单页上看到的一行行文字」解析成流水。
 * 不依赖 Android，方便单元测试；实际取文字的工作由 AutoBillAccessibilityService 完成。
 */
object BillScreenParser {

    /** 金额必须带两位小数，避免把时间 12:05、序号、筛选里的数字误当金额 */
    private val AMOUNT_RE = Regex("^([+\\-−＋－–—﹣])?\\s*[¥￥]?\\s*(\\d{1,3}(?:,\\d{3})*|\\d+)\\.(\\d{2})$")

    /** 不导入的行：退款 / 关闭 / 未付款等（钱没有真正花出去或不是这笔支出） */
    private val SKIP_ROW_WORDS = listOf(
        "已全额退款", "全额退款", "已退款", "退款成功", "退款", "交易关闭", "已关闭",
        "待付款", "等待付款", "未付款", "支付失败", "扣款失败", "已取消", "已撤销", "已冻结",
    )

    /** 页面上的汇总 / 功能入口文案，不是一笔流水 */
    private val SUMMARY_TEXTS = setOf(
        "支出", "收入", "合计", "总计", "统计", "筛选", "搜索", "全部账单", "账单分类", "常见问题", "导出账单",
    )

    /** 交易状态 / 装饰性文字，不参与商户名和备注 */
    private val NOISE_TEXTS = setOf(
        ">", "›", "·", "•", "详情", "查看详情", "交易成功", "支付成功", "已收款", "已转账",
        "已存入零钱", "已到账", "当前状态", "全部交易", "全部", "微信支付", "账单明细", "收支统计",
        "月账单", "本月支出", "本月收入", "支付凭证", "交易提醒", "展开全部", "收起全部", "更多",
        "使用说明", "帮助中心", "在线客服", "联系客服", "客服中心", "意见反馈",
    )

    /**
     * v1.39：交易类型 / 支付方式这类文字常在账单行里出现，但不能当商户名（除非整行只剩它）。
     * 以前直接用 titleParts.first()，OCR 或无障碍把「一卡通 / 商户消费 / 零钱」排前面时，
     * 真正的商户名就被挤到备注里，列表显示的文字和自动分类全都错。
     */
    private val SOFT_NOISE_TEXTS = setOf(
        "商户消费", "扫二维码付款", "二维码收付款", "二维码收款", "微信红包", "群收款", "转账",
        "充值提现", "信用卡还款", "零钱提现", "零钱充值", "生活缴费", "手机充值", "Q币充值", "AA收款",
        "零钱", "零钱通", "银行卡", "信用卡", "花呗", "余额宝", "余额", "一卡通", "校园卡", "校园一卡通",
        "支付宝", "支付宝支付", "微信", "云闪付", "收入", "支出", "不计收支",
    )

    private val MONTH_ONLY = Regex("^\\d{4}\\s*年\\s*\\d{1,2}\\s*月.*$")

    private val INCOME_HINTS = listOf("收入", "收款", "到账", "转入", "工资", "奖金", "利息", "收益", "分红")

    private val HM_REGEX = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})")

    fun parseRows(
        rows: List<List<String>>,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        sourceKey: String = "wechat",
    ): List<ParsedBill> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val out = ArrayList<ParsedBill>()
        val idCount = HashMap<String, Int>()

        for (raw in rows) {
            // v1.39：清掉图标字体 / 控制字符 / 零宽字符，否则无障碍节点里的 \uE600 会变成「乱码商户」
            val texts = raw.map { TextSanitizer.cleanField(it) }
                .filter { it.isNotEmpty() }
                .filter { it.any { ch -> ch.isLetterOrDigit() || ch == '¥' || ch == '￥' } }
            if (texts.size < 2) continue

            val joined = texts.joinToString(" ")

            // 1) 跳过退款 / 未付款 / 已关闭等行
            if (SKIP_ROW_WORDS.any { joined.contains(it) }) continue

            // 2) 金额必须恰好一个（汇总行、活动行往往有多个金额 → 跳过）
            val amountHits = texts.mapNotNull { parseAmountText(it) }
            if (amountHits.size != 1) continue
            val hit = amountHits[0]

            // 3) 跳过汇总 / 功能入口行
            if (texts.any { it in SUMMARY_TEXTS }) continue

            // 4) 标题、备注、时间
            val nonAmount = texts.filter { AMOUNT_RE.matches(it) != true }
            var timeMillis: Long? = null
            var timeLabel = ""
            var timeIdx = -1
            for (i in nonAmount.indices) {
                val ms = parseTimeLabel(nonAmount[i], now, zone)
                if (ms != null) {
                    timeMillis = ms
                    timeLabel = nonAmount[i]
                    timeIdx = i
                    break
                }
            }
            val titleParts = nonAmount.filterIndexed { i, t ->
                i != timeIdx && t !in NOISE_TEXTS && t != "支出" && t != "收入" && t != "合计" &&
                    !MONTH_ONLY.matches(t)
            }.map { it.trim() }.filter { it.isNotEmpty() && TextSanitizer.hasMeaningfulText(it) }
            if (titleParts.isEmpty()) continue

            // 商户名优先选「像店名」的那一段：跳过交易类型 / 支付方式 / 图标残片
            val preferredIdx = titleParts.indexOfFirst { it !in SOFT_NOISE_TEXTS }
                .let { if (it >= 0) it else titleParts.indexOfFirst { TextSanitizer.hasMeaningfulText(it) } }
            val titleIdx = if (preferredIdx >= 0) preferredIdx else 0
            val title = titleParts[titleIdx].take(40)
            val rawNote = titleParts.filterIndexed { i, _ -> i != titleIdx }.joinToString(" · ").take(80)
            val note = if (rawNote == title) "" else rawNote

            val type = when (hit.second) {
                TYPE_INCOME -> TYPE_INCOME
                TYPE_EXPENSE -> TYPE_EXPENSE
                else -> if (INCOME_HINTS.any { joined.contains(it) }) TYPE_INCOME else TYPE_EXPENSE
            }

            val finalTime = timeMillis ?: now
            val dateHint = if (timeLabel.isNotBlank()) timeLabel else {
                Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
            }
            val key = "$sourceKey|$title|$note|${hit.first}|$type|$dateHint"
            val base = "auto-$sourceKey-${stableHash(key)}"
            val n = (idCount[base] ?: 0) + 1
            idCount[base] = n
            val extId = if (n == 1) base else "$base-$n"

            out.add(
                ParsedBill(
                    title = title,
                    note = note,
                    amountCents = hit.first,
                    type = type,
                    timeMillis = finalTime,
                    timeLabel = timeLabel,
                    extId = extId,
                )
            )
        }
        return out
    }

    /** 解析纯金额文本（如 "-¥28.50"、"¥1,234.00"、" +¥5,000.00"）。返回 Pair(分, 类型)；无正负号时类型为 -1 表示待定 */
    fun parseAmountText(text: String): Pair<Long, Int>? {
        val m = AMOUNT_RE.matchEntire(text.trim()) ?: return null
        val whole = m.groupValues[2].replace(",", "").toLongOrNull() ?: return null
        val frac = m.groupValues[3].toLongOrNull() ?: return null
        val cents = whole * 100 + frac
        if (cents <= 0L || cents > 9_999_999_999L) return null
        val sign = m.groupValues[1]
        val type = when (sign) {
            "+", "＋" -> TYPE_INCOME
            "-", "−", "－", "–", "—", "﹣" -> TYPE_EXPENSE
            else -> -1
        }
        return cents to type
    }

    /**
     * 解析账单列表里的时间文字：12:05 / 昨天 15:20 / 今天 09:10 / 12月21日 20:15 /
     * 2026年12月21日 20:15 / 2026-12-21 20:15 / 12-21 20:15 等。解析不了返回 null。
     */
    fun parseTimeLabel(raw: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val t = raw.trim().replace('\u00A0', ' ').replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        try {
            // 12:05（今天的账单列表最常见）
            Regex("^(\\d{1,2})[:：](\\d{2})$").matchEntire(t)?.let { m ->
                val ms = at(today, m.groupValues[1].toInt(), m.groupValues[2].toInt(), zone)
                // 列表里只显示时分：比现在还晚一点 → 应该是昨天的
                return if (ms > now + 10 * 60_000L) at(today.minusDays(1), m.groupValues[1].toInt(), m.groupValues[2].toInt(), zone) else ms
            }
            Regex("^昨天(.*)$").matchEntire(t)?.let { m ->
                val (h, mi) = hourMinute(m.groupValues[1]) ?: return null
                return at(today.minusDays(1), h, mi, zone)
            }
            Regex("^今天(.*)$").matchEntire(t)?.let { m ->
                val (h, mi) = hourMinute(m.groupValues[1]) ?: return null
                return at(today, h, mi, zone)
            }
            Regex("^(\\d{4})年(\\d{1,2})月(\\d{1,2})日\\s*(.*)$").matchEntire(t)?.let { m ->
                val tail = m.groupValues[4]
                val (h, mi) = if (tail.isBlank()) (12 to 0) else (hourMinute(tail) ?: return null)
                val d = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                return at(d, h, mi, zone)
            }
            Regex("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})\\s*(.*)$").matchEntire(t)?.let { m ->
                val tail = m.groupValues[4]
                val (h, mi) = if (tail.isBlank()) (12 to 0) else (hourMinute(tail) ?: return null)
                val d = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                return at(d, h, mi, zone)
            }
            Regex("^(\\d{1,2})月(\\d{1,2})日\\s*(.*)$").matchEntire(t)?.let { m ->
                // v1.31：日期没有带时分（如「12月31日」）时按当天 12:00 记，以前直接返回 null 导致整行被丢
                val tail = m.groupValues[3]
                val (h, mi) = if (tail.isBlank()) (12 to 0) else (hourMinute(tail) ?: return null)
                var d = LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                if (d.isAfter(today.plusDays(1))) d = d.minusYears(1)
                return at(d, h, mi, zone)
            }
            Regex("^(\\d{1,2})[-/.](\\d{1,2})\\s+(.+)$").matchEntire(t)?.let { m ->
                val (h, mi) = hourMinute(m.groupValues[3]) ?: return null
                var d = LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                if (d.isAfter(today.plusDays(1))) d = d.minusYears(1)
                return at(d, h, mi, zone)
            }
            Regex("^(\\d{1,2})[-/.](\\d{1,2})$").matchEntire(t)?.let { m ->
                var d = LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                if (d.isAfter(today.plusDays(1))) d = d.minusYears(1)
                return at(d, 12, 0, zone)
            }
        } catch (_: Exception) {
            return null
        }
        return null
    }

    private fun hourMinute(s: String): Pair<Int, Int>? {
        val m = HM_REGEX.find(s) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val mi = m.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || mi !in 0..59) return null
        return h to mi
    }

    private fun at(d: LocalDate, h: Int, m: Int, zone: ZoneId): Long =
        LocalDateTime.of(d, LocalTime.of(h.coerceIn(0, 23), m.coerceIn(0, 59)))
            .atZone(zone).toInstant().toEpochMilli()

    /** 稳定哈希（FNV-1a 64 位），跨进程 / 多次扫描结果一致，用于去重 extId */
    private fun stableHash(s: String): String {
        var h = -0x340d631b7bdddcdbL // FNV offset basis 14695981039346656037
        for (ch in s) {
            h = h xor ch.code.toLong()
            h *= 1099511628211L // FNV prime
        }
        return java.lang.Long.toHexString(h)
    }
}