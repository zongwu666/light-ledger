package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.49：补漏核对商户名（转账 OCR 错字「转绘」→「转给」）+ 旧记录迁移修复 */
class V149WechatSearchAndMerchantTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun t(y: Int, m: Int, d: Int, h: Int, min: Int) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private val knownEmpty = CatchupMerchantVerifier.knownFrom(emptyList())

    private fun rec(
        id: Long,
        merchant: String,
        amount: Long,
        time: Long,
        source: String = "auto-wechat-screen",
        note: String = "",
        cat: Long = 4L,
    ) = TxRecord(
        id = id, type = TYPE_EXPENSE, amountCents = amount, categoryId = cat, note = note,
        merchant = merchant, timeMillis = time, source = source, extId = "auto-wechat-$id",
    )

    @Test
    fun fixesOcrTransferTypoAndKeepsTransferNote() {
        assertEquals("郑轩航", CatchupMerchantVerifier.sanitizeCandidate("转账-转绘郑轩航"))
        assertEquals("郑轩航", CatchupMerchantVerifier.sanitizeCandidate("转账-转给郑轩航"))
        assertEquals("郑轩航", CatchupMerchantVerifier.sanitizeCandidate("转绘郑轩航"))

        val fixed = CatchupMerchantVerifier.verify("转账-转绘郑轩航", "", "微信支付", knownEmpty)
        assertEquals("郑轩航", fixed.merchant)
        assertEquals("转账", fixed.note)
        assertTrue(fixed.changed)

        val clean = CatchupMerchantVerifier.verify("转账-转给郑轩航", "", "微信支付", knownEmpty)
        assertEquals("郑轩航", clean.merchant)
        assertEquals("转账", clean.note)
        assertTrue(clean.changed)

        // 正常商户名不受影响
        val shop = CatchupMerchantVerifier.verify("陕西科技大学", "", "微信支付", knownEmpty)
        assertEquals("陕西科技大学", shop.merchant)
        assertEquals("", shop.note)
    }

    @Test
    fun repairMigrationCleansExistingTransferRecordAndPreservesHumanCategory() {
        val repair = CatchupMerchantVerifier.repairExistingMerchant(
            rawMerchant = "转账-转绘郑轩航",
            rawNote = "",
            fallbackMerchant = "微信支付",
            known = knownEmpty,
            screenSource = true,
        )
        assertEquals("郑轩航", repair?.merchant)
        assertEquals("转账", repair?.note)

        val existing = listOf(
            rec(4271, "转账-转绘郑轩航", 1200, t(2026, 12, 27, 10, 33), cat = 4L),
        )
        assertEquals(
            "郑轩航",
            CatchupMerchantVerifier.betterMerchantForExisting("转账-转绘郑轩航", "转账-转给郑轩航", knownEmpty),
        )
        val parsed = listOf(
            ParsedBill(
                type = TYPE_EXPENSE, amountCents = 1200,
                timeMillis = t(2026, 12, 27, 10, 33),
                title = "转账-转给郑轩航", note = "",
                extId = "auto-wechat-screen-4271", timeLabel = "",
            )
        )
        val plan = CatchupPlanner.plan(
            parsed = parsed,
            existing = existing,
            sourceKey = "wechat",
            now = t(2026, 12, 30, 21, 0),
            categoryIdFor = { m, n, _ -> if (m.contains("转账") || n.contains("转账")) 4L else 10L },
            categoryNameOf = { id -> if (id == 4L) "人情" else "其他" },
        )
        assertEquals(1, plan.merchantFixes.size)
        assertEquals(4271L, plan.merchantFixes[0].id)
        assertEquals("郑轩航", plan.merchantFixes[0].merchant)
        assertEquals("转账", plan.merchantFixes[0].note)
        // 原本就是「人情」，新商户 + 备注「转账」仍猜「人情」，不会把分类改坏
        assertNull(plan.merchantFixes[0].categoryId)
        assertEquals(0, plan.newRecords.size)
    }
}
