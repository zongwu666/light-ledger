package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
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
    fun manualStopSuppressesAutoCatchupForThirtyMinutesButNotManualRun() {
        val now = 3_000_000_000L
        val stopAt = now - 5 * 60_000L
        // 用户刚点过一键停止补漏：即使 30 分钟内没有跑过、或有支付通知提示，也不能自动重启
        assertFalse(CatchupPolicy.shouldAutoRun(now, lastAutoAt = 0L, hintAt = now - 3 * 60_000L, manualStopAt = stopAt))
        assertFalse(CatchupPolicy.shouldAutoRun(now, lastAutoAt = stopAt - 3600_000L, hintAt = stopAt + 1_000L, manualStopAt = stopAt))
        // 超过 30 分钟后恢复正常自动补漏
        assertTrue(CatchupPolicy.shouldAutoRun(now, lastAutoAt = 0L, hintAt = 0L, manualStopAt = now - 31 * 60_000L))
        // 手动点「一键补漏」不受此限制（由调用方跳过 automatic 分支）
        assertTrue(CatchupPolicy.shouldAutoRun(now, lastAutoAt = now - 60_000L, hintAt = 0L, manualStopAt = stopAt, intervalMs = 1_000L))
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

    @Test
    fun wechatHomeTitleAcceptsUnreadCountBadge() {
        assertTrue(CatchupPolicy.isWechatHomeTitle("微信"))
        assertTrue(CatchupPolicy.isWechatHomeTitle("微信(1)"))
        assertTrue(CatchupPolicy.isWechatHomeTitle("微信（3）"))
        assertTrue(CatchupPolicy.isWechatHomeTitle(" 微信 2 "))
        assertFalse(CatchupPolicy.isWechatHomeTitle("微信支付"))
        assertFalse(CatchupPolicy.isWechatHomeTitle("通讯录"))
    }

    @Test
    fun extractsAlipayRowsWhoseShortDateTimeSitsBelowCategory() {
        // 复刻真机支付宝账单列表：商户 / 分类 / 金额在行上半部，日期「12-19 21:37」在下方约 140px
        val today = LocalDate.of(2026, 12, 26)
        val nodes = listOf(
            node("2026年12月", 50, 410, 300, 460),
            node("三鑫超市", 210, 610, 500, 690), node("日用百货", 210, 700, 420, 740), node("-4.42", 1030, 610, 1160, 690), node("12-19 21:37", 210, 765, 450, 810),
            node("三鑫超市", 210, 970, 500, 1050), node("日用百货", 210, 1060, 420, 1100), node("-18.19", 1000, 970, 1160, 1050), node("12-17 22:38", 210, 1125, 450, 1170),
            node("三鑫超市", 210, 1330, 500, 1410), node("日用百货", 210, 1420, 420, 1460), node("-5.73", 1030, 1330, 1160, 1410), node("12-10 21:54", 210, 1485, 450, 1530),
            node("三鑫超市", 210, 1690, 500, 1770), node("日用百货", 210, 1780, 420, 1820), node("-3.40", 1030, 1690, 1160, 1770), node("12-02 21:24", 210, 1845, 450, 1890),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        assertEquals(4, page.rows.size)
        val now = LocalDate.of(2026, 12, 26).atTime(23, 30).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val parsed = BillScreenParser.parseRows(page.rows, now, ZoneId.of("Asia/Shanghai"), "alipay")
        assertEquals(4, parsed.size)
        val dates = parsed.map {
            val t = java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.of("Asia/Shanghai"))
            "${t.monthValue}-${t.dayOfMonth} ${t.hour}:${String.format("%02d", t.minute)}"
        }
        assertEquals(listOf("12-19 21:37", "12-17 22:38", "12-10 21:54", "12-2 21:24"), dates)
        assertEquals(listOf(442L, 1819L, 573L, 340L), parsed.map { it.amountCents })
        assertEquals("三鑫超市", parsed[0].title)
    }

    @Test
    fun extractsWechatPayOfficialBillDetailRowsAndSkipsSummaryAndKeepsBottomRow() {
        // v1.36：复刻真机「微信 → 微信支付会话 → 我的账单 → 账单明细」WebView 列表（1220x2712）
        // 顶部有「支出¥923.57 收入¥214.40」汇总；每行：商户 / 右侧金额在同一行，日期在下方约 85px；最底一行日期在 0.91H 以下
        val today = LocalDate.of(2026, 12, 26)
        val nodes = listOf(
            node("账单", 420, 160, 800, 240),
            node("筛选交易", 80, 340, 330, 410), node("查找交易", 460, 340, 820, 410), node("收支统计", 900, 340, 1150, 410),
            node("2026年12月 ∨", 45, 560, 380, 640),
            node("支出¥923.57", 560, 590, 850, 650), node("收入", 870, 590, 940, 650), node("¥214.40", 945, 590, 1150, 650),
            node("示例大学", 280, 775, 600, 825), node("-12.50", 985, 775, 1120, 825), node("12月26日 17:37", 275, 860, 530, 910),
            node("示例大学", 280, 1050, 600, 1100), node("-19.90", 985, 1050, 1120, 1100), node("12月26日 11:51", 275, 1135, 530, 1185),
            node("转账-转给好友甲", 275, 1330, 610, 1380), node("-13.50", 985, 1330, 1120, 1380), node("12月25日 17:13", 275, 1415, 530, 1465),
            node("微信红包-来自好友甲", 275, 1605, 650, 1655), node("+12.50", 985, 1605, 1120, 1655), node("12月25日 12:15", 275, 1690, 530, 1740),
            node("示例大学", 280, 1880, 600, 1930), node("-24.50", 985, 1880, 1120, 1930), node("12月25日 12:04", 275, 1965, 530, 2015),
            node("示例大学", 280, 2155, 600, 2205), node("-13.00", 985, 2155, 1120, 2205), node("12月25日 11:42", 275, 2240, 530, 2290),
            node("微信红包-来自好友乙", 275, 2405, 650, 2455), node("+12.00", 985, 2405, 1120, 2455), node("12月25日 11:39", 275, 2490, 530, 2540),
        )
        val page = ScreenBillExtractor.extractPage(
            nodes, 1220, 2712, fallbackDate = null, today = today, bottomGuardFrac = 0.955f,
        )
        assertEquals(7, page.rows.size)
        val now = LocalDate.of(2026, 12, 26).atTime(23, 30).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val parsed = BillScreenParser.parseRows(page.rows, now, ZoneId.of("Asia/Shanghai"), "wechat")
        assertEquals(7, parsed.size)
        assertEquals(listOf(1250L, 1990L, 1350L, 1250L, 2450L, 1300L, 1200L), parsed.map { it.amountCents })
        assertEquals(
            listOf("示例大学", "示例大学", "转账-转给好友甲", "微信红包-来自好友甲", "示例大学", "示例大学", "微信红包-来自好友乙"),
            parsed.map { it.title },
        )
        assertEquals(
            listOf(com.zhaoyao.lightledger.data.TYPE_EXPENSE, com.zhaoyao.lightledger.data.TYPE_EXPENSE, com.zhaoyao.lightledger.data.TYPE_EXPENSE,
                com.zhaoyao.lightledger.data.TYPE_INCOME, com.zhaoyao.lightledger.data.TYPE_EXPENSE, com.zhaoyao.lightledger.data.TYPE_EXPENSE,
                com.zhaoyao.lightledger.data.TYPE_INCOME),
            parsed.map { it.type },
        )
        val dates = parsed.map {
            val t = java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.of("Asia/Shanghai"))
            "${t.monthValue}-${t.dayOfMonth} ${t.hour}:${String.format("%02d", t.minute)}"
        }
        assertEquals(
            listOf("12-26 17:37", "12-26 11:51", "12-25 17:13", "12-25 12:15", "12-25 12:04", "12-25 11:42", "12-25 11:39"),
            dates,
        )
    }

    @Test
    fun acceptsUnicodeDashMinusSignInWechatPayAmounts() {
        assertEquals(1250L to com.zhaoyao.lightledger.data.TYPE_EXPENSE, BillScreenParser.parseAmountText("–12.50"))
        assertEquals(1250L to com.zhaoyao.lightledger.data.TYPE_EXPENSE, BillScreenParser.parseAmountText("−12.50"))
        assertEquals(1250L to com.zhaoyao.lightledger.data.TYPE_INCOME, BillScreenParser.parseAmountText("+12.50"))
    }

    // ---------------- v1.36 屏幕补漏与正式账单去重 ----------------
    private fun rec(
        amount: Long,
        time: Long,
        source: String,
        merchant: String = "",
        note: String = "",
        extId: String = "",
        type: Int = TYPE_EXPENSE,
    ) = TxRecord(
        id = 0L, type = type, amountCents = amount, categoryId = 1L, note = note, merchant = merchant,
        timeMillis = time, source = source, extId = extId,
    )

    @Test
    fun screenCatchupRowDedupesAgainstSamePlatformBillEvenWhenSecondsDiffer() {
        val zone = ZoneId.of("Asia/Shanghai")
        val billTime = LocalDate.of(2026, 12, 23).atTime(18, 16, 44).atZone(zone).toInstant().toEpochMilli()
        val screenTime = LocalDate.of(2026, 12, 23).atTime(18, 16, 0).atZone(zone).toInstant().toEpochMilli()
        val old = rec(950L, billTime, "wechat", merchant = "示例大学", note = "一卡通", extId = "4200003260202612235135956984")
        // OCR 出来的标题就算和正式账单的商户名不同（比如只读到「一卡通」），同平台 2 分钟内同金额同收支也应判重
        val newRow = rec(950L, screenTime, "auto-wechat-screen", merchant = "一卡通", extId = "auto-wechat-abc")
        assertTrue(RecordDedupe.isImportDuplicate(newRow, old))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(newRow, old))
        // 不同平台、不同金额、超出 2 分钟都不能误判
        assertFalse(RecordDedupe.isImportDuplicate(newRow, old.copy(source = "alipay", extId = "2026xyz")))
        assertFalse(RecordDedupe.isImportDuplicate(newRow.copy(amountCents = 1000L), old))
        assertFalse(RecordDedupe.isImportDuplicate(newRow.copy(timeMillis = screenTime + 3 * 60_000L), old))
    }

    @Test
    fun screenCatchupRowsOneMinuteApartWithDifferentMerchantAreNotDuplicates() {
        val zone = ZoneId.of("Asia/Shanghai")
        val transferTime = LocalDate.of(2026, 12, 24).atTime(21, 49).atZone(zone).toInstant().toEpochMilli()
        val redPacketTime = LocalDate.of(2026, 12, 24).atTime(21, 48).atZone(zone).toInstant().toEpochMilli()
        val transfer = rec(1200L, transferTime, "auto-wechat-screen", merchant = "转账-来自好友甲", extId = "auto-wechat-a", type = TYPE_INCOME)
        val redPacket = rec(1200L, redPacketTime, "auto-wechat-screen", merchant = "微信红包-来自好友乙", extId = "auto-wechat-b", type = TYPE_INCOME)
        // 同一分钟同金额同收支，但商户/类型不同（一笔转账、一笔红包）是两笔真实入账，不能被同平台规则吞掉
        assertFalse(RecordDedupe.isImportDuplicate(redPacket, transfer))
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(redPacket, transfer))
        val deduper = RecordDedupe.Deduper(listOf(transfer))
        assertFalse(deduper.isDuplicate(redPacket))
        // 同一次屏幕补漏重复捕获（时间完全相同）仍能判重
        assertTrue(RecordDedupe.isImportDuplicate(transfer.copy(timeMillis = transferTime), transfer))
    }

    @Test
    fun screenCatchupRowDedupesAgainstBlankManualRecordWithinFiveMinutes() {
        val zone = ZoneId.of("Asia/Shanghai")
        val manualTime = LocalDate.of(2026, 12, 24).atTime(18, 57, 32).atZone(zone).toInstant().toEpochMilli()
        val screenTime = LocalDate.of(2026, 12, 24).atTime(18, 55, 0).atZone(zone).toInstant().toEpochMilli()
        val manual = rec(1400L, manualTime, "manual")
        val newRow = rec(1400L, screenTime, "auto-wechat-screen", merchant = "示例大学", extId = "auto-wechat-x")
        assertTrue(RecordDedupe.isImportDuplicate(newRow, manual))
        // Deduper 内部还有 2 分钟预过滤，必须同样放宽到 5 分钟（真机 2.5 分钟差曾被漏判）
        val deduper = RecordDedupe.Deduper(listOf(manual))
        assertTrue(deduper.isDuplicate(newRow))
        val plan = CatchupPlanner.plan(
            parsed = listOf(parsed("示例大学", 1400L, screenTime, "auto-wechat-x")),
            existing = listOf(manual),
            sourceKey = "wechat",
            now = manualTime + 3600_000L,
            categoryIdFor = { _, _, _ -> 1L },
        )
        assertEquals(0, plan.newRecords.size)
        assertEquals(1, plan.duplicateCount)
        // 手动记录带备注时说明可能是另一笔（例如晚餐），不自动判重
        assertFalse(RecordDedupe.isImportDuplicate(newRow, manual.copy(note = "晚餐")))
        // 超过 5 分钟不判重
        assertFalse(RecordDedupe.isImportDuplicate(newRow.copy(timeMillis = manualTime - 6 * 60_000L), manual))
    }

    @Test
    fun skipsIncompleteBottomRowWithoutDateInsteadOfDefaultingToToday() {
        val today = LocalDate.of(2026, 12, 26)
        // 微信账单明细 WebView：没有日期分组标题；最底一行只有商户和金额、日期被屏幕底边截掉
        val nodes = listOf(
            node("示例大学", 280, 2155, 600, 2205), node("-13.00", 985, 2155, 1120, 2205), node("12月25日 11:42", 275, 2240, 530, 2290),
            node("示例大学", 280, 2405, 600, 2455), node("-12.00", 985, 2405, 1120, 2455),
        )
        val page = ScreenBillExtractor.extractPage(
            nodes, 1220, 2712, fallbackDate = null, today = today, bottomGuardFrac = 0.955f,
        )
        assertEquals(1, page.rows.size)
        val now = LocalDate.of(2026, 12, 26).atTime(23, 30).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val parsed = BillScreenParser.parseRows(page.rows, now, ZoneId.of("Asia/Shanghai"), "wechat")
        assertEquals(1, parsed.size)
        assertEquals(1300L, parsed[0].amountCents)
        val t = java.time.Instant.ofEpochMilli(parsed[0].timeMillis).atZone(ZoneId.of("Asia/Shanghai"))
        assertEquals(25, t.dayOfMonth)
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