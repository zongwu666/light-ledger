package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** 账单页屏幕解析（余额/无障碍兜底导入用）的边界回归 */
class BillScreenParserTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun parsesSignedAmountsAndCommas() {
        assertEquals(2850L to TYPE_EXPENSE, BillScreenParser.parseAmountText("-¥28.50"))
        assertEquals(500000L to TYPE_INCOME, BillScreenParser.parseAmountText("+¥5,000.00"))
        assertEquals(900L to -1, BillScreenParser.parseAmountText("¥9.00"))
        assertNull(BillScreenParser.parseAmountText("0.00"))
        assertNull(BillScreenParser.parseAmountText("12:05"))
        assertNull(BillScreenParser.parseAmountText("42"))
    }

    @Test
    fun parsesWechatRowsWithAmountsTimeAndNoise() {
        val now = ms(2026, 12, 26, 20, 0)
        val rows = listOf(
            listOf("陕西科技大学", "一卡通", "-¥9.00", "17:16"),
            listOf("瑞幸咖啡", "生椰拿铁", "查看详情", "-¥15.90", "昨天 08:30"),
            listOf("张三", "转账", "-¥100.00", "12月21日 20:15"),
            listOf("某店", "退款", "-¥12.00", "12月21日 21:00"),
            listOf("合计", "支出 ¥200.00"),
        )
        val out = BillScreenParser.parseRows(rows, now, zone, "wechat")
        assertEquals(3, out.size)
        val first = out[0]
        assertEquals("陕西科技大学", first.title)
        assertEquals("一卡通", first.note)
        assertEquals(900L, first.amountCents)
        assertEquals(TYPE_EXPENSE, first.type)
        assertEquals(ms(2026, 12, 26, 17, 16), first.timeMillis)
        // 同秒同店同额的重复行会生成不同后缀 extId，重复扫描同一页又保持稳定
        val again = BillScreenParser.parseRows(rows, now, zone, "wechat")
        assertEquals(out.map { it.extId }, again.map { it.extId })
        assertEquals(ms(2026, 12, 25, 8, 30), out[1].timeMillis)
        assertEquals(ms(2026, 12, 21, 20, 15), out[2].timeMillis)
    }

    @Test
    fun duplicateRowsOnSamePageGetStableSuffixes() {
        val now = ms(2026, 12, 26, 10, 0)
        val row = listOf("陕西科技大学", "一卡通", "-¥9.00", "17:16")
        val out = BillScreenParser.parseRows(listOf(row, row), now, zone, "wechat")
        assertEquals(2, out.size)
        assertEquals(out[0].extId + "-2", out[1].extId)
        // 重新扫同一页，extId 不变
        val rescan = BillScreenParser.parseRows(listOf(row, row), now, zone, "wechat")
        assertEquals(out.map { it.extId }, rescan.map { it.extId })
    }

    @Test
    fun timeRolloverAndYearBoundary() {
        val now = ms(2026, 1, 1, 0, 20)
        // 列表里的 23:59 在跨年凌晨应属于昨天（2025-12-31）
        assertEquals(ms(2025, 12, 31, 23, 59), BillScreenParser.parseTimeLabel("23:59", now, zone))
        assertEquals(ms(2025, 12, 31, 10, 0), BillScreenParser.parseTimeLabel("昨天 10:00", now, zone))
        assertEquals(ms(2026, 1, 1, 0, 10), BillScreenParser.parseTimeLabel("今天 00:10", now, zone))
        // 12月31日 在元旦看属于去年
        assertEquals(ms(2025, 12, 31, 12, 0), BillScreenParser.parseTimeLabel("12月31日", now, zone))
        assertEquals(ms(2025, 12, 31, 18, 30), BillScreenParser.parseTimeLabel("2025年12月31日 18:30", now, zone))
        assertEquals(ms(2025, 12, 30, 9, 5), BillScreenParser.parseTimeLabel("12-30 09:05", now, zone))
        assertNull(BillScreenParser.parseTimeLabel("", now, zone))
        assertNull(BillScreenParser.parseTimeLabel("不是时间", now, zone))
    }

    @Test
    fun unsignedAmountTypeUsesIncomeHints() {
        val now = ms(2026, 12, 26, 10, 0)
        val rows = listOf(
            listOf("微信红包", "收款", "¥50.00", "09:00"),
            listOf("超市", "购物", "¥30.00", "09:10"),
        )
        val out = BillScreenParser.parseRows(rows, now, zone, "wechat")
        assertEquals(2, out.size)
        assertEquals(TYPE_INCOME, out[0].type)
        assertEquals(TYPE_EXPENSE, out[1].type)
    }

    @Test
    fun skipRowsWithMultipleAmountsOrSummaryButtons() {
        val now = ms(2026, 12, 26, 10, 0)
        val rows = listOf(
            listOf("活动", "满100减20", "¥20.00", "¥80.00", "10:00"),
            listOf("筛选", "全部账单", "-¥10.00", "10:00"),
            listOf("张三", "转账", "已全额退款", "-¥66.00", "10:00"),
        )
        val out = BillScreenParser.parseRows(rows, now, zone, "wechat")
        assertEquals(0, out.size)
        assertNotNull(BillScreenParser.parseRows(listOf(listOf("店", "-¥1.00", "10:00")), now, zone, "wechat")[0])
    }
}