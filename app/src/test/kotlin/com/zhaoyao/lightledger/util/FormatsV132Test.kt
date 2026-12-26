package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** v1.32：金额清洗 / 溢出保护 / 通知金额上下文识别 */
class FormatsV132Test {

    @Test
    fun yuanToCentsHandlesFormulaWrappersQuotesAndSpaces() {
        assertEquals(123456L, parseYuanToCents("=\"1,234.56\""))
        assertEquals(990L, parseYuanToCents("=9.90"))
        assertEquals(880L, parseYuanToCents("¥ 8.80\u00A0"))
        assertEquals(12345L, parseYuanToCents("\u3000CNY 123.45 元"))
        assertEquals(500L, parseYuanToCents("RMB5.00"))
        assertEquals(-990L, parseYuanToCents("−9.90"))
        assertEquals(-990L, parseYuanToCents("-9.90"))
        assertNull(parseYuanToCents("99999999999999999999999999"))
        assertNull(parseYuanToCents("--"))
    }

    @Test
    fun notificationAmountSupportsPostKeywordExpenseWording() {
        // 支付宝真实句式：金额在「支出」前面，后面还跟着优惠 / 奖励金额
        assertEquals(354L, parseNotificationAmount("你有一笔3.54元的支出，点此查看详情。"))
        assertEquals(1L, parseNotificationAmount("你有一笔0.01元的支出，点击领1元话费券。"))
        assertEquals(500L, parseNotificationAmount("你有一笔5元的支出，获得3元奖励"))
        assertEquals(990L, parseNotificationAmount("你有一笔9.90元的支出，点击领2个支付宝积分。"))
        assertEquals(1990L, parseNotificationAmount("本次自动扣款已扣款19.90元"))
    }

    @Test
    fun notificationAmountStillPrefersExplicitPaidWhenExpenseWordAbsent() {
        assertEquals(2500L, parseNotificationAmount("付款成功，优惠5元，实付25元"))
        assertEquals(1290L, parseNotificationAmount("已支付¥12.90 优惠¥1.00"))
        assertEquals(6600L, parseNotificationAmount("你已成功向张三转账66.00元"))
    }
}