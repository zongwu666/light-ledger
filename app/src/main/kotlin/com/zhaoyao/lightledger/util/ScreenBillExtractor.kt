package com.zhaoyao.lightledger.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 屏幕上读到的一个文字节点（无障碍节点或本机 OCR 行），坐标为屏幕像素，纯数据方便单测 */
data class ScreenTextNode(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val centerY: Int get() = (top + bottom) / 2
    val centerX: Int get() = (left + right) / 2
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val width: Int get() = (right - left).coerceAtLeast(1)
}

/** 一屏账单列表提取结果：rows 可直接交给 BillScreenParser.parseRows；lastDate 供下一页做日期兜底 */
data class ScreenBillPage(
    val rows: List<List<String>>,
    val lastDate: LocalDate?,
    val headerCount: Int = 0,
)

/**
 * v1.35：从微信 / 支付宝「账单」列表屏幕（无障碍节点或本机 OCR）里提取一行行流水文字。
 *
 * 思路：
 *  - 列表每行右侧有一个带两位小数的金额；以金额为锚点，把同一行附近的商户 / 说明 / 时间归到一行；
 *  - 识别「12月22日 周二 / 今天 / 昨天」等日期分组标题，补到只显示「17:16」的行上，避免把 12-22 的账记成今天；
 *  - 汇总区、筛选栏、按钮等不会产生金额锚点或被过滤，不会当成流水。
 */
object ScreenBillExtractor {

    private val DATE_HEADER = Regex(
        "^(今天|昨天|\\d{4}年\\d{1,2}月\\d{1,2}日|\\d{1,2}月\\d{1,2}日)(?:\\s*(?:周|星期)[一二三四五六日天])?$"
    )
    private val BARE_TIME = Regex("^(\\d{1,2})[:：](\\d{2})$")
    private val HAS_DATE_CONTEXT = Regex(
        "(今天|昨天|\\d{4}年\\d{1,2}月\\d{1,2}日|\\d{1,2}月\\d{1,2}日|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d{1,2}[-/.]\\d{1,2})"
    )
    private val PURE_NUMBER = Regex("^\\d[\\d,]*\\.\\d{2}$")
    private val SIGN_ONLY = Regex("^[+\\-−＋－–—﹣¥￥]{1,3}$")
    /** v1.39：月份标题行（如「2026年12月」「2026年12月 支出¥123.45」）不是流水文本 */
    private val MONTH_TITLE_ONLY = Regex("^\\d{4}\\s*年\\s*\\d{1,2}\\s*月(\\s*(支出|收入|合计).*)?$")

    private val IGNORE_TEXTS = setOf(
        "账单", "全部账单", "筛选", "搜索", "统计", "常见问题", "导出账单", "收支分析", "账单分类",
        "全部交易", "全部", "支出", "收入", "合计", "总计", "当前状态", "交易状态", "更多", "完成",
        "交易提醒", "账单详情", "常见问题解答",
    )

    /** OCR / 无障碍节点 → 一屏行文本；不会产生任何副作用 */
    fun extractPage(
        rawNodes: List<ScreenTextNode>,
        screenW: Int,
        screenH: Int,
        fallbackDate: LocalDate?,
        today: LocalDate,
        // v1.36：微信「账单明细」WebView 底部没有 Tab 栏，日期可能落在 0.91H 以下；可放宽底部可读区
        bottomGuardFrac: Float = 0.91f,
    ): ScreenBillPage {
        if (screenW <= 0 || screenH <= 0) return ScreenBillPage(emptyList(), fallbackDate)
        // v1.47：先拆开 OCR 把「商户 / 优惠 + 金额」合并成的一行（如「示例大学 -12.50」→ 商户 + -12.50），
        // 再合并被切开的「-¥」与「15.90」碎片
        val normalized = rawNodes.mapNotNull { normalizeNode(it, screenW, screenH, bottomGuardFrac) }
        val nodes = mergeAmountFragments(splitInlineTrailingAmount(normalized))
        if (nodes.isEmpty()) return ScreenBillPage(emptyList(), fallbackDate)

        // 先找日期分组标题；记录 y 坐标，供每个金额行匹配「上方最近的日期标题」
        val headers = ArrayList<Triple<Int, LocalDate, String>>()
        for (n in nodes) {
            val m = DATE_HEADER.matchEntire(n.text) ?: continue
            val date = parseHeaderDate(m.groupValues[1], today) ?: continue
            headers.add(Triple(n.centerY, date, m.groupValues[1]))
        }
        headers.sortBy { it.first }

        // v1.36：微信账单明细顶部汇总栏「支出¥923.57 收入¥214.40」不是流水，不能当金额锚点；
        // 汇总栏位于屏幕上部（<0.24H），把同高 ±80px 内的金额节点（即使 OCR 把「¥214.40」单独切出来）排除。
        val summaryYs = nodes.filter { n ->
            n.centerY < screenH * 0.24f &&
                (n.text.contains("支出") || n.text.contains("收入") || n.text.contains("收支统计"))
        }.map { it.centerY }

        // 金额锚点：只认真实账单右侧主金额列，排除优惠 / 红包 / 时间误识别等杂金额；
        // 同一行出现两个金额（主金额 + 小字优惠）时只保留字号更大、更靠上的主金额
        val allAmountLike = nodes.filter { isAmountText(it.text) }.toSet()
        val rawAmountNodes = nodes.filter { it in allAmountLike }
            .filter { a -> summaryYs.none { sy -> kotlin.math.abs(sy - a.centerY) <= 80 } }
        val amountNodes = selectPrimaryAmountNodes(rawAmountNodes, screenW, screenH)
        if (amountNodes.isEmpty()) {
            return ScreenBillPage(emptyList(), headers.lastOrNull()?.second ?: fallbackDate, headers.size)
        }

        val amountSet = allAmountLike
        val headerSet = nodes.filter { DATE_HEADER.matches(it.text) }.toSet()
        val bandHalf = (screenH * 0.045f).toInt().coerceIn(84, 150)
        // v1.36：支付宝列表的日期时间（12-19 21:37）在商户 / 金额下方约 140~160px，比原来的 bandHalf 更远；
        // 日期类文字一律优先归给「它上方最近的金额」，避免归错到下一行。
        val dateBandHalf = (screenH * 0.10f).toInt().coerceIn(200, 330)

        // 每个非金额、非标题文字归到最近的一个金额行（距离必须在同一行范围内且唯一）
        val byAmount = LinkedHashMap<ScreenTextNode, MutableList<ScreenTextNode>>()
        for (a in amountNodes) byAmount[a] = ArrayList()
        for (n in nodes) {
            if (n in amountSet || n in headerSet) continue
            val looksDate = HAS_DATE_CONTEXT.containsMatchIn(n.text) || BARE_TIME.matches(n.text) ||
                n.text.startsWith("今天") || n.text.startsWith("昨天")
            var best: ScreenTextNode? = null
            var bestDist = Int.MAX_VALUE
            if (looksDate) {
                for (a in amountNodes) {
                    // 只认位于该日期文字上方（或同一水平线）的金额，且最多看 dateBandHalf
                    if (a.centerY > n.centerY + 24) continue
                    val d = n.centerY - a.centerY
                    if (d <= dateBandHalf && d < bestDist) {
                        best = a
                        bestDist = d
                    }
                }
            }
            if (best == null) {
                for (a in amountNodes) {
                    val d = kotlin.math.abs(n.centerY - a.centerY)
                    if (d <= bandHalf && d < bestDist) {
                        best = a
                        bestDist = d
                    }
                }
            }
            if (best != null) byAmount[best]?.add(n)
        }

        var lastHeaderDate: LocalDate? = fallbackDate
        val rows = ArrayList<List<String>>()
        var lastResolvedDate = headers.lastOrNull()?.second ?: fallbackDate
        for (a in amountNodes) {
            val header = headers.lastOrNull { it.first < a.centerY - 8 }
            val rowDate = header?.second ?: lastHeaderDate ?: fallbackDate
            // v1.46：只有真的存在日期标题 / 上一页兜底日期时才算「今天」，
            // 不能在没有日期上下文时把裸时间（如 12:30）默认当成今天——否则昨天的账单会被复制成今天。
            val contextLabel: String? = when {
                header != null -> header.third
                fallbackDate != null -> formatFullDate(fallbackDate)
                else -> null
            }
            val members = byAmount[a].orEmpty()
                .sortedWith(compareBy<ScreenTextNode> { it.top }.thenBy { it.left })
            // v1.46：支付宝部分版本把日期「12-28」和时分「21:37」拆成两个节点；
            // 先合并成「12-28 21:37」，避免只取到日期而按 12:00 记、或漏掉日期被当今天。
            val memberTexts = mergeSplitDateAndTime(
                members.map { it.text }.filter { it !in IGNORE_TEXTS }
            )
            val texts = ArrayList<String>()
            var timeInjected = false
            var hasAnyTimeNode = false
            var hasExplicitDate = false
            var ambiguousBareTime = false
            for (t in memberTexts) {
                if (HAS_DATE_CONTEXT.containsMatchIn(t) || t.startsWith("今天") || t.startsWith("昨天")) {
                    hasExplicitDate = true
                }
                val isBare = BARE_TIME.matches(t)
                val looksTime = isBare ||
                    BillScreenParser.parseTimeLabel(t, timeNowFor(today), java.time.ZoneId.systemDefault()) != null ||
                    t.startsWith("今天") || t.startsWith("昨天")
                if (looksTime) {
                    if (isBare && contextLabel == null) {
                        // 没有任何日期上下文，裸 HH:mm 无法判断今天还是昨天；宁可不记也不能记成今天
                        ambiguousBareTime = true
                        continue
                    }
                    hasAnyTimeNode = true
                    val enriched = if (contextLabel != null) enrichTimeLabel(t, contextLabel) else t
                    if (!timeInjected) {
                        texts.add(enriched)
                        timeInjected = true
                    }
                    continue
                }
                // 行内的重复文字（OCR 偶发把同一文字切两行）保留一次
                if (texts.none { it == t }) texts.add(t)
            }
            // 只有裸时间、又没有任何日期标题/行内日期：整行丢弃，防止跨天复制
            if (ambiguousBareTime && !hasAnyTimeNode && !hasExplicitDate) continue
            // 没有识别到时间时，不能凭空补「今天 12:00」：微信「账单明细」每行都自带日期，
            // 没读到日期的行通常是翻页/滚动时被屏幕底边截断的半行，应跳过，下一页还会完整出现。
            // 只有确实存在日期分组标题（支付宝 / 微信原生账单列表）或上一页兜底日期时才用分组日期补 12:00。
            if (!hasAnyTimeNode) {
                if (contextLabel != null) texts.add("$contextLabel 12:00") else continue
            }
            if (texts.isEmpty()) continue
            texts.add(a.text.trim())
            rows.add(texts)
            // 列表从新到旧排列：下一页的日期兜底应跟随当前最后一行的日期，不能取 max（否则跨天时下一页会用错日期）
            if (rowDate != null) lastResolvedDate = rowDate
        }
        return ScreenBillPage(rows, lastResolvedDate, headers.size)
    }

    private fun normalizeNode(
        n: ScreenTextNode,
        screenW: Int,
        screenH: Int,
        bottomGuardFrac: Float = 0.91f,
    ): ScreenTextNode? {
        // v1.39：清掉图标字体私用区字符（PUA）、控制符和零宽字符，否则商户名/备注会带「乱码方块」
        val t = TextSanitizer.cleanField(n.text)
            .replace('\u3000', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        if (t.isEmpty()) return null
        if (t.length > 120) return null
        // 月份标题（2026年12月 / 2026年12月账单）不是流水文字
        if (MONTH_TITLE_ONLY.matches(t)) return null
        val top = n.top.coerceIn(0, screenH)
        val bottom = n.bottom.coerceIn(0, screenH)
        if (bottom - top <= 0) return null
        val cy = (top + bottom) / 2
        // 只读账单列表内容区，排除状态栏 / 顶部导航 / 底部 Tab
        if (cy < screenH * 0.11f || cy > screenH * bottomGuardFrac) return null
        val left = n.left.coerceIn(0, screenW)
        val right = n.right.coerceIn(left + 1, screenW)
        if (right - left < 2) return null
        return ScreenTextNode(t, left, top, right, bottom)
    }

    /** v1.47：把 OCR 合并成一行的「商户 / 优惠 + 末尾金额」拆回两个节点，金额贴右对齐便于当锚点 */
    private val TRAILING_AMOUNT_WS = Regex(
        "^(.+?)\\s+([+\\-−＋－–—﹣]?\\s*[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})*|\\d+)\\.\\d{2})$"
    )
    private val TRAILING_AMOUNT_SYMBOL = Regex(
        "^(.+?[^\\d.,])\\s*([+\\-−＋－–—﹣]?\\s*[¥￥]\\s*(?:\\d{1,3}(?:,\\d{3})*|\\d+)\\.\\d{2})$"
    )

    private fun splitInlineTrailingAmount(nodes: List<ScreenTextNode>): List<ScreenTextNode> {
        if (nodes.isEmpty()) return nodes
        val out = ArrayList<ScreenTextNode>(nodes.size)
        for (n in nodes) {
            if (isAmountText(n.text)) {
                out.add(n)
                continue
            }
            val m = TRAILING_AMOUNT_WS.matchEntire(n.text) ?: TRAILING_AMOUNT_SYMBOL.matchEntire(n.text)
            if (m == null) {
                out.add(n)
                continue
            }
            val prefix = m.groupValues[1].trim()
            val amount = m.groupValues[2].replace(Regex("\\s+"), "")
            if (prefix.isEmpty() || BillScreenParser.parseAmountText(amount) == null) {
                out.add(n)
                continue
            }
            // 按字符占宽估算拆分位置：金额部分贴原节点右边，前缀保持左边
            val totalChars = (prefix.length + amount.length).coerceAtLeast(1)
            val amountLeft = (n.right - (n.width * (amount.length.toFloat() / totalChars)).toInt())
                .coerceIn(n.left + 1, n.right - 1)
            out.add(ScreenTextNode(prefix, n.left, n.top, (amountLeft - 2).coerceAtLeast(n.left + 1), n.bottom))
            out.add(ScreenTextNode(amount, amountLeft, n.top, n.right, n.bottom))
        }
        return out
    }

    /**
     * v1.47：真实流水金额都在屏幕右侧；优惠 / 红包 / 日期误识别的数字可能在左边或同行的较小字号里。
     * 1) 先只保留右列金额候选（centerX >= 0.52W）；
     * 2) 同一行纵向相邻（±150px 内）有多个金额候选时，只保留字号最高（height 最大）的主金额，字号相同取更靠上、更靠右的。
     */
    private fun selectPrimaryAmountNodes(
        candidates: List<ScreenTextNode>,
        screenW: Int,
        screenH: Int,
    ): List<ScreenTextNode> {
        if (candidates.isEmpty()) return emptyList()
        val rightMin = screenW * 0.52f
        val right = candidates.filter { it.centerX >= rightMin }
        if (right.isEmpty()) return emptyList()
        val sorted = right.sortedWith(compareBy<ScreenTextNode> { it.centerY }.thenBy { it.top })
        val clusterGap = (screenH * 0.055f).toInt().coerceIn(90, 150)
        val out = ArrayList<ScreenTextNode>()
        var i = 0
        while (i < sorted.size) {
            var j = i + 1
            val anchorY = sorted[i].centerY
            while (j < sorted.size && sorted[j].centerY - anchorY <= clusterGap) j++
            val cluster = sorted.subList(i, j)
            out.add(
                cluster.maxWith(
                    compareBy<ScreenTextNode>({ it.height }, { -it.top }, { it.right })
                )
            )
            i = j
        }
        return out.sortedBy { it.centerY }
    }

    /** OCR 有时把「-¥」与「9.00」切成两个相邻节点：合并成金额文本 */
    private fun mergeAmountFragments(nodes: List<ScreenTextNode>): List<ScreenTextNode> {
        if (nodes.size < 2) return nodes
        val removed = HashSet<ScreenTextNode>()
        val added = ArrayList<ScreenTextNode>()
        for (sign in nodes) {
            if (sign in removed) continue
            if (!SIGN_ONLY.matches(sign.text)) continue
            if (sign.text.isEmpty()) continue
            // 没有数字部分的不合并（单独的 '-' / '¥' 不是金额）；只合并紧邻右侧的两位小数数字
            val num = nodes.filter { it !== sign && it !in removed && PURE_NUMBER.matches(it.text) }
                .filter { kotlin.math.abs(it.centerY - sign.centerY) <= sign.height / 2 + 12 }
                .filter { it.left >= sign.right - 8 && it.left - sign.right <= 120 }
                .minByOrNull { it.left - sign.right }
                ?: continue
            removed.add(sign)
            removed.add(num)
            added.add(
                ScreenTextNode(
                    text = sign.text + num.text,
                    left = minOf(sign.left, num.left),
                    top = minOf(sign.top, num.top),
                    right = maxOf(sign.right, num.right),
                    bottom = maxOf(sign.bottom, num.bottom),
                )
            )
        }
        if (removed.isEmpty()) return nodes
        return nodes.filter { it !in removed } + added
    }

    fun isAmountText(text: String): Boolean {
        val t = text.trim()
        if (t.length < 4 || t.length > 16) return false
        return BillScreenParser.parseAmountText(t) != null
    }

    /** v1.46：把同一行里被拆开的「日期」和「时分」拼回一个完整时间，例如 12-28 + 21:37 → 12-28 21:37 */
    private val DATE_ONLY_TOKEN = Regex(
        "^(今天|昨天|\\d{4}年\\d{1,2}月\\d{1,2}日|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d{1,2}月\\d{1,2}日|\\d{1,2}[-/.]\\d{1,2})$"
    )

    private fun mergeSplitDateAndTime(texts: List<String>): List<String> {
        val dateIdx = texts.indexOfFirst { DATE_ONLY_TOKEN.matches(it) }
        val timeIdx = texts.indexOfFirst { BARE_TIME.matches(it) }
        if (dateIdx < 0 || timeIdx < 0) return texts
        val out = ArrayList<String>(texts.size)
        for ((i, t) in texts.withIndex()) {
            when (i) {
                dateIdx -> out.add("${texts[dateIdx]} ${texts[timeIdx]}")
                timeIdx -> Unit
                else -> out.add(t)
            }
        }
        return out
    }

    private fun enrichTimeLabel(timeText: String, dateLabelText: String): String {
        val t = timeText.trim()
        if (t.isEmpty()) return dateLabelText
        if (HAS_DATE_CONTEXT.containsMatchIn(t)) return t
        // "今天 17:16" / "昨天 17:16" 自身已带日期语义
        if (t.startsWith("今天") || t.startsWith("昨天")) return t
        if (BARE_TIME.matches(t) && dateLabelText != "今天") {
            return "$dateLabelText $t"
        }
        return t
    }

    fun parseHeaderDate(token: String, today: LocalDate): LocalDate? {
        return try {
            when {
                token == "今天" -> today
                token == "昨天" -> today.minusDays(1)
                token.contains("年") -> {
                    val m = Regex("^(\\d{4})年(\\d{1,2})月(\\d{1,2})日$").matchEntire(token) ?: return null
                    LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                }
                else -> {
                    val m = Regex("^(\\d{1,2})月(\\d{1,2})日$").matchEntire(token) ?: return null
                    var d = LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                    if (d.isAfter(today.plusDays(1))) d = d.minusYears(1)
                    d
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun formatFullDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.US))

    /** 只用于判断某个文字是否像时间；不参与最终时间归属 */
    private fun timeNowFor(today: LocalDate): Long =
        today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() + 12 * 3600_000L
}