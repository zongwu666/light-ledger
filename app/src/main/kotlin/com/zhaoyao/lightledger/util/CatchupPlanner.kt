package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TxRecord

/** v1.40：补漏时核对出的旧流水商户名 / 金额修正 */
data class CatchupMerchantFix(
    val id: Long,
    val merchant: String,
    val note: String? = null,
    val categoryId: Long? = null,
    // v1.47：屏幕补漏旧记录如果记成优惠 / 杂金额，补漏再次读到主金额时顺便修正
    val amountCents: Long? = null,
    val type: Int? = null,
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
    /** v1.47：旧屏幕补漏流水里修正的错误金额笔数 */
    val amountCorrected: Int = 0,
    /** v1.47：补漏时发现应删除的重复 / 错金额屏幕流水 id（例如同一笔被优惠金额拆出的第二条） */
    val removeDuplicateIds: List<Long> = emptyList(),
    /** v1.40：需要对账本已有流水应用的商户名 / 备注 / 分类 / 金额修正 */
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
        val batchRedPacketSenders = parsed.mapNotNull { CatchupMerchantVerifier.fullRedPacketSender(it.title) }.distinct()
        val out = ArrayList<TxRecord>()
        val fixMap = LinkedHashMap<Long, CatchupMerchantFix>()
        var duplicate = 0
        var invalid = 0
        var merchantChecked = 0
        var merchantCorrected = 0
        var amountCorrected = 0
        val amountFixIds = HashSet<Long>()
        val removeIds = LinkedHashSet<Long>()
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
            val verified = CatchupMerchantVerifier.verify(
                b.title, b.note, fallbackMerchant, known, batchNames = batchRedPacketSenders,
            )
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
                    val better = CatchupMerchantVerifier.betterMerchantForExisting(
                        existingMatch.merchant, merchant, known,
                        preferParsedForAuto = RecordDedupe.isAutoLike(existingMatch),
                    )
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
                // v1.47：金额一致的同一笔已存在时，顺手清掉同一笔被优惠 / 杂金额拆出来的错金额屏幕补漏副本
                collectWrongAmountScreenSiblings(existingMatch.id, rec.amountCents, rec, existing, sourceKey, removeIds)
                continue
            }
            // v1.47：同一平台、同商户、2 分钟内已有流水，但金额不同——
            // 可能是屏幕补漏把优惠 / 子金额记成了主金额（错金额），也可能是旧屏幕补漏金额错了而这次读到主金额。
            val looseTwin = findSamePlatformSameTimeTwin(rec, existing, sourceKey)
            if (looseTwin != null) {
                duplicate++
                if (RecordDedupe.screenCatchupPlatform(looseTwin.source) != null) {
                    // 只修正屏幕补漏来源的旧记录（官方账单 / 手动记账金额更可信，绝不改）
                    if (amountFixIds.add(looseTwin.id)) {
                        mergeFix(
                            fixMap, looseTwin.id,
                            merchant = looseTwin.merchant,
                            note = null,
                            categoryId = null,
                            amountCents = rec.amountCents,
                            type = rec.type,
                        )
                        amountCorrected++
                    }
                    collectWrongAmountScreenSiblings(looseTwin.id, rec.amountCents, rec, existing, sourceKey, removeIds)
                } else {
                    collectWrongAmountScreenSiblings(looseTwin.id, rec.amountCents, rec, existing, sourceKey, removeIds)
                }
                continue
            }
            // v1.50：OCR 把 11:51 认成 01:51 时，同商户同金额同分钟会变成假的新流水；命中已有 OCR 小时孪生记录就跳过
            if (RecordDedupe.hasOcrHourTwin(rec, existing)) {
                duplicate++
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
            // 新补记的流水如果发现账本里已有同商户同时间不同金额的屏幕补漏错账，也一并清理掉
            collectWrongAmountScreenSiblings(0L, rec.amountCents, rec, existing, sourceKey, removeIds)
        }
        removeIds.removeAll(fixMap.keys)
        return CatchupPlan(
            newRecords = out,
            parsedCount = parsed.size,
            duplicateCount = duplicate,
            invalidCount = invalid,
            merchantChecked = merchantChecked,
            merchantCorrected = merchantCorrected,
            amountCorrected = amountCorrected,
            removeDuplicateIds = removeIds.toList(),
            merchantFixes = fixMap.values.toList(),
        )
    }

    private fun findSamePlatformSameTimeTwin(
        rec: TxRecord,
        existing: List<TxRecord>,
        sourceKey: String,
    ): TxRecord? = existing.firstOrNull { e ->
        e.id > 0L &&
            e.type == rec.type &&
            kotlin.math.abs(e.timeMillis - rec.timeMillis) <= RecordDedupe.AUTO_BILL_WINDOW_MS &&
            RecordDedupe.family(e.source) == sourceKey &&
            RecordDedupe.merchantCompatible(rec.merchant, e.merchant) &&
            RecordDedupe.notesCompatibleOrBlank(rec, e)
    }

    private fun collectWrongAmountScreenSiblings(
        keepId: Long,
        parsedAmountCents: Long,
        rec: TxRecord,
        existing: List<TxRecord>,
        sourceKey: String,
        out: MutableSet<Long>,
    ) {
        for (e in existing) {
            if (e.id <= 0L || e.id == keepId) continue
            if (e.amountCents == parsedAmountCents) continue
            if (e.type != rec.type) continue
            if (RecordDedupe.screenCatchupPlatform(e.source) != sourceKey) continue
            if (kotlin.math.abs(e.timeMillis - rec.timeMillis) > RecordDedupe.AUTO_BILL_WINDOW_MS) continue
            if (!RecordDedupe.merchantCompatible(rec.merchant, e.merchant)) continue
            if (!RecordDedupe.notesCompatibleOrBlank(rec, e)) continue
            out.add(e.id)
        }
    }

    private fun mergeFix(
        fixMap: MutableMap<Long, CatchupMerchantFix>,
        id: Long,
        merchant: String,
        note: String?,
        categoryId: Long?,
        amountCents: Long?,
        type: Int?,
    ) {
        val prev = fixMap[id]
        if (prev == null) {
            fixMap[id] = CatchupMerchantFix(
                id = id,
                merchant = merchant.trim().take(40),
                note = note?.trim()?.take(80),
                categoryId = categoryId,
                amountCents = amountCents,
                type = type,
            )
        } else {
            fixMap[id] = prev.copy(
                merchant = prev.merchant.ifBlank { merchant.trim().take(40) },
                note = note?.trim()?.take(80) ?: prev.note,
                categoryId = categoryId ?: prev.categoryId,
                amountCents = amountCents ?: prev.amountCents,
                type = type ?: prev.type,
            )
        }
    }
}