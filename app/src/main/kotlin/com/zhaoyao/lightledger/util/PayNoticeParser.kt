package com.zhaoyao.lightledger.util

/**
 * 纯逻辑：从支付类 App 的通知文案里判断「这是一笔已经完成的付款 / 转账」并抽出金额、商户。
 * v1.30：补齐转账成功通知（「你已转账给张三 ¥100.00」「向张三转账成功」），
 * 同时排除别人转给你的通知（「张三向你转账」「转账给你」「请收款」等）。
 * v1.31：修复「收款方：XX」被宽泛的「收款」关键词误排除、通知标题是「交易提醒」时商户名错误、
 * 金额混入优惠/红包金额等问题。
 */
object PayNoticeParser {

    data class Parsed(
        val label: String,
        val amountCents: Long,
        val merchant: String,
        val isShopping: Boolean,
        val isTransfer: Boolean,
        val combined: String,
    )

    private val APP_LABELS = mapOf(
        "com.tencent.mm" to "微信支付",
        "com.eg.android.AlipayGphone" to "支付宝",
        "com.taobao.taobao" to "淘宝",
        "com.tmall.wireless" to "天猫",
        "com.jingdong.app.mall" to "京东",
        "com.xunmeng.pinduoduo" to "拼多多",
        "com.sankuai.meituan" to "美团",
        "com.sankuai.meituan.takeoutnew" to "美团外卖",
        "me.ele" to "饿了么",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.taobao.idlefish" to "闲鱼",
    )

    private val SHOPPING_APPS = setOf(
        "com.taobao.taobao", "com.tmall.wireless", "com.jingdong.app.mall",
        "com.xunmeng.pinduoduo", "com.ss.android.ugc.aweme", "com.taobao.idlefish",
    )

    private val PAY_WORDS = listOf(
        "已支付", "支付成功", "成功支付", "支付完成", "付款成功", "付款完成", "已付款", "成功付款", "付款金额", "支出", "消费",
        "已扣款", "扣款成功", "成功扣款",
        "转账成功", "转账完成", "已转账", "成功转账", "你已转账", "成功向", "已成功向",
        "已转给", "转给", "转账至", "转至",
    )
    private val SHOP_PAY_WORDS = listOf("支付成功", "付款成功", "已付款", "已支付", "支付完成", "付款完成", "成功付款", "扣款成功")

    /**
     * v1.31：不再用宽泛的「收款」「到账」做排除——付款通知常带「收款方：肯德基」「收款方已到账」，
     * 以前会被误当成收款通知丢掉。这里只保留明确的「别人转给你 / 未完成 / 退款」短语；
     * 收款方发来的入账通知本身不含 PAY_WORDS，也不会被误记成支出。
     */
    private val EXCLUDE_WORDS = listOf(
        "退款", "退货", "已退回", "待付款", "未付款", "未支付", "待支付", "去支付", "请支付",
        "支付失败", "扣款失败", "交易关闭", "订单关闭",
        // 别人转给你的 / 还没确认收款的转账通知不能记成支出
        "向你转账", "向你发起转账", "向你的转账", "转账给你", "转给你", "待你确认", "待确认收款",
        "等待确认收款", "已收钱", "收到转账", "请收款", "收款到账", "收款成功", "到账成功",
    )

    private val TRANSFER_TO_NAME = Regex("(?:已)?(?:转账给|转给|转账至|转至)\\s*([^\\s¥￥,，。:：]{1,20})")
    private val TRANSFER_BY_NAME = Regex("向\\s*([^\\s¥￥,，。:：]{1,20})\\s*转账")
    /** v1.33：真实微信 / 支付宝转账成功通知常写成「你已向张三转账100.00元」「已向对方转账66元」，单独识别这种句式 */
    private val TRANSFER_OUT_TO_RE = Regex("(?:你)?已(?:成功)?向\\s*[^\\s¥￥,，。:：]{1,20}\\s*转账")
    private val GENERIC_NAMES = setOf("对方", "朋友", "好友", "他人", "零钱", "银行卡", "你", "您")

    /** 支付通知正文里的收款方（「收款方：肯德基」「商户：瑞幸咖啡」） */
    private val PAYEE_NAME = Regex("(?:收款方|收款人|商户名称|商家名称|商户|商家)[:：]\\s*([^\\s,，。;；¥￥]{1,30})")

    /** 这些标题只是通知类型 / 平台名，不是真实商户名，不能拿来当商户 */
    private val GENERIC_TITLES = listOf(
        "微信支付", "微信", "支付宝", "支付宝支付", "支付", "付款", "交易提醒", "支付提醒", "付款提醒", "消费提醒",
        "账单提醒", "扣款提醒", "还款提醒", "账单", "账单明细", "交易账单", "银行卡支出提醒", "银行卡消费提醒",
        "账户变动", "动账提醒", "服务通知", "通知", "消息", "支付成功", "付款成功", "交易成功",
    )

    /**
     * v1.51：支付宝等 App 会推送「昨日卡账单已出 / 本月消费 X 元」这类账单汇总、提醒通知。
     * 它们不是一笔新消费，但常带「支出 / 消费 / 扣款」和金额，以前会被当成今天的一笔付款记进账本
     * （例如昨天只花 29.99，今天收到「昨日卡账单已出，共支出 29.99 元」，又记一笔今天的 29.99）。
     * 这里专门识别「汇总 / 回顾 / 应还 / 报告」文案，宁可交给补漏从官方账单列表核对，也不凭通知乱记。
     */
    private val SUMMARY_PHRASES = listOf(
        "昨日卡账单", "昨日账单", "昨天账单", "前日账单", "上月账单", "本月账单", "这月账单", "周账单", "月账单", "年度账单", "年账单",
        "账单已出", "账单出炉", "账单已生成", "账单已更新", "账单来了", "出账提醒", "账单提醒",
        "消费汇总", "支出汇总", "收支汇总", "消费报告", "支出报告", "收支报告", "消费总结", "账单总结",
        "消费分析", "支出分析", "消费总览", "支出总览", "账单总览", "消费年报", "年度报告", "月度报告", "收支报告",
        "共支出", "共消费", "合计支出", "合计消费", "支出合计", "消费合计", "总支出", "总消费", "累计支出", "累计消费",
        "本期应还", "本月应还", "上月应还", "最低还款", "还款日", "账单金额", "账单周期", "账单分期",
    )

    private val SUMMARY_REGEXES = listOf(
        // 「昨日 / 本月 / 上周 ... 账单 / 共消费 / 总支出 ...」
        Regex("(昨日|昨天|前天|上周|上月|上个月|本月|这个月|本周|今年|本年|全年|本季度|季度)[^。！？!]{0,8}(账单|总支出|总消费|共支出|共消费|合计|累计|一共|支出合计|消费合计|消费了|支出了|花了)"),
        // 「本月消费 123.45 元 / 上月支出 ¥500」这种无「共」字的汇总句式
        Regex("(昨日|昨天|前天|上周|上月|上个月|本月|这个月|本周|今年|本年|全年|季度)[^。！？!]{0,8}(消费|支出|花费|开销)[了共合总计累一]?[0-9¥￥]"),
        // 「12 月账单 / 2026 年度账单 / 每周账单」
        Regex("(周|月|季|年)度?账单"),
        Regex("(消费|支出|花费|开销)[^。！？!]{0,4}(汇总|统计|报告|分析|总结|总览)"),
        // 信用卡 / 花呗账单项
        Regex("(应还|待还|需还|最低还款|还款金额)[^。！？!]{0,6}[0-9¥￥]"),
    )

    fun isStatementOrSummaryNotice(raw: String): Boolean {
        val s = TextSanitizer.cleanField(raw).replace(Regex("\\s+"), "")
        if (s.isBlank()) return false
        if (SUMMARY_PHRASES.any { s.contains(it) }) return true
        return SUMMARY_REGEXES.any { it.containsMatchIn(s) }
    }

    fun labelFor(pkg: String, debuggable: Boolean): String? =
        APP_LABELS[pkg] ?: if (debuggable && pkg == "com.android.shell") "测试支付" else null

    /** 分平台开关在 settings.xml 里的键；返回 null 表示该平台只受总开关控制 */
    fun watchPrefKey(pkg: String): String? = when (pkg) {
        "com.tencent.mm" -> "pay_watch_wechat"
        "com.eg.android.AlipayGphone" -> "pay_watch_alipay"
        else -> null
    }

    fun parse(pkg: String, titleRaw: String, textRaw: String, debuggable: Boolean): Parsed? {
        val label = labelFor(pkg, debuggable) ?: return null
        val isShopping = pkg in SHOPPING_APPS
        // v1.39：通知文本先统一修乱码 / 去图标控制符，避免商户名带乱码方块
        val titleRaw = TextSanitizer.cleanField(titleRaw)
        val textRaw = TextSanitizer.cleanField(textRaw)
        val title = titleRaw.trim()
        val combined = "$titleRaw $textRaw".trim()
        if (combined.isBlank()) return null
        // v1.51：账单汇总 / 昨日卡账单 / 月报年报 / 还款提醒不是一笔新交易，绝不自动入账
        if (isStatementOrSummaryNotice(combined)) return null

        val payWords = if (isShopping) SHOP_PAY_WORDS else PAY_WORDS
        val transferOutTo = !isShopping && TRANSFER_OUT_TO_RE.containsMatchIn(combined)
        if (payWords.none { combined.contains(it) } && !transferOutTo) return null
        if (EXCLUDE_WORDS.any { combined.contains(it) }) return null

        val amount = parseNotificationAmount(combined) ?: return null
        if (amount <= 0L) return null

        val transferName = if (!isShopping) transferRecipientName(combined) else null
        val isTransfer = transferName != null || transferOutTo ||
            (!isShopping && listOf("转账成功", "转账完成", "已转账", "成功转账", "你已转账", "转给", "转账至").any { combined.contains(it) })

        // 商户名：转账优先用收款人；购物 App 直接用平台名；
        // 微信 / 支付宝等：真实商户标题优先，标题只是「交易提醒 / 支付成功」等泛化文案时改从正文「收款方：XX」提取
        val merchant = when {
            isShopping -> label
            transferName != null -> transferName
            title.isNotBlank() && !isGenericTitle(title) -> title
            isTransfer -> payeeNameFromText(textRaw) ?: "$label 转账"
            else -> payeeNameFromText(textRaw) ?: label
        }
        return Parsed(label, amount, merchant, isShopping, isTransfer, combined)
    }

    private fun isGenericTitle(title: String): Boolean {
        val t = title.trim(' ', '\n', '\t', '·', '•', '|', '-')
        if (t.isEmpty()) return true
        if (t in GENERIC_TITLES) return true
        return t.contains("微信") || t.contains("支付宝") || t.contains("转账") ||
            t.contains("提醒") || t.contains("通知") || t == "支付成功" || t == "付款成功"
    }

    private fun payeeNameFromText(text: String): String? {
        val raw = PAYEE_NAME.find(text)?.groupValues?.get(1) ?: return null
        val name = raw.trim(' ', '：', ':', '，', ',', '。', '.', '>', '›', '·', '•')
        if (name.isEmpty() || name in GENERIC_NAMES) return null
        if (name.all { it.isDigit() }) return null
        return name
    }

    private fun transferRecipientName(combined: String): String? {
        val raw = TRANSFER_TO_NAME.find(combined)?.groupValues?.get(1)
            ?: TRANSFER_BY_NAME.find(combined)?.groupValues?.get(1)
            ?: return null
        val name = raw.trim(' ', '：', ':', '，', ',', '。', '.', '>', '›', '·', '•')
        if (name.isEmpty() || name.length > 20 || name in GENERIC_NAMES) return null
        if (name.all { it.isDigit() }) return null
        return name
    }
}