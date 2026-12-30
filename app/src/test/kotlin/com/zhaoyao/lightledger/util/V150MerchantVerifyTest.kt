package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.50：补漏核对商户名——自动来源错字不污染权威、旧自动记录 OCR 错字纠正、截断姓名补全 */
class V150MerchantVerifyTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun t(y: Int, m: Int, d: Int, h: Int, min: Int) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun rec(
        id: Long,
        merchant: String,
        amount: Long = 1000,
        time: Long = t(2026, 12, 30, 12, 0),
        source: String = "wechat",
        ext: String = "bill-$id",
        note: String = "",
        cat: Long = 1L,
    ) = TxRecord(
        id = id, type = TYPE_EXPENSE, amountCents = amount, categoryId = cat, note = note,
        merchant = merchant, timeMillis = time, source = source, extId = ext,
    )

    @Test
    fun autoPayOcrTypoDoesNotPolluteAuthoritativeMerchant() {
        val ledger = listOf(
            rec(1, "陕西科技大学", ext = "4200000001"),
            rec(2, "陕西科技大学", ext = "4200000002"),
            rec(3, "陕西料技大学", source = "wechat", ext = "auto-pay-wechat-abc"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)
        // 正式账单里的「陕西科技大学」才是权威；支付页自动识别出的错字不能再「纠正」它
        assertEquals("陕西科技大学", known.canonical("陕西料技大学"))
        // 长中文商户名的两处 OCR 错字也能保守纠正
        assertEquals("陕西科技大学", known.canonical("陕西科料枝大学"))
        assertEquals("郑轩航", CatchupMerchantVerifier.sanitizeCandidate("郑轩航 (.)"))
        assertEquals("杨志蕊", CatchupMerchantVerifier.sanitizeCandidate("杨志蕊（。。）"))
        val repair = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "陕西料技大学",
            rawNote = "微信支付",
            fallbackMerchant = "微信支付",
            known = known,
            screenSource = true,
        )
        assertNotNull(repair)
        assertEquals("陕西科技大学", repair!!.merchant)
    }

    @Test
    fun completesTruncatedRedPacketSenderFromLedgerNames() {
        val ledger = listOf(
            rec(1, "郑轩航", note = "转账", ext = "bill-1"),
            rec(2, "杨志蕊", ext = "bill-2"),
            rec(3, "杨志蕊 (。。)", note = "转账备注:微信转账", ext = "bill-3"),
            rec(4, "杨国福麻辣烫", ext = "bill-4"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)

        val zheng = CatchupMerchantVerifier.verify("微信红包-来自郑", "", "微信支付", known)
        assertEquals("微信红包-来自郑轩航", zheng.merchant)
        assertTrue(zheng.changed)

        // 多个候选「杨志蕊」「杨志蕊 (。。)」时取能覆盖其它候选的最短本名
        val yang = CatchupMerchantVerifier.verify("微信红包-来自杨", "", "微信支付", known)
        assertEquals("微信红包-来自杨志蕊", yang.merchant)
        val yangDots = CatchupMerchantVerifier.verify("微信红包-来自杨…", "", "微信支付", known)
        assertEquals("微信红包-来自杨志蕊", yangDots.merchant)

        // 补漏再次读到完整名字时，替换旧记录里被截断的商户名
        assertEquals(
            "微信红包-来自郑轩航",
            CatchupMerchantVerifier.betterMerchantForExisting(
                "微信红包-来自郑", "微信红包-来自郑轩航", known, preferParsedForAuto = true,
            ),
        )
    }

    @Test
    fun batchFullRedPacketSenderDisambiguatesMultipleContacts() {
        val ledger = listOf(
            rec(1, "杨志蕊", note = "转账", ext = "bill-1"),
            rec(2, "杨佳伟 (Ricardo)", note = "转账", ext = "bill-2"),
            rec(3, "杨博隆 (云伴柳)", note = "转账", ext = "bill-3"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)
        // 三个杨姓联系人都可能，单看前缀不瞎猜，保持截断原名
        assertEquals("微信红包-来自杨", CatchupMerchantVerifier.verify("微信红包-来自杨...", "", "微信支付", known).merchant)
        // 同一批账单列表里完整出现过「微信红包-来自杨志蕊」时，用它补全被截断的红包名
        assertEquals(
            "微信红包-来自杨志蕊",
            CatchupMerchantVerifier.verify(
                "微信红包-来自杨...", "", "微信支付", known, batchNames = listOf("杨志蕊"),
            ).merchant,
        )
        assertEquals("杨志蕊", CatchupMerchantVerifier.fullRedPacketSender("微信红包-来自杨志蕊"))
        assertNull(CatchupMerchantVerifier.fullRedPacketSender("微信红包-来自杨..."))
    }

    @Test
    fun ocrHourTwinIsNotAddedAsDuplicateAndGetsCleaned() {
        val old = rec(1, "陕西科技大学", amount = 1990, time = t(2026, 12, 26, 11, 51))
        val newTwin = rec(
            2, "陕西科技大学", amount = 1990, time = t(2026, 12, 26, 1, 51),
            source = "auto-wechat-screen", ext = "auto-wechat-2",
        )
        assertTrue(RecordDedupe.isOcrHourTwin(newTwin, old))
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1990,
                timeMillis = t(2026, 12, 26, 1, 51),
                title = "陕西科技大学", note = "", extId = "auto-wechat-screen-twin", timeLabel = "01:51",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed,
            existing = listOf(old),
            sourceKey = "wechat",
            now = t(2026, 12, 30, 22, 0),
            categoryIdFor = { _, _, _ -> 1L },
            categoryNameOf = { "餐饮" },
        )
        assertTrue(plan.newRecords.isEmpty())
        assertEquals(1, plan.duplicateCount)
        assertEquals(listOf(2L), RecordDedupe.findOcrHourTwinDuplicatesToRemove(listOf(old, newTwin)))
    }

    @Test
    fun plannerFixesAutoRecordOcrTypoWhenCatchupReadsOfficialList() {
        val time = t(2026, 12, 28, 8, 43)
        val existing = listOf(
            rec(5, "陕西料技大学", amount = 400, time = time, note = "微信支付", ext = "auto-pay-wechat-5"),
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 400, timeMillis = time,
                title = "陕西科技大学", note = "", extId = "auto-wechat-screen-5", timeLabel = "08:43",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed,
            existing = existing,
            sourceKey = "wechat",
            now = t(2026, 12, 30, 21, 0),
            categoryIdFor = { _, _, _ -> 1L },
            categoryNameOf = { "餐饮" },
        )
        assertTrue(plan.newRecords.isEmpty())
        assertTrue(plan.merchantFixes.any { it.id == 5L && it.merchant == "陕西科技大学" })
    }
}
