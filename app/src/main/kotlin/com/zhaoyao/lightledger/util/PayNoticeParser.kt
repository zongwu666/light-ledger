package com.zhaoyao.lightledger.util

/**
 * 纯逻辑：从支付类 App 的通知文案里判断「这是一笔已经完成的付款 / 转账」并抽出金额、商户。
 * v1.30：补齐转账成功通知（「你已转账给张三 ¥100.00」「向张三转账成功」），
 * 同时排除别人转给你的通知（「张三向你转账」「转账给你」「请收款」等）。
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
        "已支付", "支付成功", "付款成功", "已付款", "成功付款", "付款金额", "支出", "消费",
        "转账成功", "转账完成", "已转账", "成功转账", "你已转账",
    )
    private val SHOP_PAY_WORDS = listOf("支付成功", "付款成功", "已付款", "已支付", "支付完成", "付款完成", "成功付款", "扣款成功")
    private val EXCLUDE_WORDS = listOf(
        "收款", "到账", "退款", "退货", "待付款", "未付款", "未支付", "待支付", "去支付", "请支付", "支付失败", "扣款失败",
        // v1.30：别人转给你的 / 还没确认收款的转账通知不能记成支出
        "向你转账", "向你发起转账", "向你的转账", "转账给你", "转给你", "待你确认", "待确认收款", "等待确认收款",
        "已收钱", "收到转账", "退款", "已退回",
    )

    private val TRANSFER_TO_NAME = Regex("(?:已)?转账给\\s*([^\\s¥￥,，。:：]{1,20})")
    private val TRANSFER_BY_NAME = Regex("向\\s*([^\\s¥￥,，。:：]{1,20})\\s*转账")
    private val GENERIC_NAMES = setOf("对方", "朋友", "好友", "他人", "零钱", "银行卡", "你", "您")

    fun labelFor(pkg: String, debuggable: Boolean): String? =
        APP_LABELS[pkg] ?: if (debuggable && pkg == "com.android.shell") "测试支付" else null

    fun parse(pkg: String, titleRaw: String, textRaw: String, debuggable: Boolean): Parsed? {
        val label = labelFor(pkg, debuggable) ?: return null
        val isShopping = pkg in SHOPPING_APPS
        val combined = "$titleRaw $textRaw".trim()
        if (combined.isBlank()) return null

        val payWords = if (isShopping) SHOP_PAY_WORDS else PAY_WORDS
        if (payWords.none { combined.contains(it) }) return null
        if (EXCLUDE_WORDS.any { combined.contains(it) }) return null

        val amount = parseNotificationAmount(combined) ?: return null

        val transferName = if (!isShopping) transferRecipientName(combined) else null
        val isTransfer = transferName != null || (!isShopping && listOf("转账成功", "转账完成", "已转账", "成功转账", "你已转账").any { combined.contains(it) })

        // 商户名：转账优先用收款人；购物 App 直接用平台名；微信 / 支付宝等若标题是商户名（不是「微信支付」「支付宝」）就用标题
        val merchant = when {
            isShopping -> label
            transferName != null -> transferName
            titleRaw.isNotBlank() && !titleRaw.contains("微信") && !titleRaw.contains("支付宝") &&
                !titleRaw.contains("转账") -> titleRaw.trim()
            else -> if (isTransfer) "$label 转账" else label
        }
        return Parsed(label, amount, merchant, isShopping, isTransfer, combined)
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