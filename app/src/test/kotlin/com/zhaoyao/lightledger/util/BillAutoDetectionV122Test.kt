package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BillAutoDetectionV122Test {

    private val cats = listOf(
        Category(1, "餐饮", "🍜"),
        Category(2, "购物", "🛍"),
        Category(3, "交通", "🚗"),
        Category(4, "其他", "📦"),
    )

    private val wechatCsv = """
微信支付账单明细
微信昵称：[测试]
交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
2026-12-24 12:00:00,商户消费,学校食堂,午饭,支出,15.00,零钱,支付成功,WX20261224001,M001,/
2026-12-24 09:00:00,商户消费,蜜雪冰城,奶茶,支出,7.00,零钱,支付成功,WX20261224002,M002,/
""".trimIndent()

    private val alipayOne = """
支付宝交易明细
交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注
2026-12-23 08:30:00,交通出行,滴滴出行,user,快车,支出,18.50,余额宝,交易成功,ALI001,,/
""".trimIndent()

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun matchesExpandedBillFileNames() {
        assertTrue(BillScanner.matches("支付宝交易明细.csv"))
        assertTrue(BillScanner.matches("alipay_record_2025.csv"))
        assertTrue(BillScanner.matches("微信支付账单(2025).zip"))
        assertTrue(BillScanner.matches("交易流水.csv"))
        assertTrue(BillScanner.matches("订单导出.xlsx"))
        assertTrue(BillScanner.matches("bill_2025.csv"))
        assertTrue(BillScanner.matches("record-12.csv"))
        assertFalse(BillScanner.matches("photo.csv"))
        assertFalse(BillScanner.matches("会议记录.xlsx"))
        assertFalse(BillScanner.matches("账单.txt"))
        assertFalse(BillScanner.matches("账单.csv.tmp"))
    }

    @Test
    fun tempAndHiddenFilesAreIgnored() {
        assertFalse(BillAutoDiscovery.looksLikeBillFile(".账单.csv"))
        assertFalse(BillAutoDiscovery.looksLikeBillFile("微信账单.csv.part"))
        assertFalse(BillAutoDiscovery.looksLikeBillFile("微信账单.csv.crdownload"))
        assertTrue(BillAutoDiscovery.looksLikeBillFile("微信账单.csv"))
    }

    @Test
    fun diskWalkerFindsNestedBillsAndSkipsUnrelatedFolders() {
        val root = Files.createTempDirectory("ll_watch_test").toFile()
        try {
            File(root, "微信支付账单.csv").writeText(wechatCsv)
            File(root, "随手拍.csv").writeText("not a bill")
            File(root, "Android").mkdirs()
            File(root, "Android/账单.csv").writeText(wechatCsv)
            File(root, "WeiXin").mkdirs()
            File(root, "WeiXin/支付宝交易明细.zip").writeBytes(zipOf("支付宝交易明细.csv" to alipayOne))
            File(root, "账单.csv.tmp").writeText(wechatCsv)
            val found = BillAutoDiscovery.listMatchingIn(listOf(root))
            assertEquals(2, found.size)
            assertTrue(found.any { it.name == "微信支付账单.csv" })
            assertTrue(found.any { it.name == "支付宝交易明细.zip" })
            assertFalse(found.any { it.name == "随手拍.csv" })
            assertFalse(found.any { it.name == "账单.csv" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun zipWithMultipleSheetsChoosesTheOneWithMostRecords() {
        val small = alipayOne
        val big = wechatCsv
        val z = zipOf(
            "退款明细.csv" to "说明,金额\n不是账单,1.00\n",
            "支付宝交易明细.csv" to small,
            "微信支付账单.csv" to big,
        )
        val res = BillImporter.parse("账单压缩包.zip", z, cats)
        assertEquals(2, res.records.size)
        assertEquals("wechat", res.source)
    }

    @Test
    fun xlsxMultiSheetPickerChoosesRicherBillSheet() {
        val intro = listOf(listOf("支付宝交易明细说明"), listOf("本文件仅供个人对账使用"))
        val header = listOf("交易时间", "交易分类", "交易对方", "对方账号", "商品说明", "收/支", "金额", "收/付款方式", "交易状态", "交易订单号", "商家订单号", "备注")
        val detail = listOf(header, listOf("2026-12-23 08:30:00", "交通出行", "滴滴出行", "user", "快车", "支出", "18.50", "余额宝", "交易成功", "ALI001", "", "/"))
        val picked = XlsxReader.pickBestSheet(mapOf("xl/worksheets/sheet1.xml" to intro, "xl/worksheets/sheet2.xml" to detail))
        assertEquals(detail, picked)
        // 空表 / 异常输入不崩溃
        assertTrue(XlsxReader.pickBestSheet(emptyMap()) == null)
    }

    @Test
    fun utf16CsvWithBomIsDecoded() {
        val text = wechatCsv.replace("\n", "\r\n")
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val res = BillImporter.parse("微信支付账单.csv", bytes, cats)
        assertEquals(2, res.records.size)
        assertEquals("wechat", res.source)
        assertTrue(res.records.any { it.merchant == "学校食堂" && it.amountCents == 1500L })
    }

    @Test
    fun mergedCsvRoundTripKeepsPlatformCategoryAndExtId() {
        val merged = "\uFEFF" + listOf(
            "平台,交易时间,收支类型,金额(元),商户/店铺,商品说明,分类,交易单号",
            "微信,2026-12-24 12:00:00,支出,15.00,学校食堂,午饭,餐饮,WX20261224001",
            "支付宝,2026-12-23 08:30:00,支出,18.50,滴滴出行,快车,交通,ALI001",
            "京东,2026-12-22 10:00:00,支出,99.00,京东自营,耳机,购物,JD001",
            "淘宝,2026-12-21 09:00:00,支出,20.00,某某店,T恤,购物,TB001",
            "拼多多,2026-12-20 09:00:00,支出,9.90,某店,纸巾,购物,PDD001",
            "天猫,2026-12-19 09:00:00,支出,30.00,某店,零食,餐饮,TM001",
        ).joinToString("\r\n")
        val res = BillImporter.parse("轻记合并账单.csv", merged.toByteArray(Charsets.UTF_8), cats)
        assertEquals(6, res.records.size)
        assertEquals("merged", res.source)
        val byExt = res.records.associateBy { it.extId }
        assertEquals("wechat", byExt["WX20261224001"]?.source)
        assertEquals(1L, byExt["WX20261224001"]?.categoryId)
        assertEquals("alipay", byExt["ALI001"]?.source)
        assertEquals(3L, byExt["ALI001"]?.categoryId)
        assertEquals("jdorder", byExt["JD001"]?.source)
        assertEquals("taobao", byExt["TB001"]?.source)
        assertEquals("pdd", byExt["PDD001"]?.source)
        assertEquals("tmall", byExt["TM001"]?.source)
        assertEquals(2L, byExt["TB001"]?.categoryId)
        assertEquals(990L, byExt["PDD001"]?.amountCents)
        assertEquals(3000L, byExt["TM001"]?.amountCents)
    }

    @Test
    fun oldXlsGivesClearConversionHint() {
        try {
            BillImporter.parse("微信账单.xls", byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()), cats)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("另存为"))
        }
    }
}
