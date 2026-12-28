package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.39：商家文字乱码、图标脏字符、分类错误回归 */
class V139FixesTest {

    private val gb18030: Charset = Charset.forName("GB18030")
    private val iso1: Charset = Charset.forName("ISO-8859-1")
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private val categories: List<Category> = run {
        val out = ArrayList<Category>()
        var id = 1L
        for (n in listOf("餐饮", "交通", "购物", "通讯", "医疗", "学习", "居住", "娱乐", "人情", "其他")) {
            out.add(Category(id = id++, name = n, emoji = "x", type = TYPE_EXPENSE))
        }
        for (n in listOf("工资", "奖金", "理财", "兼职", "其他")) {
            out.add(Category(id = id++, name = n, emoji = "x", type = TYPE_INCOME))
        }
        out
    }

    private fun catName(id: Long): String =
        categories.firstOrNull { it.id == id }?.let { "${it.type}:${it.name}" } ?: "?"

    // ---------------------------------------------------------------- 文字修复

    @Test
    fun repairsUtf8DecodedAsGb18030AndLatin1() {
        for (good in listOf("示例大学", "瑞幸咖啡", "蜜雪冰城", "美团外卖")) {
            val asGbk = String(good.toByteArray(Charsets.UTF_8), gb18030)
            assertNotEquals(good, asGbk)
            assertEquals(good, TextSanitizer.repairMojibake(asGbk))
            assertEquals(good, TextSanitizer.cleanField(asGbk))
        }
        val latin = String("瑞幸咖啡".toByteArray(Charsets.UTF_8), iso1)
        assertEquals("瑞幸咖啡", TextSanitizer.repairMojibake(latin))
        // 正常中文和正常英文不能被「修」坏
        assertEquals("瑞幸咖啡", TextSanitizer.repairMojibake("瑞幸咖啡"))
        assertEquals("Starbucks Coffee", TextSanitizer.repairMojibake("Starbucks Coffee"))
        assertEquals("Café", TextSanitizer.repairMojibake("Café"))
    }

    @Test
    fun sanitizeStripsIconFontAndInvisibleChars() {
        val raw = "\uE600\uE601 瑞幸\uE602咖啡\u200B\u200D\uFEFF\u0007 "
        assertEquals("瑞幸咖啡", TextSanitizer.sanitize(raw))
        assertTrue(TextSanitizer.looksSuspicious("瑞幸\uE600"))
        assertFalse(TextSanitizer.looksSuspicious("瑞幸咖啡"))
        assertFalse(TextSanitizer.hasMeaningfulText("\uE600\uE601 ·"))
        assertTrue(TextSanitizer.hasMeaningfulText("KFC"))
        assertTrue(TextSanitizer.hasMeaningfulText("瑞"))
    }

    // ---------------------------------------------------------------- 分类规则

    @Test
    fun yikatongWithSchoolIsDiningNotTransport() {
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("一卡通", "示例大学", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("校园一卡通", "", TYPE_EXPENSE))
        // 一卡通本身不再算交通关键词，没有学校上下文就是「其他」；真正的交通卡仍然归交通
        assertEquals("其他", AutoCategory.categoryNameForMerchant("一卡通", "", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("市政一卡通", "", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("长安通", "", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("支付宝-交通联合卡", "", TYPE_EXPENSE))
        assertTrue(AutoCategory.hasSchoolKeyword("一卡通 示例大学"))
        assertFalse(AutoCategory.hasSchoolKeyword("一卡通 便利店"))
    }

    @Test
    fun platformCategoryMapping() {
        assertEquals("餐饮", AutoCategory.categoryFromPlatform("餐饮美食"))
        assertEquals("交通", AutoCategory.categoryFromPlatform("交通出行"))
        assertEquals("交通", AutoCategory.categoryFromPlatform("爱车养车"))
        assertEquals("医疗", AutoCategory.categoryFromPlatform("医疗健康"))
        assertEquals("学习", AutoCategory.categoryFromPlatform("教育培训"))
        assertEquals("购物", AutoCategory.categoryFromPlatform("日用百货"))
        assertEquals("购物", AutoCategory.categoryFromPlatform("服饰装扮"))
        assertEquals("居住", AutoCategory.categoryFromPlatform("住房物业"))
        assertEquals("娱乐", AutoCategory.categoryFromPlatform("文化休闲"))
        assertEquals("人情", AutoCategory.categoryFromPlatform("转账红包"))
        assertEquals("通讯", AutoCategory.categoryFromPlatform("充值缴费", "中国移动", "", TYPE_EXPENSE))
        assertEquals("居住", AutoCategory.categoryFromPlatform("充值缴费", "国家电网", "", TYPE_EXPENSE))
        assertNull(AutoCategory.categoryFromPlatform("其他"))
        assertNull(AutoCategory.categoryFromPlatform("交通出行", "", "", TYPE_INCOME))
    }

    // ---------------------------------------------------------------- 导入编码 / 分隔符 / 平台分类

    private val wechatCsv = listOf(
        "微信支付账单明细,,,,,,,,",
        "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注",
        "2026-12-20 12:00:00,商户消费,瑞幸咖啡,生椰拿铁,支出,¥15.90,零钱,支付成功,W1,M1,",
        "2026-12-21 18:30:00,商户消费,示例大学,一卡通充值,支出,¥50.00,零钱,支付成功,W2,M2,",
        "2026-12-22 09:00:00,商户消费,蜜雪冰城,冰鲜柠檬水,支出,¥4.00,零钱,支付成功,W3,M3,",
    ).joinToString("\r\n")

    @Test
    fun decodesGbkAndUtf16WithoutBomAndTruncatedUtf8() {
        // 1) 整份 GBK（部分旧版导出 / 记事本 ANSI 另存）
        val gbkBytes = wechatCsv.toByteArray(gb18030)
        val rGbk = BillImporter.parse("微信支付账单(202612).csv", gbkBytes, categories)
        assertEquals(3, rGbk.records.size)
        assertEquals("瑞幸咖啡", rGbk.records[0].merchant)
        assertEquals("示例大学", rGbk.records[1].merchant)
        assertEquals("蜜雪冰城", rGbk.records[2].merchant)
        assertEquals("0:餐饮", catName(rGbk.records[1].categoryId))

        // 2) 无 BOM 的 UTF-16LE（Excel「Unicode 文本」另存）
        val u16 = wechatCsv.toByteArray(Charsets.UTF_16LE)
        val rU16 = BillImporter.parse("微信支付账单(202612).csv", u16, categories)
        assertEquals(3, rU16.records.size)
        assertEquals("瑞幸咖啡", rU16.records[0].merchant)

        // 3) UTF-8 文件尾部被截断（下载未完成时读到半截）：以前会整份回退 GB18030，全部中文变乱码
        val utf8 = wechatCsv.toByteArray(Charsets.UTF_8)
        val truncated = utf8.copyOf(utf8.size - 14)
        val rTrunc = BillImporter.parse("微信支付账单(202612).csv", truncated, categories)
        assertTrue(rTrunc.records.isNotEmpty())
        assertEquals("瑞幸咖啡", rTrunc.records[0].merchant)
        assertEquals("示例大学", rTrunc.records[1].merchant)
        assertTrue(rTrunc.records.none { TextSanitizer.looksSuspicious(it.merchant) })
        assertTrue(rTrunc.records.none { it.merchant.contains("闄") || it.merchant.contains("鐟") })
    }

    @Test
    fun alipayNewBillUsesPlatformCategoryAsFallbackAndTabDelimiter() {
        // Tab 分隔 + 新版支付宝「交易分类」列：商户和商品说明都没有关键词时用平台分类兜底
        val tsv = listOf(
            "交易时间\t交易分类\t交易对方\t对方账号\t商品说明\t收/支\t金额\t收/付款方式\t交易状态\t交易订单号\t备注",
            "2026-12-20 10:00:00\t文化休闲\t星辰商贸行\t*\t次卡\t支出\t88.00\t余额宝\t交易成功\tA100\t",
            "2026-12-20 11:00:00\t充值缴费\t国家电网\t*\t电费\t支出\t100.00\t余额宝\t交易成功\tA101\t",
            "2026-12-20 12:00:00\t爱车养车\t顺达服务部\t*\t洗车\t支出\t30.00\t余额宝\t交易成功\tA102\t",
            "2026-12-21 09:00:00\t转账红包\t李四\t*\t转账\t支出\t200.00\t余额宝\t交易成功\tA103\t",
        ).joinToString("\r\n")
        val r = BillImporter.parse("支付宝交易流水明细_202612.csv", tsv.toByteArray(Charsets.UTF_8), categories)
        assertEquals(4, r.records.size)
        assertEquals("星辰商贸行", r.records[0].merchant)
        assertEquals("0:娱乐", catName(r.records[0].categoryId))
        assertEquals("0:居住", catName(r.records[1].categoryId))
        assertEquals("0:交通", catName(r.records[2].categoryId))
        assertEquals("0:人情", catName(r.records[3].categoryId))
    }

    @Test
    fun importedGarbledMerchantIsRepairedOnTheFly() {
        // 模拟文件内容已经是乱码（例如用户在别处转存时被错误转码）
        val badMerchant = String("瑞幸咖啡".toByteArray(Charsets.UTF_8), gb18030)
        val csv = listOf(
            "微信支付账单明细,,,,,,,,",
            "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注",
            "2026-12-20 12:00:00,商户消费,$badMerchant,生椰拿铁,支出,¥15.90,零钱,支付成功,W9,M9,",
        ).joinToString("\r\n")
        val r = BillImporter.parse("微信支付账单(202612).csv", csv.toByteArray(Charsets.UTF_8), categories)
        assertEquals(1, r.records.size)
        assertEquals("瑞幸咖啡", r.records[0].merchant)
        assertEquals("0:餐饮", catName(r.records[0].categoryId))
    }

    // ---------------------------------------------------------------- 屏幕 / 支付页解析

    @Test
    fun screenParserSkipsIconNoiseAndTradeTypeForMerchant() {
        val now = LocalDateTime.of(2026, 12, 26, 20, 0).atZone(zone).toInstant().toEpochMilli()
        val rows = listOf(
            listOf("\uE600\uE601", "商户消费", "瑞幸咖啡", "零钱", "-¥15.90", "12:05"),
            listOf("一卡通", "示例大学", "-¥9.00", "17:16"),
            listOf("2026年12月", "支出 ¥100.00"),
        )
        val out = BillScreenParser.parseRows(rows, now, zone, "wechat")
        assertEquals(2, out.size)
        assertEquals("瑞幸咖啡", out[0].title)
        assertEquals(1590L, out[0].amountCents)
        assertTrue(out[0].note.contains("商户消费"))
        assertEquals("示例大学", out[1].title)
        assertEquals("一卡通", out[1].note)
    }

    @Test
    fun payPageParserCleansIconAndGarbledMerchant() {
        val now = LocalDateTime.of(2026, 12, 26, 20, 0).atZone(zone).toInstant().toEpochMilli()
        val success = PayPageParser.parse(
            listOf("支付成功", "¥15.90", "\uE600瑞幸咖啡\uE601", "支付方式", "零钱", "查看账单详情"),
            "wechat", now, zone,
        )
        assertNotNull(success)
        assertEquals("瑞幸咖啡", success!!.merchant)
        assertEquals(1590L, success.amountCents)
        assertEquals(TYPE_EXPENSE, success.type)

        val bad = String("蜜雪冰城".toByteArray(Charsets.UTF_8), gb18030)
        val success2 = PayPageParser.parse(
            listOf("支付成功", "¥4.00", "商户消费", bad, "支付方式", "零钱", "完成"),
            "alipay", now, zone,
        )
        assertNotNull(success2)
        assertEquals("蜜雪冰城", success2!!.merchant)
    }
}