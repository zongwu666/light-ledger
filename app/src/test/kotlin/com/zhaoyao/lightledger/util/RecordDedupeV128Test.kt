package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.28：修复「合并账单 / 重复导入后同一笔微信、支付宝交易出现两条且旧清理清不掉」。
 * 根因：同一交易单号第二行被 uniqueExt 加了 `#2`，旧去重只给普通行生成 e1 键、给 `#2` 行生成 e2 键，
 * 两者对不上；同时旧 v1.24 清理标记只跑一次，之后新产生的重复永远不会再清。
 */
class RecordDedupeV128Test {

    private val base = 1_798_180_000_000L

    private fun rec(
        id: Long = 0L,
        amount: Long = 900L,
        time: Long = base,
        merchant: String = "陕西科技大学",
        note: String = "一卡通",
        source: String = "wechat",
        extId: String = "",
        type: Int = TYPE_EXPENSE,
    ) = TxRecord(
        id = id, type = type, amountCents = amount, categoryId = 1L,
        note = note, merchant = merchant, timeMillis = time, source = source, extId = extId,
    )

    @Test
    fun wechatBaseAndNumberedCopyOfSamePaymentAreDuplicates() {
        // 截图里「陕西科技大学 · 一卡通 ¥9.00」成对重复：一份原单号、一份合并回读后的 #2 副本
        val original = rec(id = 1, source = "wechat", extId = "420000202612220001")
        val numbered = rec(id = 2, source = "wechat", extId = "420000202612220001#2")
        assertTrue(RecordDedupe.Deduper(listOf(original)).isDuplicate(numbered))
        assertTrue(RecordDedupe.Deduper(listOf(numbered)).isDuplicate(original))
        assertTrue(RecordDedupe.isImportDuplicate(original, numbered))
        assertTrue(RecordDedupe.isCleanupFuzzyDuplicate(original, numbered))
        // 保留不带 #2 的原始单号行，删除副本
        assertEquals(listOf(2L), RecordDedupe.findDuplicatesToRemove(listOf(original, numbered)))
    }

    @Test
    fun alipayBaseAndNumberedCopyOfSamePaymentAreDuplicates() {
        val original = rec(id = 10, amount = 1350L, source = "alipay", extId = "2026122222001412345678")
        val numbered = rec(id = 11, amount = 1350L, source = "alipay", extId = "2026122222001412345678#2")
        assertTrue(RecordDedupe.Deduper(listOf(original)).isDuplicate(numbered))
        assertEquals(listOf(11L), RecordDedupe.findDuplicatesToRemove(listOf(original, numbered)))
    }

    @Test
    fun numberedCopyWithDifferentSuffixStillDedupesForPaymentBills() {
        // 同一笔被重复合并出 #2 / #3 时也要一次清干净（旧逻辑 #2、#3 各自生成不同强键也可能漏）
        val r1 = rec(id = 1, source = "wechat", extId = "WX999")
        val r2 = rec(id = 2, source = "wechat", extId = "WX999#2")
        val r3 = rec(id = 3, source = "wechat", extId = "WX999#3")
        assertEquals(setOf(2L, 3L), RecordDedupe.findDuplicatesToRemove(listOf(r1, r2, r3)).toSet())
    }

    @Test
    fun paymentSameBaseButDifferentAmountOrTypeIsNotMerged() {
        // 防止过拟合：同单号但金额不同（如部分退款/拆单）或收支方向不同（退款）不能合并
        val expense = rec(id = 1, amount = 900L, source = "wechat", extId = "WX1")
        val differentAmount = rec(id = 2, amount = 1000L, source = "wechat", extId = "WX1")
        val refund = rec(id = 3, amount = 900L, type = TYPE_INCOME, source = "wechat", extId = "WX1")
        assertFalse(RecordDedupe.isImportDuplicate(expense, differentAmount))
        assertFalse(RecordDedupe.isImportDuplicate(expense, refund))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(expense, differentAmount, refund)).isEmpty())
    }

    @Test
    fun shoppingOrderNumberedRowsAreStillKept() {
        // 淘宝/京东/拼多多同一订单多商品行（O1 / O1#2）即使同价同时间也不能被误删
        val first = rec(id = 1, source = "taobao", extId = "O1")
        val second = rec(id = 2, source = "taobao", extId = "O1#2")
        assertFalse(RecordDedupe.Deduper(listOf(first)).isDuplicate(second))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(first, second)).isEmpty())
        // 同订单行真正重复导入（#2 行与已有 #2 行）仍按强键判重
        val again = rec(id = 3, source = "taobao", extId = "O1#2")
        assertTrue(RecordDedupe.Deduper(listOf(first, second)).isDuplicate(again))
    }

    @Test
    fun differentRealWechatTransactionNumbersSameSecondAreStillKept() {
        // v1.24 的安全边界不能回退：不同真实交易单号 = 两笔真实消费
        val a = rec(id = 1, source = "wechat", extId = "420000202612220001")
        val b = rec(id = 2, source = "wechat", extId = "420000202612220002")
        assertFalse(RecordDedupe.isImportDuplicate(a, b))
        assertFalse(RecordDedupe.isCleanupFuzzyDuplicate(a, b))
        assertTrue(RecordDedupe.findDuplicatesToRemove(listOf(a, b)).isEmpty())
    }
}