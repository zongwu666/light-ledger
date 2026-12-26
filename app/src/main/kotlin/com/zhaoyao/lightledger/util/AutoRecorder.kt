package com.zhaoyao.lightledger.util

import android.content.Context
import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.data.TxRecord
import kotlin.math.abs

data class AutoRecordOutcome(
    val recorded: Boolean,
    val duplicate: Boolean,
    val recordId: Long,
    val categoryName: String,
)

/**
 * v1.18：付款完成后直接自动写入账本（不再需要用户点「记一笔」）。
 *
 * 去重规则：账本里已有同金额、同类型、时间相差 ≤ 2 分钟的流水，视为同一笔付款
 * （微信 / 支付宝 / 购物 App / 通知与支付成功页可能各触发一次），静默跳过，避免重复记账。
 * 这里只写轻记自己的本地数据库，不碰付款、转账、任何系统或其他 App 设置。
 */
object AutoRecorder {
    private const val DEDUPE_WINDOW_MS = 120_000L // v1.23：与 RecordDedupe.AUTO_BILL_WINDOW_MS 对齐
    // v1.26：撤销墓碑缩短到 2 分钟（原 5 分钟），避免撤销后同店同价再买一笔被误判成旧付款而漏记
    private const val UNDO_BLOCK_MS = 120_000L
    private const val KEY_UNDONE = "auto_record_undone_v119"

    @Synchronized
    fun recordIfNew(
        repo: LedgerRepository,
        prefill: QuickAddPrefill,
        sourceLabel: String,
        fallbackCategoryName: String = "其他",
        context: Context? = null,
    ): AutoRecordOutcome {
        val catName = repo.categories.value.firstOrNull { it.id == prefill.categoryId }?.name
            ?: fallbackCategoryName
        if (prefill.amountCents <= 0) return AutoRecordOutcome(false, false, -1L, catName)
        // v1.19：用户刚在通知栏撤销过的付款，短时间内即使支付页 / 通知再次触发也不再自动写回
        if (context != null && isRecentlyUndone(context, prefill)) {
            return AutoRecordOutcome(false, true, -1L, catName)
        }
        if (repo.recentSimilar(prefill.amountCents, prefill.type, prefill.timeMillis, DEDUPE_WINDOW_MS, prefill.merchant)) {
            return AutoRecordOutcome(false, true, -1L, catName)
        }
        val record = TxRecord(
            type = prefill.type,
            amountCents = prefill.amountCents,
            categoryId = prefill.categoryId,
            note = prefill.note,
            merchant = prefill.merchant.ifBlank { sourceLabel },
            timeMillis = prefill.timeMillis,
            source = prefill.source.ifBlank { "auto" },
            extId = prefill.extId,
        )
        // v1.32：自动分类不算「用户改过的分类」，不写入商户记忆，避免下一次同平台不同店铺被锁死成第一次的分类
        val id = repo.addRecord(record, rememberCategory = false)
        return AutoRecordOutcome(id > 0, false, id, catName)
    }

    /** v1.19：记录一次「撤销自动记账」，作为防重入墓碑，避免支付页/通知重复把同一笔再加回来 */
    @Synchronized
    fun rememberUndo(context: Context, record: TxRecord) {
        try {
            val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val kept = prefs.getString(KEY_UNDONE, "").orEmpty()
                .split(';')
                .filter { it.isNotBlank() }
                .filter { entry ->
                    val parts = entry.split('|')
                    val at = parts.getOrNull(4)?.toLongOrNull() ?: 0L
                    now - at <= 24 * 3600_000L
                }
                .takeLast(19)
            val entry = listOf(
                record.amountCents.toString(),
                record.type.toString(),
                normalizeMerchant(record.merchant),
                record.timeMillis.toString(),
                now.toString(),
            ).joinToString("|")
            prefs.edit().putString(KEY_UNDONE, (kept + entry).joinToString(";")).apply()
        } catch (_: Throwable) {
        }
    }

    private fun isRecentlyUndone(context: Context, prefill: QuickAddPrefill): Boolean {
        return try {
            val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_UNDONE, "").orEmpty()
            if (raw.isBlank()) return false
            val now = System.currentTimeMillis()
            val incomingMerchant = normalizeMerchant(prefill.merchant)
            raw.split(';').any { entry ->
                val parts = entry.split('|')
                if (parts.size < 5) return@any false
                val amount = parts[0].toLongOrNull() ?: return@any false
                val type = parts[1].toIntOrNull() ?: return@any false
                val merchant = parts[2]
                val paidAt = parts[3].toLongOrNull() ?: return@any false
                val undoneAt = parts[4].toLongOrNull() ?: return@any false
                if (now - undoneAt > UNDO_BLOCK_MS) return@any false
                val sameMerchant = incomingMerchant.isBlank() || merchant.isBlank() || incomingMerchant == merchant
                amount == prefill.amountCents &&
                    type == prefill.type &&
                    sameMerchant &&
                    (abs(paidAt - prefill.timeMillis) <= UNDO_BLOCK_MS || abs(now - paidAt) <= UNDO_BLOCK_MS)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun normalizeMerchant(s: String): String =
        s.trim().lowercase().replace(Regex("\\s+"), " ")
}