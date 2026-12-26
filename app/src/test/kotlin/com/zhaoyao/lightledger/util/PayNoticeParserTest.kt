package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.30：支付 / 转账通知解析回归 */
class PayNoticeParserTest {

    @Test
    fun wechatPayNotification_parsed() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "已支付¥12.00", false)
        assertNotNull(p)
        assertEquals(1200L, p!!.amountCents)
        assertEquals("微信支付", p.merchant)
        assertEquals("微信支付", p.label)
    }

    @Test
    fun wechatOutgoingTransferNotification_parsedWithRecipient() {
        val p = PayNoticeParser.parse("com.tencent.mm", "微信支付", "你已转账给张三 ¥100.00", false)
        assertNotNull(p)
        assertEquals(10000L, p!!.amountCents)
        assertEquals("张三", p.merchant)
        assertTrue(p.isTransfer)
    }

    @Test
    fun alipayOutgoingTransferNotification_byLine_parsed() {
        val p = PayNoticeParser.parse("com.eg.android.AlipayGphone", "支付宝", "向李四转账成功 ¥50.00", false)
        assertNotNull(p)
        assertEquals(5000L, p!!.amountCents)
        assertEquals("李四", p.merchant)
        assertTrue(p.isTransfer)
    }

    @Test
    fun incomingTransferNotification_isIgnored() {
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "张三向你转账¥50.00", false))
        assertNull(PayNoticeParser.parse("com.tencent.mm", "张三", "转账给你 ¥50.00，请收款", false))
        assertNull(PayNoticeParser.parse("com.eg.android.AlipayGphone", "支付宝", "王五向你发起转账 ¥20.00", false))
    }

    @Test
    fun pendingOrFailedNotification_isIgnored() {
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "你已转账给张三 ¥100.00，待确认收款", false))
        assertNull(PayNoticeParser.parse("com.tencent.mm", "微信支付", "支付失败 ¥10.00", false))
        assertNull(PayNoticeParser.parse("com.eg.android.AlipayGphone", "支付宝", "退款成功 ¥10.00", false))
    }

    @Test
    fun shoppingAppPaymentNotification_usesPlatformLabel() {
        val p = PayNoticeParser.parse("com.taobao.taobao", "淘宝", "订单支付成功 实付¥59.90", false)
        assertNotNull(p)
        assertEquals(5990L, p!!.amountCents)
        assertEquals("淘宝", p.merchant)
        assertTrue(p.isShopping)
    }

    @Test
    fun unrelatedAppOrContent_isIgnored() {
        assertNull(PayNoticeParser.parse("com.example.chat", "微信支付", "已支付¥12.00", false))
        assertNull(PayNoticeParser.parse("com.tencent.mm", "张三", "晚上一起吃饭吗", false))
    }

    @Test
    fun debugShellNotification_allowedOnlyInDebuggableBuild() {
        val p = PayNoticeParser.parse("com.android.shell", "轻记测试", "已支付¥3.50", true)
        assertNotNull(p)
        assertEquals(350L, p!!.amountCents)
        assertNull(PayNoticeParser.parse("com.android.shell", "轻记测试", "已支付¥3.50", false))
    }
}