package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillScreenParserTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Long = LocalDateTime.of(2026, 12, 23, 13, 30, 0).atZone(zone).toInstant().toEpochMilli()

    // ---------------------------------------------------------------- 金额

    @Test
    fun amount_parsesSignedAndUnsignedYuan() {
        assertEquals(2850L to TYPE_EXPENSE, BillScreenParser.parseAmountText("-¥28.50"))
        assertEquals(500000L to TYPE_INCOME, BillScreenParser.parseAmountText("+¥5,000.00"))
        assertEquals(123400L to -1, BillScreenParser.parseAmountText("¥1,234.00"))
        assertEquals(800L to TYPE_EXPENSE, BillScreenParser.parseAmountText("−￥8.00"))
        assertEquals(9999999999L to -1, BillScreenParser.parseAmountText("99999999.99"))
    }

    @Test
    fun amount_rejectsTimesAndPlainNumbers() {
        assertNull(BillScreenParser.parseAmountText("12:05"))
        assertNull(BillScreenParser.parseAmountText("28.5"))
        assertNull(BillScreenParser.parseAmountText("0.00"))
        assertNull(BillScreenParser.parseAmountText("美团外卖"))
        assertNull(BillScreenParser.parseAmountText("¥480"))
    }

    // ---------------------------------------------------------------- 时间

    @Test
    fun time_todayClock() {
        assertNotNull(BillScreenParser.parseTimeLabel("12:05", now, zone))
        val ms = BillScreenParser.parseTimeLabel("12:05", now, zone)!!
        val dt = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
        assertEquals(LocalDateTime.of(2026, 12, 23, 12, 5), dt)
    }

    @Test
    fun time_clockLaterThanNow_countsAsYesterday() {
        // 现在是 13:30，列表里写 23:50 只能是一笔还没到的“未来” → 归到昨天
        val ms = BillScreenParser.parseTimeLabel("23:50", now, zone)!!
        val dt = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
        assertEquals(LocalDateTime.of(2026, 12, 22, 23, 50), dt)
    }

    @Test
    fun time_yesterdayAndMonthDay() {
        val y = BillScreenParser.parseTimeLabel("昨天 15:20", now, zone)!!
        assertEquals(
            LocalDateTime.of(2026, 12, 22, 15, 20),
            java.time.Instant.ofEpochMilli(y).atZone(zone).toLocalDateTime(),
        )
        val md = BillScreenParser.parseTimeLabel("12月21日 20:15", now, zone)!!
        assertEquals(
            LocalDateTime.of(2026, 12, 21, 20, 15),
            java.time.Instant.ofEpochMilli(md).atZone(zone).toLocalDateTime(),
        )
        val full = BillScreenParser.parseTimeLabel("2025年12月21日 08:00", now, zone)!!
        assertEquals(
            LocalDateTime.of(2025, 12, 21, 8, 0),
            java.time.Instant.ofEpochMilli(full).atZone(zone).toLocalDateTime(),
        )
        val dash = BillScreenParser.parseTimeLabel("12-20 18:30", now, zone)!!
        assertEquals(
            LocalDateTime.of(2026, 12, 20, 18, 30),
            java.time.Instant.ofEpochMilli(dash).atZone(zone).toLocalDateTime(),
        )
    }

    @Test
    fun time_rejectsNonTimeText() {
        assertNull(BillScreenParser.parseTimeLabel("美团外卖", now, zone))
        assertNull(BillScreenParser.parseTimeLabel("已收款", now, zone))
        assertNull(BillScreenParser.parseTimeLabel("", now, zone))
    }

    // ---------------------------------------------------------------- 行解析

    @Test
    fun rows_parsesWechatStyleRowsAndSkipsNoise() {
        val rows = listOf(
            listOf("支出", "¥480.70", "收入", "¥5,120.00"),          // 汇总行 → 跳过
            listOf("全部账单", "筛选"),                                // 功能入口 → 跳过
            listOf("美团外卖", "美团外卖-黄焖鸡米饭", "-¥28.50", "12:05"),
            listOf("工资", "代发工资-12月", "+¥5,000.00", "09:00"),
            listOf("京东", "退货退款-已全额退款", "+¥69.00", "12月21日 18:40"), // 退款 → 跳过
            listOf("拼多多", "待付款订单", "-¥199.00", "12月18日 22:00"),       // 待付款 → 跳过
            listOf("瑞幸咖啡", "生椰拿铁", "-¥15.90", "昨天 15:20"),
            listOf("淘宝", "确认收货-日用百货", "¥79.00", "12月21日 12:08"),     // 无符号默认支出
            listOf("交易成功"),
        )
        val bills = BillScreenParser.parseRows(rows, now, zone, "wechat")
        assertEquals(4, bills.size)

        val meituan = bills[0]
        assertEquals("美团外卖", meituan.title)
        assertEquals("美团外卖-黄焖鸡米饭", meituan.note)
        assertEquals(2850L, meituan.amountCents)
        assertEquals(TYPE_EXPENSE, meituan.type)
        assertEquals("12:05", meituan.timeLabel)

        val salary = bills[1]
        assertEquals("工资", salary.title)
        assertEquals(500000L, salary.amountCents)
        assertEquals(TYPE_INCOME, salary.type)

        assertEquals("瑞幸咖啡", bills[2].title)
        assertEquals(1590L, bills[2].amountCents)
        assertEquals(TYPE_EXPENSE, bills[2].type)

        val taobao = bills[3]
        assertEquals("淘宝", taobao.title)
        assertEquals(7900L, taobao.amountCents)
        assertEquals(TYPE_EXPENSE, taobao.type)
    }

    @Test
    fun rows_extIdStableAndDuplicateRowsGetSuffix() {
        val rows = listOf(
            listOf("蜜雪冰城", "扫码付款-学校店", "-¥8.00", "11:32"),
            listOf("蜜雪冰城", "扫码付款-学校店", "-¥8.00", "11:32"),
        )
        val a = BillScreenParser.parseRows(rows, now, zone, "mock")
        val b = BillScreenParser.parseRows(rows, now + 3_600_000L, zone, "mock")
        assertEquals(2, a.size)
        assertTrue(a[0].extId.startsWith("auto-mock-"))
        assertEquals(a[0].extId, b[0].extId)          // 同一天重扫，extId 不变 → 不会重复入库
        assertTrue(a[1].extId.endsWith("-2"))          // 同屏两行完全一样 → 第二条加后缀
        assertTrue(a[0].extId != a[1].extId)
    }

    @Test
    fun rows_amountWithoutSignUsesIncomeHintWhenPresent() {
        val rows = listOf(listOf("闲鱼", "卖出闲置-收入", "120.00", "昨天 14:11"))
        val bills = BillScreenParser.parseRows(rows, now, zone, "alipay")
        assertEquals(1, bills.size)
        assertEquals(TYPE_INCOME, bills[0].type)
        assertEquals(12000L, bills[0].amountCents)
    }

    @Test
    fun rows_ignoresRowWithoutAmountOrTitle() {
        val rows = listOf(
            listOf("账单", "2026年12月"),
            listOf("-¥12.00"),
            listOf("今天", "12月23日 星期三", "13:20"),
            emptyList(),
        )
        assertEquals(0, BillScreenParser.parseRows(rows, now, zone, "wechat").size)
    }

    @Test
    fun rows_handlesWechatAlipayNoteFormats() {
        // 支付宝风格：商户 + 分类 + 金额 + 时间
        val alipay = BillScreenParser.parseRows(
            listOf(listOf("肯德基", "餐饮美食", "-¥42.00", "12-18 12:20")),
            now, zone, "alipay",
        )
        assertEquals(1, alipay.size)
        assertEquals("肯德基", alipay[0].title)
        assertEquals("餐饮美食", alipay[0].note)
        assertTrue(alipay[0].extId.startsWith("auto-alipay-"))

        // 微信风格：商户 + 说明 + 金额 + 时间
        val wechat = BillScreenParser.parseRows(
            listOf(listOf("西安地铁", "乘车码", "-¥4.00", "12月20日 08:12")),
            now, zone, "wechat",
        )
        assertEquals(1, wechat.size)
        assertEquals("乘车码", wechat[0].note)
        assertEquals(400L, wechat[0].amountCents)
    }
}