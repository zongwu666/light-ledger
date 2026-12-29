package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TxRecord

/** v1.40：补漏时核对出的旧流水商户名修正 */
data class CatchupMerchantFix(
    val id: Long,
    val merchant: String,
    val note: String? = null,
    val categoryId: Long? = null,
)

data class CatchupPlan(
    val newRecords: List<TxRecord>,
    val parsedCount: Int,
    val duplicateCount: Int,
    val invalidCount: Int,
    /** v1.40：参与商户名核对的候选笔数 */
    val merchantChecked: Int = 0,
    /** v1.40：核对后实际改名的笔数（新补记的 + 旧流水中被修正的） */
    val merchantCorrected: Int = 0,
    /** v1.40：需要对账本已有流水应用的商户名 / 备注 / 分类修正 */
    val merchantFixes: List<CatchupMerchantFix> = emptyList(),
)

/**
 * v1.35：把无障碍从微信 / 支付宝账单列表读到的 [ParsedBill] 与账本现有流水比对，
 * 只挑出「账本里没有的」交给仓库写入。去重完全复用 [RecordDedupe.Deduper]，与导入 / 自动记账同一口径。
 *
 * v1.40：补漏的同时逐笔核对商户名——
 *  - 新补记的记录：清洗乱码 / 图标 / 噪声，跳过「商户消费 / 一卡通 / 转账 / 分类标签」等伪商户，
 *    并与账本里的正式账单商户名核对，修正 OCR 错字；
 *  - 命中账本已有流水（本来会跳过）时，顺便核对已有流水的商户名：旧商户是泛化词、噪声或乱码就改成核对后的名字，
 *    并按新商户重算自动分类（不覆盖用户可能手动改过的分类；屏幕补漏来源除外）。
 */
object CatchupPlanner {

    fun plan(
        parsed: List<ParsedBill>,
        existing: List<TxRecord>,
        sourceKey: String,
        now: Long,
        categoryIdFor: (merchant: String, note: String, type: Int) -> Long,
        categoryNameOf: (Long) -> String? = { null },
    ): CatchupPlan {
        if (parsed.isEmpty()) return CatchupPlan(emptyList(), 0, 0, 0)
        val deduper = RecordDedupe.Deduper(existing)
        val known = CatchupMerchantVerifier.knownFrom(existing)
        val out = ArrayList<TxRecord>()
        val fixMap = LinkedHashMap<Long, CatchupMerchantFix>()
        var duplicate = 0
        var invalid = 0
        var merchantChecked = 0
        var merchantCorrected = 0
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
            val verified = CatchupMerchantVerifier.verify(b.title, b.note, fallbackMerchant, known)
            merchantChecked++
            val merchant = verified.merchant.trim().ifBlank { fallbackMerchant }.take(40)
            val note = verified.note.trim().take(80)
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
            val existingMatch = RecordDedupe.findImportMatch(rec, existing)
            if (existingMatch != null) {
                duplicate++
                if (existingMatch.id > 0L) {
                    val better = CatchupMerchantVerifier.betterMerchantForExisting(existingMatch.merchant, merchant, known)
                    if (better != null && better != existingMatch.merchant.trim()) {
                        val newNote = if (existingMatch.note.isBlank() && note.isNotBlank() && note != better) note else existingMatch.note
                        var newCat: Long? = null
                        val curName = categoryNameOf(existingMatch.categoryId)
                        if (curName != null) {
                            val oldGuess = AutoCategory.categoryNameForMerchant(
                                TextSanitizer.cleanField(existingMatch.merchant), existingMatch.note, existingMatch.type
                            )
                            val screenSource = RecordDedupe.screenCatchupPlatform(existingMatch.source) != null
                            // 只在分类看起来是自动猜的（等于旧商户的自动猜测 / 其他 / 旧版一卡通误分的交通）时重算，
                            // 用户手动改成别的分类（例如「购物」）就不动
                            if (curName == oldGuess || curName == "其他" || (screenSource && curName == "交通")) {
                                val guessId = categoryIdFor(better, newNote, existingMatch.type)
                                if (guessId > 0L && guessId != existingMatch.categoryId) newCat = guessId
                            }
                        }
                        val prev = fixMap[existingMatch.id]
                        if (prev == null) {
                            fixMap[existingMatch.id] = CatchupMerchantFix(
                                id = existingMatch.id,
                                merchant = better,
                                note = if (newNote != existingMatch.note) newNote.take(80) else null,
                                categoryId = newCat,
                            )
                            merchantCorrected++
                        } else if (prev.merchant != better) {
                            fixMap[existingMatch.id] = prev.copy(
                                merchant = better,
                                note = if (newNote != existingMatch.note) newNote.take(80) else prev.note,
                                categoryId = newCat ?: prev.categoryId,
                            )
                        }
                    }
                }
                continue
            }
            if (deduper.isDuplicate(rec)) {
                duplicate++
                continue
            }
            // v1.46：屏幕行只有裸时分（无日期上下文）且与前一天已有流水同金额同商户同 HH:mm 时，
            // 多半是把昨天的账误标成今天（例如粘性「今天」标题），按重复跳过，绝不复制到今天。
            val hasDateInLabel = Regex("(今天|昨天|\\d{1,2}月\\d{1,2}日|\\d{4}年|\\d{1,2}[-/.]\\d{1,2})")
                .containsMatchIn(b.timeLabel)
            if (!hasDateInLabel && RecordDedupe.hasPreviousDayExactTimeTwin(rec, existing)) {
                duplicate++
                continue
            }
            deduper.add(rec)
            out.add(rec)
            if (verified.changed) merchantCorrected++
        }
        return CatchupPlan(
            newRecords = out,
            parsedCount = parsed.size,
            duplicateCount = duplicate,
            invalidCount = invalid,
            merchantChecked = merchantChecked,
            merchantCorrected = merchantCorrected,
            merchantFixes = fixMap.values.toList(),
        )
    }
}