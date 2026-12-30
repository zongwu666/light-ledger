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
            rec(1, "某高校", ext = "4200000001"),
            rec(2, "某高校", ext = "4200000002"),
            rec(3, "某高校", source = "wechat", ext = "auto-pay-wechat-abc"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)
        // 正式账单里的「某高校」才是权威；支付页自动识别出的错字不能再「纠正」它
        assertEquals("某高校", known.canonical("某高校"))
        // 长中文商户名的两处 OCR 错字也能保守纠正
        assertEquals("某高校", known.canonical("某高校"))
        assertEquals("某用户", CatchupMerchantVerifier.sanitizeCandidate("某用户 (.)"))
        assertEquals("某用户", CatchupMerchantVerifier.sanitizeCandidate("某用户（。。）"))
        val repair = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "某高校",
            rawNote = "微信支付",
            fallbackMerchant = "微信支付",
            known = known,
            screenSource = true,
        )
        assertNotNull(repair)
        assertEquals("某高校", repair!!.merchant)
    }

    @Test
    fun completesTruncatedRedPacketSenderFromLedgerNames() {
        val ledger = listOf(
            rec(1, "某用户", note = "转账", ext = "bill-1"),
            rec(2, "某用户", ext = "bill-2"),
            rec(3, "某用户 (。。)", note = "转账备注:微信转账", ext = "bill-3"),
            rec(4, "杨国福麻辣烫", ext = "bill-4"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)

        val zheng = CatchupMerchantVerifier.verify("微信红包-来自某好友", "", "微信支付", known)
        assertEquals("微信红包-来自某用户", zheng.merchant)
        assertTrue(zheng.changed)

        // 多个候选「某用户」「某用户 (。。)」时取能覆盖其它候选的最短本名
        val yang = CatchupMerchantVerifier.verify("微信红包-来自某好友", "", "微信支付", known)
        assertEquals("微信红包-来自某用户", yang.merchant)
        val yangDots = CatchupMerchantVerifier.verify("微信红包-来自某好友…", "", "微信支付", known)
        assertEquals("微信红包-来自某用户", yangDots.merchant)

        // 补漏再次读到完整名字时，替换旧记录里被截断的商户名
        assertEquals(
            "微信红包-来自某用户",
            CatchupMerchantVerifier.betterMerchantForExisting(
                "微信红包-来自某好友", "微信红包-来自某用户", known, preferParsedForAuto = true,
            ),
        )
    }

    @Test
    fun batchFullRedPacketSenderDisambiguatesMultipleContacts() {
        val ledger = listOf(
            rec(1, "某用户", note = "转账", ext = "bill-1"),
            rec(2, "某用户 (某用户)", note = "转账", ext = "bill-2"),
            rec(3, "某用户 (某用户)", note = "转账", ext = "bill-3"),
        )
        val known = CatchupMerchantVerifier.knownFrom(ledger)
        // 三个某姓氏联系人都可能，单看前缀不瞎猜，保持截断原名
        assertEquals("微信红包-来自某好友", CatchupMerchantVerifier.verify("微信红包-来自某好友...", "", "微信支付", known).merchant)
        // 同一批账单列表里完整出现过「微信红包-来自某用户」时，用它补全被截断的红包名
        assertEquals(
            "微信红包-来自某用户",
            CatchupMerchantVerifier.verify(
                "微信红包-来自某好友...", "", "微信支付", known, batchNames = listOf("某用户"),
            ).merchant,
        )
        assertEquals("某用户", CatchupMerchantVerifier.fullRedPacketSender("微信红包-来自某用户"))
        assertNull(CatchupMerchantVerifier.fullRedPacketSender("微信红包-来自某好友..."))
    }

    @Test
    fun ocrHourTwinIsNotAddedAsDuplicateAndGetsCleaned() {
        val old = rec(1, "某高校", amount = 1990, time = t(2026, 12, 26, 11, 51))
        val newTwin = rec(
            2, "某高校", amount = 1990, time = t(2026, 12, 26, 1, 51),
            source = "auto-wechat-screen", ext = "auto-wechat-2",
        )
        assertTrue(RecordDedupe.isOcrHourTwin(newTwin, old))
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1990,
                timeMillis = t(2026, 12, 26, 1, 51),
                title = "某高校", note = "", extId = "auto-wechat-screen-twin", timeLabel = "01:51",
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
            rec(5, "某高校", amount = 400, time = time, note = "微信支付", ext = "auto-pay-wechat-5"),
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 400, timeMillis = time,
                title = "某高校", note = "", extId = "auto-wechat-screen-5", timeLabel = "08:43",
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
        assertTrue(plan.merchantFixes.any { it.id == 5L && it.merchant == "某高校" })
    }
}
