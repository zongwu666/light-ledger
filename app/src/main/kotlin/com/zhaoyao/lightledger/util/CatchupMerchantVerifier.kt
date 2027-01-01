package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TxRecord
import java.util.Locale
import kotlin.math.abs

/** v1.40：一键补漏时核对商户名的结果；v1.41 增强带标签 / 冒号的乱备注解析 */
data class VerifiedMerchant(
    val merchant: String,
    val note: String,
    /** 与屏幕标题原文相比，商户名是否被修正（清洗 / 换候选 / 规范成账本里的正式商户名） */
    val changed: Boolean,
)

/** v1.41：历史流水一次性商户名修复结果（只含需要改的字段） */
data class ExistingMerchantRepair(
    val merchant: String,
    val note: String? = null,
)

/**
 * v1.40：补漏读到的商户名核对器。
 *
 * 屏幕 OCR / 无障碍读账单列表时常见的商户名问题：
 *  - 标题位置读成「商户消费 / 扫二维码付款 / 转账 / 一卡通 / 零钱」等交易类型或支付方式，真正的店名在副标题里；
 *  - 副标题里的分类标签（餐饮美食 / 日用百货…）被当成商户；
 *  - OCR 错字（瑞幸咖非）或乱码、图标字符；
 *  - 账本里已有正式账单 / 支付记录的正确商户名，可以拿来纠正补漏读到的名字，反过来也能修正旧补漏记录里被认错的商户。
 *
 * 规则：只拿「非屏幕补漏来源」的账本商户（正式导入账单、支付页、通知、手动记录）当权威参照，
 * 旧屏幕补漏记录不作为权威，避免把一次 OCR 错字扩散到新记录；只有一字之差（长度 ≥ 3）才按 OCR 错字纠正。
 */
object CatchupMerchantVerifier {

    private val PLATFORM_FALLBACK = setOf(
        "微信支付", "微信", "支付宝", "支付宝支付", "云闪付", "账单", "账单明细", "交易账单",
    )

    /** 交易类型 / 支付方式 / 泛化入口，不是真正的商户名 */
    private val SOFT_NOISE = setOf(
        "商户消费", "扫二维码付款", "扫二维码支付", "二维码付款", "二维码收款", "扫码付款",
        "群收款", "转账", "微信红包", "红包", "零钱", "零钱通", "余额宝", "花呗", "借呗",
        "银行卡", "信用卡", "储蓄卡", "一卡通", "校园卡", "生活缴费", "生活服务缴费",
        "手机充值", "话费充值", "充值提现", "零钱提现", "信用卡还款", "微信转账", "支付宝转账",
        "收款", "付款", "支付", "消费", "收入", "支出", "不计收支", "退款", "交易关闭",
        "当前状态", "支付凭证", "账单详情", "全部账单", "筛选", "搜索", "收支统计", "月账单",
        "常见问题", "导出账单", "账单", "交易提醒", "支付成功", "付款成功", "交易成功",
        "收款方", "付款方", "交易对方", "商户", "商家", "店铺", "订单", "账单分类", "交易分类",
        "支付方式", "付款方式", "收款方式", "交易类型", "商品说明", "商品名称", "备注", "转账备注",
        "已存入零钱", "转入零钱通", "零钱通转入", "零钱通转出", "自动扣费", "免密支付",
        "收到转账", "发起转账", "转账收入", "转账支出", "转账给他人",
        // v1.51：支付页 / 帮助页上的功能入口文案，不是商户名
        "使用说明", "帮助中心", "在线客服", "联系客服", "客服中心", "意见反馈",
    )

    /** 新版支付宝 / 微信账单列表里的「交易分类」标签，不是商户名 */
    private val CATEGORY_LABELS = setOf(
        "餐饮美食", "美食餐饮", "日用百货", "交通出行", "文化休闲", "休闲娱乐", "充值缴费",
        "生活缴费", "生活服务", "医疗健康", "服饰装扮", "数码电器", "住房物业", "教育培训",
        "转账红包", "信用借还", "投资理财", "保险", "公益捐赠", "购物百货", "爱车养车",
        "其他", "购物", "餐饮", "交通", "娱乐", "医疗", "学习", "通讯", "居住", "人情",
        "工资", "奖金", "理财", "兼职", "收入", "支出",
    )

    private val HARD_NOISE = setOf(
        "全部账单", "筛选", "搜索", "收支统计", "账单明细", "账单", "常见问题", "导出账单",
        "月账单", "本月支出", "本月收入", "当前状态", "更多", "完成", "今天", "昨天",
        "合计", "总计", "统计", "展开全部", "收起全部", "支付凭证", "交易提醒", "交易成功",
        "支付成功", "付款成功", "已收款", "已转账", "已退款", "退款成功",
    )

    private val TIME_OR_DATE = Regex(
        "^(" +
            "\\d{1,2}[:：]\\d{2}([:：]\\d{2})?" +
            "|(今天|昨天|前天)\\s*\\d{1,2}[:：]\\d{2}" +
            "|\\d{4}年\\d{1,2}月(\\d{1,2}日)?" +
            "|\\d{1,2}月\\d{1,2}日(\\s*\\d{1,2}[:：]\\d{2})?" +
            "|\\d{1,2}[-/.]\\d{1,2}(\\s+\\d{1,2}[:：]\\d{2})?" +
            "\\s*)$"
    )

    private val AMOUNT_LIKE = Regex("^[+\\-]?\\s*\\d{1,3}(,\\d{3})*(\\.\\d{1,2})?$")

    /** 账单详情 / 备注里常见的字段标签：标签本身不是商户名，冒号后的值才是 */
    private val LABEL_WORDS = listOf(
        "商户全称", "商户名称", "商家名称", "收款方全称", "付款方全称", "交易对方", "对方账户", "对方全称",
        "店铺名称", "商品说明", "商品名称", "交易说明", "转账备注", "订单备注", "备注说明",
        "收款方", "付款方", "收款人", "付款人", "转账对象", "商户", "商家", "店铺", "对方", "备注",
        "支付方式", "付款方式", "收款方式", "交易类型", "交易分类", "账单分类", "分类", "当前状态",
        "交易时间", "创建时间", "订单号", "交易单号", "商户单号", "支付方式",
    ).distinct().sortedByDescending { it.length }

    private val LABEL_ALTERNATION = LABEL_WORDS.joinToString("|") { Regex.escape(it) }
    private val LABEL_PREFIX = Regex("^(?:$LABEL_ALTERNATION)\\s*[:：]\\s*")
    private val ANY_LABEL_COLON = Regex("(?:$LABEL_ALTERNATION)\\s*[:：]")

    /** 明确写着「这是商户」的字段（优先于「商品说明」「备注」等字段里更长的文字） */
    private val MERCHANT_LABEL_WORDS = listOf(
        "商户全称", "商户名称", "商家名称", "收款方全称", "付款方全称", "交易对方", "对方账户", "对方全称",
        "店铺名称", "收款方", "付款方", "收款人", "付款人", "转账对象", "商户", "商家", "店铺", "对方",
    ).distinct().sortedByDescending { it.length }
    private val MERCHANT_LABEL_CAPTURE = Regex(
        "(?:" + MERCHANT_LABEL_WORDS.joinToString("|") { Regex.escape(it) } + ")\\s*[:：]\\s*(.+?)" +
            "(?=\\s*(?:$LABEL_ALTERNATION)\\s*[:：]|[·•|｜;；\\n]|$)"
    )
    private val TRANSFER_PREFIX = Regex(
        "^(?:(?:微信|支付宝|银行|云闪付)?转账给|转账|转给|转自|来自|收到)\\s*[-—–_:：·]?\\s*(?:转给|转自|来自|给|自)?\\s*(.+)$"
    )
    private val RECEIVED_TRANSFER = Regex("^收到(.+?)的?(?:微信|支付宝|云闪付|银行)?转账$")
    private val EDGE_JUNK = charArrayOf(
        ' ', '\u3000', '·', '•', '|', '｜', '-', '—', '–', '_', ';', '；', ',', '，', '。', '.', '、', ':', '：',
    )

    /** OCR 常在名字末尾带出只有标点 / 省略号的括号噪声，如「陈明远 (.)」「林晓雨（。。）」 */
    private val TRAILING_PUNCT_PAREN = Regex("\\s*[（(][^\\p{L}\\p{N}]*[）)]\\s*$")
    private val TRAILING_PAREN = Regex("\\s*[（(][^）)]*[）)]\\s*$")

    /**
     * v1.41：把单个候选串清洗成「可以拿去比较的商户名」：
     *  - 去除首尾分隔符 / 图标字符；
     *  - 剥掉「商户全称：」「收款方：」「支付方式：」等字段标签，取冒号后的值；
     *  - 截掉串尾附带的其他字段（如「瑞幸咖啡 支付方式：零钱」→「瑞幸咖啡」）；
     *  - 「转账-转给张三」「收到张三转账」→「张三」；
     *  - 不做「像不像真商户」的判定，最终是否可用由 [isUsableMerchant] 决定。
     */
    fun sanitizeCandidate(raw: String): String {
        var s = TextSanitizer.cleanField(raw).trim().trim(*EDGE_JUNK)
        if (s.isEmpty()) return ""
        // v1.50：去掉 OCR 尾巴上的标点括号噪声，避免把「陈明远 (.)」当成完整名字
        while (true) {
            val stripped = TRAILING_PUNCT_PAREN.replace(s, "").trim().trim(*EDGE_JUNK)
            if (stripped == s || stripped.isEmpty()) break
            s = stripped
        }
        // v1.49：OCR 常把「转账-转给张三」里的「给」认成「绘」，先修正这个固定搭配，
        // 否则后续 TRANSFER_PREFIX 剥不掉「转绘」，会把「转绘陈明远」当成商户名。
        if (s.startsWith("转帐")) s = "转账" + s.removePrefix("转帐")
        val ocrTransfer = Regex("^(转账\\s*[-—–_:：·]?\\s*)转绘").find(s)
        if (ocrTransfer != null) {
            s = ocrTransfer.groupValues[1] + "转给" + s.substring(ocrTransfer.range.last + 1)
        } else if (s.startsWith("转绘") && s.length >= 3) {
            s = "转给" + s.removePrefix("转绘")
        }
        var guard = 0
        while (guard++ < 4) {
            val m = LABEL_PREFIX.find(s)
            if (m != null && m.range.first == 0) {
                s = s.substring(m.range.last + 1).trim().trim(*EDGE_JUNK)
                if (s.isEmpty()) return ""
            } else {
                break
            }
        }
        val nextLabel = ANY_LABEL_COLON.find(s)
        if (nextLabel != null && nextLabel.range.first > 0) {
            s = s.substring(0, nextLabel.range.first).trim().trim(*EDGE_JUNK)
        }
        if (s.isEmpty() || s in LABEL_WORDS) return ""
        // 备注里明确写了「商户全称 / 收款方 / 交易对方：xxx」时，直接取该字段值（不被更长的商品说明抢走）
        MERCHANT_LABEL_CAPTURE.findAll(raw).forEach { m ->
            val v = sanitizeCandidate(m.groupValues[1])
            if (isUsableMerchant(v)) return v
        }
        RECEIVED_TRANSFER.find(s)?.let { m ->
            val name = m.groupValues[1].trim().trim(*EDGE_JUNK)
            if (name.isNotEmpty()) s = name
        }
        if (s.startsWith("转账") || s.startsWith("转给") || s.startsWith("转自") ||
            s.startsWith("来自") || s.startsWith("收到") || s.startsWith("微信转账") ||
            s.startsWith("支付宝转账") || s.startsWith("银行转账") || s.startsWith("云闪付转账")
        ) {
            TRANSFER_PREFIX.matchEntire(s)?.let { m ->
                val name = m.groupValues[1].trim().trim(*EDGE_JUNK)
                if (name.isNotEmpty() && !isSoftNoise(name) && !isPlatformFallback(name)) s = name
            }
        }
        return s.trim(*EDGE_JUNK)
    }

    /** 字段标签后面跟着冒号（或仍是纯标签）时，这个串不能直接当商户名 */
    private fun stillLooksLikeLabel(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty()) return false
        if (LABEL_PREFIX.containsMatchIn(s)) return true
        val m = ANY_LABEL_COLON.find(s)
        return m != null && m.range.first == 0
    }

    /**
     * 账本里可用于核对商户名的「权威商户」集合 + 旧屏幕补漏商户集合。
     * 正式导入账单 / 自动记账 / 手动记录为权威；`auto-wechat-screen` / `auto-alipay-screen` 不算权威。
     */
    class KnownMerchants internal constructor(
        private val authDisplay: Map<String, String>,
        private val authFreq: Map<String, Int>,
        private val screenKnown: Set<String>,
        private val allNames: List<String> = emptyList(),
        private val transferNames: List<String> = emptyList(),
    ) {
        fun isAuthoritative(raw: String): Boolean = authDisplay.containsKey(normKey(raw))

        fun isKnownScreen(raw: String): Boolean = screenKnown.contains(normKey(raw))

        /**
         * v1.50：账单列表会把长名字截断（如「微信红包-来自陈」），
         * 若前缀在账本里只对应同一个人名（或「林晓雨」这种短名是其它昵称的前缀），补全成完整名字；
         * 优先从转账记录里出现过的人名匹配，避免被「杨国福」这类店名干扰；对不上或有歧义时返回 null。
         */
        fun expandNameByPrefix(prefixRaw: String, batchNames: List<String> = emptyList()): String? {
            val p = normalizeNameForPrefix(prefixRaw)
            if (p.isEmpty()) return null
            // 优先用本次账单列表里本来就完整显示的红包发送人姓名（最直接的证据；
            // 例如同一批里完整出现过「微信红包-来自林晓雨」，就能消歧三个林姓联系人）
            if (hasPrefixMatch(batchNames, p)) return matchPrefix(batchNames, p)
            // 转账记录里的人名池出现多个候选时是真正有歧义，不能退回只保留短名的子集去瞎选
            if (hasPrefixMatch(transferNames, p)) return matchPrefix(transferNames, p)
            if (hasPrefixMatch(allNames, p)) return matchPrefix(allNames, p)
            return null
        }

        private fun hasPrefixMatch(pool: List<String>, p: String): Boolean =
            pool.any { it.length > p.length && normalizeNameForPrefix(it).startsWith(p) }

        private fun matchPrefix(pool: List<String>, p: String): String? {
            val matches = pool.filter { it.length > p.length && normalizeNameForPrefix(it).startsWith(p) }.distinct()
            if (matches.isEmpty()) return null
            if (matches.size == 1) return matches[0]
            val shortest = matches.minByOrNull { it.length } ?: return null
            val np = normalizeNameForPrefix(shortest)
            return if (matches.all { normalizeNameForPrefix(it).startsWith(np) }) shortest else null
        }

        private fun normalizeNameForPrefix(raw: String): String =
            raw.trim().trim('…', '.', ' ', '\u3000').lowercase(Locale.ROOT)

        /**
         * 按账本权威商户名规范化：先精确匹配；再对长度 ≥ 3 且只差一个字的候选做 OCR 错字纠正
         * （如「瑞幸咖非」→「瑞幸咖啡」）。找不到就返回 null，保持原样。
         */
        fun canonical(raw: String): String? {
            val s = sanitizeCandidate(raw)
            val n = normKey(s)
            if (n.isEmpty()) return null
            authDisplay[n]?.let { return it }
            if (n.length >= 3) {
                var best: String? = null
                var bestFreq = -1
                var bestSameLen = false
                for ((kn, display) in authDisplay) {
                    if (abs(kn.length - n.length) > 1 && !canAllowTwoEdits(n, kn)) continue
                    if (!isOneEditApart(n, kn) && !isOcrTwoEditApart(n, kn)) continue
                    val f = authFreq[kn] ?: 0
                    val sameLen = kn.length == n.length
                    if (f > bestFreq || (f == bestFreq && sameLen && !bestSameLen)) {
                        best = display
                        bestFreq = f
                        bestSameLen = sameLen
                    }
                }
                if (best != null) return best
            }
            return null
        }
    }

    fun knownFrom(records: List<TxRecord>): KnownMerchants {
        val authFreq = LinkedHashMap<String, Int>()
        val authDisplay = LinkedHashMap<String, String>()
        val screen = HashSet<String>()
        val names = LinkedHashSet<String>()
        val transferNames = LinkedHashSet<String>()
        for (r in records) {
            val m = sanitizeCandidate(r.merchant)
            if (!isUsableMerchant(m)) continue
            val n = normKey(m)
            if (n.length < 2) continue
            names.add(m)
            // v1.50：转账 / 红包记录里的收款人名字，用来优先补全「微信红包-来自X」这类被账单列表截断的姓名
            if (r.note.contains("转账") || r.merchant.contains("转账") || r.note.contains("微信转账")) {
                val base = sanitizeCandidate(TRAILING_PAREN.replace(m, ""))
                if (isUsableMerchant(base)) transferNames.add(base)
            }
            // v1.50：屏幕补漏 / 支付页自动识别 / 通知自动记账都可能带 OCR 错字（如「示例料技大学」），
            // 这些自动来源只作为候选名字，不再当权威参照；只有正式导入账单和手工记录才是权威商户名。
            if (RecordDedupe.isAutoLike(r)) {
                if (RecordDedupe.screenCatchupPlatform(r.source) != null) screen.add(n)
                continue
            }
            authFreq[n] = (authFreq[n] ?: 0) + 1
            val old = authDisplay[n]
            if (old == null || m.length > old.length) authDisplay[n] = m
        }
        return KnownMerchants(authDisplay, authFreq, screen, names.toList(), transferNames.toList())
    }

    fun isPlatformFallback(raw: String): Boolean = PLATFORM_FALLBACK.contains(TextSanitizer.cleanField(raw).trim())

    private fun isHardNoise(raw: String): Boolean = HARD_NOISE.contains(raw.trim())

    private fun isSoftNoise(raw: String): Boolean = SOFT_NOISE.contains(raw.trim())

    private fun isCategoryLabel(raw: String): Boolean = CATEGORY_LABELS.contains(raw.trim())

    private fun looksLikeTimeOrAmount(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty()) return false
        if (s.any { it == '¥' || it == '￥' }) return true
        if (TIME_OR_DATE.matches(s)) return true
        if (AMOUNT_LIKE.matches(s)) return true
        return false
    }

    /** 这个字符串能不能当成一个可信的商户名（用于核对旧记录 / 判断是否值得写入） */
    fun isUsableMerchant(raw: String): Boolean {
        val s = sanitizeCandidate(raw)
        if (s.isEmpty() || s.length > 40) return false
        if (!TextSanitizer.hasMeaningfulText(s)) return false
        if (stillLooksLikeLabel(s)) return false
        if (isHardNoise(s) || isSoftNoise(s) || isCategoryLabel(s)) return false
        if (isPlatformFallback(s)) return false
        if (RecordDedupe.isGenericMerchant(s)) return false
        if (looksLikeTimeOrAmount(s)) return false
        if (TextSanitizer.looksSuspicious(s)) return false
        val meaningful = s.count { it.isLetterOrDigit() }
        if (meaningful < 2) return false
        val digits = s.count { it.isDigit() }
        if (digits > 0 && meaningful == digits) return false
        return true
    }

    private fun scoreCandidate(raw: String, known: KnownMerchants, isTitle: Boolean): Int {
        val s = sanitizeCandidate(raw)
        if (s.isEmpty() || !TextSanitizer.hasMeaningfulText(s)) return -100
        if (isHardNoise(s)) return -100
        if (stillLooksLikeLabel(s)) return -100
        var score = if (isTitle) 1 else 0
        val cjk = s.count { it.code in 0x4E00..0x9FFF }
        val nonCjkAlnum = s.count { it.code < 128 && it.isLetterOrDigit() }
        val meaningful = cjk + nonCjkAlnum
        if (meaningful < 2) score -= 8
        if (isPlatformFallback(s) || RecordDedupe.isGenericMerchant(s)) score -= 12
        if (isSoftNoise(s)) score -= 10
        if (isCategoryLabel(s)) score -= 5
        if (looksLikeTimeOrAmount(s)) score -= 15
        if (s.length > 40) score -= 6
        score += minOf(cjk, 12) * 2 + minOf(nonCjkAlnum, 12)
        if (s.length in 1..40) score += 1
        if (known.canonical(s) != null) score += 10
        return score
    }

    private fun splitNote(note: String): List<String> {
        if (note.isBlank()) return emptyList()
        val cleaned = TextSanitizer.cleanField(note).trim()
        if (cleaned.isEmpty()) return emptyList()
        val coarse = cleaned.split(Regex("\\s*[·•|｜;；\\n]+\\s*|\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
        val out = LinkedHashSet<String>()
        for (seg in coarse) {
            val matches = ANY_LABEL_COLON.findAll(seg).toList()
            if (matches.isEmpty()) {
                val c = sanitizeCandidate(seg)
                if (c.isNotEmpty()) out.add(c)
                continue
            }
            val prefix = seg.substring(0, matches.first().range.first).trim()
            if (prefix.isNotEmpty()) sanitizeCandidate(prefix).takeIf { it.isNotEmpty() }?.let { out.add(it) }
            for (i in matches.indices) {
                val start = matches[i].range.last + 1
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else seg.length
                val value = seg.substring(start, end).trim()
                val c = sanitizeCandidate(value)
                if (c.isNotEmpty()) out.add(c)
            }
        }
        return out.toList()
    }

    private val RED_PACKET_FROM = Regex("^微信红包\\s*[-—–_:：]?\\s*来自\\s*(.+)$")
    private val TRANSFER_TO_TITLE = Regex("^((?:微信|支付宝|银行|云闪付)?转账\\s*[-—–_:：]?\\s*转给|转账给|转给)\\s*(.+)$")

    /**
     * v1.50：从一条账单列表标题里取出「本来就完整显示」的微信红包发送人姓名；
     * 被列表截断（末尾带 … / ..）或不是红包标题时返回 null。
     */
    internal fun fullRedPacketSender(rawTitle: String): String? {
        val raw = TextSanitizer.cleanField(rawTitle).trim()
        if (raw.endsWith("…") || raw.endsWith(".") || raw.endsWith("。")) return null
        val sender = RED_PACKET_FROM.matchEntire(raw)?.groupValues?.get(1)
            ?.trim()?.trim(*EDGE_JUNK) ?: return null
        if (sender.length !in 2..4) return null
        if (!sender.all { it.code in 0x4E00..0x9FFF }) return null
        return sender.takeIf { isUsableMerchant("微信红包-来自$it") }
    }

    /**
     * v1.50：微信 / 支付宝账单列表会把个人名截断（如「微信红包-来自陈」「转账-转给陈」）。
     * 当截断前缀在账本里能唯一补全成一个人名时，补全成完整名字，避免把半截名字写进账本。
     */
    private fun completeTruncatedTitle(
        rawTitle: String,
        known: KnownMerchants,
        batchNames: List<String> = emptyList(),
    ): String {
        val raw = TextSanitizer.cleanField(rawTitle).trim()
        RED_PACKET_FROM.matchEntire(raw)?.let { m ->
            val sender = m.groupValues[1].trim().trim(*EDGE_JUNK).trimEnd('…', '.')
            if (sender.length in 1..4) {
                known.expandNameByPrefix(sender, batchNames)?.let { return "微信红包-来自$it" }
            }
        }
        TRANSFER_TO_TITLE.matchEntire(raw)?.let { m ->
            val person = m.groupValues[2].trim().trim(*EDGE_JUNK).trimEnd('…', '.')
            if (person.length in 1..4) {
                known.expandNameByPrefix(person, batchNames)?.let { return m.groupValues[1] + it }
            }
        }
        return rawTitle
    }

    /**
     * 核对一条补漏记录的商户名：
     *  - 在标题与备注的各个片段里，挑最像真实商户名的一个（跳过「商户消费 / 一卡通 / 转账 / 餐饮美食」等）；
     *  - 清洗乱码、图标字符与首尾空白；
     *  - 能匹配到账本里的权威商户名时规范过去（含一字之差的 OCR 错字）。
     * 找不到可用商户时退回平台名（微信支付 / 支付宝），不编造店名。
     */
    fun verify(
        rawTitle: String,
        rawNote: String,
        fallbackMerchant: String,
        known: KnownMerchants,
        batchNames: List<String> = emptyList(),
    ): VerifiedMerchant {
        val completedTitle = completeTruncatedTitle(rawTitle, known, batchNames)
        val titleClean = sanitizeCandidate(completedTitle)
        val noteParts = splitNote(rawNote)
        val noteClean = noteParts.joinToString(" · ").ifBlank { TextSanitizer.cleanField(rawNote).trim() }
        val rawTrim = rawTitle.trim()
        var pickedFromTitle = false
        var picked = ""
        if (isUsableMerchant(titleClean)) {
            picked = titleClean
            pickedFromTitle = true
            // 标题可用但不是账本里的权威商户名，而备注里恰好有权威商户名（例如标题是商品名、备注里才是店名）
            if (known.canonical(titleClean) == null) {
                val authInNote = noteParts.firstOrNull { it != titleClean && isUsableMerchant(it) && known.isAuthoritative(it) }
                if (authInNote != null) {
                    picked = authInNote
                    pickedFromTitle = false
                }
            }
        } else {
            var bestScore = Int.MIN_VALUE
            var bestPart = ""
            // 备注里明确有「商户全称 / 收款方 / 交易对方：xxx」时优先用它，别被更长的商品说明抢走
            val explicit = MERCHANT_LABEL_CAPTURE.findAll(rawNote).firstNotNullOfOrNull { m ->
                sanitizeCandidate(m.groupValues[1]).takeIf { isUsableMerchant(it) }
            }
            if (explicit != null) {
                picked = explicit
                pickedFromTitle = false
            } else {
                for (p in noteParts) {
                    if (!isUsableMerchant(p)) continue
                    val sc = scoreCandidate(p, known, isTitle = false)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestPart = p
                    }
                }
                if (bestPart.isNotEmpty()) {
                    picked = bestPart
                    pickedFromTitle = false
                }
            }
        }
        if (picked.isEmpty()) {
            val fb = TextSanitizer.cleanField(fallbackMerchant).trim().ifBlank { "账单" }.take(40)
            val keptNote = noteClean.take(80)
            return VerifiedMerchant(
                merchant = fb,
                note = if (keptNote == fb) "" else keptNote,
                changed = fb != rawTrim,
            )
        }
        var chosen = picked
        val canonical = known.canonical(chosen)
        if (canonical != null && isUsableMerchant(canonical)) chosen = canonical

        val remaining = ArrayList<String>()
        if (!pickedFromTitle) {
            // 商户名取自备注：原标题若是分类标签 / 交易说明就留在备注里（软噪声 / 平台名跳过）
            if (titleClean.isNotEmpty() && !isHardNoise(titleClean) && !isSoftNoise(titleClean) &&
                !isPlatformFallback(titleClean) && titleClean != chosen
            ) {
                remaining.add(titleClean)
            }
            var skippedPicked = false
            for (p in noteParts) {
                if (!skippedPicked && p == picked) {
                    skippedPicked = true
                    continue
                }
                if (p != chosen && !isHardNoise(p)) remaining.add(p)
            }
        } else {
            for (p in noteParts) {
                if (p != chosen && !isHardNoise(p)) remaining.add(p)
            }
        }
        // v1.49：从「转账-转给张三 / 收到张三转账」里剥出商户名后，把「转账」留在备注里，
        // 既保留这笔钱的转账语境，也避免自动分类丢掉「人情」等关键词提示。
        if (pickedFromTitle && remaining.none { it.contains("转账") }) {
            transferNoteHint(rawTitle)?.let { remaining.add(0, it) }
        }
        val note = remaining.distinct().filter { it.isNotBlank() && it != chosen }.joinToString(" · ").take(80)
        val finalMerchant = chosen.trim().take(40)
        return VerifiedMerchant(
            merchant = finalMerchant,
            note = if (note == finalMerchant) "" else note,
            changed = finalMerchant != rawTrim,
        )
    }

    /** 标题里被 TRANSFER_PREFIX 剥掉的转账类前缀 → 备注保留词「转账」；不是转账标题返回 null */
    private fun transferNoteHint(raw: String): String? {
        val s = TextSanitizer.cleanField(raw).trim()
        return if (s.startsWith("转账") || s.startsWith("转给") || s.startsWith("转自") ||
            s.startsWith("微信转账") || s.startsWith("支付宝转账") ||
            s.startsWith("银行转账") || s.startsWith("云闪付转账") || s.startsWith("收到")
        ) "转账" else null
    }

    /**
     * 账本里已有一笔同一交易（补漏判重命中）时核对它的商户名，返回应该改成的商户名；无需修改返回 null。
     *  - 旧商户是空白 / 泛化平台名 / 商户消费 / 一卡通 / 分类标签 / 乱码 → 用补漏核对后的商户名替换；
     *  - 旧商户可用，但补漏读到的是账本里的权威商户名而旧的不是 → 用权威商户名（修正旧补漏记录的 OCR 错字）；
     *  - 旧商户本身是某权威商户的一字错字 → 纠正为权威商户；
     *  - 其余情况保持旧商户不动，避免来回改。
     */
    fun betterMerchantForExisting(
        curRaw: String,
        parsedRaw: String,
        known: KnownMerchants,
        preferParsedForAuto: Boolean = false,
    ): String? {
        val rawTrim = TextSanitizer.cleanField(curRaw).trim()
        val cur = sanitizeCandidate(curRaw)
        val parsed = sanitizeCandidate(parsedRaw)
        if (!isUsableMerchant(parsed)) return null
        if (!isUsableMerchant(cur)) return parsed
        val parsedCanon = known.canonical(parsed) ?: parsed
        val curCanon = known.canonical(cur) ?: cur
        val parsedAuth = known.isAuthoritative(parsed) || known.isAuthoritative(parsedCanon)
        val curAuth = known.isAuthoritative(cur)
        if (parsedAuth && !curAuth) return parsedCanon
        if (curCanon != cur && curCanon != parsedCanon) return curCanon
        // v1.50：旧记录是支付页/通知/屏幕自动识别的，这次从官方账单列表读到了更完整的名字
        // （如截断的「微信红包-来自陈」补全为「微信红包-来自陈明远」，或单字 OCR 错字），以新读到的为准。
        if (preferParsedForAuto && parsedCanon != cur && parsedCanon != curCanon &&
            (isOneEditApart(cur, parsedCanon) || parsedCanon.startsWith(cur) || cur.startsWith(parsedCanon))
        ) {
            return parsedCanon
        }
        if (cur != rawTrim) return cur
        return null
    }

    /**
     * v1.41：对账本里已有的一条流水做「一次性商户名体检」，返回需要改的商户名 / 备注；无需修改返回 null。
     *  - 商户带字段标签或可剥前缀（「商户全称：瑞幸咖啡」）→ 清洗成「瑞幸咖啡」；
     *  - 商户是空白以外的泛化词 / 分类 / 交易类型 / 乱码 → 从备注里找真商户，找不到退回平台名；
     *  - 屏幕补漏来源的旧记录商户若是权威商户的一字错字 → 纠正为权威写法；
     *  - 原本就是正常商户名的不动，避免误伤用户手动备注。
     */
    fun repairExistingMerchant(
        rawMerchant: String,
        rawNote: String,
        fallbackMerchant: String,
        known: KnownMerchants,
        screenSource: Boolean,
    ): ExistingMerchantRepair? {
        val rawM = TextSanitizer.cleanField(rawMerchant).trim()
        val rawN = TextSanitizer.cleanField(rawNote).trim()
        if (rawM.isEmpty()) return null
        val cleanM = sanitizeCandidate(rawM)
        // 1) 标签前缀 / 可剥前后缀：直接清洗成干净商户名
        if (isUsableMerchant(cleanM)) {
            if (cleanM != rawM) {
                val hint = transferNoteHint(rawM)?.takeIf { !rawN.contains(it) && !cleanM.contains(it) }
                val newNote = when {
                    hint == null -> null
                    rawN.isBlank() -> hint
                    else -> "$hint · $rawN".take(80)
                }
                return ExistingMerchantRepair(merchant = cleanM.take(40), note = newNote)
            }
            if (screenSource) {
                val canon = known.canonical(cleanM)
                if (canon != null && canon != cleanM && isUsableMerchant(canon)) {
                    return ExistingMerchantRepair(merchant = canon.take(40))
                }
            }
            return null
        }
        // 2) 旧商户不可用：从备注 / 标题里挑一个可信商户；找不到则退回平台名（原始商户本身不可用，不会更差）
        val verified = verify(rawM, rawN, fallbackMerchant, known)
        val newM = sanitizeCandidate(verified.merchant).take(40)
        if (newM.isEmpty() || newM == rawM) return null
        val newNote = if (rawN.isBlank()) {
            verified.note.take(80).ifBlank { null }
        } else if (verified.note.isNotBlank() && verified.note != rawN) {
            verified.note.take(80)
        } else {
            null
        }
        return ExistingMerchantRepair(merchant = newM, note = newNote)
    }

    private fun normKey(raw: String): String =
        sanitizeCandidate(raw).lowercase(Locale.ROOT).replace(Regex("\\s+"), "")

    /** 两个等长 / 差一字的串是否只差一个字符（用于 OCR 错字纠正） */
    internal fun isOneEditApart(a: String, b: String): Boolean {
        if (a == b) return false
        val la = a.length
        val lb = b.length
        if (abs(la - lb) > 1) return false
        var i = 0
        var j = 0
        var diff = 0
        while (i < la && j < lb) {
            if (a[i] == b[j]) {
                i++
                j++
                continue
            }
            if (++diff > 1) return false
            if (la == lb) {
                i++
                j++
            } else if (la > lb) {
                i++
            } else {
                j++
            }
        }
        if (i < la || j < lb) diff++
        return diff <= 1
    }

    /** v1.50：长中文商户名偶发两处 OCR 错字（如「示例科料枝大学」vs「示例科技大学」）的保守容错 */
    private fun canAllowTwoEdits(a: String, b: String): Boolean =
        a.length >= 5 && b.length >= 5 && abs(a.length - b.length) <= 2 &&
            a.all { it.code in 0x4E00..0x9FFF } && b.all { it.code in 0x4E00..0x9FFF }

    private fun isOcrTwoEditApart(a: String, b: String): Boolean {
        if (!canAllowTwoEdits(a, b)) return false
        if (a.first() != b.first() || a.last() != b.last()) return false
        if (abs(a.length - b.length) > 2) return false
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > 2) return false
            for (j in 0..b.length) prev[j] = cur[j]
        }
        return prev[b.length] <= 2
    }
}