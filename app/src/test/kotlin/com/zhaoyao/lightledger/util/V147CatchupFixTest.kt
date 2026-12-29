package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.47：补漏错误金额、补漏查重清重、微信 + 支付宝双平台来源选择 */
class V147CatchupFixTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 29)
    private val now = ms(2026, 12, 29, 18, 0)

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    private fun node(t: String, left: Int, top: Int, right: Int, bottom: Int) =
        ScreenTextNode(t, left, top, right, bottom)

    private fun parse(nodes: List<ScreenTextNode>, source: String = "alipay"): List<ParsedBill> {
        val page = ScreenBillExtractor.extractPage(nodes, 1220, 2712, fallbackDate = null, today = today)
        return BillScreenParser.parseRows(page.rows, now, zone, source)
    }

    @Test
    fun amountAnchorOnlyUsesRightColumnNotLeftTimeMisreadAsDecimal() {
        val nodes = listOf(
            node("示例大学", 210, 560, 520, 640),
            node("餐饮美食", 210, 650, 420, 690),
            // 左侧时间被 OCR 误识别成小数，不能当金额锚点
            node("21.37", 210, 700, 330, 740),
            node("-15.90", 1030, 560, 1160, 640),
            node("12-29 21:37", 210, 745, 450, 790),
        )
        val parsed = parse(nodes)
        assertEquals(1, parsed.size)
        assertEquals(1590L, parsed[0].amountCents)
        assertEquals("示例大学", parsed[0].title)
    }

    @Test
    fun sameRowDiscountSubAmountIsIgnoredAndOnlyPrimaryAmountKept() {
        val nodes = listOf(
            node("示例大学", 210, 560, 520, 640),
            node("餐饮美食", 210, 650, 420, 690),
            // 主金额：字号大、靠上
            node("-38.00", 1010, 560, 1160, 644),
            // 同行下方小字优惠金额：字号小、靠下，不能当第二笔账单或覆盖主金额
            node("-5.00", 1040, 660, 1150, 700),
            node("12-29 12:10", 210, 745, 450, 790),
        )
        val parsed = parse(nodes)
        assertEquals(1, parsed.size)
        assertEquals(3800L, parsed[0].amountCents)
    }

    @Test
    fun ocrMergedMerchantAndTrailingAmountLineIsSplit() {
        val nodes = listOf(
            node("示例大学 -12.50", 210, 560, 1160, 640),
            node("12-29 09:15", 210, 660, 450, 705),
        )
        val parsed = parse(nodes)
        assertEquals(1, parsed.size)
        assertEquals(1250L, parsed[0].amountCents)
        assertTrue(parsed[0].title.contains("示例大学"))
    }

    @Test
    fun catchupCorrectsWrongAmountOnExistingScreenRecord() {
        val existing = listOf(
            TxRecord(
                id = 7L, type = TYPE_EXPENSE, amountCents = 500L, categoryId = 1L,
                merchant = "示例大学", note = "餐饮美食", timeMillis = ms(2026, 12, 29, 12, 10),
                source = "auto-alipay-screen", extId = "auto-screen-x",
            )
        )
        val rec = ParsedBill(
            title = "示例大学", note = "餐饮美食", amountCents = 3800L, type = TYPE_EXPENSE,
            timeMillis = ms(2026, 12, 29, 12, 10), timeLabel = "12-29 12:10", extId = "auto-screen-x",
        )
        val plan = CatchupPlanner.plan(listOf(rec), existing, "alipay", now, { _, _, _ -> 1L })
        assertEquals(0, plan.newRecords.size)
        assertEquals(1, plan.amountCorrected)
        val fix = plan.merchantFixes.first { it.id == 7L }
        assertEquals(3800L, fix.amountCents)
    }

    @Test
    fun catchupRemovesWrongAmountScreenSiblingWhenOfficialRecordExists() {
        val t = ms(2026, 12, 29, 12, 10)
        val existing = listOf(
            TxRecord(
                id = 20L, type = TYPE_EXPENSE, amountCents = 3800L, categoryId = 1L,
                merchant = "示例大学", note = "餐饮美食", timeMillis = t,
                source = "alipay", extId = "ALI20261229001",
            ),
            TxRecord(
                id = 21L, type = TYPE_EXPENSE, amountCents = 500L, categoryId = 1L,
                merchant = "示例大学", note = "餐饮美食", timeMillis = t + 5_000L,
                source = "auto-alipay-screen", extId = "auto-screen-y",
            ),
        )
        val rec = ParsedBill(
            title = "示例大学", note = "餐饮美食", amountCents = 3800L, type = TYPE_EXPENSE,
            timeMillis = t, timeLabel = "12-29 12:10", extId = "auto-screen-y",
        )
        val plan = CatchupPlanner.plan(listOf(rec), existing, "alipay", now, { _, _, _ -> 1L })
        assertEquals(0, plan.newRecords.size)
        assertTrue(plan.removeDuplicateIds.contains(21L))
        assertFalse(plan.removeDuplicateIds.contains(20L))
    }

    @Test
    fun manualCatchupAlwaysChecksBothInstalledPlatformsIgnoringNoticeSwitches() {
        assertEquals(listOf("wechat", "alipay"), CatchupPolicy.manualCatchupSources(emptyList(), true, true))
        assertEquals(
            listOf("wechat", "alipay"),
            CatchupPolicy.manualCatchupSources(listOf("wechat", "alipay"), true, true),
        )
        assertEquals(listOf("alipay"), CatchupPolicy.manualCatchupSources(emptyList(), false, true))
        assertEquals(listOf("wechat"), CatchupPolicy.manualCatchupSources(emptyList(), true, false))
        assertTrue(CatchupPolicy.manualCatchupSources(emptyList(), false, false).isEmpty())
        // 去重、过滤未知平台
        assertEquals(listOf("wechat"), CatchupPolicy.manualCatchupSources(listOf("wechat", "wechat", "jd"), true, true))
    }
}
