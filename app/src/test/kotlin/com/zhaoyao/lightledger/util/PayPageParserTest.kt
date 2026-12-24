package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PayPageParserTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Long = LocalDateTime.of(2026, 12, 23, 12, 0, 0).atZone(zone).toInstant().toEpochMilli()

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    private fun must(r: PayPageParser.Result?): PayPageParser.Result = r ?: error("解析结果不应为 null")

    @Test
    fun mockAlipayPage_parsesAmountMerchantAndDefaultNote() {
        val texts = listOf(
            "🧪 轻记演练页 · 不会产生真实扣款 · 非真实支付宝",
            "支付成功", "¥36.80", "瑞幸咖啡（西安小寨店）",
            "收款方", "瑞幸咖啡（西安小寨店）",
            "付款方式", "余额宝",
            "交易状态", "支付成功",
            "交易时间", "刚刚",
            "支付凭证", "演练模拟·非真实交易",
            "完成",
        )
        val r = must(PayPageParser.parse(texts, "mockpay", now, zone))
        assertEquals(PayPageParser.KIND_SUCCESS, r.kind)
        assertEquals(3680L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("瑞幸咖啡（西安小寨店）", r.merchant)
        assertEquals("演练支付", r.note)
        assertFalse(r.timeKnown)
        assertEquals(now, r.timeMillis)
        assertTrue(r.extId.startsWith("auto-pay-mockpay-"))
    }

    @Test
    fun alipaySuccess_withoutMerchantLabel_fallsBackToMerchantNode() {
        val texts = listOf("支付成功", "¥169.20", "星巴克咖啡", "交易方式", "花呗", "完成")
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(16920L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("星巴克咖啡", r.merchant)
        assertEquals("支付宝支付", r.note)
    }

    @Test
    fun inlineSuccessAmount_isParsed() {
        val texts = listOf("支付成功￥12.00", "美团外卖", "完成")
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(1200L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("美团外卖", r.merchant)
    }

    @Test
    fun wechatOldTradeDetail_page() {
        val texts = listOf("交易详情", "支付成功", "¥2.00", "收款人", "烟酒专卖", "完成")
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(PayPageParser.KIND_SUCCESS, r.kind)
        assertEquals(200L, r.amountCents)
        assertEquals("烟酒专卖", r.merchant)
        assertEquals("微信支付", r.note)
        assertEquals(TYPE_EXPENSE, r.type)
    }

    @Test
    fun wechatPaymentVoucher_paidToOtherIsStillExpense() {
        val texts = listOf(
            "微信支付凭证", "付款金额", "¥370.00",
            "收款方", "广州24小时拖车救援",
            "支付方式", "零钱",
            "交易状态", "支付成功，对方已收款",
        )
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(37000L, r.amountCents)
        assertEquals("广州24小时拖车救援", r.merchant)
        // 「支付成功，对方已收款」是付款方视角：必须判为支出，不能因为含「已收款」误判成收入
        assertEquals(TYPE_EXPENSE, r.type)
    }

    @Test
    fun wechatNewSuccessPage_withBillDetailButtonOnly_isParsed() {
        val texts = listOf("支付成功", "¥18.50", "学校食堂", "查看账单详情")
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(PayPageParser.KIND_SUCCESS, r.kind)
        assertEquals(1850L, r.amountCents)
        assertEquals("学校食堂", r.merchant)
        assertEquals(TYPE_EXPENSE, r.type)
    }

    @Test
    fun chatBubbleWithSuccessText_isIgnored() {
        val texts = listOf("微信支付", "支付成功", "¥5.00")
        assertNull(PayPageParser.parse(texts, "wechat", now, zone))
    }

    @Test
    fun passwordKeyboardOrConfirmPayPage_isBlocked() {
        assertNull(
            PayPageParser.parse(listOf("请输入支付密码", "向商家付款", "¥28.00", "确认支付"), "alipay", now, zone)
        )
        assertNull(
            PayPageParser.parse(listOf("支付成功", "¥28.00", "完成", "立即支付"), "wechat", now, zone)
        )
    }

    @Test
    fun successPageWithoutAmountOrWithAmbiguousAmounts_returnsNull() {
        assertNull(
            PayPageParser.parse(listOf("支付成功", "完成", "收款方", "某某便利店", "付款方式", "零钱"), "alipay", now, zone)
        )
        assertNull(
            PayPageParser.parse(listOf("支付成功", "¥10.00", "¥20.00", "完成", "收款方", "某商户"), "alipay", now, zone)
        )
    }

    @Test
    fun alipayBillDetail_amountAboveStateWord_timeParsed() {
        val texts = listOf(
            "账单详情", "-28.50", "交易成功", "订单金额", "¥28.50",
            "商品说明", "瑞幸咖啡生椰拿铁",
            "收款方全称", "瑞幸咖啡（西安小寨店）",
            "支付时间", "2026-12-23 11:20:15",
            "订单号", "2026122322001",
        )
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(PayPageParser.KIND_DETAIL, r.kind)
        assertEquals(2850L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("瑞幸咖啡（西安小寨店）", r.merchant)
        assertEquals("瑞幸咖啡生椰拿铁", r.note)
        assertEquals(millis(2026, 12, 23, 11, 20, 15), r.timeMillis)
        assertTrue(r.timeKnown)
    }

    @Test
    fun detailIncomeWithPlusSign_isIncome() {
        val texts = listOf(
            "账单详情", "+100.00", "收款成功",
            "收款方全称", "张三",
            "到账时间", "2026-12-23 10:00:00",
        )
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(TYPE_INCOME, r.type)
        assertEquals(10000L, r.amountCents)
        assertEquals("张三", r.merchant)
        assertEquals(millis(2026, 12, 23, 10, 0, 0), r.timeMillis)
    }

    @Test
    fun zeroWidthAndFullWidthMinus_areNormalized() {
        val texts = listOf("支付成功", "\u200B¥\uFF0D12.50", "收款方", "测试商户", "完成")
        val r = must(PayPageParser.parse(texts, "alipay", now, zone))
        assertEquals(1250L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("测试商户", r.merchant)
    }

    @Test
    fun refundedOrPendingDetail_isIgnored() {
        assertNull(
            PayPageParser.parse(
                listOf("账单详情", "+28.50", "退款成功", "原支付", "2026-12-23 11:20:00"), "alipay", now, zone
            )
        )
        assertNull(
            PayPageParser.parse(
                listOf("账单详情", "-28.50", "等待付款", "支付时间", "2026-12-23 11:20:00"), "alipay", now, zone
            )
        )
    }

    @Test
    fun detailOlderThan24Hours_isIgnored() {
        val texts = listOf("账单详情", "-28.50", "交易成功", "支付时间", "2026-12-20 11:20:00")
        assertNull(PayPageParser.parse(texts, "alipay", now, zone))
    }

    @Test
    fun merchantPaySuccessPageWithTimeAndMerchantName_isDetailWithRealTime() {
        val texts = listOf(
            "支付成功", "¥-12.00", "当前状态", "支付成功",
            "支付时间", "2026-12-23 11:55:00",
            "商户全称", "学校便利店",
            "收单机构", "某某银行",
            "支付方式", "零钱",
            "交易单号", "420000123456",
            "完成",
        )
        val r = must(PayPageParser.parse(texts, "wechat", now, zone))
        assertEquals(PayPageParser.KIND_DETAIL, r.kind)
        assertEquals(1200L, r.amountCents)
        assertEquals(TYPE_EXPENSE, r.type)
        assertEquals("学校便利店", r.merchant)
        assertEquals(millis(2026, 12, 23, 11, 55, 0), r.timeMillis)
    }

    @Test
    fun signatureIgnoresTimeSoSamePageDoesNotPromptTwice() {
        val successTexts = listOf("支付成功", "¥36.80", "收款方", "瑞幸咖啡（西安小寨店）", "付款方式", "余额宝", "完成")
        val detailTexts = listOf(
            "支付成功", "¥36.80", "收款方", "瑞幸咖啡（西安小寨店）", "付款方式", "余额宝",
            "支付时间", "2026-12-23 11:59:30", "完成",
        )
        val a = must(PayPageParser.parse(successTexts, "alipay", now, zone))
        val b = must(PayPageParser.parse(detailTexts, "alipay", now, zone))
        assertEquals(PayPageParser.KIND_SUCCESS, a.kind)
        assertEquals(PayPageParser.KIND_DETAIL, b.kind)
        assertEquals(a.signature, b.signature)
    }
}