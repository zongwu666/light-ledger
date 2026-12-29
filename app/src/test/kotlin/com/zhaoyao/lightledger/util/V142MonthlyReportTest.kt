package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/** v1.42：奶蛙月度总结的数据聚合、HTML（含可点击奶蛙 + 奶家人）、月底 23:00 触发时间 */
class V142MonthlyReportTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    /** v1.44：月报素材改为 APK assets 内的原版透明图/720p 3D 原片/原声，测试从同一份源文件读取并内联校验 */
    private fun reportAssets(): Map<String, ByteArray> {
        val dir = File("src/main/assets/monthly_report")
        assertTrue("月报素材目录不存在：${dir.absolutePath}", dir.isDirectory)
        val files = dir.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readBytes() }
        for (name in MonthlyReportAssets.REQUIRED) {
            assertTrue("缺少月报素材 $name", files[name]?.isNotEmpty() == true)
        }
        return files
    }

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private val cats = listOf(
        Category(id = 1L, name = "餐饮", emoji = "🍜"),
        Category(id = 2L, name = "购物", emoji = "🛍️"),
        Category(id = 3L, name = "交通", emoji = "🚇"),
        Category(id = 4L, name = "娱乐", emoji = "🎮"),
        Category(id = 5L, name = "生活费", emoji = "💰", type = TYPE_INCOME),
    )

    private var nextId = 1L
    private fun exp(amountCents: Long, catId: Long, merchant: String, day: Int, m: Int = 12, y: Int = 2026) = TxRecord(
        id = nextId++, type = TYPE_EXPENSE, amountCents = amountCents, categoryId = catId,
        merchant = merchant, timeMillis = at(y, m, day), source = "wechat", extId = "t-$nextId",
    )

    private fun income(amountCents: Long, day: Int, m: Int = 12, y: Int = 2026) = TxRecord(
        id = nextId++, type = TYPE_INCOME, amountCents = amountCents, categoryId = 5L,
        merchant = "示例家庭", timeMillis = at(y, m, day), source = "manual", extId = "i-$nextId",
    )

    private fun sampleRecords() = listOf(
        exp(2500, 1L, "示例大学 · 一卡通", 1),
        exp(1500, 1L, "瑞幸咖啡", 1),
        exp(800, 1L, "包子铺", 3),
        exp(12000, 2L, "示例商城", 5),
        income(500000, 10),
        exp(3000, 3L, "地铁", 15),
        exp(600, 4L, "奶茶店", 20),
        exp(20000, 2L, "上月商城", 10, m = 11),
    )

    @Test
    fun aggregatesMonthCorrectly() {
        val d = MonthlyReportBuilder.build(
            "2026-12", sampleRecords(), cats, mapOf("2026-12" to 100000L),
            generatedAt = at(2026, 12, 31, 23, 0), zone = zone,
        )
        assertEquals(2026, d.year)
        assertEquals(12, d.month)
        assertEquals(31, d.daysInMonth)
        assertEquals(20400L, d.totalExpenseCents)
        assertEquals(500000L, d.totalIncomeCents)
        assertEquals(479600L, d.balanceCents)
        assertEquals(6, d.expenseCount)
        assertEquals(1, d.incomeCount)
        assertEquals(7, d.txCount)
        assertEquals(5, d.activeDays)
        assertEquals(26, d.noSpendDays)
        assertEquals(658L, d.avgDailyExpenseCents)
        assertEquals("购物", d.topCategoryName)
        assertEquals(12000L, d.topCategoryCents)
        assertEquals(59, d.topCategorySharePercent)
        assertEquals("示例商城", d.topMerchant)
        assertEquals(12000L, d.topMerchantCents)
        assertEquals(1, d.topMerchantCount)
        assertEquals("示例商城", d.biggestExpenseMerchant)
        assertEquals(12000L, d.biggestExpenseCents)
        assertEquals(5, d.biggestExpenseDay)
        assertEquals(1, d.busiestExpenseDay)
        assertEquals(2, d.busiestExpenseCount)
        assertEquals(20000L, d.previousExpenseCents)
        assertEquals(2, d.expenseDeltaPercent)
        assertEquals(100000L, d.budgetCents)
        assertEquals(3, d.foodCount)
        assertEquals(4800L, d.foodCents)
        assertEquals(2, d.smallCount)
        assertEquals(1400L, d.smallCents)
        assertEquals(2, d.funCount)
        assertEquals(12600L, d.funCents)
        assertEquals(2, d.drinkCount)
        assertEquals(2100L, d.drinkCents)
        assertEquals("A+", d.grade)
        assertEquals("招财金蛙", d.gradeTitle)
        assertEquals("招财金蛙", d.gradeTitle)
    }

    @Test
    fun emptyMonthIsTruantPandaFrog() {
        val d = MonthlyReportBuilder.build("2026-12", emptyList(), cats, emptyMap(), generatedAt = at(2026, 12, 31, 23), zone = zone)
        assertTrue(d.isPanda)
        assertEquals("休学", d.grade)
        assertEquals("奶蛙躺平月", d.gradeTitle)
        assertEquals(0L, d.totalExpenseCents)
        assertEquals(0L, d.avgDailyExpenseCents)
        assertEquals(0, d.topCategorySharePercent)
        assertEquals(31, d.noSpendDays)
        assertNull(d.expenseDeltaPercent)
        val html = MonthlyReportHtml.render(d, reportAssets())
        assertTrue(html.contains("id=\"frog\""))
        assertTrue(html.contains("奶蛙躺平月"))
        assertTrue(html.contains("奶蛋"))
        assertTrue(html.contains("奶鼠"))
        assertTrue(html.contains("奶豆"))
        assertTrue(html.contains("奶狗"))
        assertTrue(html.contains("奶粉"))
        assertTrue(html.contains("奶鸡"))
        assertTrue(html.contains("豆奶"))
        assertTrue(html.contains("小奶蛙"))
    }

    @Test
    fun htmlHasInteractiveFrogAndAllFamilyMembers() {
        val d = MonthlyReportBuilder.build(
            "2026-12", sampleRecords(), cats, mapOf("2026-12" to 100000L),
            generatedAt = at(2026, 12, 31, 23, 0), zone = zone,
        )
        val html = MonthlyReportHtml.render(d, reportAssets())
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("id=\"frog\""))
        assertTrue(html.contains("addEventListener('click', onFrogClick)"))
        assertTrue(html.contains("playOriginalSound"))
        assertTrue(html.contains("id=\"frogVideo\""))
        assertTrue(html.contains("data:video/mp4;base64,"))
        assertTrue(html.contains("data:audio/mpeg;base64,"))
        assertFalse("v1.44 不应再使用低清 GIF", html.contains("data:image/gif;base64,"))
        assertFalse("v1.44 不应再出现手绘 SVG", html.contains("<svg"))
        assertTrue(html.contains("奶蛙月度营业报告"))
        assertTrue(html.contains("奶蛙学评级"))
        assertTrue(html.contains("招财金蛙"))
        assertTrue(html.contains("一奶同心"))
        for (name in listOf("奶蛋", "奶鼠", "奶豆", "奶狗", "奶粉", "奶鸡", "豆奶", "小奶蛙")) {
            assertTrue("missing $name", html.contains(name))
        }
        assertTrue(html.contains("¥204.00"))
        assertTrue(html.contains("¥5,000.00"))
        assertTrue(html.contains("示例商城"))
        assertTrue(html.contains("占本月支出的 59%"))
        assertTrue(html.contains("非官方产品"))
        // 离线自包含：不能有外部 http(s) 资源引用（xmlns 命名空间除外）
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("<iframe"))
        assertFalse(html.contains("src=\"http"))
        assertFalse(html.contains("href=\"http"))
        // 测试环境也写一份样例到 build 目录，方便用浏览器/Chrome headless 截图验收
        runCatching {
            val f = File("build/monthly-report-preview.html")
            f.parentFile?.mkdirs()
            f.writeText(html, Charsets.UTF_8)
        }
    }

    @Test
    fun htmlEscapesMerchantAndCategoryNames() {
        val evil = listOf(
            TxRecord(
                id = 1L, type = TYPE_EXPENSE, amountCents = 9900, categoryId = 1L,
                merchant = "<script>alert(1)</script>", timeMillis = at(2026, 12, 6),
            )
        )
        val d = MonthlyReportBuilder.build("2026-12", evil, cats, emptyMap(), generatedAt = at(2026, 12, 31, 23), zone = zone)
        val html = MonthlyReportHtml.render(d, reportAssets())
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertEquals("D", d.grade)
        assertEquals("纯支出选手", d.gradeTitle)
    }

    @Test
    fun triggerIsLastDayAt23ForVariousMonths() {
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 0), MonthlyReportSchedule.triggerAt("2026-12", zone).toLocalDateTime())
        assertEquals(LocalDateTime.of(2026, 11, 30, 23, 0), MonthlyReportSchedule.triggerAt("2026-11", zone).toLocalDateTime())
        assertEquals(LocalDateTime.of(2027, 2, 28, 23, 0), MonthlyReportSchedule.triggerAt("2027-02", zone).toLocalDateTime())
        assertEquals(LocalDateTime.of(2028, 2, 29, 23, 0), MonthlyReportSchedule.triggerAt("2028-02", zone).toLocalDateTime())
        assertEquals("2026年12月31日 23:00", MonthlyReportSchedule.formatTrigger(LocalDateTime.of(2026, 12, 31, 23, 0).atZone(zone)))
    }

    @Test
    fun nextTriggerRollsMonthEndCorrectly() {
        // 月中 → 本月最后一天 23:00
        assertEquals(
            LocalDateTime.of(2026, 12, 31, 23, 0),
            MonthlyReportSchedule.nextTrigger(LocalDateTime.of(2026, 12, 28, 10, 0).atZone(zone)).toLocalDateTime(),
        )
        // 已过本月 23:00 → 下个月最后一天 23:00
        assertEquals(
            LocalDateTime.of(2027, 1, 31, 23, 0),
            MonthlyReportSchedule.nextTrigger(LocalDateTime.of(2026, 12, 31, 23, 0).atZone(zone)).toLocalDateTime(),
        )
        // 1 月底回看 → 2 月底，且不会变成 3 月
        assertEquals(
            LocalDateTime.of(2028, 2, 29, 23, 0),
            MonthlyReportSchedule.nextTrigger(LocalDateTime.of(2028, 1, 31, 23, 30).atZone(zone)).toLocalDateTime(),
        )
        // 2 月 1 日 → 当年 2 月底（平年 28 日）
        assertEquals(
            LocalDateTime.of(2027, 2, 28, 23, 0),
            MonthlyReportSchedule.nextTrigger(LocalDateTime.of(2027, 2, 1, 0, 1).atZone(zone)).toLocalDateTime(),
        )
        assertEquals(
            LocalDateTime.of(2026, 3, 31, 23, 0),
            MonthlyReportSchedule.nextTrigger(LocalDateTime.of(2026, 3, 1, 0, 1).atZone(zone)).toLocalDateTime(),
        )
    }

    @Test
    fun lastDueMonthAndCatchUpRules() {
        assertEquals("2026-11", MonthlyReportSchedule.lastDueMonth(LocalDateTime.of(2026, 12, 30, 22, 59).atZone(zone)))
        assertEquals("2026-12", MonthlyReportSchedule.lastDueMonth(LocalDateTime.of(2026, 12, 31, 23, 0).atZone(zone)))
        assertEquals("2026-12", MonthlyReportSchedule.lastDueMonth(LocalDateTime.of(2027, 1, 1, 0, 5).atZone(zone)))
        assertEquals("2027-02", MonthlyReportSchedule.lastDueMonth(LocalDateTime.of(2027, 2, 28, 23, 1).atZone(zone)))

        // 本月才开启，上个已到期月份不该补
        assertFalse(MonthlyReportSchedule.shouldCatchUp("2026-11", "2026-12", ""))
        // 12 月开启，跨到 1 月后 12 月到期 → 应补
        assertTrue(MonthlyReportSchedule.shouldCatchUp("2026-12", "2026-12", ""))
        // 已生成过 → 不重复
        assertFalse(MonthlyReportSchedule.shouldCatchUp("2026-12", "2026-12", "2026-12"))
        // 没开启过（armed 为空）→ 永不补
        assertFalse(MonthlyReportSchedule.shouldCatchUp("2026-12", "", ""))
    }

    @Test
    fun draftDataHasAllFieldsForRender() {
        val d = MonthlyReportBuilder.build("2026-12", sampleRecords(), cats, emptyMap(), generatedAt = at(2026, 12, 31, 23), zone = zone)
        assertNotNull(d.verdict)
        assertTrue(d.verdict.contains("招财金蛙"))
    }
}