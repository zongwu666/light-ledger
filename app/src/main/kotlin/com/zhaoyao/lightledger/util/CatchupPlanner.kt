package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TxRecord

data class CatchupPlan(
    val newRecords: List<TxRecord>,
    val parsedCount: Int,
    val duplicateCount: Int,
    val invalidCount: Int,
)

/**
 * v1.35：把无障碍从微信 / 支付宝账单列表读到的 [ParsedBill] 与账本现有流水比对，
 * 只挑出「账本里没有的」交给仓库写入。去重完全复用 [RecordDedupe.Deduper]，与导入 / 自动记账同一口径。
 */
object CatchupPlanner {

    fun plan(
        parsed: List<ParsedBill>,
        existing: List<TxRecord>,
        sourceKey: String,
        now: Long,
        categoryIdFor: (merchant: String, note: String, type: Int) -> Long,
    ): CatchupPlan {
        if (parsed.isEmpty()) return CatchupPlan(emptyList(), 0, 0, 0)
        val deduper = RecordDedupe.Deduper(existing)
        val out = ArrayList<TxRecord>()
        var duplicate = 0
        var invalid = 0
        val source = "auto-$sourceKey-screen"
        val fallbackMerchant = when (sourceKey) {
            "wechat" -> "微信支付"
            "alipay" -> "支付宝"
            else -> "账单"
        }
        for (b in parsed) {
            if (b.amountCents <= 0L || b.amountCents > 9_999_999_999L) {
                invalid++
                continue
            }
            // 屏幕解析出的时间不应显著晚于现在（避免日期解析出错写成未来账）
            if (b.timeMillis > now + 24 * 3600_000L) {
                invalid++
                continue
            }
            val merchant = b.title.trim().ifBlank { fallbackMerchant }.take(40)
            val note = b.note.trim().take(80)
            val catId = categoryIdFor(merchant, note, b.type)
            if (catId <= 0L) {
                invalid++
                continue
            }
            val rec = TxRecord(
                type = b.type,
                amountCents = b.amountCents,
                categoryId = catId,
                note = note,
                merchant = merchant,
                timeMillis = b.timeMillis,
                source = source,
                extId = b.extId,
            )
            if (deduper.isDuplicate(rec)) {
                duplicate++
                continue
            }
            deduper.add(rec)
            out.add(rec)
        }
        return CatchupPlan(out, parsed.size, duplicate, invalid)
    }
}