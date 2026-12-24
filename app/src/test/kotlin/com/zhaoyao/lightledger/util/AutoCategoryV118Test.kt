package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.18：店名优先智能分类、学校统一吃饭、五平台账单 / 合并账单解析 */
class AutoCategoryV118Test {
    private val cats = listOf(
        Category(1, "餐饮", "🍜"),
        Category(2, "购物", "🛍"),
        Category(3, "交通", "🚗"),
        Category(4, "学习", "📚"),
        Category(5, "其他", "📦"),
    )

    @Test
    fun schoolMerchantAlwaysDining() {
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("陕西科技大学食堂", "校园卡充值", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("学校超市", "日用百货", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("西安某大学", "学费", TYPE_EXPENSE))
    }

    @Test
    fun merchantNameBeatsGoodsDescription() {
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("蜜雪冰城", "学习资料打印", TYPE_EXPENSE))
        assertEquals("购物", AutoCategory.categoryNameForMerchant("菜鸟驿站", "学校快递代收", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("滴滴出行", "食堂旁边上车", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("", "食堂打包", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团单车", "骑行订单", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团打车", "快车", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("美团", "黄焖鸡米饭", TYPE_EXPENSE))
    }

    @Test
    fun pddOrderExportIsParsedAndCategorisedByShop() {
        val csv = """
            拼多多订单导出
            订单号,订单提交时间,店铺名称,商品名称,实付金额,订单状态
            PDD20260001,2026-12-01 12:10:00,学校食堂小卖部,矿泉水,3.00,已发货
            PDD20260002,2026-12-02 09:20:00,蜜雪冰城官方店,柠檬水,4.00,已签收
            PDD20260003,2026-12-02 20:00:00,某某旗舰店,笔记本,12.50,待付款
        """.trimIndent()
        val res = BillImporter.parse("拼多多订单.csv", csv.toByteArray(Charsets.UTF_8), cats)
        assertEquals("pdd", res.source)
        assertEquals(2, res.records.size)
        assertEquals(1, res.skipped)
        assertTrue(res.records.all { cats.first { c -> c.id == it.categoryId }.name == "餐饮" })
    }

    @Test
    fun taobaoAndJdOrderExportsAreParsed() {
        val taobao = """
            淘宝订单导出
            订单编号,订单创建时间,店铺名称,宝贝标题,实付款,订单状态
            TB001,2026-12-03 10:00:00,滴滴出行旗舰店,无,18.00,交易成功
            TB002,2026-12-03 11:00:00,某某书店,教材,45.00,交易成功
        """.trimIndent()
        val t = BillImporter.parse("淘宝已买到的宝贝.csv", taobao.toByteArray(Charsets.UTF_8), cats)
        assertEquals("taobao", t.source)
        assertEquals(2, t.records.size)
        assertEquals("交通", cats.first { c -> c.id == t.records[0].categoryId }.name)
        assertEquals("学习", cats.first { c -> c.id == t.records[1].categoryId }.name)

        val jd = """
            京东订单导出
            订单号,下单时间,商家名称,商品名称,实付金额,订单状态
            JD001,2026-12-04 09:00:00,学校超市,洗衣液,25.00,已完成
        """.trimIndent()
        val j = BillImporter.parse("京东订单.csv", jd.toByteArray(Charsets.UTF_8), cats)
        assertEquals("jdorder", j.source)
        assertEquals(1, j.records.size)
        assertEquals("餐饮", cats.first { c -> c.id == j.records[0].categoryId }.name)
    }

    @Test
    fun mergedCsvRoundTripKeepsPlatformAndDedupeKey() {
        val merged = """
            平台,交易时间,收支类型,金额(元),商户/店铺,商品说明,分类,交易单号
            拼多多,2026-12-01 12:10:00,支出,3.00,学校食堂小卖部,矿泉水,餐饮,PDD20260001
            淘宝,2026-12-03 10:00:00,支出,18.00,滴滴出行旗舰店,,交通,TB001
            京东,2026-12-04 09:00:00,支出,25.00,学校超市,洗衣液,餐饮,JD001
        """.trimIndent()
        val m = BillImporter.parse("轻记合并账单.csv", merged.toByteArray(Charsets.UTF_8), cats)
        assertEquals("merged", m.source)
        assertEquals(3, m.records.size)
        assertEquals("pdd", m.records[0].source)
        assertEquals("taobao", m.records[1].source)
        assertEquals("jdorder", m.records[2].source)
        assertEquals("PDD20260001", m.records[0].extId)
    }
}