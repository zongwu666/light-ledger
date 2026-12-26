package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.30：转账成功页 / 转账详情页（微信、支付宝）解析回归 */
class PayPageParserTransferTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Long = LocalDateTime.of(2026, 12, 26, 12, 0, 0).atZone(zone).toInstant().toEpochMilli()

    private fun must(r: PayPageParser.Result?): PayPageParser.Result = r ?: error("解析结果不应为 null")

    @Test
    fun alipayTransferSuccessPage_isExpenseWithRecipientAndTransferNote() {
        val texts = listOf(
            "转账成功", "¥239.00", "完成",
            "收款方", "**明",
            "交易方式", "余额宝(转出资金付款)",
        )
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(PayPageParser.KIND_SUCCESS, r.kind)
        assertEquals(23900L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("**明", r.merchant)
        assertEquals("转账", r.note)
        assertEquals("人情", AutoCategory.categoryNameForMerchant(r.merchant, r.note, r.type))
    }

    @Test
    fun alipayTransferSuccessPage_withOcrNoise_stillParsed() {
        val texts = listOf(
            "14:38", "转账成功", "¥650.00", "收款方", "**高",
            "交易方式", "余额宝(转出资金付款)", "完成", "5G", "84%",
        )
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(65000L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("**高", r.merchant)
    }

    @Test
    fun wechatTransferSuccess_withTransferToLine_usesRecipientAsMerchant() {
        val texts = listOf("转账成功", "¥100.00", "转账给 张三", "零钱", "完成")
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(PayPageParser.KIND_SUCCESS, r.kind)
        assertEquals(10000L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("张三", r.merchant)
        assertEquals("转账", r.note)
    }

    @Test
    fun wechatTransferSuccess_withoutDoneButton_stillParsed() {
        val texts = listOf("转账成功", "¥66.00", "转账给张三", "零钱")
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(6600L, r.amountCents)
        assertEquals("张三", r.merchant)
        assertEquals(TYPE_EXPENSE, r.type)
    }

    @Test
    fun transferInlineAmount_withRecipient_parsed() {
        val texts = listOf("已转账给李四 ¥30.00", "完成", "零钱")
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(3000L, r.amountCents)
        assertEquals("李四", r.merchant)
        assertEquals(TYPE_EXPENSE, r.type)
    }

    @Test
    fun transferByLine_parsed() {
        val texts = listOf("向王五转账成功", "¥50.00", "完成", "零钱")
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(5000L, r.amountCents)
        assertEquals("王五", r.merchant)
        assertEquals(TYPE_EXPENSE, r.type)
    }

    @Test
    fun transferDetailPage_payerView_isExpense() {
        val texts = listOf(
            "转账详情", "当前状态", "已转账", "¥200.00", "转账时间", "2026年12月26日 11:20:15",
            "收款方", "李四", "转账说明", "还钱",
        )
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(PayPageParser.KIND_DETAIL, r.kind)
        assertEquals(20000L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("李四", r.merchant)
        assertEquals("还钱", r.note)
    }

    @Test
    fun transferDetailPage_otherPartyReceived_isStillExpense() {
        val texts = listOf(
            "交易详情", "当前状态：对方已收款", "¥88.00", "交易时间", "2026年12月26日 11:30:00",
            "收款方", "王五",
        )
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(PayPageParser.KIND_DETAIL, r.kind)
        assertEquals(8800L, r.amountCents)
        // 「对方已收款」是付款方视角，不能被归成收入
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("王五", r.merchant)
    }

    @Test
    fun transferConfirmPasswordPage_isBlocked() {
        assertNull(
            PayPageParser.parse(
                listOf("转账给张三", "¥100.00", "确认转账", "请输入支付密码"), "wechat", now, zone
            )
        )
    }

    @Test
    fun chatBubbleWithTransferSuccessText_isIgnored() {
        assertNull(PayPageParser.parse(listOf("张三", "转账成功 ¥5.00"), "wechat", now, zone))
    }
}