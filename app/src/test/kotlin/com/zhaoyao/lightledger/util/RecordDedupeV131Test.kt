package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.31：收窄自动记账 2 分钟模糊合并 & 保护同店同价的不同商品行，避免误删真实消费 */
class RecordDedupeV131Test {

    private val base = 1_798_180_000_000L

    private fun rec(
        id: Long = 0L,
        amount: Long = 900L,
        time: Long = base,
        merchant: String = "陕西科技大学",
        note: String = "一卡通",
        source: String = "wechat",
        extId: String = "",
    ) = TxRecord(
        id = id, type = TYPE_EXPENSE, amountCents = amount, categoryId = 1L,
        note = note, merchant = merchant, timeMillis = time, source = source, extId = extId,
    )

    @Test
    fun autoAndBillWithClearlyDifferentShopsWithinTwoMinutesAreKept() {
        // 自动记的是第一食堂，正式账单是同价但另一家店、相差 42 秒 → 不能合并删除
        val auto = rec(id = 1, time = base, merchant = "第一食堂", source = "wechat", extId = "auto-pay-wechat-aaa")
        val bill = rec(id = 2, time = base + 42_000L, merchant = "蜜雪冰城", source = "wechat", extId = "420000202612220001")
        assertFalse(RecordDedupe.isImportDuplicate(auto, bill))
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(auto, bill))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(auto, bill)).isEmpty())
    }

    @Test
    fun autoGenericPlatformMerchantStillDedupesWithRealBillWithinTwoMinutes() {
        val auto = rec(id = 1, time = base, merchant = "微信支付", source = "notify", extId = "notify-1-900")
        val bill = rec(id = 2, time = base + 80_000L, merchant = "第一食堂", source = "wechat", extId = "420000202612220002")
        assertTrue(RecordDedupe.isImportDuplicate(auto, bill))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(auto, bill))
        assertEquals(listOf(1L), RecordDedupe.findDuplicatesToRemove(listOf(auto, bill)))
    }

    @Test
    fun autoAndBillSameMerchantStillDedupesBeyondFifteenSeconds() {
        val auto = rec(id = 1, time = base, merchant = "蜜雪冰城 西安店", source = "wechat", extId = "auto-pay-wechat-bbb")
        val bill = rec(id = 2, time = base + 80_000L, merchant = "蜜雪冰城", source = "wechat", extId = "420000202612220003")
        assertTrue(RecordDedupe.isImportDuplicate(auto, bill))
    }

    @Test
    fun genericMerchantHelper() {
        assertTrue(RecordDedupe.isGenericMerchant("微信支付"))
        assertTrue(RecordDedupe.isGenericMerchant("支付宝"))
        assertTrue(RecordDedupe.isGenericMerchant("交易提醒"))
        assertFalse(RecordDedupe.isGenericMerchant("陕西科技大学"))
        assertFalse(RecordDedupe.isGenericMerchant(""))
    }

    @Test
    fun sameShopSamePriceDifferentGoodsWithoutExtAreNotSwallowed() {
        // 同一订单里两件同价商品（去掉交易单号后）备注不同 → 导入与启动清理都不能吞掉一件
        val a = rec(id = 1, amount = 1000L, merchant = "某旗舰店", note = "黑色卫衣", extId = "")
        val b = rec(id = 2, amount = 1000L, merchant = "某旗舰店", note = "白色卫衣", extId = "")
        assertFalse(RecordDedupe.isImportDuplicate(a, b))
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(a, b))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(a, b)).isEmpty())
        // 同一订单里两件同价商品时间完全相同且都没单号，也不能因“同一毫秒”无条件删除
        val c = rec(id = 3, amount = 1000L, merchant = "某旗舰店", note = "黑色卫衣", extId = "")
        val d = rec(id = 4, amount = 1000L, merchant = "某旗舰店", note = "白色卫衣", extId = "")
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(c, d))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(c, d)).isEmpty())
    }

    @Test
    fun blankExtOverlappingBillsWithSameShopAndNoteStillDeduped() {
        val a = rec(id = 1, amount = 1000L, merchant = "某旗舰店", note = "黑色卫衣", extId = "")
        val b = rec(id = 2, time = base + 30_000L, amount = 1000L, merchant = "某旗舰店", note = "黑色卫衣", extId = "")
        assertTrue(RecordDedupe.isImportDuplicate(a, b))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(a, b))
    }

    @Test
    fun oneSidedExtFuzzyMatchStillWorksByNote() {
        // 手动记「学校食堂 · 午饭」 vs 正式账单商品说明「午饭」
        val manual = rec(id = 1, time = base, merchant = "学校食堂", note = "午饭", source = "manual", extId = "")
        val bill = rec(id = 2, time = base + 35_000L, merchant = "校园卡中心", note = "午饭", source = "wechat", extId = "WX-REAL")
        assertTrue(RecordDedupe.isImportDuplicate(manual, bill))
        assertFalse(RecordDedupe.isImportDuplicate(
            rec(id = 3, time = base, merchant = "学校食堂", note = "午饭", source = "manual", extId = ""),
            rec(id = 4, time = base + 35_000L, merchant = "校园卡中心", note = "打印", source = "wechat", extId = "WX-REAL2"),
        ))
    }
}