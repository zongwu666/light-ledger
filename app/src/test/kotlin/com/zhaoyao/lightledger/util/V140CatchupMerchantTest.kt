package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.40：一键补漏默认不自动启动 + 补漏时核对商户名 */
class V140CatchupMerchantTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun t(y: Int, m: Int, d: Int, h: Int, min: Int, sec: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min, sec).atZone(zone).toInstant().toEpochMilli()

    private val now = t(2026, 12, 28, 15, 0)

    private fun rec(
        id: Long,
        merchant: String,
        amount: Long,
        time: Long,
        source: String = "wechat",
        type: Int = TYPE_EXPENSE,
        cat: Long = 1L,
        note: String = "",
        ext: String = "bill-$id",
    ) = TxRecord(
        id = id, type = type, amountCents = amount, categoryId = cat, note = note,
        merchant = merchant, timeMillis = time, source = source, extId = ext,
    )

    // ------------------------------------------------------------ 自动补漏开关

    @Test
    fun autoCatchupNeverRunsWhenSwitchIsOff() {
        assertFalse(CatchupPolicy.shouldAutoRun(now, 0L, 0L, autoEnabled = false))
        assertFalse(CatchupPolicy.shouldAutoRun(now, now - 31 * 60_000L, 0L, autoEnabled = false))
        assertFalse(CatchupPolicy.shouldAutoRun(now, now - 31 * 60_000L, now - 5 * 60_000L, autoEnabled = false))
        // 手动点停止后也一样
        assertFalse(CatchupPolicy.shouldAutoRun(now, 0L, 0L, manualStopAt = now - 60_000L, autoEnabled = false))
    }

    @Test
    fun autoCatchupOnlyRunsWhenEnabledAndDue() {
        assertTrue(CatchupPolicy.shouldAutoRun(now, 0L, 0L, autoEnabled = true))
        assertFalse(CatchupPolicy.shouldAutoRun(now, now - 5 * 60_000L, 0L, autoEnabled = true))
        assertTrue(CatchupPolicy.shouldAutoRun(now, now - 31 * 60_000L, 0L, autoEnabled = true))
        assertTrue(CatchupPolicy.shouldAutoRun(now, now - 5 * 60_000L, now - 3 * 60_000L, autoEnabled = true))
    }

    // ------------------------------------------------------------ 商户名核对：候选选择与清洗

    @Test
    fun swapsNoiseTitleForRealMerchantInNote() {
        val known = CatchupMerchantVerifier.knownFrom(emptyList())
        val v = CatchupMerchantVerifier.verify("商户消费", "瑞幸咖啡 · 生椰拿铁", "微信支付", known)
        assertEquals("瑞幸咖啡", v.merchant)
        assertEquals("生椰拿铁", v.note)
        assertTrue(v.changed)
    }

    @Test
    fun doesNotUsePaymentMethodOrCategoryLabelAsMerchant() {
        val known = CatchupMerchantVerifier.knownFrom(emptyList())
        val v = CatchupMerchantVerifier.verify("一卡通", "示例大学 · 一卡通", "微信支付", known)
        assertEquals("示例大学", v.merchant)
        assertEquals("一卡通", v.note)
        assertTrue(v.changed)

        val v2 = CatchupMerchantVerifier.verify("餐饮美食", "示例大学", "支付宝", known)
        assertEquals("示例大学", v2.merchant)
        assertTrue(v2.note.contains("餐饮美食"))

        val v3 = CatchupMerchantVerifier.verify("转账", "转账", "微信支付", known)
        assertEquals("微信支付", v3.merchant)
    }

    @Test
    fun repairsMojibakeAndStripsIconCharsInCatchupMerchant() {
        val gb18030 = java.nio.charset.Charset.forName("GB18030")
        val garbled = String("示例大学".toByteArray(Charsets.UTF_8), gb18030)
        val known = CatchupMerchantVerifier.knownFrom(emptyList())
        val v = CatchupMerchantVerifier.verify("\uE600 $garbled \u200B", "一卡通", "微信支付", known)
        assertEquals("微信支付", v.merchant) // 图标字符混进乱码字节导致无法无损还原时，宁可退回平台名也不写乱码
        assertTrue(TextSanitizer.cleanField(garbled) == "示例大学")
        val vGarbled = CatchupMerchantVerifier.verify(garbled, "一卡通", "微信支付", known)
        assertEquals("示例大学", vGarbled.merchant)
        assertTrue(vGarbled.changed)

        val v2 = CatchupMerchantVerifier.verify("\uE601瑞幸\uE602咖啡", "生椰拿铁", "微信支付", known)
        assertEquals("瑞幸咖啡", v2.merchant)
    }

    @Test
    fun correctsOneCharOcrTypoUsingAuthoritativeLedgerMerchant() {
        val ledger = listOf(
            rec(1, "瑞幸咖啡", 1500, t(2026, 12, 20, 9, 30), source = "wechat"),
            rec(2, "蜜雪冰城", 600, t(2026, 12, 21, 18, 0), source = "alipay"),
            rec(3, "示例大学", 900, t(2026, 12, 22, 12, 0), source = "wechat"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)
        assertEquals("瑞幸咖啡", CatchupMerchantVerifier.verify("瑞幸咖非", "", "微信支付", known).merchant)
        assertEquals("蜜雪冰城", CatchupMerchantVerifier.verify("蜜雪冰域", "柠檬水", "微信支付", known).merchant)
        assertEquals("示例大学", CatchupMerchantVerifier.verify("示例大芋", "一卡通", "微信支付", known).merchant)
        // 正常新店不会被硬套成别的商户
        assertEquals("肯德基", CatchupMerchantVerifier.verify("肯德基", "早餐套餐", "支付宝", known).merchant)
        // 旧屏幕补漏记录不作为权威参照，避免把一次 OCR 错字扩散给新记录
        val onlyOldScreen = listOf(rec(9, "瑞幸咖非", 1500, t(2026, 12, 20, 9, 30), source = "auto-wechat-screen"))
        val known2 = CatchupMerchantVerifier.knownFrom(onlyOldScreen)
        assertNull(known2.canonical("瑞幸咖啡"))
    }

    // ------------------------------------------------------------ 补漏时核对已有流水 / 新流水

    @Test
    fun fixesWrongMerchantOnExistingScreenCatchupRecordAndRecalculatesCategory() {
        val existing = listOf(
            rec(
                7, "一卡通", 900, t(2026, 12, 28, 12, 5),
                source = "auto-wechat-screen", cat = 2L, note = "一卡通", ext = "auto-wechat-1205",
            )
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 900,
                timeMillis = t(2026, 12, 28, 12, 5),
                title = "示例大学", note = "一卡通",
                extId = "auto-wechat-screen-new-1",
                timeLabel = "",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed,
            existing = existing,
            sourceKey = "wechat",
            now = now,
            categoryIdFor = { m, n, _ -> if (m == "示例大学" || n.contains("大学")) 1L else if (m == "一卡通" || n == "一卡通") 2L else 10L },
            categoryNameOf = { id -> when (id) { 1L -> "餐饮"; 2L -> "交通"; else -> "其他" } },
        )
        assertEquals(0, plan.newRecords.size)
        assertEquals(1, plan.duplicateCount)
        assertEquals(1, plan.merchantChecked)
        assertEquals(1, plan.merchantCorrected)
        assertEquals(1, plan.merchantFixes.size)
        val fix = plan.merchantFixes[0]
        assertEquals(7L, fix.id)
        assertEquals("示例大学", fix.merchant)
        assertEquals(1L, fix.categoryId)
    }

    @Test
    fun keepsGoodAuthoritativeMerchantWhenScreenParseIsWrong() {
        val existing = listOf(
            rec(1, "示例大学", 900, t(2026, 12, 28, 12, 5, 7), source = "wechat", cat = 1L, ext = "420001")
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 900,
                timeMillis = t(2026, 12, 28, 12, 5),
                title = "商户消费", note = "一卡通",
                extId = "auto-wechat-x",
                timeLabel = "",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed, existing = existing, sourceKey = "wechat", now = now,
            categoryIdFor = { _, _, _ -> 1L },
            categoryNameOf = { id -> if (id == 1L) "餐饮" else null },
        )
        assertEquals(1, plan.duplicateCount)
        assertEquals(0, plan.newRecords.size)
        assertTrue(plan.merchantFixes.isEmpty())
    }

    @Test
    fun fixesTypoOnExistingScreenRecordUsingImportedBillAsAuthority() {
        val existing = listOf(
            rec(8, "瑞幸咖非", 1500, t(2026, 12, 28, 9, 10), source = "auto-wechat-screen", cat = 10L, note = "生椰拿铁"),
            rec(9, "瑞幸咖啡", 1500, t(2026, 12, 20, 9, 30), source = "wechat", cat = 10L, note = "生椰拿铁", ext = "420002"),
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1500,
                timeMillis = t(2026, 12, 28, 9, 10),
                title = "瑞幸咖啡", note = "生椰拿铁",
                extId = "auto-wechat-y",
                timeLabel = "",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed, existing = existing, sourceKey = "wechat", now = now,
            categoryIdFor = { _, _, _ -> 10L },
            categoryNameOf = { id -> if (id == 10L) "餐饮" else null },
        )
        assertEquals(1, plan.duplicateCount)
        assertEquals(1, plan.merchantFixes.size)
        assertEquals(8L, plan.merchantFixes[0].id)
        assertEquals("瑞幸咖啡", plan.merchantFixes[0].merchant)
    }

    @Test
    fun fixesTypoOnExistingScreenRecordEvenWhenNewParseIsLongerVariant() {
        val existing = listOf(
            rec(8, "瑞幸咖非", 1500, t(2026, 12, 28, 9, 10), source = "auto-wechat-screen", cat = 10L, note = "生椰拿铁"),
            rec(9, "瑞幸咖啡", 1500, t(2026, 12, 20, 9, 30), source = "wechat", cat = 10L, note = "生椰拿铁", ext = "420002"),
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1500,
                timeMillis = t(2026, 12, 28, 9, 10),
                title = "瑞幸咖啡校园店", note = "生椰拿铁",
                extId = "auto-wechat-ty",
                timeLabel = "",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed, existing = existing, sourceKey = "wechat", now = now,
            categoryIdFor = { _, _, _ -> 10L },
            categoryNameOf = { id -> if (id == 10L) "餐饮" else null },
        )
        assertEquals(1, plan.duplicateCount)
        assertEquals(1, plan.merchantFixes.size)
        assertEquals(8L, plan.merchantFixes[0].id)
        assertEquals("瑞幸咖啡", plan.merchantFixes[0].merchant)
        assertEquals(1, plan.merchantCorrected)
    }

    @Test
    fun newCatchupRecordUsesVerifiedMerchantAndCategory() {
        var seenMerchant: String? = null
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1590,
                timeMillis = t(2026, 12, 28, 11, 45),
                title = "商户消费", note = "瑞幸咖啡 · 生椰拿铁",
                extId = "auto-wechat-z",
                timeLabel = "",
            ),
            ParsedBill(
                type = TYPE_INCOME, amountCents = 5000,
                timeMillis = t(2026, 12, 28, 13, 0),
                title = "转账", note = "示例好友",
                extId = "auto-wechat-z2",
                timeLabel = "",
            ),
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed, existing = emptyList(), sourceKey = "wechat", now = now,
            categoryIdFor = { m, _, type ->
                if (type == TYPE_EXPENSE) {
                    seenMerchant = m
                    if (m == "瑞幸咖啡") 10L else -1L
                } else 20L
            },
        )
        assertEquals(2, plan.newRecords.size)
        assertEquals("瑞幸咖啡", plan.newRecords[0].merchant)
        assertEquals("生椰拿铁", plan.newRecords[0].note)
        assertEquals(10L, plan.newRecords[0].categoryId)
        assertEquals("瑞幸咖啡", seenMerchant)
        assertEquals("示例好友", plan.newRecords[1].merchant)
        assertEquals(TYPE_INCOME, plan.newRecords[1].type)
        assertEquals(2, plan.merchantChecked)
        assertEquals(2, plan.merchantCorrected)
        assertTrue(plan.merchantFixes.isEmpty())
    }

    @Test
    fun invalidRowsAreNotCountedAsMerchantChecked() {
        val parsed = listOf(
            ParsedBill(title = "示例大学", note = "", amountCents = 0, type = TYPE_EXPENSE, timeMillis = t(2026, 12, 28, 10, 0), timeLabel = "10:00", extId = "a1"),
            ParsedBill(title = "示例大学", note = "", amountCents = 900, type = TYPE_EXPENSE, timeMillis = now + 48 * 3600_000L, timeLabel = "10:00", extId = "a2"),
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed, existing = emptyList(), sourceKey = "wechat", now = now,
            categoryIdFor = { _, _, _ -> 1L },
        )
        assertEquals(2, plan.invalidCount)
        assertEquals(0, plan.merchantChecked)
        assertEquals(0, plan.newRecords.size)
    }

    @Test
    fun existingRecordWithBlankMerchantGetsFilledFromCatchup() {
        val existing = listOf(
            rec(11, "", 1400, t(2026, 12, 28, 18, 57, 32), source = "manual", cat = 1L, note = "", ext = "")
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1400,
                timeMillis = t(2026, 12, 28, 18, 55),
                title = "肯德基", note = "",
                extId = "auto-wechat-blank",
                timeLabel = "",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed, existing = existing, sourceKey = "wechat", now = now,
            categoryIdFor = { _, _, _ -> 1L },
            categoryNameOf = { id -> if (id == 1L) "餐饮" else null },
        )
        assertEquals(1, plan.duplicateCount)
        assertEquals(1, plan.merchantFixes.size)
        assertEquals("肯德基", plan.merchantFixes[0].merchant)
        assertNotNull(plan.merchantFixes[0])
        // 手动记录的备注为空时顺便补上核对出的备注/商户信息不覆盖已有内容
        assertNull(plan.merchantFixes[0].note)
    }
}