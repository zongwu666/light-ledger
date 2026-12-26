package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.32：账单兼容——负号金额、支付宝旧版「资金状态」方向、新版支付宝表头、Excel 公式包裹金额 */
class BillImporterV132Test {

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

    @Test
    fun negativeAmountsAreImportedWithAbsAmountAndDirection() {
        val csv = """
            支付宝交易记录明细查询
            交易号,商家订单号,交易创建时间,付款时间,交易来源地,类型,交易对方,商品名称,金额（元）,收/支,交易状态,备注
            A1,S1,2026-12-20 10:00:00,2026-12-20 10:00:01,支付宝网站,即时到账交易,瑞幸咖啡,生椰拿铁,-15.90,支出,交易成功,
            A2,S2,2026-12-20 11:00:00,2026-12-20 11:00:01,支付宝网站,转账,张三,转账,-200.00,收入,交易成功,
            A3,S3,2026-12-20 12:00:00,2026-12-20 12:00:01,支付宝网站,即时到账交易,某店,商品,="9.90",支出,交易成功,
        """.trimIndent()
        val r = BillImporter.parse("支付宝交易流水明细_202612.csv", csv.toByteArray(), categories)
        assertEquals("alipay", r.source)
        assertEquals(3, r.records.size)
        assertEquals(1590L, r.records[0].amountCents)
        assertEquals(TYPE_EXPENSE, r.records[0].type)
        assertEquals(20000L, r.records[1].amountCents)
        assertEquals(TYPE_INCOME, r.records[1].type)
        assertEquals(990L, r.records[2].amountCents)
        assertEquals("0:餐饮", catName(r.records[0].categoryId))
    }

    @Test
    fun alipayOldBillBlankDirectionFallsBackToFundStatus() {
        // 支付宝旧版流水中余额宝收益等收入行的「收/支」列为空，方向在「资金状态」里
        val csv = listOf(
            "支付宝交易记录明细查询",
            "交易号,商家订单号,交易创建时间,付款时间,交易来源地,类型,交易对方,商品名称,金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态",
            "A1,S1,2026-12-20 10:00:00,2026-12-20 10:00:01,支付宝网站,即时到账交易,瑞幸咖啡,拿铁,15.00,支出,交易成功,0.00,0.00,,已支出",
            "A2,S2,2026-12-20 11:00:00,,支付宝网站,余额宝,博时基金,余额宝收益,2.83,,交易成功,0.00,0.00,,已收入",
            "A3,S3,2026-12-20 12:00:00,,支付宝网站,余额宝,博时基金,转入余额宝,100.00,,交易成功,0.00,0.00,,资金转移",
        ).joinToString("\r\n")
        val r = BillImporter.parse("支付宝交易流水明细_202612.csv", csv.toByteArray(), categories)
        assertEquals("alipay", r.source)
        assertEquals(2, r.records.size)
        assertEquals(1, r.skipped)
        val expense = r.records[0]
        assertEquals(TYPE_EXPENSE, expense.type)
        assertEquals(1500L, expense.amountCents)
        val income = r.records[1]
        assertEquals(TYPE_INCOME, income.type)
        assertEquals(283L, income.amountCents)
        assertTrue(income.timeMillis > 0L)
        assertEquals("1:理财", catName(income.categoryId))
    }

    @Test
    fun alipayNewHeaderAndOrderExportNegativeAmount() {
        val alipayNew = listOf(
            "交易订单号,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,备注,交易时间",
            "T1,餐饮美食,肯德基,shop@example.com,早餐套餐,支出,18.50,余额宝,交易成功,,2026-12-21 08:30:00",
        ).joinToString("\r\n")
        val r = BillImporter.parse("支付宝交易流水明细_202612.csv", alipayNew.toByteArray(), categories)
        assertEquals("alipay", r.source)
        assertEquals(1, r.records.size)
        assertEquals(1850L, r.records[0].amountCents)
        assertEquals("肯德基", r.records[0].merchant)
        assertEquals("T1", r.records[0].extId)

        val pdd = listOf(
            "拼多多订单导出",
            "订单号,订单成交时间,店铺名称,商品名称,实付金额,订单状态",
            "PDD1,2026-12-21 09:00:00,百亿补贴店,抽纸,=\"-12.80\",已发货",
        ).joinToString("\r\n")
        val r2 = BillImporter.parse("拼多多订单导出_202612.csv", pdd.toByteArray(), categories)
        assertEquals("pdd", r2.source)
        assertEquals(1, r2.records.size)
        assertEquals(1280L, r2.records[0].amountCents)
        assertEquals("百亿补贴店", r2.records[0].merchant)
    }

    @Test
    fun autoCategoryAmbiguousPlatformUsesDetail() {
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("美团", "外卖", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团", "打车", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团单车", "骑行", TYPE_EXPENSE))
        assertTrue(AutoCategory.isAmbiguousPlatform("美团外卖"))
        assertTrue(AutoCategory.isAmbiguousPlatform("饿了么"))
        assertEquals(false, AutoCategory.isAmbiguousPlatform("美团单车"))
    }

    private fun catName(id: Long): String = categories.firstOrNull { it.id == id }?.let { "${it.type}:${it.name}" } ?: "?"
}