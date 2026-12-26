package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.Charset

/** v1.31：微信 / 支付宝 / 淘宝 / 京东 / 拼多多账单格式与 CSV 边界回归 */
class BillImporterV131Test {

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

    private fun catName(id: Long): String = categories.firstOrNull { it.id == id }?.let { "${it.type}:${it.name}" } ?: "?"

    @Test
    fun wechatBillQuotedCommaRefundAndTransfer() {
        val csv = """
            微信支付账单明细,,,,,,,,
            微信昵称：[测试],,,,,,,,
            起始时间：[2026-12-01],终止时间：[2026-12-31],,,,,,,
            ----------------------微信支付账单明细列表--------------------,,,,,,,,
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
            2026-12-20 12:30:45,商户消费,"麦当劳,西安店","双层吉士汉堡套餐",支出,¥35.50,零钱,支付成功,4200001,M001,"备注,带逗号"
            2026-12-20 13:00:00,商户消费,某店,商品,支出,¥12.00,零钱,已全额退款,4200002,M002,
            2026-12-20 14:00:00,转账,张三,/,支出,¥100.00,零钱,已转账,4200003,M003,
            2026-12-20 15:00:00,微信红包,李四,/,收入,¥50.00,零钱,已存入零钱,4200004,M004,
        """.trimIndent()
        val r = BillImporter.parse("微信支付账单(20261201-20261231).csv", csv.toByteArray(), categories)
        assertEquals("wechat", r.source)
        assertEquals(3, r.records.size)
        assertEquals(1, r.skipped)
        val first = r.records[0]
        assertEquals(3550L, first.amountCents)
        assertEquals("麦当劳,西安店", first.merchant)
        assertEquals("双层吉士汉堡套餐", first.note)
        assertEquals("4200001", first.extId)
        assertEquals("0:餐饮", catName(first.categoryId))
        val transfer = r.records[1]
        assertEquals(10000L, transfer.amountCents)
        assertEquals("张三", transfer.merchant)
        assertEquals("0:人情", catName(transfer.categoryId))
        assertEquals(TYPE_INCOME, r.records[2].type)
        assertEquals(5000L, r.records[2].amountCents)
    }

    @Test
    fun alipayGbkBillUsesTradeNoAndFallsBackToCreateTime() {
        val csv = listOf(
            "支付宝交易记录明细查询",
            "交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注",
            "2026122022001001,SHOP1,2026-12-20 10:00:00,2026-12-20 10:00:05,2026-12-20 10:00:05,支付宝网站,即时到账交易,瑞幸咖啡,生椰拿铁,15.90,支出,交易成功,0.00,0.00,",
            "2026122022001002,SHOP2,2026-12-20 11:00:00,2026-12-20 11:00:01,2026-12-20 11:00:01,支付宝网站,即时到账交易,某店,退款单,10.00,支出,退款成功,0.00,10.00,",
            "2026122022001003,SHOP3,2026-12-20 12:00:00,,2026-12-20 12:00:00,支付宝网站,转账,王五,转账,200.00,收入,交易成功,0.00,0.00,",
            "2026122022001004,SHOP4,2026-12-20 13:00:00,2026-12-20 13:00:01,2026-12-20 13:00:01,支付宝网站,即时到账交易,某店,商品,9.00,不计,交易关闭,0.00,0.00,",
        ).joinToString("\r\n")
        val bytes = csv.toByteArray(Charset.forName("GB18030"))
        val r = BillImporter.parse("支付宝交易流水明细_202612.csv", bytes, categories)
        assertEquals("alipay", r.source)
        assertEquals(2, r.records.size)
        assertEquals(2, r.skipped)
        val ripple = r.records[0]
        assertEquals("2026122022001001", ripple.extId)
        assertEquals(1590L, ripple.amountCents)
        assertEquals("瑞幸咖啡", ripple.merchant)
        assertEquals("0:餐饮", catName(ripple.categoryId))
        val income = r.records[1]
        assertEquals("2026122022001003", income.extId)
        assertEquals(TYPE_INCOME, income.type)
        assertEquals(20000L, income.amountCents)
        assertTrue(income.timeMillis > 0L)
    }

    @Test
    fun utf16BomCsvIsDecoded() {
        val text = "交易时间,交易对方,商品说明,收/支,金额(元),当前状态,交易单号\r\n" +
            "2026-12-21 08:00:00,学校食堂,早餐,支出,8.00,支付成功,WX-UTF16\r\n"
        val raw = text.toByteArray(Charsets.UTF_16LE)
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + raw
        val r = BillImporter.parse("微信支付账单_utf16.csv", bytes, categories)
        assertEquals(1, r.records.size)
        assertEquals("学校食堂", r.records[0].merchant)
        assertEquals("0:餐饮", catName(r.records[0].categoryId))
        assertEquals("WX-UTF16", r.records[0].extId)
    }

    @Test
    fun csvMultilineQuotedFieldAndEscapedQuotes() {
        val csv = "交易时间,交易对方,商品说明,收/支,金额(元),当前状态,交易单号\r\n" +
            "2026-12-22 08:00:00,\"A \"\"B\"\" 店\",\"套餐\n加饮料\",支出,¥9.00,支付成功,WX-MULTI\r\n" +
            "2026-12-22 09:00:00,第二家店,奶茶,支出,¥9.00,支付成功,WX-NEXT\r\n"
        val r = BillImporter.parse("wechat_multiline.csv", csv.toByteArray(), categories)
        assertEquals(2, r.records.size)
        assertEquals("A \"B\" 店", r.records[0].merchant)
        assertTrue(r.records[0].note.contains("套餐"))
        assertTrue(r.records[0].note.contains("加饮料"))
        assertEquals("WX-MULTI", r.records[0].extId)
        assertEquals("第二家店", r.records[1].merchant)
        assertEquals("WX-NEXT", r.records[1].extId)
    }

    @Test
    fun taobaoOrderExportSkipsUnpaidAndClosedOrders() {
        val csv = """
            淘宝订单导出,,,,
            订单编号,订单创建时间,店铺名称,商品标题,订单状态,实付金额
            TB001,2026-12-21 10:00:00,某旗舰店,卫衣,交易成功,99.00
            TB002,2026-12-21 11:00:00,某店,裤子,等待买家付款,120.00
            TB003,2026-12-21 12:00:00,某店,鞋子,交易关闭,200.00
            TB004,2026-12-21 13:00:00,某店,袜子,交易成功,15.00
        """.trimIndent()
        val r = BillImporter.parse("淘宝订单导出_202612.csv", csv.toByteArray(), categories)
        assertEquals("taobao", r.source)
        assertEquals(2, r.records.size)
        assertEquals(2, r.skipped)
        assertEquals(listOf("TB001", "TB004"), r.records.map { it.extId })
        assertEquals(9900L, r.records[0].amountCents)
        assertEquals("0:购物", catName(r.records[0].categoryId))
        assertEquals("某旗舰店", r.records[0].merchant)
    }

    @Test
    fun jdAndPddOrderExports() {
        val jd = "京东订单导出\r\n订单号,下单时间,店铺名称,商品名称,订单状态,实付金额\r\n" +
            "JD001,2026-12-21 11:30:00,京东自营,手机,已完成,2999.00\r\n" +
            "JD002,2026-12-21 12:00:00,京东自营,耳机,等待付款,199.00\r\n"
        val rj = BillImporter.parse("京东订单导出.xlsx.csv", jd.toByteArray(), categories)
        assertEquals("jdorder", rj.source)
        assertEquals(1, rj.records.size)
        assertEquals("JD001", rj.records[0].extId)

        val pdd = "拼多多订单导出\r\n订单号,订单成交时间,商家名称,商品名称,订单状态,实付金额\r\n" +
            "PDD001,2026-12-21 10:00:00,某店,A,拼单中,9.90\r\n" +
            "PDD002,2026-12-21 11:00:00,某店,B,待发货,19.90\r\n" +
            "PDD003,2026-12-21 12:00:00,某店,C,已签收,29.90\r\n" +
            "PDD004,2026-12-21 13:00:00,某店,D,待分享,39.90\r\n"
        val rp = BillImporter.parse("拼多多订单导出.csv", pdd.toByteArray(), categories)
        assertEquals("pdd", rp.source)
        assertEquals(2, rp.records.size)
        assertEquals(2, rp.skipped)
        assertEquals(listOf("PDD002", "PDD003"), rp.records.map { it.extId })
    }

    @Test
    fun mergedCsvRoundTripKeepsPlatformCategoryAndExtId() {
        val csv = "\uFEFF平台,交易时间,收支类型,金额(元),商户/店铺,商品说明,分类,交易单号\r\n" +
            "微信,2026-12-19 08:00:00,支出,15.90,瑞幸咖啡,生椰拿铁,餐饮,4200002456202612190005\r\n" +
            "支付宝,2026-12-21 10:00:00,收入,200.00,王五,转账,其他,2026122122001400000003\r\n"
        val r = BillImporter.parse("轻记合并账单.csv", csv.toByteArray(), categories)
        assertEquals("merged", r.source)
        assertEquals(2, r.records.size)
        assertEquals("wechat", r.records[0].source)
        assertEquals("餐饮", catName(r.records[0].categoryId).substringAfter(':'))
        assertEquals("4200002456202612190005", r.records[0].extId)
        assertEquals("alipay", r.records[1].source)
        assertEquals(TYPE_INCOME, r.records[1].type)
        assertEquals("其他", catName(r.records[1].categoryId).substringAfter(':'))
    }

    @Test
    fun corruptXlsxGivesClearErrorInsteadOfGarbage() {
        try {
            BillImporter.parse("微信支付账单.xlsx", byteArrayOf(0x50, 0x4B, 3, 4, 0, 0, 0, 0), categories)
            fail("应当抛出可读错误")
        } catch (e: IllegalArgumentException) {
            assertNotNull(e.message)
            assertTrue(e.message!!.contains("xlsx"))
            assertFalse(e.message!!.contains("没找到账单表头"))
        }
    }

    @Test
    fun headerOnlyFileHasNoRecordsAndEmptyFileFails() {
        val r = BillImporter.parse("账单.csv", "交易时间,交易对方,收/支,金额(元)\n".toByteArray(), categories)
        assertTrue(r.records.isEmpty())
        try {
            BillImporter.parse("账单.csv", ByteArray(0), categories)
            fail("空文件应报错")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("空"))
        }
    }

    @Test
    fun splitCsvRecordsKeepsQuotedNewlinesAndEscapedQuotes() {
        val rows = BillImporter.splitCsvRecords("a,\"b\nc\",\"d\"\"e\"\r\nsecond,row")
        assertEquals(2, rows.size)
        assertTrue(rows[0].contains("\"b\nc\""))
        assertTrue(rows[0].contains("\"d\"\"e\""))
    }
}