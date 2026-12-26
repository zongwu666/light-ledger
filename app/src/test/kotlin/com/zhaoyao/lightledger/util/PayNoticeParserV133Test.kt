package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.33：补齐「你已向XX转账」「成功支付 / 支付完成 / 付款完成」等真实通知文案 */
class PayNoticeParserV133Test {

    @Test
    fun wechatYouHaveTransferredToSomeone() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "你已向张三转账100.00元", false)
        assertNotNull(p)
        assertEquals(10000L, p!!.amountCents)
        assertEquals("张三", p.merchant)
        assertTrue(p.isTransfer)

        val p2 = PayNoticeParser.parse("com.eg.android.AlipayGphone", "支付提醒", "你已向李雷转账66元", false)
        assertNotNull(p2)
        assertEquals(6600L, p2!!.amountCents)
        assertEquals("李雷", p2.merchant)
        assertTrue(p2.isTransfer)
    }

    @Test
    fun genericRecipientStillRecordedAsTransfer() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "已向对方转账66元", false)
        assertNotNull(p)
        assertEquals(6600L, p!!.amountCents)
        assertTrue(p.isTransfer)
        assertEquals("微信支付 转账", p.merchant)
    }

    @Test
    fun successPayAndCompleteWording() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "成功支付¥8.80", false)
        assertNotNull(p)
        assertEquals(880L, p!!.amountCents)

        val p2 = PayNoticeParser.parse("com.eg.android.AlipayGphone", "付款提醒", "付款完成，金额12.50元", false)
        assertNotNull(p2)
        assertEquals(1250L, p2!!.amountCents)
    }

    @Test
    fun incomingTransferStillIgnored() {
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信", "张三向你转账100元", false))
        assertNull(PayNoticeParser.parse("com.eg.android.AlipayGphone", "交易提醒", "你收到一笔转账100元", false))
    }
}