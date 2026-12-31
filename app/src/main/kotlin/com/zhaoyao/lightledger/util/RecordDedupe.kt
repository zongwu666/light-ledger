package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TxRecord
import kotlin.math.abs

/**
 * v1.23：统一「账单流水」去重口径。
 *
 * 背景（用户反馈：分年度导入 2024–2026 账单后同一笔消费仍出现两条）：
 *  - 付款时无障碍 / 通知监听会自动记一笔（source=wechat/alipay/notify/auto，extId=auto-pay-… 或 notify-…，
 *    时间可能是付款页分钟精度或通知到达时刻，和账单里的「交易时间」相差几秒）；
 *  - 之后导入微信 / 支付宝年度账单，同一笔交易的交易单号完全不同、时间差几秒；
 *  - 旧逻辑只按「extId 完全相同」或「时间毫秒完全相同」判重，两边都匹配不上，于是同一笔被记成两条。
 *  - 另外跨年度账单范围重叠 / 合并账单回读时，同一交易单号可能带有 `#2` 后缀，旧逻辑也可能漏判。
 *
 * 本类只做纯计算，方便单元测试：账本导入、账单合并、旧数据修复都共用同一套规则。
 */
object RecordDedupe {
    /** 自动记账与账单的交易时间允许有偏差（通常几秒，最多不超过 2 分钟） */
    const val AUTO_BILL_WINDOW_MS = 120_000L
    /** 两份普通账单之间，缺少交易单号时允许的时间偏差 */
    const val BILL_FUZZY_WINDOW_MS = 90_000L
    /** 清理历史重复时，两份完全没有交易单号的账单要求更严格的时间窗口 */
    const val CLEANUP_BLANK_EXT_WINDOW_MS = 60_000L
    /** 两条自动记账记录来自不同入口（支付页 / 通知）时，商户名可能一个是平台名、一个是店名；只有极短时间内才视为同一笔 */
    const val AUTO_CROSS_SOURCE_WINDOW_MS = 15_000L

    // v1.29：预编译正则，避免每次启动清理检查成对流水时反复创建 Regex 拖慢启动
    private val NUMBERED_EXT_REGEX = Regex("^(.*)#(\\d+)$")

    data class NormalizedExt(
        val base: String,
        val numbered: Boolean,
        val family: String,
    )

    /** 平台族：合并账单里的「其他」和原始「shop」都归 other，避免合并后回读识别不出同一平台 */
    fun family(source: String): String = when {
        source.startsWith("wechat") || source.startsWith("auto-wechat") || source.startsWith("notify-wechat") -> "wechat"
        source.startsWith("alipay") || source.startsWith("auto-alipay") || source.startsWith("notify-alipay") -> "alipay"
        source.startsWith("tmall") -> "tmall"
        source.startsWith("taobao") -> "taobao"
        source.startsWith("pdd") -> "pdd"
        source.startsWith("jd") -> "jd"
        source.startsWith("mock") -> "mock"
        else -> "other"
    }

    /** v1.36：屏幕补漏来源（时间只有分钟精度：秒固定为 00）→ 所属平台 */
    fun screenCatchupPlatform(source: String): String? = when (source) {
        "auto-wechat-screen" -> "wechat"
        "auto-alipay-screen" -> "alipay"
        else -> null
    }

    /**
     * v1.36：屏幕补漏读到的流水只有「时:分」（秒=00），正式账单里的交易时间带秒（0~59 秒）；
     * 原来自动记录跨源判重要求 15 秒内才忽略商户差异，导致补漏结果和同一笔正式账单对不上而重复入库。
     * 规则：一方是屏幕补漏、另一方是同平台正式账单，金额 / 收支相同且 2 分钟内 → 视为同一笔。
     */
    private fun isScreenCatchupSamePlatformDuplicate(a: TxRecord, b: TxRecord, diff: Long): Boolean {
        if (diff > AUTO_BILL_WINDOW_MS) return false
        val pa = screenCatchupPlatform(a.source)
        // 只有「一方屏幕补漏 + 另一方同平台正式账单」才适用；两条都是屏幕补漏（例如同一分钟一笔转账 +12.00、
        // 一笔红包 +12.00，商户名不同）不能仅凭金额/收支相同就吞掉一笔
        if (pa != null && screenCatchupPlatform(b.source) == null && family(b.source) == pa) return true
        val pb = screenCatchupPlatform(b.source)
        if (pb != null && screenCatchupPlatform(a.source) == null && family(a.source) == pb) return true
        return false
    }

    /**
     * v1.36：补漏前自动记账失灵时，用户常在同一笔消费后几分钟内手动补记一笔（无商户、无备注）。
     * 一方是屏幕补漏、另一方是这种空白手动记录，金额 / 收支相同且 5 分钟内 → 视为同一笔，不再重复。
     */
    private fun isScreenCatchupManualDuplicate(a: TxRecord, b: TxRecord, diff: Long): Boolean {
        if (diff > 5 * 60_000L) return false
        val screen = if (screenCatchupPlatform(a.source) != null) a else if (screenCatchupPlatform(b.source) != null) b else return false
        val other = if (screen === a) b else a
        return other.source == "manual" &&
            normalizeText(other.merchant).isBlank() && normalizeText(other.note).isBlank()
    }

    /** 自动记账来源：无障碍支付页(auto-pay-…)、屏幕解析(auto-…)、通知监听(notify-…) */
    fun isAutoSource(source: String): Boolean =
        source.startsWith("auto") || source.startsWith("notify")

    fun isAutoExtBase(base: String): Boolean =
        base.startsWith("auto-") || base.startsWith("notify-")

    fun isAutoLike(r: TxRecord): Boolean {
        if (isAutoSource(r.source)) return true
        val ne = normalizeExt(r) ?: return false
        return isAutoExtBase(ne.base)
    }

    /** 把交易单号里 Excel 常见的包裹符号 / 空白 / 尾随制表符清理掉 */
    fun cleanExtRaw(raw: String): String {
        // 先只去掉空白 / 撇号 / 反引号，保留包裹双引号，避免 `="123\t"` 被提前删掉右引号
        var s = raw.replace("\uFEFF", "").trim().trim('\t', '\'', '`').trim()
        if (s.startsWith("=")) s = s.removePrefix("=").trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length - 1)
        }
        return s.trim().trim('\t', '"', '\'', '`').trim()
    }

    /**
     * 规范化交易单号。
     * BillImporter.uniqueExt 会给同一文件里重复出现的单号加 `#2`、`#3`…；这里把后缀拆出来，
     * 这样「原始文件里的 #2」和「合并账单回读得到的 #2」能对上，同时保留多商品同一订单的多行。
     */
    fun normalizeExt(r: TxRecord): NormalizedExt? {
        val cleaned = cleanExtRaw(r.extId)
        if (cleaned.isBlank()) return null
        val m = NUMBERED_EXT_REGEX.matchEntire(cleaned)
        val numbered = m != null && !m.groupValues[1].isBlank()
        val base = (if (numbered) m.groupValues[1] else cleaned).lowercase()
        if (base.isBlank()) return null
        return NormalizedExt(base = base, numbered = numbered, family = family(r.source))
    }

    /** 真实交易单号（不是 auto-pay-… 这类自动生成的辅助单号） */
    fun genuineExt(r: TxRecord): NormalizedExt? =
        normalizeExt(r)?.takeUnless { isAutoExtBase(it.base) }

    fun normalizeText(s: String): String =
        s.trim().lowercase().replace(Regex("\\s+"), " ")

    fun merchantCompatible(a: TxRecord, b: TxRecord): Boolean = merchantCompatible(a.merchant, b.merchant)

    fun merchantCompatible(merchantA: String, merchantB: String): Boolean {
        val x = normalizeText(merchantA)
        val y = normalizeText(merchantB)
        if (x.isBlank() || y.isBlank()) return false
        return x == y || x.contains(y) || y.contains(x)
    }

    /**
     * v1.31：通知 / 支付成功页里经常只有平台名（「微信支付」「支付宝」「淘宝」）而不是真实店名，
     * 这类「泛化商户」和正式账单里的真实店名不能当作两家不同商户，否则 2 分钟内会漏合并成两条。
     */
    private val GENERIC_MERCHANTS = listOf(
        "微信支付", "微信", "支付宝", "支付宝支付", "淘宝", "天猫", "京东", "拼多多", "抖音", "闲鱼",
        "交易提醒", "支付提醒", "付款提醒", "消费提醒", "服务通知", "支付成功", "付款成功",
        "账单", "账单明细", "交易账单", "银行卡支出提醒", "银行卡消费提醒", "账户变动", "动账提醒",
        "账单提醒", "扣款提醒", "还款提醒", "支出提醒", "月账单", "年度账单",
        "支付", "付款", "通知", "商家", "商户", "收款方", "测试支付",
    )

    fun isGenericMerchant(merchant: String): Boolean {
        val s = normalizeText(merchant)
        if (s.isBlank()) return false
        return GENERIC_MERCHANTS.any { s == it || (it.length >= 3 && s.contains(it)) }
    }

    private fun noteCompatible(a: TxRecord, b: TxRecord): Boolean {
        val x = normalizeText(a.note)
        val y = normalizeText(b.note)
        if (x.isBlank() || y.isBlank()) return false
        return x == y || x.contains(y) || y.contains(x)
    }

    fun notesCompatibleOrBlank(a: TxRecord, b: TxRecord): Boolean {
        val x = normalizeText(a.note)
        val y = normalizeText(b.note)
        return x.isBlank() || y.isBlank() || x == y || x.contains(y) || y.contains(x)
    }

    /**
     * 自动记账 vs 另一条记录（自动或正式账单）是否可能是同一笔付款：
     * 2 分钟内，且 15 秒内直接视为同一笔；超过 15 秒则要求商户匹配，或一方是泛化平台名 / 商户为空。
     * v1.31：两家明确不同的店（如「第一食堂」和「蜜雪冰城」）相隔 42 秒不再被误合并删除。
     */
    private fun autoCrossCompatible(a: TxRecord, b: TxRecord, diff: Long): Boolean {
        if (diff > AUTO_BILL_WINDOW_MS) return false
        if (diff <= AUTO_CROSS_SOURCE_WINDOW_MS) return true
        return normalizeText(a.merchant).isBlank() || normalizeText(b.merchant).isBlank() ||
            merchantCompatible(a, b) || isGenericMerchant(a.merchant) || isGenericMerchant(b.merchant)
    }

    private fun sameNonBlankMerchantAndNote(a: TxRecord, b: TxRecord): Boolean {
        val ma = normalizeText(a.merchant)
        val mb = normalizeText(b.merchant)
        val na = normalizeText(a.note)
        val nb = normalizeText(b.note)
        return ma.isNotBlank() && ma == mb && na.isNotBlank() && na == nb
    }

    /**
     * 强去重键（只针对真实交易单号）：
     *  - 普通交易单号（无 #n 后缀）：平台族 + 单号（同一笔交易无论时间差几秒、来自哪个年度文件都算同一笔）；
     *  - `#n` 后缀的单号：平台族 + 基础单号 + 金额 + 时间 + 收支，既允许跨文件去重，也保留同一订单的多个商品行。
     *
     * v1.24：不再把「时间 + 金额 + 收支」放进强键。
     * 旧实现里两条都有真实交易单号、但单号不同的账单只要同一秒同金额（例如一次买两份同价商品、
     * 同一秒两笔订单）就会被当成重复删掉一条；现在双方都有真实单号时只认交易单号本身。
     */
    fun strongKeys(r: TxRecord): List<String> {
        val out = ArrayList<String>(2)
        genuineExt(r)?.let { ne ->
            // v1.28：微信 / 支付宝支付账单里每一笔交易只有一个交易单号。
            // 旧版合并账单 / 重复导入时，同一行第二份会被 BillImporter.uniqueExt 加上 `#2`，
            // 旧规则只给 `#2` 行生成 e2 键、普通行只生成 e1 键，两边永远匹配不上，
            // 导致「xxx」和「xxx#2」两条同单号同金额同时间的记录一直留在账本里清不掉。
            // 支付平台按「基础单号 + 金额 + 收支」直接归为同一笔（不把 #n 当多商品行）；
            // 淘宝 / 天猫 / 拼多多 / 京东订单仍按 e2 保留同一订单的多商品行。
            if (ne.family == "wechat" || ne.family == "alipay") {
                out.add("e0|${ne.family}|${ne.base}|${r.amountCents}|${r.type}")
            }
            if (ne.numbered) {
                out.add("e2|${ne.family}|${ne.base}|${r.amountCents}|${r.timeMillis}|${r.type}")
            } else {
                out.add("e1|${ne.family}|${ne.base}|${r.amountCents}|${r.type}")
            }
        }
        return out
    }

    /** v1.28：微信 / 支付宝同一基础交易单号（无论是否带 #n 后缀）且金额、收支一致 → 同一笔 */
    private fun samePaymentBill(a: TxRecord, b: TxRecord, ea: NormalizedExt, eb: NormalizedExt): Boolean {
        if (ea.family != eb.family) return false
        if (ea.family != "wechat" && ea.family != "alipay") return false
        return ea.base == eb.base
    }

    /**
     * 导入时的判重（只在双方金额、收支类型相同时比较）：
     *  1. 两条都是自动记账（支付页 / 通知 / 屏幕解析）：时间差 ≤ 2 分钟，并且要么 15 秒内（同一笔付款被不同入口各记一次，
     *     商户名可能一个是平台名、一个是店名），要么商户名匹配；
     *  2. 一方是自动记账、一方是正式账单 / 手动记录：时间差 ≤ 2 分钟 → 同一笔；
     *  3. 双方都有真实交易单号：只认强去重键（同单号或同 #n 行），即使同一秒同金额但单号不同也绝不合并；
     *  4. 一方有交易单号、一方没有：时间差 ≤ 90 秒且商户或商品说明匹配 → 同一笔；
     *  5. 双方都没有交易单号：时间差 ≤ 90 秒且商户匹配（或者时间完全相同）→ 同一笔。
     */
    fun isImportDuplicate(a: TxRecord, b: TxRecord): Boolean {
        if (a.amountCents != b.amountCents || a.type != b.type) return false
        val diff = abs(a.timeMillis - b.timeMillis)
        val ea = normalizeExt(a)
        val eb = normalizeExt(b)
        val autoA = isAutoLike(a)
        val autoB = isAutoLike(b)
        if (autoA || autoB) {
            if (isScreenCatchupSamePlatformDuplicate(a, b, diff)) return true
            if (isScreenCatchupManualDuplicate(a, b, diff)) return true
            return autoCrossCompatible(a, b, diff)
        }
        if (ea != null && eb != null) return samePaymentBill(a, b, ea, eb) // 真实单号已由 strongKeys 处理
        if ((ea != null) != (eb != null)) {
            return diff <= BILL_FUZZY_WINDOW_MS && (merchantCompatible(a, b) || noteCompatible(a, b))
        }
        // v1.31：双方都没单号时还要求商品说明不冲突，避免同店同价的不同商品行被当成重复吞掉
        if (diff <= BILL_FUZZY_WINDOW_MS && merchantCompatible(a, b) && notesCompatibleOrBlank(a, b)) return true
        val anonymousBoth = normalizeText(a.merchant).isBlank() && normalizeText(a.note).isBlank() &&
            normalizeText(b.merchant).isBlank() && normalizeText(b.note).isBlank()
        return a.timeMillis == b.timeMillis && anonymousBoth
    }

    /**
     * v1.40：在已有流水里找出与 [candidate] 判重命中的那一条（补漏时用来顺便核对旧流水的商户名）。
     * 只比较金额、收支相同的少量候选；优先时间最近、其次保留优先级更高的记录。找不到返回 null。
     */
    fun findImportMatch(candidate: TxRecord, existing: List<TxRecord>): TxRecord? {
        var best: TxRecord? = null
        var bestDiff = Long.MAX_VALUE
        var bestScore = Int.MIN_VALUE
        for (other in existing) {
            if (other.amountCents != candidate.amountCents || other.type != candidate.type) continue
            val diff = abs(candidate.timeMillis - other.timeMillis)
            if (diff > 5 * 60_000L) continue
            if (!isImportDuplicate(candidate, other)) continue
            val sc = survivorScore(other)
            if (diff < bestDiff || (diff == bestDiff && sc > bestScore)) {
                best = other
                bestDiff = diff
                bestScore = sc
            }
        }
        return best
    }

    /**
     * v1.50：OCR 把账单里的「11:51」误读成「01:51」（差 10 小时、分钟相同），会制造一条同商户同金额的假重复。
     * 只用于屏幕补漏候选的去重，不误伤正常的跨时段消费。
     */
    fun isOcrHourTwin(a: TxRecord, b: TxRecord): Boolean {
        if (a.amountCents != b.amountCents || a.type != b.type) return false
        if (family(a.source) != family(b.source)) return false
        if (!merchantCompatible(a, b)) return false
        val dayA = beijingDayKey(a.timeMillis)
        val dayB = beijingDayKey(b.timeMillis)
        if (dayA != dayB) return false
        val minA = beijingMinuteOfDay(a.timeMillis)
        val minB = beijingMinuteOfDay(b.timeMillis)
        if (minA % 60 != minB % 60) return false
        val hA = minA / 60
        val hB = minB / 60
        if (abs(hA - hB) != 10) return false
        return minOf(hA, hB) <= 9 && maxOf(hA, hB) >= 10
    }

    fun hasOcrHourTwin(candidate: TxRecord, existing: List<TxRecord>): Boolean =
        existing.any { it.id != candidate.id && isOcrHourTwin(candidate, it) }

    fun findOcrHourTwinDuplicatesToRemove(records: List<TxRecord>): List<Long> {
        val autoScreen = records.filter { screenCatchupPlatform(it.source) != null }
        if (autoScreen.isEmpty()) return emptyList()
        val out = ArrayList<Long>()
        for (b in autoScreen) {
            val twin = records.firstOrNull { it.id != b.id && it.id < b.id && isOcrHourTwin(b, it) }
            if (twin != null) out.add(b.id)
        }
        return out
    }

    private fun beijingDayKey(ms: Long): Long = (ms + 8 * 3600_000L) / 86_400_000L

    private fun beijingMinuteOfDay(ms: Long): Int =
        (((ms + 8 * 3600_000L) % 86_400_000L + 86_400_000L) % 86_400_000L / 60_000L).toInt()

    /**
     * 清理已经写进数据库的历史重复时更保守：
     *  - 双方都是自动记账：时间差 ≤ 2 分钟且（15 秒内或商户匹配）；
     *  - 一方自动记账、一方正式账单：时间差 ≤ 2 分钟即视为同一笔（自动记的分钟时间 vs 账单秒级时间）；
     *  - 双方都有真实交易单号：只由强 key 处理，绝不因同一秒同金额而模糊删除（不同单号保留）；
     *  - 一方有单号一方没有：要求时间差 ≤ 90 秒且商户匹配；
     *  - 双方都没单号：要求同商户、同商品说明且时间差 ≤ 60 秒（或者时间完全相同）。
     */
    fun isCleanupFuzzyDuplicate(a: TxRecord, b: TxRecord): Boolean {
        if (a.amountCents != b.amountCents || a.type != b.type) return false
        val diff = abs(a.timeMillis - b.timeMillis)
        val ea = normalizeExt(a)
        val eb = normalizeExt(b)
        val autoA = isAutoLike(a)
        val autoB = isAutoLike(b)
        if (autoA || autoB) {
            if (isScreenCatchupSamePlatformDuplicate(a, b, diff)) return true
            if (isScreenCatchupManualDuplicate(a, b, diff)) return true
            return autoCrossCompatible(a, b, diff)
        }
        if (ea != null && eb != null) return samePaymentBill(a, b, ea, eb) // 真实单号已由 strongKeys 处理
        if ((ea != null) != (eb != null)) {
            return diff <= BILL_FUZZY_WINDOW_MS && merchantCompatible(a, b)
        }
        // v1.31：去掉「同一毫秒就无条件算重复」——同一订单同店同价的不同商品行可能时间完全相同且都没单号
        return diff <= CLEANUP_BLANK_EXT_WINDOW_MS && sameNonBlankMerchantAndNote(a, b)
    }

    /**
     * v1.51：找出历史上被通知监听误记入账的「账单汇总 / 昨日卡账单 / 月报年报 / 还款提醒」记录。
     * 只检查通知来源（notify*），正式账单、手工记录、支付页与屏幕补漏一律不动。
     */
    fun findStatementSummaryNotificationIds(records: List<TxRecord>): List<Long> =
        records.filter { r ->
            r.id > 0L && r.source.startsWith("notify") &&
                PayNoticeParser.isStatementOrSummaryNotice("${r.merchant} ${r.note}")
        }.map { it.id }

    /**
     * 决定重复组里保留哪一条：优先真实交易单号（账单原记录） > 非自动来源 > 商户/备注更完整 > 后写入的（id 更大）。
     */
    fun survivorScore(r: TxRecord): Int {
        var score = 0
        val ne = normalizeExt(r)
        if (ne != null && !isAutoExtBase(ne.base)) {
            score += 100
            if (!ne.numbered) score += 2 // 优先保留不带 #n 的原始单号行
        }
        if (!isAutoSource(r.source)) score += 10
        // v1.51：同一笔同时有通知记录和官方账单列表补漏记录时，优先保留屏幕补漏（商户名更接近账单原文）
        if (screenCatchupPlatform(r.source) != null) score += 4
        if (r.merchant.isNotBlank()) score += 1
        if (r.note.isNotBlank()) score += 1
        return score
    }

    /**
     * 扫描历史流水，返回可安全删除的重复记录 id（保留优先级最高的一条）。
     * 正常情况下同一时间金额的两笔真实消费（真实单号不同）不会被删。
     */
    fun findDuplicatesToRemove(records: List<TxRecord>): List<Long> {
        // 自动清理绝不删除手动记的流水（同金额同分钟手动记两笔也可能是真实消费）
        val candidates = records.filter { it.source != "manual" }
        if (candidates.size < 2) return emptyList()
        val ordered = candidates.sortedWith(
            compareByDescending<TxRecord> { survivorScore(it) }.thenByDescending { it.id }
        )
        val deduper = Deduper(cleanupMode = true)
        val remove = ArrayList<Long>()
        for (r in ordered) {
            if (deduper.isDuplicate(r)) {
                if (r.id > 0L) remove.add(r.id)
            } else {
                deduper.add(r)
            }
        }
        return remove
    }

    /**
     * v1.46：候选流水（屏幕补漏）是否和前一天的已有流水「同金额、同收支、同商户、同 HH:mm」——
     * 用于拦截把昨天账单误标成今天后再次写入（例如「今天」分组标题残留 / 粘性标题场景）。
     */
    fun hasPreviousDayExactTimeTwin(
        candidate: TxRecord,
        existing: List<TxRecord>,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): Boolean {
        val zc = java.time.Instant.ofEpochMilli(candidate.timeMillis).atZone(zone)
        val prevDay = zc.toLocalDate().minusDays(1)
        return existing.any { o ->
            if (o.amountCents != candidate.amountCents || o.type != candidate.type) return@any false
            if (!merchantCompatible(candidate.merchant, o.merchant)) return@any false
            if (!notesCompatibleOrBlank(candidate, o)) return@any false
            val zo = java.time.Instant.ofEpochMilli(o.timeMillis).atZone(zone)
            zo.toLocalDate() == prevDay && zo.hour == zc.hour && zo.minute == zc.minute
        }
    }

/**
     * v1.46：清理屏幕补漏跨天误复制——
     * 支付宝 / 微信补漏曾因缺少日期上下文把昨天的裸时间 HH:mm 当成今天，
     * 产生「今天一条、昨天一条，金额 / 收支 / 商户 / 时分完全相同」的复制流水。
     * 只删除屏幕补漏来源、且前一天存在同金额同商户同 HH:mm 的较新那条；手动记录永不删除。
     */
    fun findCrossDayScreenCopies(
        records: List<TxRecord>,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): List<Long> {
        val out = LinkedHashSet<Long>()
        for (r in records) {
            if (r.id <= 0L || screenCatchupPlatform(r.source) == null) continue
            val zr = java.time.Instant.ofEpochMilli(r.timeMillis).atZone(zone)
            val prevDay = zr.toLocalDate().minusDays(1)
            val hasTwin = records.any { o ->
                if (o.id <= 0L || o.id == r.id || o.timeMillis >= r.timeMillis) return@any false
                if (o.amountCents != r.amountCents || o.type != r.type) return@any false
                if (!merchantCompatible(r.merchant, o.merchant)) return@any false
                if (!notesCompatibleOrBlank(r, o)) return@any false
                val zo = java.time.Instant.ofEpochMilli(o.timeMillis).atZone(zone)
                zo.toLocalDate() == prevDay && zo.hour == zr.hour && zo.minute == zr.minute
            }
            if (hasTwin) out.add(r.id)
        }
        return out.toList()
    }

    /**
     * 可增量维护的去重器：先加载已有流水，之后每导入一条先问 [isDuplicate]，不重复再 [add]。
     * 复杂度近似 O(n)；同一金额+类型的少量候选才做模糊比较。
     */
    class Deduper(
        existing: List<TxRecord> = emptyList(),
        private val cleanupMode: Boolean = false,
    ) {
        private val strong = HashSet<String>()
        private val buckets = HashMap<Long, MutableList<TxRecord>>()

        init {
            for (r in existing) add(r)
        }

        private fun bucketKey(r: TxRecord): Long = (r.amountCents shl 1) or (r.type.toLong() and 1L)

        fun add(r: TxRecord) {
            for (k in strongKeys(r)) strong.add(k)
            buckets.getOrPut(bucketKey(r)) { ArrayList() }.add(r)
        }

        fun isDuplicate(r: TxRecord): Boolean {
            for (k in strongKeys(r)) if (k in strong) return true
            val list = buckets[bucketKey(r)] ?: return false
            return list.any { other ->
                // v1.29：模糊规则的时间窗口最多 2 分钟；v1.36 起「屏幕补漏 vs 空白手动记录」放宽到 5 分钟。
                // 先做一次廉价时间过滤，避免多年账单里大量同金额流水两两进入模糊匹配。
                val limit = if (screenCatchupPlatform(r.source) != null || screenCatchupPlatform(other.source) != null) {
                    5 * 60_000L
                } else {
                    AUTO_BILL_WINDOW_MS
                }
                if (abs(r.timeMillis - other.timeMillis) > limit) return@any false
                if (cleanupMode) isCleanupFuzzyDuplicate(r, other) else isImportDuplicate(r, other)
            }
        }
    }
}