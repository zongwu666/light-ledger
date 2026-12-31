package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import java.time.ZoneId

/**
 * 纯逻辑：把「支付成功页 / 账单详情页」上读到的文字解析成一笔待确认的付款。
 * 不依赖 Android，方便单元测试；取文字、弹确认卡由 AutoBillAccessibilityService 负责。
 *
 * 设计原则（参考 iJi / 钱迹 / 小星等同类方案后收敛）：
 *  - 只认「已经成功」的页面：出现密码键盘、确认支付、付款码等一律拒绝（block 列表优先于一切）；
 *  - 支付成功页：必须同时有成功文案 + 金额 + 页面结构（「完成」按钮 / 多个结构标签 / 凭证标题），防聊天误触；
 *  - 账单详情页：必须同时有成功状态词 + 可解析的支付时间 + 金额；超过 24 小时的旧账单直接忽略；
 *  - 金额歧义（多个不同金额且无标签）返回 null，绝不猜；
 *  - 只输出用户确认前的预填信息，本身不写任何数据。
 */
object PayPageParser {

    const val KIND_SUCCESS = "success"
    const val KIND_DETAIL = "detail"

    data class Result(
        val sourceKey: String,
        val kind: String,
        val amountCents: Long,
        val type: Int,
        val merchant: String,
        val note: String,
        val timeMillis: Long,
        val timeKnown: Boolean,
        val signature: String,
        val extId: String,
    )

    private val ZERO_WIDTH = Regex("[\u200B-\u200F\uFEFF\u2060]")
    private val SPACES = Regex("\\s+")

    /** 出现任意一个就说明还在支付流程里 / 不是结果页：直接放弃，不弹卡 */
    private val BLOCK_WORDS = listOf(
        "请输入支付密码", "请验证支付密码", "输入支付密码", "确认支付", "立即支付", "立即付款", "去支付",
        "待支付", "正在支付", "支付中", "付款码", "收付款", "向商家付款", "确认付款", "支付密码",
        "开通免密", "免密支付开通", "确认转账", "立即转账", "请输入转账金额",
    )

    // v1.30：加入「转账成功 / 已转账」等转账结果页文案（微信、支付宝转账成功页/详情页）
    // v1.35：补充「已支付 / 交易成功 / 支付完成」等常见结果页文案，并支持 OCR 把「支付 + 成功」拆成两行
    private val SUCCESS_STATE_WORDS = setOf(
        "支付成功", "付款成功", "转账成功", "已转账", "转账完成", "已支付", "交易成功", "支付完成",
    )
    private val TRANSFER_SUCCESS_WORDS = setOf("转账成功", "已转账", "转账完成")
    private val ALL_STATE_WORDS = SUCCESS_STATE_WORDS + setOf("交易完成", "已转出")

    private val DETAIL_STATES_ORDERED = listOf(
        "对方已收款", "对方已收钱", "已存入零钱", "免密支付成功", "自动扣款成功", "还款成功",
        "转账成功", "转账完成", "已转账",
        "交易成功", "支付成功", "付款成功", "已支付", "收款成功", "已收款", "已收钱", "交易完成", "支付完成",
    )
    // 付款方视角：转账成功 / 已转账 / 对方已收款，一律算支出（不能因为含「已收款」误判成收入）
    private val TRANSFER_EXPENSE_STATES = setOf("转账成功", "已转账", "转账完成", "对方已收款", "对方已收钱")
    private val INCOME_STATES = setOf("收款成功", "已收款", "已收钱", "已存入零钱")

    private val DETAIL_REJECT_WORDS = setOf(
        "已全额退款", "全额退款", "已退款", "退款成功", "退款中", "交易关闭", "等待付款", "待付款",
        "未付款", "支付失败", "扣款失败", "已取消", "已撤销", "已冻结",
    )

    private val DETAIL_REJECT_CONTAINS = listOf(
        "已全额退款", "退款成功", "交易关闭", "等待付款", "待付款", "已取消", "已撤销", "支付失败",
    )

    /** 结构标签：成功页上同时出现 ≥2 个才算「真的在结果页」，防止聊天里的「支付成功 ¥5.00」误触 */
    private val STRUCTURAL_LABELS = listOf(
        "支付方式", "付款方式", "交易方式", "收款方", "收款方全称", "收款方名称", "收款人", "付款方",
        "商户全称", "商户名称", "商家名称", "商品说明", "商品", "支付时间", "付款时间", "创建时间",
        "交易单号", "订单号", "商户单号", "当前状态", "交易状态", "付款金额", "账单详情",
        "查看账单详情", "实付金额", "收单机构", "交易号", "转账说明", "转账时间", "转账金额", "转账对象",
        "收款账户", "对方账户", "付款账户", "转账给",
    )

    /** 「标签 → 值」结构的标签（用于把值节点标成已消费，避免被当成商户名） */
    private val VALUE_LABELS = setOf(
        "支付方式", "付款方式", "交易方式", "交易状态", "当前状态", "支付时间", "付款时间", "创建时间",
        "交易时间", "收款时间", "到账时间", "交易单号", "订单号", "商户单号", "收单机构", "商品说明",
        "商品", "付款方留言", "转账说明", "备注", "收款方备注", "交易说明", "服务详情", "付款金额",
        "实付金额", "订单金额", "支付金额", "转账金额", "收款金额", "实际支付", "收款方", "收款人", "收款方全称",
        "收款方名称", "商户全称", "商户名称", "收款账户", "对方账户", "付款账户", "转账对象", "转账时间",
        "附言",
    )

    private val SUCCESS_MERCHANT_LABELS = listOf(
        "收款方全称", "收款方名称", "收款方", "收款人", "商户全称", "商户名称", "商家名称",
        "收款账户", "对方账户", "转账对象",
    )
    private val SUCCESS_FALLBACK_MERCHANT_LABELS = listOf("商品说明", "商品", "订单标题", "交易说明", "附言")
    private val DETAIL_MERCHANT_LABELS = listOf(
        "收款方全称", "收款方名称", "收款方", "商户全称", "商户名称", "收款人", "付款方", "收款账户",
        "对方账户", "转账对象",
    )
    private val DETAIL_NOTE_LABELS = listOf(
        "商品说明", "商品", "转账说明", "备注", "付款方留言", "收款方备注", "交易说明", "服务详情", "附言",
    )
    private val SUCCESS_AMOUNT_LABELS = listOf("实付金额", "实际支付", "付款金额", "支付金额", "支付成功金额", "转账金额")
    private val DETAIL_AMOUNT_LABELS = listOf(
        "订单金额", "支付金额", "实付金额", "付款金额", "实际支付", "收款金额", "交易金额", "转账金额",
    )
    private val SUCCESS_TIME_LABELS = listOf("支付时间", "付款时间", "创建时间", "交易时间", "转账时间", "收款时间", "到账时间", "时间")
    private val DETAIL_TIME_LABELS = listOf(
        "支付时间", "付款时间", "创建时间", "交易时间", "转账时间", "收款时间", "到账时间", "时间",
    )

    private val INCOME_WORDS = listOf("收款成功", "已收钱", "已收款", "已存入零钱", "到账成功", "收款到账", "收入")

    private val NOISE_EXACT = setOf(
        "支付成功", "付款成功", "交易成功", "收款成功", "完成", "Done", "done", "微信支付凭证", "交易详情",
        "账单详情", "支付凭证", "当前状态", "交易状态", "全部", "返回", "关闭", "更多", "详情", "查看详情",
        "查看账单详情", "收起", "立即领取", "支付方式", "付款方式", "交易方式", "收款方", "收款方全称",
        "收款方名称", "收款人", "付款方", "商户全称", "商户名称", "商家名称", "商品说明", "商品",
        "支付时间", "付款时间", "创建时间", "交易时间", "收款时间", "到账时间", "时间", "订单金额",
        "支付金额", "实付金额", "付款金额", "收款金额", "实际支付", "交易单号", "商户单号", "订单号",
        "收单机构", "交易号", "备注", "转账说明", "付款方留言", "收款方备注", "交易说明", "服务详情",
        "收入", "支出", "合计", "总计", "筛选", "搜索", "账单", "账单分类", "常见问题", "导出账单",
        "查看全部", "全部账单", "收起全部", "展开全部", "已收起", "轻记",
        "转账成功", "已转账", "转账完成", "对方已收款", "转账", "零钱", "零钱通", "银行卡", "余额", "余额宝",
        "花呗", "立即通知收款人", "通知对方已转账", "转账详情", "查看转账详情", "申请转账电子凭证",
        "转账给", "收款", "付款", "微信支付", "支付宝", "支付宝支付", "云闪付", "已支付",
        // v1.39：账单列表 / 详情页常见结构词
        "交易对账", "交易对方", "商户消费", "扫二维码付款", "二维码收款", "群收款", "充值提现", "信用卡还款",
        "零钱提现", "零钱充值", "生活缴费", "手机充值", "收支统计", "账单明细", "全部交易", "月账单",
        "常见问题", "导出账单", "账单分类", "交易分类", "收支类型", "商品名称", "当前状态", "转账对象",
        "退款", "部分退款", "已退款", "全额退款", "账单", "查看全部账单", "展开全部", "收起全部",
        "退款成功", "退款中", "交易关闭", "等待付款", "待付款", "已取消", "支付失败", "转账失败",
        // v1.51：支付页上的页面链接 / 帮助入口，不是商户名（真机曾把「使用说明」当成收款方）
        "使用说明", "帮助中心", "在线客服", "联系客服", "客服中心", "意见反馈",
    )

    private val NOISE_CONTAINS = listOf(
        "支付成功", "付款成功", "交易成功", "收款成功", "转账成功", "转账完成", "已转账", "转账给",
        "交易完成", "支付完成", "查看详情", "查看账单", "账单详情", "支付时间", "创建时间", "订单号",
        "交易单号", "商户单号", "当前状态", "交易状态", "支付方式", "付款方式", "商品说明", "收款方",
        "付款方", "实付金额", "订单金额", "支付金额", "转账金额", "立即通知收款人", "通知对方已转账",
        "¥", "￥", "演练", "非真实交易", "不会产生真实扣款",
    )

    private val DECOR = setOf(">", "›", "»", "·", "•", "，", ",", "—", "-", "--")
    private val DATE_LIKE = Regex("(\\d{4}\\s*[-/.年]\\s*\\d{1,2}\\s*[-/.月]\\s*\\d{1,2})")
    private val TIME_LIKE = Regex("^\\d{1,2}[:：]\\d{2}([:：]\\d{2})?$")
    private val TIME_SECONDS = Regex("(\\d{1,2})[:：](\\d{2})[:：](\\d{2})")
    private val LONG_ID = Regex("^[A-Za-z0-9*_\\-]{10,}$")
    private val INLINE_SUCCESS = Regex("^(?:支付成功|付款成功|转账成功|已转账|转账完成|已支付|交易成功|支付完成)\\s*[:：]?\\s*([+\\-]?)\\s*[¥￥]\\s*([0-9,]+(?:\\.\\d{1,2})?)(?:元)?$")
    private val INLINE_TRANSFER_TO = Regex("^已?转账给\\s*\\S+?\\s*([+\\-]?)\\s*[¥￥]\\s*([0-9,]+(?:\\.\\d{1,2})?)")
    private val TRANSFER_TO_RE = Regex("^(?:已)?转账给\\s*(.+)$")
    private val TRANSFER_BY_RE = Regex("^向\\s*(.+?)\\s*转账(?:成功|完成)?$")
    private val TRAILING_AMOUNT_RE = Regex("\\s*[¥￥]?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元?\\s*$")
    private val CURRENCY_IN_TEXT = Regex("([+\\-]?)\\s*[¥￥]\\s*([0-9,]+(?:\\.\\d{1,2})?)")
    private val YUAN_IN_TEXT = Regex("^([+\\-]?)\\s*([0-9,]+(?:\\.\\d{1,2})?)\\s*元$")
    // 前缀可以是 符号 / 货币 的任意组合（如 "¥-"、"-¥"、"+¥"），数字主体可选千分位与 1~2 位小数
    private val AMOUNT_RE = Regex("^([+\\-¥￥\\s]*)(\\d{1,3}(?:,\\d{3})*|\\d+)(?:\\.(\\d{1,2}))?\\s*(?:元)?$")

    private data class Am(val cents: Long, val type: Int) // type: -1 未知, 0 支出, 1 收入

    fun normalize(raw: String): String {
        // v1.39：先修 UTF-8→GBK 乱码、再清掉图标字体私人区字符 / 控制符 / 零宽字符，防止乱码被当商户名
        var s = TextSanitizer.cleanField(raw)
        s = s.replace(ZERO_WIDTH, "")
        s = s.replace('\u00A0', ' ').replace('\u3000', ' ')
        s = s.replace('\uFF0D', '-').replace('\u2212', '-').replace('\uFF0B', '+')
        s = s.replace('\uFFE5', '¥')
        return s.replace(SPACES, " ").trim()
    }

    /** v1.35：OCR 偶发把「支付」「成功」或「已」「支付」拆成前后两行，这里只在两个片段都短且能拼成已知状态词时合并 */
    private fun mergeSplitStateTexts(texts: List<String>): List<String> {
        if (texts.size < 2) return texts
        val prefixes = setOf("支付", "付款", "转账", "交易", "已", "收款")
        val suffixes = setOf("成功", "完成", "支付", "转账", "收款")
        val out = ArrayList<String>(texts.size)
        var i = 0
        while (i < texts.size) {
            val a = texts[i]
            if (i + 1 < texts.size && a.length <= 2 && a in prefixes) {
                val b = texts[i + 1]
                if (b.length <= 2 && b in suffixes) {
                    val joined = a + b
                    if (joined in ALL_STATE_WORDS || joined == "已收款" || joined == "已收钱") {
                        out.add(joined)
                        i += 2
                        continue
                    }
                }
            }
            out.add(a)
            i++
        }
        return out
    }

    fun parse(
        rawTexts: List<String>,
        sourceKey: String,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        allowDetail: Boolean = true,
    ): Result? {
        val texts = mergeSplitStateTexts(rawTexts.map { normalize(it) }.filter { it.isNotEmpty() })
        if (texts.isEmpty()) return null
        // 1) 密码键盘 / 确认支付 / 付款码等流程页：绝不打扰
        if (texts.any { t -> BLOCK_WORDS.any { t.contains(it) } }) return null
        // 2) 先按「账单详情」解析（带真实支付时间）；失败再按「支付成功页」解析
        if (allowDetail) {
            parseDetail(texts, sourceKey, now, zone)?.let { return it }
            // v1.35 修复：旧账单详情页（例如 3 天前的交易）即使带「交易成功」也不能降级成「支付成功页」按当前时间入账
            if (hasStaleDetailTime(texts, now, zone)) return null
        }
        return parseSuccess(texts, sourceKey, now)
    }

    /** 页面上有可解析的支付时间，且时间在未来 5 分钟之后或早于 24 小时前 */
    private fun hasStaleDetailTime(texts: List<String>, now: Long, zone: ZoneId): Boolean {
        val timeMillis = firstValueAfter(texts, DETAIL_TIME_LABELS) { raw ->
            if (isTimeLike(raw) || DATE_LIKE.containsMatchIn(raw)) parseTimeWithSeconds(raw, now, zone) else null
        } ?: texts.firstNotNullOfOrNull { t ->
            if (DATE_LIKE.containsMatchIn(t)) parseTimeWithSeconds(t, now, zone) else null
        } ?: return false
        return timeMillis > now + 5 * 60_000L || now - timeMillis > 24 * 3600_000L
    }

    // ------------------------------------------------------------------ 支付成功页

    private fun parseSuccess(texts: List<String>, sourceKey: String, now: Long): Result? {
        val hasSuccessWord = texts.any { t -> SUCCESS_STATE_WORDS.any { t.contains(it) } }
        if (!hasSuccessWord) return null

        val inline = texts.firstNotNullOfOrNull { inlineAmount(it) }
        val labeled = firstValueAfter(texts, SUCCESS_AMOUNT_LABELS) { extractAmountLoose(it) }
        val am = inline ?: labeled ?: uniqueAmount(texts) ?: return null

        val hasDone = texts.any { it == "完成" || it.equals("Done", true) }
        val labelCount = STRUCTURAL_LABELS.count { isLabelPresent(texts, it) }
        val hasTitle = texts.any { it == "微信支付凭证" || it == "交易详情" || it == "支付凭证" }
        // v1.19：新版微信支付成功页常见结构是「支付成功 + 金额 + 查看账单详情」，
        // 没有「完成」也没有多处标签；有「查看账单详情」这个结果页专属按钮时也认为是真结果页
        val hasBillDetailButton = texts.any { it == "查看账单详情" || it == "账单详情" }
        // v1.30：微信/支付宝转账成功页可能只有「转账成功 + 金额 + 转账给对方 + 完成」，
        // 把「转账给xxx」也视为转账结果页结构
        val isTransfer = texts.any { t -> TRANSFER_SUCCESS_WORDS.any { t.contains(it) } }
        val transferRecipient = texts.firstNotNullOfOrNull { extractTransferRecipient(it) }
        val hasStructure = hasDone || labelCount >= 2 || hasTitle || hasBillDetailButton ||
            (isTransfer && (transferRecipient != null || labelCount >= 1))
        if (!hasStructure) return null

        val isPaySuccess = texts.any { t -> SUCCESS_STATE_WORDS.any { t.contains(it) } }
        val type = successType(am, isPaySuccess, texts)
        val defaultLabel = defaultLabel(sourceKey)

        val merchantRaw = firstValueAfter(texts, SUCCESS_MERCHANT_LABELS) { validMerchant(it) }
            ?: transferRecipient
            ?: firstValueAfter(texts, SUCCESS_FALLBACK_MERCHANT_LABELS) { validMerchant(it) }
            ?: fallbackMerchant(texts)
        val merchant = merchantRaw ?: defaultLabel
        // 转账页备注写「转账」，自动分类归到「人情」
        val note = if (isTransfer) "转账" else defaultLabel

        return build(sourceKey, KIND_SUCCESS, am.cents, type, merchant, note, now, false, now)
    }

    private fun successType(am: Am, isPaySuccess: Boolean, texts: List<String>): Int = when {
        am.type == TYPE_INCOME -> TYPE_INCOME
        am.type == TYPE_EXPENSE -> TYPE_EXPENSE
        // 付款成功页上「支付成功，对方已收款」仍是支出：优先按页面主状态判断
        isPaySuccess -> TYPE_EXPENSE
        texts.any { t -> INCOME_WORDS.any { t.contains(it) } } -> TYPE_INCOME
        else -> TYPE_EXPENSE
    }

    // ------------------------------------------------------------------ 账单详情页

    private fun parseDetail(texts: List<String>, sourceKey: String, now: Long, zone: ZoneId): Result? {
        if (texts.any { t -> DETAIL_REJECT_WORDS.any { t == it || t.contains(it) } }) return null
        if (texts.any { t -> DETAIL_REJECT_CONTAINS.any { t.contains(it) } }) return null

        val stateHit = findDetailState(texts) ?: return null
        val stateIdx = stateHit.first
        val state = stateHit.second
        val isTransfer = state in TRANSFER_EXPENSE_STATES || texts.any { t -> t.contains("转账给") || t.contains("转账说明") || t.contains("转账时间") }

        // 时间：必须能从标签或日期文本解析出来，绝不用「现在」顶替旧账单时间
        val timeMillis = firstValueAfter(texts, DETAIL_TIME_LABELS) { raw ->
            if (isTimeLike(raw) || DATE_LIKE.containsMatchIn(raw)) parseTimeWithSeconds(raw, now, zone) else null
        } ?: texts.firstNotNullOfOrNull { t ->
            if (DATE_LIKE.containsMatchIn(t)) parseTimeWithSeconds(t, now, zone) else null
        } ?: return null
        if (timeMillis > now + 5 * 60_000L || now - timeMillis > 24 * 3600_000L) return null

        // 金额：支付宝详情的大字号金额在「交易成功」上方一行（amountBefore）
        val before = run {
            var out: Am? = null
            var j = stateIdx - 1
            var steps = 0
            while (j >= 0 && steps < 3) {
                val a = parsePureAmount(texts[j])
                if (a != null) { out = a; break }
                j--
                steps++
            }
            out
        }
        val after = run {
            var out: Am? = null
            var j = stateIdx + 1
            var steps = 0
            while (j < texts.size && steps < 3) {
                val a = parsePureAmount(texts[j])
                if (a != null) { out = a; break }
                j++
                steps++
            }
            out
        }
        val am = before ?: after
            ?: firstValueAfter(texts, DETAIL_AMOUNT_LABELS) { extractAmountLoose(it) }
            ?: uniquePrefixedAmount(texts)
            ?: uniqueAmount(texts)
            ?: return null

        val type = when {
            // v1.30：付款方转账（转账成功 / 已转账 / 对方已收款）即使含「已收款」也必须是支出
            state in TRANSFER_EXPENSE_STATES -> TYPE_EXPENSE
            am.type == TYPE_EXPENSE -> TYPE_EXPENSE
            am.type == TYPE_INCOME -> TYPE_INCOME
            state in INCOME_STATES -> TYPE_INCOME
            texts.any { t -> t.contains("到账成功") || t.contains("收款到账") } -> TYPE_INCOME
            else -> TYPE_EXPENSE
        }

        val defaultLabel = defaultLabel(sourceKey)
        val merchant = firstValueAfter(texts, DETAIL_MERCHANT_LABELS) { validMerchant(it) }
            ?: texts.firstNotNullOfOrNull { extractTransferRecipient(it) }
            ?: fallbackMerchant(texts)
            ?: defaultLabel
        val note = firstValueAfter(texts, DETAIL_NOTE_LABELS) { raw ->
            val v = normalize(raw).trim(' ', '：', ':')
            if (v.isNotEmpty() && v.length <= 80 && v !in NOISE_EXACT && parsePureAmount(v) == null &&
                !isTimeLike(v) && !DATE_LIKE.containsMatchIn(v)
            ) v else null
        } ?: if (isTransfer) "转账" else defaultLabel

        return build(sourceKey, KIND_DETAIL, am.cents, type, merchant, note, timeMillis, true, now)
    }

    // ------------------------------------------------------------------ 组装结果

    private fun build(
        sourceKey: String,
        kind: String,
        amountCents: Long,
        type: Int,
        merchant: String,
        note: String,
        timeMillis: Long,
        timeKnown: Boolean,
        now: Long,
    ): Result {
        // 签名里不含时间与 kind：同一页从「支付成功」渐变到「带时间详情」时仍算同一笔，避免二次弹卡
        val signature = "pay|$sourceKey|$amountCents|$type|$merchant"
        val bucket = (timeMillis / 60_000L).let { if (timeKnown) it else now / 60_000L }
        val extId = "auto-pay-$sourceKey-${fnv("$sourceKey|$amountCents|$type|$merchant|$bucket")}"
        return Result(sourceKey, kind, amountCents, type, merchant, note, timeMillis, timeKnown, signature, extId)
    }

    private fun defaultLabel(sourceKey: String): String = when (sourceKey) {
        "wechat" -> "微信支付"
        "alipay" -> "支付宝支付"
        "mockpay" -> "演练支付"
        else -> "支付"
    }

    // ------------------------------------------------------------------ 金额解析

    private fun inlineAmount(text: String): Am? {
        val m = INLINE_SUCCESS.matchEntire(text) ?: INLINE_TRANSFER_TO.find(text) ?: return null
        val cents = toCents(m.groupValues[m.groupValues.size - 1]) ?: return null
        if (cents <= 0L) return null
        val sign = m.groupValues[m.groupValues.size - 2]
        val type = when (sign) {
            "+" -> TYPE_INCOME
            "-" -> TYPE_EXPENSE
            else -> -1
        }
        return Am(cents, type)
    }

    /** 解析「纯金额」节点，如 "-¥28.50"、"¥1,234.00"、" +¥5,000.00"、"¥-12.00"、"36.80" */
    private fun parsePureAmount(text: String): Am? {
        val t = text.trim()
        val m = AMOUNT_RE.matchEntire(t) ?: return null
        val prefix = m.groupValues[1]
        val hasSymbol = prefix.any { it == '+' || it == '-' || it == '¥' || it == '￥' }
        val frac = m.groupValues[3]
        // 没有任何符号/货币前缀的裸数字必须恰好两位小数，避免把时间、序号误当金额
        if (!hasSymbol && frac.length != 2) return null
        if (hasSymbol && frac.isEmpty()) return null
        val whole = m.groupValues[2].replace(",", "").toLongOrNull() ?: return null
        val fracVal = when (frac.length) {
            0 -> 0L
            1 -> (frac.toLongOrNull() ?: return null) * 10
            else -> frac.toLongOrNull() ?: return null
        }
        val cents = whole * 100 + fracVal
        if (cents <= 0L || cents > 99_999_999_999L) return null
        val type = when {
            prefix.contains('+') -> TYPE_INCOME
            prefix.contains('-') -> TYPE_EXPENSE
            else -> -1
        }
        return Am(cents, type)
    }

    /** 从带标签的值里宽松取金额：「¥36.80」「订单金额 ¥28.50」「28.50元」都能取 */
    private fun extractAmountLoose(raw: String): Am? {
        val t = normalize(raw)
        parsePureAmount(t)?.let { return it }
        CURRENCY_IN_TEXT.find(t)?.let { m ->
            val cents = toCents(m.groupValues[2]) ?: return@let
            if (cents <= 0L) return@let
            val type = when (m.groupValues[1]) {
                "+" -> TYPE_INCOME
                "-" -> TYPE_EXPENSE
                else -> -1
            }
            return Am(cents, type)
        }
        YUAN_IN_TEXT.matchEntire(t)?.let { m ->
            val cents = toCents(m.groupValues[2]) ?: return@let
            if (cents <= 0L) return@let
            val type = when (m.groupValues[1]) {
                "+" -> TYPE_INCOME
                "-" -> TYPE_EXPENSE
                else -> -1
            }
            return Am(cents, type)
        }
        return null
    }

    private fun uniqueAmount(texts: List<String>): Am? {
        val all = texts.mapNotNull { parsePureAmount(it) }.distinctBy { it.cents to it.type }
        if (all.size == 1) return all[0]
        if (all.isEmpty()) return null
        return uniquePrefixedAmount(texts)
    }

    private fun uniquePrefixedAmount(texts: List<String>): Am? {
        val prefixed = texts.filter { t ->
            val head = t.take(3)
            head.any { it == '¥' || it == '￥' || it == '+' || it == '-' }
        }.mapNotNull { parsePureAmount(it) }.distinctBy { it.cents to it.type }
        return if (prefixed.size == 1) prefixed[0] else null
    }

    // ------------------------------------------------------------------ 转账 / 详情状态辅助（v1.30）

    /** 详情页状态词：支持「当前状态：转账成功」这类带标签的写法，也支持单独一行的状态词 */
    private fun findDetailState(texts: List<String>): Pair<Int, String>? {
        val prefix = Regex("^(?:当前状态|交易状态|状态)\\s*[:：]?\\s*")
        for ((i, raw) in texts.withIndex()) {
            val t = normalize(raw)
            if (t in DETAIL_STATES_ORDERED) return i to t
            val stripped = t.replace(prefix, "")
            if (stripped != t && stripped in DETAIL_STATES_ORDERED) return i to stripped
        }
        return null
    }

    /** 从「转账给张三」「向张三转账成功」里提取收款人/转账对象 */
    private fun extractTransferRecipient(raw: String): String? {
        val t = normalize(raw)
        val m = TRANSFER_TO_RE.matchEntire(t) ?: TRANSFER_BY_RE.matchEntire(t) ?: return null
        var name = m.groupValues[1].trim(' ', '：', ':', '，', ',', '>', '›', '·', '•')
        name = name.substringBefore('¥').substringBefore('￥').trim()
        name = TRAILING_AMOUNT_RE.replace(name, "").trim()
        if (name.isEmpty() || name.length > 24) return null
        if (name in setOf("对方", "朋友", "好友", "他人", "零钱", "银行卡")) return null
        return validMerchant(name)
    }

    private fun toCents(num: String): Long? {
        val clean = num.replace(",", "")
        val parts = clean.split('.')
        val whole = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val fracRaw = parts.getOrNull(1).orEmpty()
        val frac = when (fracRaw.length) {
            0 -> 0L
            1 -> (fracRaw.toLongOrNull() ?: return null) * 10
            else -> fracRaw.take(2).toLongOrNull() ?: return null
        }
        return whole * 100 + frac
    }

    // ------------------------------------------------------------------ 标签 / 文本工具

    private fun isLabelPresent(texts: List<String>, label: String): Boolean =
        texts.any { t ->
            t == label || (t.startsWith(label) && t.length > label.length &&
                (t[label.length] == ':' || t[label.length] == '：' || t[label.length] == ' '))
        }

    private fun nextNonDeco(texts: List<String>, from: Int): String? {
        var j = from
        var steps = 0
        while (j < texts.size && steps < 3) {
            val c = texts[j].trim()
            if (c.isNotEmpty() && c !in DECOR && c != "：" && c != ":") return c
            j++
            steps++
        }
        return null
    }

    /** 按标签优先级查找「标签 → 值」里的值，并用 validate 校验 / 转换；校验不过就继续找下一个候选 */
    private fun <T> firstValueAfter(texts: List<String>, labels: List<String>, validate: (String) -> T?): T? {
        for (l in labels) {
            for (i in texts.indices) {
                val t = texts[i]
                val raw: String? = when {
                    t == l -> nextNonDeco(texts, i + 1)
                    t.startsWith(l) && t.length > l.length &&
                        (t[l.length] == ':' || t[l.length] == '：' || t[l.length] == ' ') ->
                        t.substring(l.length).trimStart(' ', ':', '：').takeIf { it.isNotEmpty() }
                    else -> null
                }
                if (raw != null) {
                    val v = validate(raw)
                    if (v != null) return v
                }
            }
        }
        return null
    }

    /** 把每个「标签 → 紧跟的值」的值的下标标出来，避免值（如「余额宝」「花呗」）被当成商户名 */
    private fun consumedValueIndices(texts: List<String>): Set<Int> {
        val out = HashSet<Int>()
        for (i in texts.indices) {
            val t = texts[i]
            if (t in VALUE_LABELS || t == "完成") {
                var j = i + 1
                var steps = 0
                while (j < texts.size && steps < 3) {
                    val c = texts[j]
                    if (c !in DECOR && c != "：" && c != ":") {
                        out.add(j)
                        break
                    }
                    j++
                    steps++
                }
            }
        }
        return out
    }

    private fun validMerchant(raw: String): String? {
        val v = normalize(raw).trim(' ', '：', ':', '>', '›', '·', '•', ',', '，', '-', '—')
        if (v.isEmpty() || v.length > 40) return null
        // v1.39：清完图标字符后可能只剩标点 / 空串，必须仍有有意义的文字
        if (!TextSanitizer.hasMeaningfulText(v)) return null
        if (v in NOISE_EXACT) return null
        if (NOISE_CONTAINS.any { v.contains(it) }) return null
        if (v.all { it.isDigit() } || v.matches(Regex("^\\d{1,2}[:：]\\d{2}.*$")) || DATE_LIKE.containsMatchIn(v)) return null
        if (parsePureAmount(v) != null || extractAmountLoose(v) != null && (v.startsWith("¥") || v.startsWith("￥"))) return null
        if (LONG_ID.matches(v)) return null
        val hasCjk = v.any { it.code in 0x4E00..0x9FFF }
        if (!hasCjk && v.length > 24) return null
        return v
    }

    /** 没有标签时的兜底：取第一个没被标签消费、看起来像名称的文本（如支付宝成功页左侧的商户名） */
    private fun fallbackMerchant(texts: List<String>): String? {
        val consumed = consumedValueIndices(texts)
        val candidates = ArrayList<String>()
        for (i in texts.indices) {
            if (i in consumed) continue
            val v = validMerchant(texts[i]) ?: continue
            candidates.add(v)
        }
        if (candidates.isEmpty()) return null
        // v1.39：支付宝成功页顶部金额上方常有「成功」图标/时间小字，优先选含 ≥2 个汉字、像商家名的候选
        val cjkCount = Regex("[\\u4e00-\\u9fff]")
        candidates.firstOrNull { cjkCount.findAll(it).count() >= 2 }?.let { return it }
        return candidates.first()
    }

    /** 复用 BillScreenParser 的日期解析（到分钟），再把详情页里常见的「时:分:秒」秒数补上 */
    private fun parseTimeWithSeconds(raw: String, now: Long, zone: ZoneId): Long? {
        val base = BillScreenParser.parseTimeLabel(raw, now, zone) ?: return null
        val sec = TIME_SECONDS.find(raw)?.groupValues?.get(3)?.toIntOrNull() ?: return base
        return base + sec.coerceIn(0, 59) * 1000L
    }

    private fun isTimeLike(raw: String): Boolean {
        val t = normalize(raw)
        return TIME_LIKE.matches(t)
    }

    private fun fnv(s: String): String {
        var h = -0x340d631b7bdddcdbL
        for (ch in s) {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return java.lang.Long.toHexString(h)
    }
}