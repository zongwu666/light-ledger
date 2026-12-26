package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

/** v1.31：金额 / 时间 / 算式解析的基础边界回归 */
class FormatsV131Test {

    @Test
    fun notificationAmountPrefersRealPaidAmountOverDiscount() {
        assertEquals(2500L, parseNotificationAmount("支付成功，使用5元红包，实付25元"))
        assertEquals(1100L, parseNotificationAmount("支付成功 立减¥1.00 实付¥11.00"))
        assertEquals(1290L, parseNotificationAmount("已支付¥12.90 优惠¥1.00"))
        assertEquals(880L, parseNotificationAmount("付款成功，优惠¥2.00，实付8.80元"))
        assertEquals(6600L, parseNotificationAmount("你已成功向张三转账66.00元"))
        assertEquals(1234L, parseNotificationAmount("尾号1234消费人民币12.34元"))
        assertEquals(1234L, parseNotificationAmount("微信支付：¥12.34（优惠¥1.00）"))
        // 优惠写在前面、实付紧跟其后：不能因为「红包 / 优惠」距离近就把实付金额排除
        assertEquals(2500L, parseNotificationAmount("付款成功，优惠5元，实付25元"))
        assertEquals(2500L, parseNotificationAmount("付款成功，使用5元红包，实付25元"))
        // 实付在前、优惠在后
        assertEquals(2500L, parseNotificationAmount("付款成功，实付25元，优惠5元"))
        assertEquals(2500L, parseNotificationAmount("支付成功，红包¥5.00，实付¥25.00"))
    }

    @Test
    fun notificationAmountHandlesCurrencyAndThousands() {
        assertEquals(123450L, parseNotificationAmount("已支付 ¥1,234.50"))
        assertEquals(100000L, parseNotificationAmount("付款金额 ¥1,000"))
        assertNull(parseNotificationAmount("没有金额的通知"))
        assertNull(parseNotificationAmount(""))
    }

    @Test
    fun yuanToCentsParsesSymbolsCommasAndSpaces() {
        assertEquals(1234L, parseYuanToCents("¥12.34"))
        assertEquals(1234L, parseYuanToCents("￥ 12.34 "))
        assertEquals(123450L, parseYuanToCents("1,234.50元"))
        assertEquals(500L, parseYuanToCents("5"))
        assertNull(parseYuanToCents(""))
        assertNull(parseYuanToCents("abc"))
    }

    @Test
    fun dateTimeParserHandlesCommonBillFormats() {
        val a = parseDateTimeMillis("2026-12-20 12:30:45")!!
        assertEquals(a, parseDateTimeMillis("2026-12-20 12:30:45"))
        // 斜杠 / 年月日 / 无秒 都能解析成同一时刻
        assertEquals(parseDateTimeMillis("2026/12/20 12:30")!!, parseDateTimeMillis("2026-12-20 12:30:00")!!)
        assertEquals(parseDateTimeMillis("2026年12月20日 12:30:45")!!, a)
        // Excel 日期序列号（1900 日期系统）与文本日期一致
        assertEquals(a, parseDateTimeMillis("46376.5213541667"))
    }

    @Test
    fun amountExpressionSupportsPlusAndMinus() {
        assertEquals(BigDecimal("20"), evalAmountExpression("12+8"))
        assertEquals(BigDecimal("7.5"), evalAmountExpression("10-2.5"))
        assertEquals(BigDecimal("12.5"), evalAmountExpression("12.5+"))
        assertNull(evalAmountExpression(""))
        assertNull(evalAmountExpression("abc"))
        assertNull(evalAmountExpression("1.2.3"))
    }
}