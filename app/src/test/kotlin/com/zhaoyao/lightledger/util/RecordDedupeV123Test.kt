package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.23：分年度导入重复 / 自动记账与账单重复去重规则测试 */
class RecordDedupeV123Test {

    private val base = 1_798_180_000_000L

    private fun rec(
        id: Long = 0L,
        amount: Long = 900L,
        time: Long = base,
        merchant: String = "陕西科技大学",
        note: String = "一卡通",
        source: String = "alipay",
        extId: String = "",
        type: Int = TYPE_EXPENSE,
    ) = TxRecord(
        id = id, type = type, amountCents = amount, categoryId = 1L,
        note = note, merchant = merchant, timeMillis = time, source = source, extId = extId,
    )

    private fun deduper(vararg existing: TxRecord) = RecordDedupe.Deduper(existing.toList())

    @Test
    fun notificationAutoRecordThenImportedBillIsDeduped() {
        val auto = rec(id = 1, time = base, source = "notify", extId = "notify-1798180000-900")
        val bill = rec(id = 2, time = base + 17_000L, source = "alipay", extId = "2026122222001412345678")
        assertTrue(deduper(auto).isDuplicate(bill))
        assertTrue(deduper(bill).isDuplicate(auto))
    }

    @Test
    fun accessibilityPayPageAutoRecordDedupesAgainstBillEvenBothHaveExtIds() {
        // 无障碍支付成功页自动记的 extId 是 auto-pay-…，时间是分钟精度；账单交易单号完全不同、秒数也不同
        val auto = rec(id = 1, time = base, source = "wechat", extId = "auto-pay-wechat-abc123")
        val bill = rec(id = 2, time = base + 42_000L, source = "wechat", extId = "420000202612220001")
        assertTrue(deduper(auto).isDuplicate(bill))
        assertTrue(deduper(bill).isDuplicate(auto))
        assertFalse(RecordDedupe.isAutoExtBase("420000202612220001"))
        assertTrue(RecordDedupe.isAutoLike(auto))
    }

    @Test
    fun accessibilityAutoRecordWithBlankExtDedupesByMerchantWithinWindow() {
        val auto = rec(id = 1, time = base, source = "wechat", extId = "")
        val bill = rec(id = 2, time = base + 58_000L, source = "wechat", extId = "420000202612220009")
        assertTrue(deduper(auto).isDuplicate(bill))
    }

    @Test
    fun sameExtIdFromDifferentYearExportsDedupesEvenWhenSecondsDiffer() {
        val first = rec(id = 1, time = base, source = "alipay", extId = "2026122222001412345678")
        val second = rec(id = 2, time = base + 31_000L, source = "alipay", extId = "2026122222001412345678")
        assertTrue(deduper(first).isDuplicate(second))
    }

    @Test
    fun extIdExcelFormulaWrapperIsNormalized() {
        val first = rec(id = 1, source = "alipay", extId = "2026122222001412345678")
        val second = rec(id = 2, time = base + 20_000L, source = "alipay", extId = "=\"2026122222001412345678\t\"")
        assertEquals("2026122222001412345678", RecordDedupe.cleanExtRaw("=\"2026122222001412345678\t\""))
        assertTrue(deduper(first).isDuplicate(second))
    }

    @Test
    fun mergedCsvRoundTripExtKeepsSamePlatformFamily() {
        // 合并账单回读时 generic shop → platform 标签「其他」→ source="merged"，和原始 "shop" 都应归 other
        val original = rec(id = 1, source = "shop", extId = "TB123456")
        val merged = rec(id = 2, source = "merged", extId = "TB123456")
        assertTrue(deduper(original).isDuplicate(merged))
    }

    @Test
    fun sameOrderWithMultipleItemRowsKeepsDistinctAmountsAndDedupesReimport() {
        val r1 = rec(time = base, amount = 1000L, source = "taobao", extId = "O1")
        val r2 = rec(time = base, amount = 2500L, source = "taobao", extId = "O1#2")
        val d = deduper(r1, r2)
        // 同订单的两个商品行金额不同，不能互相吞掉
        val again = deduper()
        assertFalse(again.isDuplicate(r1))
        again.add(r1)
        assertFalse(again.isDuplicate(r2))
        again.add(r2)
        // 第二份重叠账单再读入同样的两行 → 都应判重
        assertTrue(again.isDuplicate(r1))
        assertTrue(again.isDuplicate(r2))
        // 已有账本里加载后也能识别
        assertTrue(d.isDuplicate(r1))
        assertTrue(d.isDuplicate(r2))
    }

    @Test
    fun numberedExtFromMergedCsvStillMatchesOriginalNumberedRow() {
        val r1 = rec(time = base, amount = 1000L, source = "taobao", extId = "O1")
        val r2 = rec(time = base, amount = 2500L, source = "taobao", extId = "O1#2")
        val d = deduper(r1, r2)
        val mergedRows = listOf(
            rec(time = base, amount = 1000L, source = "taobao", extId = "O1"),
            rec(time = base, amount = 2500L, source = "taobao", extId = "O1#2"),
        )
        assertTrue(mergedRows.all { d.isDuplicate(it) })
    }

    @Test
    fun distinctRealBillsWithDifferentExtIdsAreNeverFuzzyMerged() {
        val a = rec(id = 1, time = base, source = "wechat", extId = "WX-A")
        val b = rec(id = 2, time = base + 30_000L, source = "wechat", extId = "WX-B")
        assertFalse(deduper(a).isDuplicate(b))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(a, b)).isEmpty())
    }

    @Test
    fun blankExtOverlappingYearExportsDeduped() {
        val a = rec(id = 1, time = base, source = "alipay", extId = "")
        val b = rec(id = 2, time = base + 45_000L, source = "alipay", extId = "")
        assertTrue(deduper(a).isDuplicate(b))
        // 两条优先级相同，保留后写入的 id=2，删除较旧的 id=1
        assertEquals(listOf(1L), RecordDedupe.findDuplicatesToRemove(listOf(a, b)))
    }

    @Test
    fun sameAmountDifferentMerchantsNotDedupedWhenNoExtId() {
        val a = rec(id = 1, time = base, merchant = "第一食堂", source = "alipay", extId = "")
        val b = rec(id = 2, time = base + 30_000L, merchant = "蜜雪冰城", source = "alipay", extId = "")
        assertFalse(deduper(a).isDuplicate(b))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(a, b)).isEmpty())
    }

    @Test
    fun cleanupKeepsBillRecordAndRemovesAutoDuplicate() {
        // 截图里同一笔「陕西科技大学 · 一卡通」两条：一条自动记账、一条账单导入
        val notifyAuto = rec(id = 1, time = base, source = "notify", extId = "notify-1798180000-900")
        val bill = rec(id = 2, time = base + 17_000L, source = "alipay", extId = "2026122222001412345678")
        assertEquals(listOf(1L), RecordDedupe.findDuplicatesToRemove(listOf(notifyAuto, bill)))

        // 无障碍自动记的（source=wechat、extId 为空、分钟时间） vs 微信账单原始记录
        val pageAuto = rec(id = 11, time = base, source = "wechat", extId = "")
        val wechatBill = rec(id = 12, time = base + 23_000L, source = "wechat", extId = "420000202612220001")
        assertEquals(listOf(11L), RecordDedupe.findDuplicatesToRemove(listOf(pageAuto, wechatBill)))
    }

    @Test
    fun cleanupKeepsNewestBillAmongThreeCopies() {
        val auto = rec(id = 1, time = base, source = "notify", extId = "notify-1798180000-900")
        val billOld = rec(id = 2, time = base + 20_000L, source = "alipay", extId = "2026122222001412345678")
        val billNew = rec(id = 3, time = base + 20_000L, source = "alipay", extId = "2026122222001412345678")
        val remove = RecordDedupe.findDuplicatesToRemove(listOf(auto, billOld, billNew)).toSet()
        assertEquals(setOf(1L, 2L), remove)
    }

    @Test
    fun cleanupNeverDeletesManualEntries() {
        val m1 = rec(id = 1, time = base, source = "manual", extId = "", note = "水")
        val m2 = rec(id = 2, time = base, source = "manual", extId = "", note = "水")
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(m1, m2)).isEmpty())
        // 手动记录与账单重复时，自动清重复也不碰手动那一条
        val auto = rec(id = 3, time = base + 10_000L, source = "notify", extId = "notify-1-900")
        val bill = rec(id = 4, time = base + 15_000L, source = "alipay", extId = "ALI-1")
        assertEquals(listOf(3L), RecordDedupe.findDuplicatesToRemove(listOf(m1, auto, bill)))
    }

    @Test
    fun importDedupeWithinOneBatchSkipsRepeatedEntry() {
        val d = deduper()
        val first = rec(time = base, amount = 900L, source = "alipay", extId = "A1")
        val second = rec(time = base + 12_000L, amount = 900L, source = "alipay", extId = "A1")
        assertFalse(d.isDuplicate(first))
        d.add(first)
        assertTrue(d.isDuplicate(second))
    }

    @Test
    fun manualEntryThenImportedBillSameMinuteDedupes() {
        val manual = rec(id = 1, time = base, source = "manual", extId = "", merchant = "学校食堂", note = "午饭")
        val bill = rec(id = 2, time = base + 35_000L, source = "wechat", extId = "WX-REAL", merchant = "学校食堂", note = "午饭")
        assertTrue(deduper(manual).isDuplicate(bill))
    }
}