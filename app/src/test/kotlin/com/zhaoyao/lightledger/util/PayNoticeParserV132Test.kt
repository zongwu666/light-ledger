package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.32：真实微信 / 支付宝通知文案与转账文案回归 */
class PayNoticeParserV132Test {

    @Test
    fun alipayRealTransactionReminderFormat() {
        val p = PayNoticeParser.parse(
            "com.eg.android.AlipayGphone", "交易提醒",
            "你有一笔2.50元的支出，点此查看详情。", false,
        )
        assertNotNull(p)
        assertEquals(250L, p!!.amountCents)
        assertEquals("支付宝", p.merchant)
        assertFalse(p.isTransfer)

        val p2 = PayNoticeParser.parse(
            "com.eg.android.AlipayGphone", "交易提醒",
            "你有一笔9.90元的支出，点击领2个支付宝积分。使用花呗支付，请及时还款。", false,
        )
        assertNotNull(p2)
        assertEquals(990L, p2!!.amountCents)
    }

    @Test
    fun alipayCouponAmountAfterRealPaymentIsIgnored() {
        val p = PayNoticeParser.parse(
            "com.eg.android.AlipayGphone", "交易提醒",
            "你有一笔0.01元的支出，点击领1元话费券。", false,
        )
        assertNotNull(p)
        assertEquals(1L, p!!.amountCents)
    }

    @Test
    fun wechatRealLockScreenTitleAndAmount() {
        // 调研到的真实通知：标题可能是「微信·现在」，正文是「微信支付 已支付¥12.00」
        val p = PayNoticeParser.parse("com.tencent.mm", "微信·现在", "微信支付 已支付¥12.00", false)
        assertNotNull(p)
        assertEquals(1200L, p!!.amountCents)
        assertEquals("微信支付", p.merchant)
        assertEquals("微信支付", p.label)
        assertFalse(p.isTransfer)
    }

    @Test
    fun wechatLargeAmountWithThousands() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "已支付¥1,234.50", false)
        assertNotNull(p)
        assertEquals(123450L, p!!.amountCents)
    }

    @Test
    fun autoDeductNotificationIsRecorded() {
        val p = PayNoticeParser.parse("com.eg.android.AlipayGphone", "扣款提醒", "本次自动扣款已扣款19.90元", false)
        assertNotNull(p)
        assertEquals(1990L, p!!.amountCents)
        assertNull(PayNoticeParser.parse("com.eg.android.AlipayGphone", "扣款提醒", "自动扣款失败19.90元", false))
    }

    @Test
    fun transferWordingVariantsExtractRecipient() {
        val p1 = PayNoticeParser.parse("com.tencent.mm", "微信支付", "已转给王小明¥88.00", false)
        assertNotNull(p1)
        assertEquals("王小明", p1!!.merchant)
        assertEquals(8800L, p1.amountCents)
        assertTrue(p1.isTransfer)

        val p2 = PayNoticeParser.parse("com.eg.android.AlipayGphone", "支付提醒", "转账至李雷 120.00元 成功", false)
        assertNotNull(p2)
        assertEquals("李雷", p2!!.merchant)
        assertEquals(12000L, p2.amountCents)
        assertTrue(p2.isTransfer)
    }

    @Test
    fun incomingTransferStillIgnored() {
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信·现在", "张伟转给你¥20.00", false))
        assertNull(PayNoticeParser.parse("com.eg.android.AlipayGphone", "交易提醒", "你收到一笔转账50.00元", false))
    }
}