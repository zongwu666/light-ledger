package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.46：支付宝跨天复制账单（今天出现一份和昨天一模一样的流水）回归 */
class V146CrossDayCopyTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    private fun node(t: String, left: Int, top: Int, right: Int, bottom: Int) =
        ScreenTextNode(t, left, top, right, bottom)

    @Test
    fun staleNotificationKeepsYesterdayPostTimeInsteadOfToday() {
        val now = ms(2026, 12, 29, 17, 0)
        val yesterday = ms(2026, 12, 28, 21, 37)
        // 昨天被系统重发 / 断线补送的支付宝通知，必须保持昨天的真实时间，不能改成现在（今天）
        assertEquals(yesterday, ListenerRebindPolicy.notificationRecordTime(yesterday, now))
        assertTrue(ListenerRebindPolicy.notificationRecordTime(yesterday, now)!! < now)
        // 24 小时以内仍保留；超过 24 小时或来自未来的异常通知直接丢弃
        assertNull(ListenerRebindPolicy.notificationRecordTime(now - 25 * 3600_000L, now))
        assertNull(ListenerRebindPolicy.notificationRecordTime(now + 61_000L, now))
        // postTime 缺失时才退回当前时间（实时通知）
        assertEquals(now, ListenerRebindPolicy.notificationRecordTime(0L, now))
    }

    @Test
    fun alipayRowWithOnlyBareTimeAndNoDateContextIsNotRecordedAsToday() {
        val today = LocalDate.of(2026, 12, 29)
        val nodes = listOf(
            node("三鑫超市", 210, 610, 500, 690),
            node("日用百货", 210, 700, 420, 740),
            node("-4.42", 1030, 610, 1160, 690),
            // 日期「12-28」被 OCR / 节点漏掉，只剩时分 12:30
            node("12:30", 210, 765, 330, 810),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        assertTrue("缺少日期上下文时宁可不记，也不能记成今天", page.rows.isEmpty())
    }

    @Test
    fun alipaySplitDateAndTimeNodesAreMergedIntoExactDateTime() {
        val today = LocalDate.of(2026, 12, 29)
        val nodes = listOf(
            node("三鑫超市", 210, 610, 500, 690),
            node("日用百货", 210, 700, 420, 740),
            node("-4.42", 1030, 610, 1160, 690),
            // 部分支付宝版本把日期和时分拆成左右两个文本节点
            node("12-28", 210, 765, 330, 810),
            node("21:37", 340, 765, 450, 810),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        assertEquals(1, page.rows.size)
        val now = ms(2026, 12, 29, 17, 0)
        val parsed = BillScreenParser.parseRows(page.rows, now, zone, "alipay")
        assertEquals(1, parsed.size)
        val t = java.time.Instant.ofEpochMilli(parsed[0].timeMillis).atZone(zone)
        assertEquals(LocalDate.of(2026, 12, 28), t.toLocalDate())
        assertEquals(21, t.hour)
        assertEquals(37, t.minute)
    }

    @Test
    fun catchupDoesNotRecreateYesterdayRowAsTodayWhenItsDateWasLost() {
        val today = LocalDate.of(2026, 12, 29)
        val nodes = listOf(
            node("三鑫超市", 210, 610, 500, 690),
            node("日用百货", 210, 700, 420, 740),
            node("-4.42", 1030, 610, 1160, 690),
            node("12:30", 210, 765, 330, 810),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        val now = ms(2026, 12, 29, 17, 0)
        val parsed = BillScreenParser.parseRows(page.rows, now, zone, "alipay")
        val existing = listOf(
            TxRecord(
                id = 1L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", timeMillis = ms(2026, 12, 28, 12, 30),
                source = "alipay", extId = "ALI20261228001",
            )
        )
        val plan = CatchupPlanner.plan(parsed, existing, "alipay", now, { _, _, _ -> 1L })
        assertEquals(0, plan.newRecords.size)
    }

    @Test
    fun catchupSkipsStickyTodayHeaderRowThatMatchesYesterdayExactMinute() {
        val today = LocalDate.of(2026, 12, 29)
        // 模拟粘性「今天」标题仍在屏幕上，而下面实际是昨天那行只剩裸时分 12:30
        val nodes = listOf(
            node("今天", 40, 400, 160, 450),
            node("三鑫超市", 210, 610, 500, 690),
            node("日用百货", 210, 700, 420, 740),
            node("-4.42", 1030, 610, 1160, 690),
            node("12:30", 210, 765, 330, 810),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        val now = ms(2026, 12, 29, 17, 0)
        val parsed = BillScreenParser.parseRows(page.rows, now, zone, "alipay")
        assertEquals(1, parsed.size)
        val existing = listOf(
            TxRecord(
                id = 1L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = ms(2026, 12, 28, 12, 30),
                source = "alipay", extId = "ALI20261228001",
            )
        )
        val plan = CatchupPlanner.plan(parsed, existing, "alipay", now, { _, _, _ -> 1L })
        assertEquals(0, plan.newRecords.size)
        assertEquals(1, plan.duplicateCount)
    }

    @Test
    fun catchupKeepsExplicitTodayDateEvenIfSameMinuteAsYesterday() {
        val today = LocalDate.of(2026, 12, 29)
        val nodes = listOf(
            node("三鑫超市", 210, 610, 500, 690),
            node("日用百货", 210, 700, 420, 740),
            node("-4.42", 1030, 610, 1160, 690),
            node("12-29 12:30", 210, 765, 450, 810),
        )
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        val now = ms(2026, 12, 29, 17, 0)
        val parsed = BillScreenParser.parseRows(page.rows, now, zone, "alipay")
        val existing = listOf(
            TxRecord(
                id = 1L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = ms(2026, 12, 28, 12, 30),
                source = "alipay", extId = "ALI20261228001",
            )
        )
        val plan = CatchupPlanner.plan(parsed, existing, "alipay", now, { _, _, _ -> 1L })
        assertEquals(1, plan.newRecords.size)
        assertEquals(today, java.time.Instant.ofEpochMilli(plan.newRecords[0].timeMillis).atZone(zone).toLocalDate())
    }

    @Test
    fun cleanupDetectsCrossDayScreenCopyButKeepsManualAndDifferentMinute() {
        val yesterday = ms(2026, 12, 28, 12, 30, 12)
        val todaySameMinute = ms(2026, 12, 29, 12, 30, 0)
        val todayOtherMinute = ms(2026, 12, 29, 12, 31, 0)
        val records = listOf(
            TxRecord(
                id = 1L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = yesterday,
                source = "alipay", extId = "ALI20261228001",
            ),
            TxRecord(
                id = 2L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = todaySameMinute,
                source = "auto-alipay-screen", extId = "auto-alipay-abc",
            ),
            // 手动记的绝不清理
            TxRecord(
                id = 3L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = todaySameMinute,
                source = "manual", extId = "",
            ),
            // 时分不同不算复制
            TxRecord(
                id = 4L, type = TYPE_EXPENSE, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = todayOtherMinute,
                source = "auto-alipay-screen", extId = "auto-alipay-def",
            ),
            // 收入 / 金额不同不误删
            TxRecord(
                id = 5L, type = TYPE_INCOME, amountCents = 442L, categoryId = 1L,
                merchant = "三鑫超市", note = "日用百货", timeMillis = todaySameMinute,
                source = "auto-alipay-screen", extId = "auto-alipay-ghi",
            ),
        )
        val remove = RecordDedupe.findCrossDayScreenCopies(records, zone)
        assertEquals(listOf(2L), remove)
    }

    @Test
    fun cleanupKeepsLegitimateRepeatedScreenPurchaseAtDifferentTime() {
        val day1 = ms(2026, 12, 27, 12, 10)
        val day2 = ms(2026, 12, 28, 12, 40)
        val records = listOf(
            TxRecord(
                id = 1L, type = TYPE_EXPENSE, amountCents = 1500L, categoryId = 1L,
                merchant = "学校食堂", timeMillis = day1, source = "auto-wechat-screen", extId = "auto-wechat-1",
            ),
            TxRecord(
                id = 2L, type = TYPE_EXPENSE, amountCents = 1500L, categoryId = 1L,
                merchant = "学校食堂", timeMillis = day2, source = "auto-wechat-screen", extId = "auto-wechat-2",
            ),
        )
        assertFalse(RecordDedupe.findCrossDayScreenCopies(records, zone).contains(2L))
    }
}