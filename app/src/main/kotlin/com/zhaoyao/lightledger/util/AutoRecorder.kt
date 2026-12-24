package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.data.TxRecord

data class AutoRecordOutcome(
    val recorded: Boolean,
    val duplicate: Boolean,
    val recordId: Long,
    val categoryName: String,
)

/**
 * v1.18：付款完成后直接自动写入账本（不再需要用户点「记一笔」）。
 *
 * 去重规则：账本里已有同金额、同类型、时间相差 ≤ 90 秒的流水，视为同一笔付款
 * （微信 / 支付宝 / 购物 App / 通知与支付成功页可能各触发一次），静默跳过，避免重复记账。
 * 这里只写轻记自己的本地数据库，不碰付款、转账、任何系统或其他 App 设置。
 */
object AutoRecorder {
    private const val DEDUPE_WINDOW_MS = 90_000L

    @Synchronized
    fun recordIfNew(
        repo: LedgerRepository,
        prefill: QuickAddPrefill,
        sourceLabel: String,
        fallbackCategoryName: String = "其他",
    ): AutoRecordOutcome {
        val catName = repo.categories.value.firstOrNull { it.id == prefill.categoryId }?.name
            ?: fallbackCategoryName
        if (prefill.amountCents <= 0) return AutoRecordOutcome(false, false, -1L, catName)
        if (repo.recentSimilar(prefill.amountCents, prefill.type, prefill.timeMillis, DEDUPE_WINDOW_MS)) {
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
        val id = repo.addRecord(record)
        return AutoRecordOutcome(id > 0, false, id, catName)
    }
}