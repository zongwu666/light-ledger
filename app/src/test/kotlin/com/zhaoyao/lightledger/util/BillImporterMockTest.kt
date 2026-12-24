package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BillImporterMockTest {
    private val cats = listOf(
        Category(1, "餐饮", "🍜"),
        Category(2, "购物", "🛍"),
        Category(3, "交通", "🚗"),
        Category(4, "其他", "📦"),
    )

    private val mockCsv = """
轻记演练账单（模拟微信支付，非真实数据）
微信昵称：[演练账号]
导出时间：[2026-12-24]
----------------------轻记演练账单明细------------------------
交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
2026-12-23 12:05:00,商户消费,美团外卖,黄焖鸡米饭,支出,28.50,零钱,支付成功,MOCK0001,M0001,/
2026-12-23 11:32:00,商户消费,蜜雪冰城,扫码付款-学校店,支出,8.00,零钱,支付成功,MOCK0002,M0002,/
2026-12-23 10:14:00,商户消费,滴滴出行,快车-订单已完成,支出,18.60,零钱,支付成功,MOCK0003,M0003,/
2026-12-22 15:20:00,商户消费,瑞幸咖啡,生椰拿铁,支出,15.90,零钱,支付成功,MOCK0004,M0004,/
2026-12-22 12:08:00,商户消费,淘宝,确认收货-日用百货,支出,79.00,零钱,支付成功,MOCK0005,M0005,/
2026-12-21 18:40:00,转账,张三,退款,收入,69.00,零钱,已存入零钱,MOCK0006,M0006,/
2026-12-21 09:00:00,零钱提现,工商银行,零钱提现,不计收支,100.00,零钱,提现成功,MOCK0007,M0007,/
2026-12-20 17:02:00,商户消费,永辉超市,扫码付款,支出,63.20,零钱,已全额退款,MOCK0008,M0008,/
""".trimIndent()

    @Test
    fun mockBillIsDetectedAndParsed() {
        val res = BillImporter.parse("轻记演练账单.csv", mockCsv.toByteArray(Charsets.UTF_8), cats)
        assertEquals("mock", res.source)
        assertEquals("演练账单", res.label)
        assertEquals(6, res.records.size)
        assertEquals(2, res.skipped)
        assertEquals(2850L, res.records.first { it.merchant.contains("美团") || it.note.contains("黄焖鸡") }.amountCents)
        assertTrue(res.records.any { it.merchant.contains("张三") || it.note.contains("张三") })
        val lunch = res.records.first { it.amountCents == 2850L }
        assertEquals("餐饮", cats.first { it.id == lunch.categoryId }.name)
    }
}