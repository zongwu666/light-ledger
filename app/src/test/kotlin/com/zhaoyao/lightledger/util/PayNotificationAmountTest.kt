package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PayNotificationAmountTest {
    @Test
    fun parsesPlainSymbolAndYuan() {
        assertEquals(1234L, parseNotificationAmount("微信支付 已支付¥12.34"))
        assertEquals(1250L, parseNotificationAmount("付款成功 12.5元"))
        assertEquals(5000L, parseNotificationAmount("支付宝 已付款 ￥50元"))
    }

    @Test
    fun parsesThousandsSeparator() {
        assertEquals(123450L, parseNotificationAmount("已支付¥1,234.50"))
        assertEquals(123450L, parseNotificationAmount("已支付 1,234.50元"))
        assertEquals(9876543L, parseNotificationAmount("付款金额 ¥98,765.43"))
        assertEquals(100000L, parseNotificationAmount("已支付 ¥1,000"))
    }

    @Test
    fun rejectsTextWithoutAmount() {
        assertNull(parseNotificationAmount("你已收款"))
        assertNull(parseNotificationAmount("支付成功"))
        assertNull(parseNotificationAmount(""))
    }

    @Test
    fun picksPaidAmountBeforeDiscount() {
        assertEquals(1290L, parseNotificationAmount("已支付¥12.90 优惠¥1.00"))
        assertEquals(123450L, parseNotificationAmount("支付成功 ¥1,234.50 优惠¥10.00"))
    }
}