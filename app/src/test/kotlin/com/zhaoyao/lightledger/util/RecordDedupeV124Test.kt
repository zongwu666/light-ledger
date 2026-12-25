package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.24：同一秒同金额但交易单号不同的真实消费不再被误当重复删除；自动记账跨商户同金额不再误拦 */
class RecordDedupeV124Test {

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

    @Test
    fun twoRealBillsSameSecondSameAmountWithDifferentExtIdsAreBothKept() {
        // 同一秒买了两份同价商品 / 同一秒提交两笔同价订单：交易单号不同就是两笔真实消费
        val a = rec(id = 1, source = "wechat", extId = "420000202612220001")
        val b = rec(id = 2, source = "wechat", extId = "420000202612220002")
        assertFalse(RecordDedupe.isImportDuplicate(a, b))
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(a, b))
        assertFalse(RecordDedupe.Deduper(listOf(a)).isDuplicate(b))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(a, b)).isEmpty())
    }

    @Test
    fun sameRealExtAndSameTimestampIsStillDeduped() {
        val a = rec(id = 1, source = "wechat", extId = "420000202612220001")
        val b = rec(id = 2, source = "wechat", extId = "420000202612220001")
        assertTrue(RecordDedupe.Deduper(listOf(a)).isDuplicate(b))
        assertEquals(listOf(1L), RecordDedupe.findDuplicatesToRemove(listOf(a, b)))
    }

    @Test
    fun genuineBillAndBlankExtRecordAtSameTimestampAreDeduped() {
        val withExt = rec(id = 1, source = "wechat", extId = "420000202612220001")
        val blankExt = rec(id = 2, source = "wechat", extId = "")
        assertTrue(RecordDedupe.Deduper(listOf(withExt)).isDuplicate(blankExt))
    }

    @Test
    fun sameOrderNumberedAndBaseRowsSameTimeAndAmountAreBothKept() {
        val first = rec(id = 1, source = "taobao", extId = "O1", amount = 900)
        val second = rec(id = 2, source = "taobao", extId = "O1#2", amount = 900)
        assertFalse(RecordDedupe.Deduper(listOf(first)).isDuplicate(second))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(first, second)).isEmpty())
    }

    @Test
    fun twoAutoRecordsDifferentMerchantsWithinTwoMinutesAreBothKept() {
        val a = rec(id = 1, time = base, merchant = "陕西科技大学", source = "wechat", extId = "auto-pay-wechat-aaa")
        val b = rec(id = 2, time = base + 40_000L, merchant = "蜜雪冰城", source = "wechat", extId = "auto-pay-wechat-bbb")
        assertFalse(RecordDedupe.isImportDuplicate(a, b))
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(a, b))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(a, b)).isEmpty())
    }

    @Test
    fun twoAutoRecordsDifferentLabelsWithinFifteenSecondsAreSamePayment() {
        // 同一笔付款：无障碍支付成功页记的是店名，通知记的是「微信支付」，几秒内触发 → 仍应合并
        val page = rec(id = 1, time = base, merchant = "陕西科技大学", source = "wechat", extId = "auto-pay-wechat-aaa")
        val notify = rec(id = 2, time = base + 5_000L, merchant = "微信支付", source = "notify", extId = "notify-1798180005-900")
        assertTrue(RecordDedupe.isImportDuplicate(page, notify))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(page, notify))
        // 保留非 auto/notify 来源的支付页记录（score 更高），删除通知重复记录 id=2
        assertEquals(listOf(2L), RecordDedupe.findDuplicatesToRemove(listOf(page, notify)))
    }

    @Test
    fun twoAutoRecordsSameMerchantWithinTwoMinutesDeduped() {
        val a = rec(id = 1, time = base, merchant = "陕西科技大学", source = "wechat", extId = "auto-pay-wechat-aaa")
        val b = rec(id = 2, time = base + 70_000L, merchant = "陕西科技大学", source = "wechat", extId = "auto-pay-wechat-bbb")
        assertTrue(RecordDedupe.isImportDuplicate(a, b))
    }

    @Test
    fun autoRecordAndBillDifferentMerchantStillDedupedWithinTwoMinutes() {
        // 历史通知自动记账把商户写成「微信支付」并带 notify- 单号；自动方 + 正式账单在 2 分钟内仍按旧口径合并
        val oldAuto = rec(id = 1, time = base, merchant = "微信支付", source = "notify", extId = "notify-1798180000-900")
        val bill = rec(id = 2, time = base + 42_000L, merchant = "陕西科技大学", source = "wechat", extId = "420000202612220001")
        assertTrue(RecordDedupe.isImportDuplicate(oldAuto, bill))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(oldAuto, bill))
        assertEquals(listOf(1L), RecordDedupe.findDuplicatesToRemove(listOf(oldAuto, bill)))
    }

    @Test
    fun merchantCompatibilityHelperMatchesContainment() {
        assertTrue(RecordDedupe.merchantCompatible("陕西科技大学 一卡通", "陕西科技大学"))
        assertTrue(RecordDedupe.merchantCompatible("微信支付", "微信支付"))
        assertFalse(RecordDedupe.merchantCompatible("陕西科技大学", "蜜雪冰城"))
        assertFalse(RecordDedupe.merchantCompatible("", "蜜雪冰城"))
    }
}