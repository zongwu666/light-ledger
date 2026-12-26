package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** v1.35：无障碍补漏策略 + 屏幕账单提取 + 补漏计划去重 */
class CatchupV135Test {

    // ---------------- CatchupPolicy ----------------
    @Test
    fun autoCatchupRunsFirstTimeThenThrottlesThirtyMinutes() {
        val now = 1_000_000_000L
        assertTrue(CatchupPolicy.shouldAutoRun(now, lastAutoAt = 0L, hintAt = 0L))
        assertFalse(CatchupPolicy.shouldAutoRun(now, lastAutoAt = now - 10 * 60_000L, hintAt = 0L))
        assertTrue(CatchupPolicy.shouldAutoRun(now, lastAutoAt = now - 30 * 60_000L, hintAt = 0L))
        // 时钟回拨时不崩溃且不会无限自动跑
        assertTrue(CatchupPolicy.shouldAutoRun(now, lastAutoAt = now + 5 * 60_000L, hintAt = 0L))
    }

    @Test
    fun unparsedPayNotificationHintAllowsEarlyCatchupAfterTwoMinutes() {
        val now = 2_000_000_000L
        val last = now - 5 * 60_000L
        assertTrue(CatchupPolicy.shouldAutoRun(now, lastAutoAt = last, hintAt = last + 1_000L))
        assertFalse(CatchupPolicy.shouldAutoRun(now, lastAutoAt = last, hintAt = now - 30_000L))
        // 旧的提示不应在 30 分钟后反复触发提前补漏
        assertFalse(CatchupPolicy.shouldAutoRun(now, lastAutoAt = last + 60_000L, hintAt = last + 1_000L))
    }

    @Test
    fun payOcrRetriesOnlyWhenPageLooksLikePaymentResultOrStillLoading() {
        assertFalse(CatchupPolicy.shouldRetryPayOcr(attempt = 4, container = true, textCount = 0, sawPayHint = true))
        assertTrue(CatchupPolicy.shouldRetryPayOcr(attempt = 0, container = true, textCount = 0, sawPayHint = false))
        assertTrue(CatchupPolicy.shouldRetryPayOcr(attempt = 2, container = true, textCount = 2, sawPayHint = false))
        assertTrue(CatchupPolicy.shouldRetryPayOcr(attempt = 1, container = false, textCount = 20, sawPayHint = true))
        // 聊天列表有大量无关文字且没有支付关键词：不要反复 OCR
        assertFalse(CatchupPolicy.shouldRetryPayOcr(attempt = 0, container = true, textCount = 20, sawPayHint = false))
        assertFalse(CatchupPolicy.shouldRetryPayOcr(attempt = 0, container = false, textCount = 0, sawPayHint = false))
    }

    @Test
    fun looksPayRelatedIgnoresGenericWechatServiceTitle() {
        assertTrue(CatchupPolicy.looksPayRelated(listOf("微信", "支付成功", "￥9.00")))
        assertTrue(CatchupPolicy.looksPayRelated(listOf("转账成功", "已转账给张三")))
        assertFalse(CatchupPolicy.looksPayRelated(listOf("微信", "微信支付", "通讯录", "发现", "我")))
        assertFalse(CatchupPolicy.looksPayRelated(listOf("张三", "晚上吃什么", "好的")))
    }

    // ---------------- ScreenBillExtractor ----------------
    private fun node(t: String, left: Int, top: Int, right: Int, bottom: Int) =
        ScreenTextNode(t, left, top, right, bottom)

    @Test
    fun extractsWechatBillListRowsWithHeaderDateAndTime() {
        val today = LocalDate.of(2026, 12, 26)
        val nodes = listOf(
            node("账单", 40, 240, 140, 290), // 顶部导航，会被内容区过滤
            node("12月22日 周二", 40, 350, 360, 410),
            node("示例大学", 130, 460, 520, 505),
            node("一卡通", 130, 510, 300, 550),
            node("17:16", 760, 510, 840, 550),
            node("-¥9.00", 880, 455, 1080, 510),
            node("12月21日 周一", 40, 640, 360, 700),
            node("蜜雪冰城", 130, 750, 420, 795),
            node("12:00", 760, 800, 840, 840),
            node("-¥3.00", 880, 750, 1080, 800),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        assertEquals(2, page.rows.size)
        assertTrue(page.rows[0].contains("12月22日 17:16"))
        assertTrue(page.rows[0].contains("-¥9.00"))
        assertEquals(LocalDate.of(2026, 12, 21), page.lastDate)

        val now = LocalDate.of(2026, 12, 26).atTime(14, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val parsed = BillScreenParser.parseRows(page.rows, now, ZoneId.of("Asia/Shanghai"), "wechat")
        assertEquals(2, parsed.size)
        assertEquals("示例大学", parsed[0].title)
        assertEquals(900L, parsed[0].amountCents)
        assertEquals(TYPE_EXPENSE, parsed[0].type)
        val t0 = java.time.Instant.ofEpochMilli(parsed[0].timeMillis).atZone(ZoneId.of("Asia/Shanghai"))
        assertEquals(12, t0.monthValue)
        assertEquals(22, t0.dayOfMonth)
        assertEquals(17, t0.hour)
        assertEquals(16, t0.minute)
        assertEquals(300L, parsed[1].amountCents)
        val t1 = java.time.Instant.ofEpochMilli(parsed[1].timeMillis).atZone(ZoneId.of("Asia/Shanghai"))
        assertEquals(21, t1.dayOfMonth)
        assertEquals(12, t1.hour)
    }

    @Test
    fun mergesSplitCurrencySignAndAmountAndFallsBackToDate() {
        val today = LocalDate.of(2026, 12, 26)
        val nodes = listOf(
            node("支付宝", 40, 260, 160, 300),
            node("12月20日", 40, 360, 220, 415),
            node("瑞幸咖啡", 120, 460, 460, 505),
            node("09:30", 760, 465, 840, 505),
            node("-¥", 882, 455, 918, 505),
            node("15.90", 924, 455, 1080, 510),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        assertEquals(1, page.rows.size)
        assertTrue(page.rows[0].any { it.replace(" ", "") == "-¥15.90" })
        val now = LocalDate.of(2026, 12, 26).atTime(14, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val parsed = BillScreenParser.parseRows(page.rows, now, ZoneId.of("Asia/Shanghai"), "alipay")
        assertEquals(1, parsed.size)
        assertEquals(1590L, parsed[0].amountCents)
        val t = java.time.Instant.ofEpochMilli(parsed[0].timeMillis).atZone(ZoneId.of("Asia/Shanghai"))
        assertEquals(12, t.monthValue)
        assertEquals(20, t.dayOfMonth)
        assertEquals(9, t.hour)
        assertEquals(30, t.minute)
    }

    @Test
    fun headerDateAcrossNewYearUsesPreviousYear() {
        val today = LocalDate.of(2026, 1, 5)
        assertEquals(LocalDate.of(2025, 12, 22), ScreenBillExtractor.parseHeaderDate("12月22日", today))
        assertEquals(LocalDate.of(2026, 1, 5), ScreenBillExtractor.parseHeaderDate("今天", today))
        assertEquals(LocalDate.of(2026, 1, 4), ScreenBillExtractor.parseHeaderDate("昨天", today))
        assertEquals(null, ScreenBillExtractor.parseHeaderDate("不是日期", today))
    }

    // ---------------- CatchupPlanner ----------------
    private fun parsed(
        title: String,
        amount: Long,
        time: Long,
        extId: String,
        note: String = "",
    ) = ParsedBill(
        title = title,
        note = note,
        amountCents = amount,
        type = TYPE_EXPENSE,
        timeMillis = time,
        timeLabel = "",
        extId = extId,
    )

    @Test
    fun plannerSkipsExistingAndDuplicateRowsAndWritesNewOnes() {
        val base = LocalDate.of(2026, 12, 22).atTime(17, 16).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val existing = listOf(
            TxRecord(
                id = 1L,
                type = TYPE_EXPENSE,
                amountCents = 900L,
                categoryId = 1L,
                note = "一卡通",
                merchant = "示例大学",
                timeMillis = base,
                source = "wechat",
                extId = "420000202612220001",
            )
        )
        val rows = listOf(
            parsed("示例大学", 900L, base, "auto-wechat-screen-a", "一卡通"), // 已有账单 → 跳过
            parsed("蜜雪冰城", 300L, base + 60_000L, "auto-wechat-screen-b", "奶茶"), // 新 → 写入
            parsed("蜜雪冰城", 300L, base + 60_000L, "auto-wechat-screen-b", "奶茶"), // 同批重复 → 跳过
            parsed("金额非法", 0L, base, "auto-wechat-screen-c"),
            parsed("未来时间", 500L, base + 10L * 24 * 3600_000L, "auto-wechat-screen-d"),
        )
        val plan = CatchupPlanner.plan(
            parsed = rows,
            existing = existing,
            sourceKey = "wechat",
            now = base + 3600_000L,
            categoryIdFor = { merchant, _, _ -> if (merchant == "蜜雪冰城") 2L else 1L },
        )
        assertEquals(1, plan.newRecords.size)
        assertEquals("蜜雪冰城", plan.newRecords[0].merchant)
        assertEquals(300L, plan.newRecords[0].amountCents)
        assertEquals(2L, plan.newRecords[0].categoryId)
        assertEquals("auto-wechat-screen", plan.newRecords[0].source)
        assertEquals(5, plan.parsedCount)
        assertEquals(2, plan.duplicateCount)
        assertEquals(2, plan.invalidCount)
    }

    @Test
    fun plannerFallsBackToPlatformNameWhenTitleBlank() {
        val base = LocalDate.of(2026, 12, 22).atTime(10, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val plan = CatchupPlanner.plan(
            parsed = listOf(parsed(" ", 1200L, base, "x1")),
            existing = emptyList(),
            sourceKey = "alipay",
            now = base + 3600_000L,
            categoryIdFor = { _, _, _ -> 1L },
        )
        assertEquals(1, plan.newRecords.size)
        assertEquals("支付宝", plan.newRecords[0].merchant)
        assertEquals("auto-alipay-screen", plan.newRecords[0].source)
    }
}