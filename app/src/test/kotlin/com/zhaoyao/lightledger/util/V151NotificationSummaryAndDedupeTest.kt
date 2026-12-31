package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.51：账单汇总 / 昨日卡账单 / 月报年报通知不再误记；通知与补漏重复、历史误记清理 */
class V151NotificationSummaryAndDedupeTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun t(y: Int, m: Int, d: Int, h: Int, min: Int, sec: Int = 0) =
        LocalDateTime.of(y, m, d, h, min, sec).atZone(zone).toInstant().toEpochMilli()

    private fun rec(
        id: Long,
        merchant: String,
        amount: Long = 2999,
        time: Long = t(2026, 12, 30, 9, 8, 18),
        source: String = "notify",
        ext: String = "notify-$id",
        note: String = "",
        cat: Long = 1L,
    ) = TxRecord(
        id = id, type = TYPE_EXPENSE, amountCents = amount, categoryId = cat, note = note,
        merchant = merchant, timeMillis = time, source = source, extId = ext,
    )

    private val alipay = "com.eg.android.AlipayGphone"
    private val wechat = "com.tencent.mm"

    @Test
    fun statementAndSummaryNotificationsAreNeverRecorded() {
        // 真实线上文案：12/30 记成 6.00、12/31 记成 29.99 的都是「昨日卡账单」汇总
        assertNull(
            PayNoticeParser.parse(
                alipay, "账单", "银行卡支出提醒 昨日卡账单已出，支出6.00元", false,
            )
        )
        assertNull(
            PayNoticeParser.parse(
                alipay, "银行卡支出提醒", "昨日卡账单已出，共支出29.99元，点击查看详情", false,
            )
        )
        // 同类：月账单 / 周报 / 年账单 / 还款提醒 / 汇总统计
        assertNull(PayNoticeParser.parse(alipay, "账单", "本月消费1,234.50元，点击查看账单", false))
        assertNull(PayNoticeParser.parse(alipay, "支付宝", "你的2026年度账单已出炉，全年共消费8888.00元", false))
        assertNull(PayNoticeParser.parse(alipay, "花呗", "本月账单已出，本期应还500.00元", false))
        assertNull(PayNoticeParser.parse(alipay, "支付宝", "上周支出汇总：共消费234.50元", false))
        assertNull(PayNoticeParser.parse(wechat, "微信支付", "上周共支出320.50元，点击查看周报", false))
        assertNull(PayNoticeParser.parse(alipay, "支付宝", "上月你的支付宝支出1,020.00元", false))
    }

    @Test
    fun realTransactionNotificationsStillRecorded() {
        // 支付宝真实逐笔交易通知仍正常入账
        val alipayReal = PayNoticeParser.parse(alipay, "交易提醒", "你有一笔3.54元的支出，点击查看详情。", false)
        assertNotNull(alipayReal)
        assertEquals(354L, alipayReal!!.amountCents)
        assertEquals("支付宝", alipayReal.merchant)

        val wechatReal = PayNoticeParser.parse(wechat, "微信支付", "已支付¥12.00", false)
        assertNotNull(wechatReal)
        assertEquals(1200L, wechatReal!!.amountCents)

        // 实时银行卡消费提醒（不是「昨日卡账单已出」汇总）仍可识别
        val cardReal = PayNoticeParser.parse(alipay, "银行卡支出提醒", "尾号1234储蓄卡消费29.99元", false)
        assertNotNull(cardReal)
        assertEquals(2999L, cardReal!!.amountCents)
    }

    @Test
    fun legacyBillMerchantNotificationDedupesWithScreenCatchup() {
        // 12/30 09:08 通知先记了 29.99（商户被写成「账单」），18 秒后补漏从支付宝官方账单列表读到同一笔
        val notify = rec(
            id = 4293, merchant = "账单", amount = 2999, time = t(2026, 12, 30, 9, 8, 18),
            source = "notify", ext = "notify-1798592898-2999-4022822054",
            note = "交易提醒 你有一笔29.99元的支出，点击查看详情。",
        )
        val screen = rec(
            id = 4304, merchant = "为131****7092交费30.00元", amount = 2999, time = t(2026, 12, 30, 9, 8, 0),
            source = "auto-alipay-screen", ext = "auto-alipay-30821ececef0fee8", note = "充值缴费",
        )
        assertTrue(RecordDedupe.isGenericMerchant("账单"))
        assertTrue(RecordDedupe.isGenericMerchant("银行卡支出提醒"))
        assertTrue(RecordDedupe.isImportDuplicate(notify, screen))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(notify, screen))
        // 保留官方账单列表读到的屏幕补漏记录，删除通知重复记录
        assertEquals(listOf(4293L), RecordDedupe.findDuplicatesToRemove(listOf(notify, screen)))
    }

    @Test
    fun newNotifyPlatformSourceDedupesWithScreenCatchupEvenWhenMerchantsDiffer() {
        val screen = rec(
            id = 10, merchant = "为131****7092交费30.00元", amount = 2999, time = t(2026, 12, 30, 9, 8, 0),
            source = "auto-alipay-screen", ext = "auto-alipay-abc", note = "充值缴费",
        )
        val notify = rec(
            id = 20, merchant = "某商户", amount = 2999, time = t(2026, 12, 30, 9, 8, 18),
            source = "notify-alipay", ext = "notify-1798592898-2999-xyz",
            note = "交易提醒 你有一笔29.99元的支出",
        )
        assertEquals("alipay", RecordDedupe.family("notify-alipay"))
        assertTrue(RecordDedupe.isImportDuplicate(notify, screen))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(notify, screen))
        // 即使通知记录 id 更大，也要保留屏幕补漏（有账单原文商户）
        assertEquals(listOf(20L), RecordDedupe.findDuplicatesToRemove(listOf(notify, screen)))
        assertEquals("wechat", RecordDedupe.family("notify-wechat"))
    }

    @Test
    fun historicalSummaryNotificationEntriesAreCleanedOnlyForNotifySource() {
        val bogus1 = rec(
            id = 4294, merchant = "账单", amount = 600, time = t(2026, 12, 30, 10, 36, 23),
            source = "notify", ext = "notify-1798598183-600-2240316486",
            note = "银行卡支出提醒 昨日卡账单已出，支出6.00元",
        )
        val bogus2 = rec(
            id = 4307, merchant = "支付宝", amount = 2999, time = t(2026, 12, 31, 10, 52, 19),
            source = "notify", ext = "notify-1798685539-2999-640266973",
            note = "银行卡支出提醒 昨日卡账单已出，共支出29.99元",
        )
        val realNotify = rec(
            id = 4289, merchant = "支付宝", amount = 2070, time = t(2026, 12, 29, 12, 14, 4),
            source = "notify", ext = "notify-1798517644-2070-1989785531",
            note = "交易提醒 你有一笔20.70元的支出，点击查看详情。",
        )
        val manual = rec(
            id = 100, merchant = "示例大学", amount = 600, time = t(2026, 12, 30, 10, 36, 23),
            source = "manual", ext = "", note = "昨日卡账单已出（手动备注，不能删）",
        )
        val ids = RecordDedupe.findStatementSummaryNotificationIds(
            listOf(bogus1, bogus2, realNotify, manual)
        )
        assertEquals(setOf(4294L, 4307L), ids.toSet())
        assertFalse(ids.contains(4289L))
        assertFalse(ids.contains(100L))
        // 真实线上 12/29 12:14 那笔也是「昨日卡账单」汇总，同样要识别并清理
        val bogus3 = rec(
            id = 4289, merchant = "账单", amount = 2070, time = t(2026, 12, 29, 12, 14, 4),
            source = "notify", ext = "notify-1798517644-2070-1989785531",
            note = "银行卡支出提醒 昨日卡账单已出，支出20.70元",
        )
        assertEquals(listOf(4289L), RecordDedupe.findStatementSummaryNotificationIds(listOf(bogus3)))
    }

    @Test
    fun payPageHelpLinksAreNotMerchantsAndHistoricalRecordGetsRepaired() {
        // 支付页 / 帮助页的功能入口不是商户名；真机 12/31 21:45 那笔曾把「使用说明」记成商户
        listOf("使用说明", "帮助中心", "在线客服", "联系客服", "客服中心", "意见反馈").forEach {
            assertFalse("「$it」不应被当成商户名", CatchupMerchantVerifier.isUsableMerchant(it))
        }
        val known = CatchupMerchantVerifier.knownFrom(emptyList())
        val repair = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "使用说明",
            rawNote = "支付宝支付",
            fallbackMerchant = "支付宝",
            known = known,
            screenSource = true,
        )
        assertNotNull(repair)
        assertEquals("支付宝", repair!!.merchant)
        assertTrue(CatchupMerchantVerifier.isUsableMerchant("陕西科技大学"))
    }
}
