package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.31：支付通知解析修复——「收款方」不再被误排除、泛化标题提取真实商户、金额不受优惠干扰 */
class PayNoticeParserV131Test {

    @Test
    fun paymentNotificationWithPayeeField_isStillRecorded() {
        // 支付通知常常带「收款方：XX」，以前因为包含「收款」被整个排除
        val p = PayNoticeParser.parse(
            "com.eg.android.AlipayGphone", "交易提醒",
            "你已成功付款12.34元，收款方：肯德基", false,
        )
        assertNotNull(p)
        assertEquals(1234L, p!!.amountCents)
        assertEquals("肯德基", p.merchant)
        assertFalse(p.isTransfer)
        assertEquals("支付宝", p.label)
    }

    @Test
    fun wechatPaymentWithPayeeField_notDropped() {
        val p = PayNoticeParser.parse(
            "com.tencent.mm", "微信支付",
            "已支付¥20.00 收款方：陕西科技大学一卡通", false,
        )
        assertNotNull(p)
        assertEquals(2000L, p!!.amountCents)
        assertEquals("陕西科技大学一卡通", p.merchant)
    }

    @Test
    fun payeeArrivedWordingInPaymentNotice_notMistakenAsIncome() {
        // 「收款方已到账」是付款成功的补充描述，不是收款到账通知
        val p = PayNoticeParser.parse(
            "com.eg.android.AlipayGphone", "支付提醒",
            "付款金额¥30.00，收款方已到账", false,
        )
        assertNotNull(p)
        assertEquals(3000L, p!!.amountCents)
        assertEquals("支付宝", p.merchant)
        assertFalse(p.isTransfer)
    }

    @Test
    fun realMerchantTitle_takesPriorityOverPayeeText() {
        val p = PayNoticeParser.parse("com.tencent.mm", "瑞幸咖啡", "已支付¥9.90", false)
        assertNotNull(p)
        assertEquals("瑞幸咖啡", p!!.merchant)
    }

    @Test
    fun outgoingTransferWithGenericTitle_extractsRecipient() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "你已成功向李四转账¥66.00", false)
        assertNotNull(p)
        assertEquals(6600L, p!!.amountCents)
        assertEquals("李四", p.merchant)
        assertTrue(p.isTransfer)
    }

    @Test
    fun incomingAndUnfinishedStillIgnored() {
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "张三向你转账¥77.00", false))
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "微信支付收款到账0.01元", false))
        assertNull(PayNoticeParser.parse("com.eg.android.AlipayGphone", "支付宝", "支付成功但收款失败，已退回 ¥9.00", false))
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "支付失败 ¥10.00", false))
    }

    @Test
    fun discountBeforePaidAmount_doesNotRecordDiscountAsAmount() {
        val p = PayNoticeParser.parse(
            "com.tencent.mm", "微信支付", "支付成功，立减¥1.00，实付¥11.00", false,
        )
        assertNotNull(p)
        assertEquals(1100L, p!!.amountCents)
    }

    @Test
    fun zeroOrNegativeAmount_isRejected() {
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "已支付¥0.00", false))
    }

    @Test
    fun perPlatformWatchPrefKeys() {
        assertEquals("pay_watch_wechat", PayNoticeParser.watchPrefKey("com.tencent.mm"))
        assertEquals("pay_watch_alipay", PayNoticeParser.watchPrefKey("com.eg.android.AlipayGphone"))
        assertNull(PayNoticeParser.watchPrefKey("com.taobao.taobao"))
        assertNull(PayNoticeParser.watchPrefKey("com.example"))
    }
}