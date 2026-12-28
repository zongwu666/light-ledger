package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TxRecord
import java.util.Locale
import kotlin.math.abs

/** v1.40：一键补漏时核对商户名的结果 */
data class VerifiedMerchant(
    val merchant: String,
    val note: String,
    /** 与屏幕标题原文相比，商户名是否被修正（清洗 / 换候选 / 规范成账本里的正式商户名） */
    val changed: Boolean,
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

    /**
     * 账本里可用于核对商户名的「权威商户」集合 + 旧屏幕补漏商户集合。
     * 正式导入账单 / 自动记账 / 手动记录为权威；`auto-wechat-screen` / `auto-alipay-screen` 不算权威。
     */
    class KnownMerchants internal constructor(
        private val authDisplay: Map<String, String>,
        private val authFreq: Map<String, Int>,
        private val screenKnown: Set<String>,
    ) {
        fun isAuthoritative(raw: String): Boolean = authDisplay.containsKey(normKey(raw))

        fun isKnownScreen(raw: String): Boolean = screenKnown.contains(normKey(raw))

        /**
         * 按账本权威商户名规范化：先精确匹配；再对长度 ≥ 3 且只差一个字的候选做 OCR 错字纠正
         * （如「瑞幸咖非」→「瑞幸咖啡」）。找不到就返回 null，保持原样。
         */
        fun canonical(raw: String): String? {
            val s = TextSanitizer.cleanField(raw).trim()
            val n = normKey(s)
            if (n.isEmpty()) return null
            authDisplay[n]?.let { return it }
            if (n.length >= 3) {
                var best: String? = null
                var bestFreq = -1
                var bestSameLen = false
                for ((kn, display) in authDisplay) {
                    if (abs(kn.length - n.length) > 1) continue
                    if (!isOneEditApart(n, kn)) continue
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
        for (r in records) {
            val m = TextSanitizer.cleanField(r.merchant).trim()
            if (!isUsableMerchant(m)) continue
            val n = normKey(m)
            if (n.length < 2) continue
            if (RecordDedupe.screenCatchupPlatform(r.source) != null) {
                screen.add(n)
                continue
            }
            authFreq[n] = (authFreq[n] ?: 0) + 1
            val old = authDisplay[n]
            if (old == null || m.length > old.length) authDisplay[n] = m
        }
        return KnownMerchants(authDisplay, authFreq, screen)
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
        val s = TextSanitizer.cleanField(raw).trim()
        if (s.isEmpty() || s.length > 40) return false
        if (!TextSanitizer.hasMeaningfulText(s)) return false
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
        val s = TextSanitizer.cleanField(raw).trim()
        if (s.isEmpty() || !TextSanitizer.hasMeaningfulText(s)) return -100
        if (isHardNoise(s)) return -100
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
        return note.split(Regex("\\s+[·•|]\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * 核对一条补漏记录的商户名：
     *  - 在标题与备注的各个片段里，挑最像真实商户名的一个（跳过「商户消费 / 一卡通 / 转账 / 餐饮美食」等）；
     *  - 清洗乱码、图标字符与首尾空白；
     *  - 能匹配到账本里的权威商户名时规范过去（含一字之差的 OCR 错字）。
     * 找不到可用商户时退回平台名（微信支付 / 支付宝），不编造店名。
     */
    fun verify(rawTitle: String, rawNote: String, fallbackMerchant: String, known: KnownMerchants): VerifiedMerchant {
        val titleClean = TextSanitizer.cleanField(rawTitle).trim()
        val noteClean = TextSanitizer.cleanField(rawNote).trim()
        val noteParts = splitNote(noteClean)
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
        val note = remaining.distinct().filter { it.isNotBlank() && it != chosen }.joinToString(" · ").take(80)
        val finalMerchant = chosen.trim().take(40)
        return VerifiedMerchant(
            merchant = finalMerchant,
            note = if (note == finalMerchant) "" else note,
            changed = finalMerchant != rawTrim,
        )
    }

    /**
     * 账本里已有一笔同一交易（补漏判重命中）时核对它的商户名，返回应该改成的商户名；无需修改返回 null。
     *  - 旧商户是空白 / 泛化平台名 / 商户消费 / 一卡通 / 分类标签 / 乱码 → 用补漏核对后的商户名替换；
     *  - 旧商户可用，但补漏读到的是账本里的权威商户名而旧的不是 → 用权威商户名（修正旧补漏记录的 OCR 错字）；
     *  - 旧商户本身是某权威商户的一字错字 → 纠正为权威商户；
     *  - 其余情况保持旧商户不动，避免来回改。
     */
    fun betterMerchantForExisting(curRaw: String, parsedRaw: String, known: KnownMerchants): String? {
        val cur = TextSanitizer.cleanField(curRaw).trim()
        val parsed = TextSanitizer.cleanField(parsedRaw).trim()
        if (!isUsableMerchant(parsed)) return null
        if (!isUsableMerchant(cur)) return parsed
        val parsedCanon = known.canonical(parsed) ?: parsed
        val curCanon = known.canonical(cur) ?: cur
        val parsedAuth = known.isAuthoritative(parsed) || known.isAuthoritative(parsedCanon)
        val curAuth = known.isAuthoritative(cur)
        if (parsedAuth && !curAuth) return parsedCanon
        if (curCanon != cur && curCanon != parsedCanon) return curCanon
        return null
    }

    private fun normKey(raw: String): String =
        TextSanitizer.cleanField(raw).trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), "")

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
}