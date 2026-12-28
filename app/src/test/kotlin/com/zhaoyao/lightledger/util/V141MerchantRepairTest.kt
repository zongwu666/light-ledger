package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.41：字段标签 / 转账前缀 / 乱备注解析 + 历史流水商户名一次性修复 */
class V141MerchantRepairTest {

    private val knownEmpty = CatchupMerchantVerifier.knownFrom(emptyList())

    private fun rec(id: Long, merchant: String, source: String = "wechat", note: String = "") = TxRecord(
        id = id, type = TYPE_EXPENSE, amountCents = 1500, categoryId = 1L, note = note,
        merchant = merchant, timeMillis = 1_800_000_000_000L, source = source, extId = "ext-$id",
    )

    // ------------------------------------------------------------ 带标签 / 冒号的候选清洗

    @Test
    fun stripsFieldLabelPrefixAndTrailingLabelFromTitle() {
        assertEquals("瑞幸咖啡", CatchupMerchantVerifier.sanitizeCandidate("商户全称：瑞幸咖啡"))
        assertEquals("瑞幸咖啡", CatchupMerchantVerifier.sanitizeCandidate("瑞幸咖啡 支付方式：零钱"))
        assertEquals("蜜雪冰城", CatchupMerchantVerifier.sanitizeCandidate(" 收款方：蜜雪冰城 "))
        assertTrue(CatchupMerchantVerifier.isUsableMerchant("商户全称：瑞幸咖啡"))
        assertFalse(CatchupMerchantVerifier.isUsableMerchant("商户全称："))
        assertFalse(CatchupMerchantVerifier.isUsableMerchant("支付方式：零钱"))
        assertFalse(CatchupMerchantVerifier.isUsableMerchant("备注："))
    }

    @Test
    fun verifyUsesLabelValueFromTitleAndSplitsStructuredNote() {
        val v = CatchupMerchantVerifier.verify(
            "商户全称：瑞幸咖啡",
            "支付方式：零钱 · 商品说明：生椰拿铁",
            "微信支付",
            knownEmpty,
        )
        assertEquals("瑞幸咖啡", v.merchant)
        assertTrue(v.changed)
        assertTrue(v.note.contains("生椰拿铁"))
        assertTrue(v.note.contains("零钱"))
        assertFalse(v.note.contains("商户全称"))
    }

    @Test
    fun verifyExtractsRealMerchantFromStructuredNoteWhenTitleIsNoise() {
        val v = CatchupMerchantVerifier.verify(
            "商户消费",
            "商户全称：蜜雪冰城 支付方式：零钱 商品说明：冰鲜柠檬水",
            "微信支付",
            knownEmpty,
        )
        assertEquals("蜜雪冰城", v.merchant)
        assertEquals("蜜雪冰城", CatchupMerchantVerifier.sanitizeCandidate(v.merchant))
        assertTrue(v.changed)
        assertTrue(v.note.contains("冰鲜柠檬水"))
        assertFalse(v.note.contains("蜜雪冰城"))
    }

    @Test
    fun verifyDoesNotKeepMerchantWhenNoteOnlyContainsLabelAndPaymentMethod() {
        val v = CatchupMerchantVerifier.verify(
            "商户消费",
            "商户全称： 支付方式：零钱",
            "微信支付",
            knownEmpty,
        )
        assertEquals("微信支付", v.merchant)
    }

    // ------------------------------------------------------------ 转账对象 / 人名

    @Test
    fun extractsCounterpartyFromTransferTitles() {
        assertEquals("张三", CatchupMerchantVerifier.verify("转账-转给张三", "", "微信支付", knownEmpty).merchant)
        assertEquals("张三", CatchupMerchantVerifier.verify("转账给张三", "", "微信支付", knownEmpty).merchant)
        assertEquals("李四", CatchupMerchantVerifier.verify("收到李四转账", "", "微信支付", knownEmpty).merchant)
        assertEquals("示例好友", CatchupMerchantVerifier.verify("转账", "示例好友", "微信支付", knownEmpty).merchant)
        // 纯交易类型仍然退回平台名，绝不把「转账」本身当商户
        assertEquals("微信支付", CatchupMerchantVerifier.verify("转账", "转账", "微信支付", knownEmpty).merchant)
    }

    @Test
    fun ignoresLabelOnlyAuthoritativeRecordsWhenBuildingKnownMerchants() {
        val ledger = listOf(
            rec(1, "商户全称：瑞幸咖啡", source = "wechat"),
            rec(2, "支付方式：零钱", source = "wechat"),
            rec(3, "微信支付", source = "wechat"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)
        assertEquals("瑞幸咖啡", known.canonical("瑞幸咖非"))
        assertNull(known.canonical("零钱"))
        assertNull(known.canonical("微信支付"))
    }

    // ------------------------------------------------------------ 历史流水一次性修复

    @Test
    fun repairStripsLabelFromExistingRecord() {
        val r = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "商户全称：瑞幸咖啡",
            rawNote = "生椰拿铁",
            fallbackMerchant = "微信支付",
            known = knownEmpty,
            screenSource = false,
        )
        assertNotNull(r)
        assertEquals("瑞幸咖啡", r!!.merchant)
        assertNull(r.note)
    }

    @Test
    fun repairRescuesExistingScreenRecordFromOneCardNoise() {
        val r = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "一卡通",
            rawNote = "示例大学 · 一卡通",
            fallbackMerchant = "微信支付",
            known = knownEmpty,
            screenSource = true,
        )
        assertNotNull(r)
        assertEquals("示例大学", r!!.merchant)
        assertEquals("一卡通", r.note)
    }

    @Test
    fun repairUsesNoteForExistingPlatformFallbackRecord() {
        val r = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "微信支付",
            rawNote = "示例大学 · 一卡通",
            fallbackMerchant = "微信支付",
            known = knownEmpty,
            screenSource = false,
        )
        assertNotNull(r)
        assertEquals("示例大学", r!!.merchant)
        assertEquals("一卡通", r.note)
    }

    @Test
    fun repairFixesTypoOnScreenRecordFromAuthoritativeLedger() {
        val known = CatchupMerchantVerifier.knownFrom(
            listOf(
                rec(1, "瑞幸咖啡", source = "wechat"),
                rec(2, "示例大学", source = "alipay"),
            )
        )
        val r = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "瑞幸咖非",
            rawNote = "生椰拿铁",
            fallbackMerchant = "微信支付",
            known = known,
            screenSource = true,
        )
        assertNotNull(r)
        assertEquals("瑞幸咖啡", r!!.merchant)
        // 权威来源不是屏幕补漏时，不随便拿一字之差去改
        assertNull(
            CatchupMerchantVerifier.repairExistingMerchant(
                rawMerchant = "瑞幸咖非",
                rawNote = "生椰拿铁",
                fallbackMerchant = "微信支付",
                known = known,
                screenSource = false,
            )
        )
    }

    @Test
    fun repairLeavesCleanMerchantAndBlankMerchantAlone() {
        assertNull(
            CatchupMerchantVerifier.repairExistingMerchant(
                rawMerchant = "肯德基",
                rawNote = "早餐套餐",
                fallbackMerchant = "支付宝",
                known = knownEmpty,
                screenSource = true,
            )
        )
        assertNull(
            CatchupMerchantVerifier.repairExistingMerchant(
                rawMerchant = "",
                rawNote = "备注里随便写的",
                fallbackMerchant = "微信支付",
                known = knownEmpty,
                screenSource = false,
            )
        )
    }

    @Test
    fun repairFallsBackToPlatformWhenNoRealMerchantAvailable() {
        val r = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "商户消费",
            rawNote = "一卡通",
            fallbackMerchant = "微信支付",
            known = knownEmpty,
            screenSource = true,
        )
        assertNotNull(r)
        assertEquals("微信支付", r!!.merchant)
    }
}
