package com.zhaoyao.lightledger.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.zhaoyao.lightledger.util.AutoCategory
import com.zhaoyao.lightledger.util.BackupCodec
import com.zhaoyao.lightledger.util.CompatFormat
import com.zhaoyao.lightledger.util.CatchupMerchantFix
import com.zhaoyao.lightledger.util.CatchupMerchantVerifier
import com.zhaoyao.lightledger.util.CryptoBox
import com.zhaoyao.lightledger.util.ExportTx
import com.zhaoyao.lightledger.util.LedgerExporter
import com.zhaoyao.lightledger.util.MonthlyReportAssets
import com.zhaoyao.lightledger.util.MonthlyReportBuilder
import com.zhaoyao.lightledger.util.MonthlyReportData
import com.zhaoyao.lightledger.util.MonthlyReportHtml
import com.zhaoyao.lightledger.util.MonthlyReportStore
import com.zhaoyao.lightledger.util.RecordDedupe
import com.zhaoyao.lightledger.util.TextSanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LedgerRepository(context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDb(appContext)
    private val settingsPrefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val backupsDir = File(appContext.filesDir, "backups")

    private val _records = MutableStateFlow<List<TxRecord>>(emptyList())
    val records: StateFlow<List<TxRecord>> = _records.asStateFlow()

    private val _categories = MutableStateFlow<List<Category>>(emptyList())
    val categories: StateFlow<List<Category>> = _categories.asStateFlow()

    private val _templates = MutableStateFlow<List<Template>>(emptyList())
    val templates: StateFlow<List<Template>> = _templates.asStateFlow()

    private val _budgets = MutableStateFlow<Map<String, Long>>(emptyMap())
    val budgets: StateFlow<Map<String, Long>> = _budgets.asStateFlow()

    /** 首次加载 / 旧版加密迁移是否完成（v1.17：全部放到后台线程，主线程零阻塞） */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** 旧版 enc1 → enc2 迁移进度 0~100；不在迁移时为 null */
    private val _migrationProgress = MutableStateFlow<Int?>(null)
    val migrationProgress: StateFlow<Int?> = _migrationProgress.asStateFlow()

    private val initLatch = CountDownLatch(1)

    init {
        Thread({
            try {
                runCatching { migrateSensitiveFields() }
                if (CryptoBox.canUseEnvelope()) {
                    runCatching {
                        migrateLegacyFields { p -> _migrationProgress.value = p }
                    }.onFailure { Log.w("LedgerRepository", "旧版加密迁移失败，稍后重试：${it.javaClass.simpleName}") }
                }
                runCatching { recategorizeOthersV118() }
                    .onFailure { Log.w("LedgerRepository", "v1.18 旧账智能重分类失败：${it.javaClass.simpleName}") }
                // v1.39：修复历史账本里的乱码商户 / 图标脏字符，并按修复后的商户重算自动分类
                runCatching { repairTextV139() }
                    .onFailure { Log.w("LedgerRepository", "v1.39 文字修复迁移失败：${it.javaClass.simpleName}") }
                // v1.41：全账本一次性商户名体检（剥字段标签、救回被伪商户顶替的旧记录、规范屏幕补漏错字）
                runCatching { repairMerchantsV141("merchant_repair_v141_done") }
                    .onFailure { Log.w("LedgerRepository", "v1.41 商户名修复迁移失败：${it.javaClass.simpleName}") }
                // v1.49：再次体检——修正 OCR 把「转账-转给XX」认成「转账-转绘XX」等旧商户名错字，并保留转账备注
                runCatching { repairMerchantsV141("merchant_repair_v149_done") }
                    .onFailure { Log.w("LedgerRepository", "v1.49 商户名修复迁移失败：${it.javaClass.simpleName}") }
                // v1.50：自动记账/支付页/屏幕补漏里的 OCR 错字（如「示例料技大学」）按正式账单里的商户名纠正
                runCatching { repairMerchantsV141("merchant_repair_v150b_done") }
                    .onFailure { Log.w("LedgerRepository", "v1.50 商户名修复迁移失败：${it.javaClass.simpleName}") }
                // v1.51：把支付页功能入口「使用说明 / 帮助中心 / 在线客服」等伪商户名改回平台名或备注里的真实商户
                runCatching { repairMerchantsV141("merchant_repair_v151_done") }
                    .onFailure { Log.w("LedgerRepository", "v1.51 商户名修复迁移失败：${it.javaClass.simpleName}") }
                reloadInternal()
                runCatching { cleanupDuplicatesOnStartup() }
                    .onFailure { Log.w("LedgerRepository", "历史重复流水清理失败：${it.javaClass.simpleName}") }
            } catch (t: Throwable) {
                Log.w("LedgerRepository", "后台加载失败：${t.javaClass.simpleName}")
                runCatching { reloadInternal() }
            } finally {
                _migrationProgress.value = null
                _ready.value = true
                initLatch.countDown()
            }
        }, "lightledger-init").start()
    }

    /** 后台线程等待初始化/迁移完成；不要在 UI 主线程调用 */
    fun awaitReady() {
        if (initLatch.count > 0 && Thread.currentThread().name != "main") {
            try {
                initLatch.await(90, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /**
     * v1.7 字段级加密迁移：把 v1.6 及以前以明文存储的 note / merchant / 模板备注一次性加密。
     * 只有 Keystore 真正可用（探针产出密文）时才执行并落标记；否则保持明文，下次启动再试。
     */
    private fun migrateSensitiveFields() {
        if (settingsPrefs.getBoolean("field_enc_migrated_v1", false)) return
        if (!CryptoBox.isEncrypted(CryptoBox.encrypt("probe"))) return
        try {
            val d = db.writableDatabase
            val tx = ArrayList<Triple<Long, String, String>>()
            d.rawQuery("SELECT id,note,merchant FROM transactions", null).use { c ->
                while (c.moveToNext()) tx.add(Triple(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: ""))
            }
            for ((id, note, merchant) in tx) {
                if (note.isEmpty() && merchant.isEmpty()) continue
                if (CryptoBox.isEncrypted(note) && CryptoBox.isEncrypted(merchant)) continue
                val v = ContentValues().apply {
                    put("note", CryptoBox.encrypt(note))
                    put("merchant", CryptoBox.encrypt(merchant))
                }
                d.update("transactions", v, "id=?", arrayOf(id.toString()))
            }
            val tpl = ArrayList<Pair<Long, String>>()
            d.rawQuery("SELECT id,note FROM templates", null).use { c ->
                while (c.moveToNext()) tpl.add(c.getLong(0) to (c.getString(1) ?: ""))
            }
            for ((id, note) in tpl) {
                if (note.isEmpty() || CryptoBox.isEncrypted(note)) continue
                d.update("templates", ContentValues().apply { put("note", CryptoBox.encrypt(note)) }, "id=?", arrayOf(id.toString()))
            }
            settingsPrefs.edit().putBoolean("field_enc_migrated_v1", true).apply()
        } catch (_: Exception) {
            // 迁移失败不影响使用，下次启动重试
        }
    }

    /**
     * v1.17：把 legacy enc1（逐字段 Keystore 调用，非常慢）迁移成 enc2 信封加密。
     * 分批提交，任何一批失败/进程被杀都不会损坏数据；下次启动继续迁移剩下的。
     */
    private fun migrateLegacyFields(onProgress: (Int) -> Unit) {
        val d = db.writableDatabase
        val txRows = ArrayList<Triple<Long, String, String>>()
        d.rawQuery(
            "SELECT id,note,merchant FROM transactions WHERE note LIKE 'enc1:%' OR merchant LIKE 'enc1:%'",
            null,
        ).use { c ->
            while (c.moveToNext()) txRows.add(Triple(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: ""))
        }
        val tplRows = ArrayList<Pair<Long, String>>()
        d.rawQuery("SELECT id,note FROM templates WHERE note LIKE 'enc1:%'", null).use { c ->
            while (c.moveToNext()) tplRows.add(c.getLong(0) to (c.getString(1) ?: ""))
        }
        val total = txRows.size + tplRows.size
        if (total == 0) return
        onProgress(0)
        var done = 0
        val pool = Executors.newFixedThreadPool(4)
        try {
            val chunkSize = 96
            var i = 0
            while (i < txRows.size) {
                val chunk = txRows.subList(i, minOf(i + chunkSize, txRows.size))
                val tasks = chunk.map { (id, note, merchant) ->
                    Callable {
                        Triple(id, CryptoBox.reencryptLegacy(note), CryptoBox.reencryptLegacy(merchant))
                    }
                }
                val updates = pool.invokeAll(tasks).map { it.get() }
                d.beginTransaction()
                try {
                    for ((id, newNote, newMerchant) in updates) {
                        val old = chunk.first { it.first == id }
                        if (newNote == old.second && newMerchant == old.third) continue
                        val v = ContentValues().apply {
                            put("note", newNote)
                            put("merchant", newMerchant)
                        }
                        d.update("transactions", v, "id=?", arrayOf(id.toString()))
                    }
                    d.setTransactionSuccessful()
                } finally {
                    d.endTransaction()
                }
                done += chunk.size
                onProgress((done * 100 / total).coerceIn(1, 99))
                i += chunkSize
            }
            i = 0
            while (i < tplRows.size) {
                val chunk = tplRows.subList(i, minOf(i + chunkSize, tplRows.size))
                for ((id, note) in chunk) {
                    val newNote = CryptoBox.reencryptLegacy(note)
                    if (newNote != note) {
                        d.update(
                            "templates",
                            ContentValues().apply { put("note", newNote) },
                            "id=?",
                            arrayOf(id.toString()),
                        )
                    }
                }
                done += chunk.size
                onProgress((done * 100 / total).coerceIn(1, 99))
                i += chunkSize
            }
            onProgress(100)
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * v1.18 一次性重分类：只处理分类仍为「其他」的支出，按新规则（店名优先、含学校统一算餐饮）重猜。
     * 不会覆盖用户手动改过的其他分类；全部更新放在一个事务里，成功后才写标记。
     */
    private fun recategorizeOthersV118() {
        if (settingsPrefs.getBoolean("auto_category_v118b_done", false)) return
        val d = db.writableDatabase
        val cats = ArrayList<Triple<Long, String, Int>>()
        d.rawQuery("SELECT id,name,type FROM categories", null).use { c ->
            while (c.moveToNext()) cats.add(Triple(c.getLong(0), c.getString(1) ?: "", c.getInt(2)))
        }
        val expenseType = 0
        val otherIds = cats.filter { it.second == "其他" && it.third == expenseType }.map { it.first }.toSet()
        if (otherIds.isEmpty()) {
            settingsPrefs.edit().putBoolean("auto_category_v118b_done", true).apply()
            return
        }
        val nameToId = cats.filter { it.third == expenseType }.associate { it.second to it.first }
        val plan = ArrayList<Pair<Long, Long>>()
        val inClause = otherIds.joinToString(",") { it.toString() }
        d.rawQuery(
            "SELECT id,note,merchant FROM transactions WHERE type=? AND category_id IN ($inClause)",
            arrayOf(expenseType.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val note = CryptoBox.decrypt(c.getString(1) ?: "")
                val merchant = CryptoBox.decrypt(c.getString(2) ?: "")
                val guess = AutoCategory.categoryNameForMerchant(merchant, note, expenseType)
                if (guess != "其他") {
                    nameToId[guess]?.let { plan.add(id to it) }
                }
            }
        }
        // 修正上一轮「美团」把单车 / 打车误归餐饮的记录（含学校仍保持餐饮）
        val diningId = nameToId["餐饮"]
        val transportId = nameToId["交通"]
        if (diningId != null && transportId != null) {
            val ride = listOf("单车", "打车", "出行")
            val school = listOf("学校", "校园", "大学", "学院", "食堂", "饭堂")
            d.rawQuery(
                "SELECT id,merchant FROM transactions WHERE type=? AND category_id=?",
                arrayOf(expenseType.toString(), diningId.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val merchant = CryptoBox.decrypt(c.getString(1) ?: "")
                    if (school.any { merchant.contains(it, true) }) continue
                    if (ride.any { merchant.contains(it, true) }) plan.add(id to transportId)
                }
            }
        }
        if (plan.isNotEmpty()) {
            d.beginTransaction()
            try {
                for ((id, catId) in plan) {
                    d.update(
                        "transactions",
                        ContentValues().apply { put("category_id", catId) },
                        "id=?",
                        arrayOf(id.toString()),
                    )
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }
        settingsPrefs.edit().putBoolean("auto_category_v118b_done", true).apply()
    }

    /**
     * v1.39：一次性修复历史账本里的坏文字（只跑一次，打标记）：
     *  1) 还原「UTF-8 被当成 GB18030 / Latin-1 解码」产生的乱码商户名（如 绀轰緥澶у → 示例大学）；
     *  2) 去掉 OCR / 图标字体带进来的私人区字符、控制字符、零宽字符；
     *  3) 文字有改动且原分类是「其他」或恰好等于旧文字的自动分类时，按修复后的商户名重算分类；
     *  4) 定向修正：商户 / 备注含「一卡通 / 校园卡」且含学校关键词、却被分到「交通」的旧账 → 「餐饮」；
     *  5) 同步清理模板备注和「商户→分类」记忆里带乱码 / 可疑字符的键。
     * 全程单事务，失败下一轮启动重试。
     */
    private fun repairTextV139() {
        if (settingsPrefs.getBoolean("text_repair_v139_done", false)) return
        val d = db.writableDatabase
        val catName = HashMap<Long, String>()
        val catType = HashMap<Long, Int>()
        d.rawQuery("SELECT id,name,type FROM categories", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                catName[id] = c.getString(1) ?: ""
                catType[id] = c.getInt(2)
            }
        }
        val nameToId = HashMap<String, Long>()
        for ((id, name) in catName) {
            val t = catType[id] ?: 0
            nameToId["$t|$name"] = id
        }
        fun catId(type: Int, name: String): Long? = nameToId["$type|$name"]

        val plan = ArrayList<Triple<Long, ContentValues, Boolean>>()
        val rows = ArrayList<List<Any>>()
        d.rawQuery("SELECT id,type,note,merchant,category_id FROM transactions", null).use { c ->
            while (c.moveToNext()) {
                rows.add(listOf(c.getLong(0), c.getInt(1), c.getString(2) ?: "", c.getString(3) ?: "", c.getLong(4)))
            }
        }
        for (r in rows) {
            val id = r[0] as Long
            val type = r[1] as Int
            val oldNote = r[2] as String
            val oldMerchant = r[3] as String
            val oldCatId = r[4] as Long

            val note = if (CryptoBox.isEncrypted(oldNote) || oldNote.isEmpty()) CryptoBox.decrypt(oldNote) else oldNote
            val merchant = if (CryptoBox.isEncrypted(oldMerchant) || oldMerchant.isEmpty()) CryptoBox.decrypt(oldMerchant) else oldMerchant
            val fixedNote = TextSanitizer.cleanField(note)
            val fixedMerchant = TextSanitizer.cleanField(merchant)
            val textChanged = fixedNote != note || fixedMerchant != merchant

            val curName = catName[oldCatId] ?: ""
            var newCatId: Long? = null
            // 4) 定向修正：一卡通 / 校园卡 + 学校 → 餐饮（以前把「一卡通」当交通关键词误分）
            if (type == 0 && curName == "交通") {
                val combo = "$fixedMerchant $fixedNote"
                val cardLike = fixedMerchant.contains("一卡通") || fixedMerchant.contains("校园卡") ||
                    fixedNote.contains("一卡通") || fixedNote.contains("校园卡")
                if (cardLike && AutoCategory.hasSchoolKeyword(combo)) {
                    newCatId = catId(0, "餐饮")
                }
            }
            if (newCatId == null && textChanged && fixedMerchant.isNotBlank()) {
                val oldGuess = AutoCategory.categoryNameForMerchant(merchant, note, type)
                val autoManaged = curName == "其他" || curName == oldGuess
                if (autoManaged) {
                    val guess = AutoCategory.categoryNameForMerchant(fixedMerchant, fixedNote, type)
                    if (guess != curName) catId(type, guess)?.let { newCatId = it }
                }
            }
            if (textChanged || newCatId != null) {
                val cv = ContentValues()
                if (textChanged) {
                    cv.put("note", CryptoBox.encrypt(fixedNote))
                    cv.put("merchant", CryptoBox.encrypt(fixedMerchant))
                }
                if (newCatId != null && newCatId != oldCatId) cv.put("category_id", newCatId)
                if (cv.size() > 0) plan.add(Triple(id, cv, true))
            }
        }

        // 模板备注
        val tplPlan = ArrayList<Pair<Long, String>>()
        val tplRows = ArrayList<Pair<Long, String>>()
        d.rawQuery("SELECT id,note FROM templates", null).use { c ->
            while (c.moveToNext()) tplRows.add(c.getLong(0) to (c.getString(1) ?: ""))
        }
        for ((id, enc) in tplRows) {
            if (enc.isEmpty()) continue
            val note = if (CryptoBox.isEncrypted(enc)) CryptoBox.decrypt(enc) else enc
            val fixed = TextSanitizer.cleanField(note)
            if (fixed != note) tplPlan.add(id to fixed)
        }

        if (plan.isNotEmpty() || tplPlan.isNotEmpty()) {
            d.beginTransaction()
            try {
                for ((id, cv, _) in plan) d.update("transactions", cv, "id=?", arrayOf(id.toString()))
                for ((id, fixed) in tplPlan) {
                    d.update("templates", ContentValues().apply { put("note", CryptoBox.encrypt(fixed)) }, "id=?", arrayOf(id.toString()))
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }

        // 商户记忆里带乱码 / 可疑字符的键直接丢弃（下次遇到会用修好的商户名重新记）
        try {
            val map = readMerchantMap()
            val bad = ArrayList<String>()
            val keys = map.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val merchantPart = k.substringAfter('|', k)
                val repaired = TextSanitizer.cleanField(merchantPart)
                if (TextSanitizer.looksSuspicious(merchantPart) || repaired != merchantPart) bad.add(k)
            }
            if (bad.isNotEmpty()) {
                for (k in bad) map.remove(k)
                settingsPrefs.edit().putString("merchant_cat_map", map.toString()).apply()
            }
        } catch (_: Exception) {
        }

        settingsPrefs.edit().putBoolean("text_repair_v139_done", true).apply()
    }

    /**
     * v1.41：一次性的全账本商户名体检（只在升级后首启跑一次，失败下轮重试）。
     *  - 带「商户全称：」「收款方：」等字段标签 / 附带支付方式尾巴的旧商户 → 清洗；
     *  - 被「商户消费 / 一卡通 / 转账 / 餐饮美食 / 微信支付」等伪商户顶替的旧记录 → 从备注里找真商户；
     *  - 屏幕补漏来源的旧记录若商户与权威商户一字之差 → 规范写法；
     *  - 仅在分类看起来是自动猜的情况下按新商户重算分类，保留用户手动改过的分类。
     */
    private fun repairMerchantsV141(doneKey: String = "merchant_repair_v141_done") {
        if (settingsPrefs.getBoolean(doneKey, false)) return
        val d = db.writableDatabase
        val catName = HashMap<Long, String>()
        val catType = HashMap<Long, Int>()
        d.rawQuery("SELECT id,name,type FROM categories", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                catName[id] = c.getString(1) ?: ""
                catType[id] = c.getInt(2)
            }
        }
        val nameToId = HashMap<String, Long>()
        for ((id, name) in catName) nameToId["${catType[id] ?: 0}|$name"] = id

        data class RawRow(
            val id: Long, val type: Int, val amountCents: Long, val note: String, val merchant: String,
            val categoryId: Long, val timeMillis: Long, val source: String, val extId: String,
        )
        val rows = ArrayList<RawRow>()
        d.rawQuery(
            "SELECT id,type,amount_cents,note,merchant,category_id,time_millis,source,ext_id FROM transactions",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val rawNote = c.getString(3) ?: ""
                val rawMerchant = c.getString(4) ?: ""
                val note = if (rawNote.isEmpty() || CryptoBox.isEncrypted(rawNote)) CryptoBox.decrypt(rawNote) else rawNote
                val merchant = if (rawMerchant.isEmpty() || CryptoBox.isEncrypted(rawMerchant)) CryptoBox.decrypt(rawMerchant) else rawMerchant
                rows.add(
                    RawRow(
                        id = c.getLong(0), type = c.getInt(1), amountCents = c.getLong(2),
                        note = note, merchant = merchant, categoryId = c.getLong(5),
                        timeMillis = c.getLong(6), source = c.getString(7) ?: "", extId = c.getString(8) ?: "",
                    )
                )
            }
        }
        // 现有账本（清洗后）作为权威参照
        val knownRecords = rows.map { r ->
            TxRecord(
                id = r.id, type = r.type, amountCents = r.amountCents, categoryId = r.categoryId,
                note = r.note, merchant = r.merchant, timeMillis = r.timeMillis, source = r.source, extId = r.extId,
            )
        }
        val known = CatchupMerchantVerifier.knownFrom(knownRecords)
        data class PlanRow(val id: Long, val cv: ContentValues)
        val plan = ArrayList<PlanRow>()
        for ((idx, r) in rows.withIndex()) {
            val screenSource = RecordDedupe.screenCatchupPlatform(r.source) != null
            val autoOcrSource = RecordDedupe.isAutoLike(knownRecords[idx])
            val fallback = when {
                r.source.contains("alipay") -> "支付宝"
                r.source.contains("wechat") -> "微信支付"
                else -> "账单"
            }
            val repair = CatchupMerchantVerifier.repairExistingMerchant(
                rawMerchant = r.merchant,
                rawNote = r.note,
                fallbackMerchant = fallback,
                known = known,
                screenSource = screenSource || autoOcrSource,
            ) ?: continue
            val newMerchant = repair.merchant
            val newNote = repair.note ?: r.note
            if (newMerchant == r.merchant && newNote == r.note) continue
            val cv = ContentValues()
            cv.put("merchant", CryptoBox.encrypt(newMerchant))
            if (newNote != r.note) cv.put("note", CryptoBox.encrypt(newNote))

            // 只重算自动猜的分类，不覆盖用户可能手动改过的分类
            val curName = catName[r.categoryId] ?: ""
            if (curName.isNotEmpty()) {
                val oldGuess = AutoCategory.categoryNameForMerchant(r.merchant, r.note, r.type)
                val autoManaged = curName == oldGuess || curName == "其他" ||
                    (screenSource && curName == "交通" && (newMerchant.contains("一卡通") || newNote.contains("一卡通")))
                if (autoManaged) {
                    val guess = AutoCategory.categoryNameForMerchant(newMerchant, newNote, r.type)
                    val newId = nameToId["${r.type}|$guess"]
                    if (newId != null && newId != r.categoryId) cv.put("category_id", newId)
                }
            }
            plan.add(PlanRow(r.id, cv))
        }
        if (plan.isNotEmpty()) {
            d.beginTransaction()
            try {
                for (p in plan) d.update("transactions", p.cv, "id=?", arrayOf(p.id.toString()))
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }
        settingsPrefs.edit().putBoolean(doneKey, true).apply()
    }

    /**
     * 支付成功页 / 账单详情页识别用：账本里是否已有同金额、同类型、时间相近的一笔。
     * v1.24：如果两边都有商户名且明显不是同一家店，只在极短时间（20 秒内，通常是同一笔付款被不同入口触发）内判重，
     * 避免「同一家店一次买两份、或相邻两家店同价」在 2 分钟内被误跳过。
     */
    fun recentSimilar(
        amountCents: Long,
        type: Int,
        timeMillis: Long,
        windowMs: Long = 120_000L,
        merchant: String = "",
    ): Boolean {
        val probe = merchant.trim()
        return _records.value.any {
            if (it.amountCents != amountCents || it.type != type) return@any false
            val diff = kotlin.math.abs(it.timeMillis - timeMillis)
            if (diff > windowMs) return@any false
            if (probe.isBlank() || it.merchant.isBlank()) return@any true
            if (RecordDedupe.merchantCompatible(probe, it.merchant)) return@any true
            // v1.31：平台泛称（微信支付 / 支付宝 / 淘宝等）与真实店名不算不同商户
            if (RecordDedupe.isGenericMerchant(probe) || RecordDedupe.isGenericMerchant(it.merchant)) return@any true
            diff <= 20_000L
        }
    }

    /** 自动识别选分类：优先用你以前手动改过的分类（商户记忆），其次关键词猜，最后「其他」 */
    fun categoryForAuto(merchant: String, note: String, type: Int): Category? {
        val cats = _categories.value
        val guess = AutoCategory.categoryNameForMerchant(merchant, note, type)
        rememberedCategoryId(merchant, type)?.let { id ->
            cats.firstOrNull { it.id == id && it.type == type }?.let { remembered ->
                // v1.32：美团 / 饿了么这类混合平台，如果本次商品说明能明确识别出另一种分类（例如打车→交通），
                // 以本次说明为准，避免旧记忆把同一平台的外卖和打车永远锁成同一类
                val ambiguousConflict = AutoCategory.isAmbiguousPlatform(merchant) && note.isNotBlank() &&
                    guess != "其他" && guess != remembered.name
                if (!ambiguousConflict) return remembered
            }
        }
        return cats.firstOrNull { it.type == type && it.parentId == 0L && it.name == guess }
            ?: cats.firstOrNull { it.type == type && it.parentId == 0L && it.name == "其他" }
            ?: cats.firstOrNull { it.type == type && it.parentId == 0L }
            ?: cats.firstOrNull { it.type == type }
    }

    fun rememberedCategoryId(merchant: String, type: Int): Long? {
        val key = merchantKey(merchant, type) ?: return null
        return try {
            val map = readMerchantMap()
            val id = map.optLong(key, -1L)
            if (id > 0) id else null
        } catch (_: Exception) {
            null
        }
    }

    private fun merchantKey(merchant: String, type: Int): String? {
        // v1.32：微信支付 / 支付宝等泛称不能写进商户记忆（否则第一次的偶然分类会锁死之后所有通知的分类）
        if (RecordDedupe.isGenericMerchant(merchant)) return null
        val m = merchant.trim().lowercase(java.util.Locale.ROOT)
        if (m.isEmpty()) return null
        return "$type|${m.take(32)}"
    }

    private fun readMerchantMap(): JSONObject = try {
        JSONObject(settingsPrefs.getString("merchant_cat_map", "{}") ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    /** 记下「这个商户 → 这个分类」，下次自动识别同商户时直接预选 */
    private fun rememberMerchant(merchant: String, type: Int, categoryId: Long) {
        val key = merchantKey(merchant, type) ?: return
        if (categoryId <= 0) return
        mergeMerchantMemory(linkedMapOf(key to categoryId))
    }

    /** 批量写入商户记忆：只读写一次 SharedPreferences，避免几千笔导入时 O(n²) 卡顿 */
    private fun mergeMerchantMemory(adds: Map<String, Long>) {
        if (adds.isEmpty()) return
        try {
            val map = readMerchantMap()
            var lastKey: String? = null
            for ((k, v) in adds) {
                if (v <= 0) continue
                map.remove(k)
                map.put(k, v)
                lastKey = k
            }
            if (map.length() > 200) {
                val keys = map.keys()
                val toRemove = ArrayList<String>()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (toRemove.size >= map.length() - 200) break
                    if (k != lastKey) toRemove.add(k)
                }
                for (k in toRemove) map.remove(k)
            }
            settingsPrefs.edit().putString("merchant_cat_map", map.toString()).apply()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun reload() {
        awaitReady()
        reloadInternal()
    }

    private fun reloadInternal() {
        val d = db.readableDatabase
        _categories.value = d.rawQuery(
            "SELECT id,name,emoji,type,sort_order,builtin,parent_id FROM categories ORDER BY type, sort_order, id", null
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Category(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4), c.getInt(5) == 1, c.getLong(6)))
                }
            }
        }
        _records.value = d.rawQuery(
            "SELECT id,type,amount_cents,category_id,note,merchant,time_millis,source,ext_id FROM transactions ORDER BY time_millis DESC, id DESC", null
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        TxRecord(
                            id = c.getLong(0), type = c.getInt(1), amountCents = c.getLong(2), categoryId = c.getLong(3),
                            note = CryptoBox.decrypt(c.getString(4) ?: ""), merchant = CryptoBox.decrypt(c.getString(5) ?: ""),
                            timeMillis = c.getLong(6), source = c.getString(7), extId = c.getString(8),
                        )
                    )
                }
            }
        }
        _templates.value = d.rawQuery(
            "SELECT id,name,type,amount_cents,category_id,note FROM templates ORDER BY id", null
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Template(c.getLong(0), c.getString(1), c.getInt(2), c.getLong(3), c.getLong(4), CryptoBox.decrypt(c.getString(5) ?: "")))
                }
            }
        }
        _budgets.value = d.rawQuery("SELECT month,amount_cents FROM budgets", null).use { c ->
            buildMap {
                while (c.moveToNext()) put(c.getString(0), c.getLong(1))
            }
        }
        try {
            com.zhaoyao.lightledger.widget.LightLedgerWidgetProvider.refreshAll(appContext)
        } catch (_: Exception) {
            // 桌面没有放置小组件时忽略
        }
    }

    /**
     * v1.28：每次启动都做一次轻量重复流水检查（不再被 v1.23/v1.24 的一次性标记挡住）。
     * 之前旧版本清过一次就写死 done 标记：之后用户再导入重叠账单 / 合并账单回读生成的
     * 「交易单号 + #2」重复行永远不会再清，用户看到的现象就是「更新了重复账单还在」。
     * 规则本身保持保守：真实不同交易单号的消费、手动记账、同一订单不同商品行都不会被误删。
     */
    private fun cleanupDuplicatesOnStartup() {
        val removed = cleanupDuplicatesNow()
        if (removed > 0) {
            Log.i("LedgerRepository", "启动时已清理重复流水：$removed 条")
        }
    }

    /** v1.47：一键补漏完成后主动检查并清理重复流水（同日重复 + 屏幕补漏跨天复制 + 错金额副本） */
    @Synchronized
    fun cleanupDuplicatesNow(): Int = cleanupDuplicatesInternal()

    /** v1.47：按 id 删除补漏核对出的重复 / 错金额副本，返回实际删除条数 */
    @Synchronized
    fun deleteRecordsByIds(ids: List<Long>): Int {
        awaitReady()
        val valid = ids.filter { it > 0L }.distinct()
        if (valid.isEmpty()) return 0
        val d = db.writableDatabase
        var removed = 0
        d.beginTransaction()
        try {
            for (id in valid) removed += d.delete("transactions", "id=?", arrayOf(id.toString()))
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        if (removed > 0) reloadInternal()
        return removed
    }

    private fun cleanupDuplicatesInternal(): Int {
        // v1.46：除了同日重复，也清理屏幕补漏跨天误复制的「今天复制昨天」流水
        // v1.51：清理被通知监听误记入账的「昨日卡账单已出 / 本月消费汇总 / 年报」等账单汇总提醒
        val removeIds = (RecordDedupe.findStatementSummaryNotificationIds(_records.value) +
            RecordDedupe.findDuplicatesToRemove(_records.value) +
            RecordDedupe.findCrossDayScreenCopies(_records.value) +
            RecordDedupe.findOcrHourTwinDuplicatesToRemove(_records.value)).distinct()
        if (removeIds.isEmpty()) return 0
        val d = db.writableDatabase
        var removed = 0
        d.beginTransaction()
        try {
            for (id in removeIds) removed += d.delete("transactions", "id=?", arrayOf(id.toString()))
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        if (removed > 0) reloadInternal()
        return removed
    }

    @Synchronized
    fun addRecord(record: TxRecord, rememberCategory: Boolean = true): Long {
        awaitReady()
        val id = db.writableDatabase.insert("transactions", null, recordValues(record))
        if (id > 0 && rememberCategory) rememberMerchant(record.merchant, record.type, record.categoryId)
        reloadInternal()
        return id
    }

    @Synchronized
    fun updateRecord(record: TxRecord) {
        awaitReady()
        db.writableDatabase.update("transactions", recordValues(record), "id=?", arrayOf(record.id.toString()))
        rememberMerchant(record.merchant, record.type, record.categoryId)
        reloadInternal()
    }

    @Synchronized
    fun deleteRecord(id: Long) {
        awaitReady()
        db.writableDatabase.delete("transactions", "id=?", arrayOf(id.toString()))
        reloadInternal()
    }

    /** v1.19：原子删除并返回被删记录；同一 id 重复调用只有第一次返回非空，供撤销按钮做幂等 */
    @Synchronized
    fun deleteRecordAndGet(id: Long): TxRecord? {
        awaitReady()
        val rec = _records.value.firstOrNull { it.id == id } ?: return null
        val n = db.writableDatabase.delete("transactions", "id=?", arrayOf(id.toString()))
        if (n <= 0) return null
        reloadInternal()
        return rec
    }

    /**
     * v1.19：幂等恢复被删除的记录。沿用原 id 插入，并让主键冲突静默忽略；
     * 连续点多次「撤销」或重复广播都只会恢复一条，不会生成重复账单。
     */
    @Synchronized
    fun restoreRecord(record: TxRecord): Long {
        awaitReady()
        if (record.id <= 0L) return addRecord(record)
        val values = recordValues(record).apply { put("id", record.id) }
        val id = db.writableDatabase.insertWithOnConflict(
            "transactions", null, values, SQLiteDatabase.CONFLICT_IGNORE
        )
        if (id > 0) {
            // v1.32：删除记录时商户记忆并未清除，撤销恢复无需再次写入（自动记账也不应污染商户记忆）
            reloadInternal()
        }
        return id
    }

    /** 按来源删除（内置演练页校验写入链路后，清掉 source="mock" 的演练数据，避免污染真实账本） */
    @Synchronized
    fun deleteBySource(source: String): Int {
        awaitReady()
        val n = db.writableDatabase.delete("transactions", "source=?", arrayOf(source))
        if (n > 0) {
            reloadInternal()
            pruneMerchantMemory()
        }
        return n
    }

    /** 删掉演练记录后，同步清掉「只靠这些记录学到的」商户分类记忆，避免演练数据影响真实自动分类 */
    private fun pruneMerchantMemory() {
        try {
            val map = readMerchantMap()
            if (map.length() == 0) return
            val backed = _records.value.mapNotNull { merchantKey(it.merchant, it.type) }.toHashSet()
            val keys = map.keys()
            val toRemove = ArrayList<String>()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k !in backed) toRemove.add(k)
            }
            if (toRemove.isEmpty()) return
            for (k in toRemove) map.remove(k)
            settingsPrefs.edit().putString("merchant_cat_map", map.toString()).apply()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun addCategory(name: String, emoji: String, type: Int, parentId: Long = 0): Long {
        awaitReady()
        val d = db.writableDatabase
        // 只允许两级：二级分类必须挂在同类型的一级分类下
        val parent = if (parentId > 0) {
            _categories.value.firstOrNull { it.id == parentId && it.type == type && it.parentId == 0L }
        } else null
        val resolvedParentId = parent?.id ?: 0L
        val maxOrder = d.rawQuery("SELECT IFNULL(MAX(sort_order),0) FROM categories WHERE type=?", arrayOf(type.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val id = d.insert("categories", null, ContentValues().apply {
            put("name", name.trim())
            put("emoji", emoji.ifBlank { parent?.emoji ?: if (type == TYPE_INCOME) "✨" else "📦" })
            put("type", type)
            put("sort_order", maxOrder + 1)
            put("builtin", 0)
            put("parent_id", resolvedParentId)
        })
        reloadInternal()
        return id
    }

    @Synchronized
    fun renameCategory(id: Long, name: String) {
        awaitReady()
        db.writableDatabase.update("categories", ContentValues().apply { put("name", name.trim()) }, "id=?", arrayOf(id.toString()))
        reloadInternal()
    }

    @Synchronized
    fun deleteCategory(id: Long) {
        awaitReady()
        val category = _categories.value.firstOrNull { it.id == id } ?: return
        val childIds = _categories.value.filter { it.parentId == id }.map { it.id }
        val removeIds = listOf(id) + childIds
        val fallback: Long = _categories.value
            .firstOrNull { it.type == category.type && it.parentId == 0L && it.name == "其他" && it.id !in removeIds }?.id
            ?: addCategoryInternal("其他", if (category.type == TYPE_INCOME) "✨" else "📦", category.type)
        val d = db.writableDatabase
        if (fallback != id) {
            val values = ContentValues().apply { put("category_id", fallback) }
            for (cid in removeIds) {
                d.update("transactions", values, "category_id=?", arrayOf(cid.toString()))
                d.update("templates", values, "category_id=?", arrayOf(cid.toString()))
            }
        }
        d.delete("categories", "parent_id=?", arrayOf(id.toString()))
        d.delete("categories", "id=?", arrayOf(id.toString()))
        reloadInternal()
    }

    private fun addCategoryInternal(name: String, emoji: String, type: Int, parentId: Long = 0L): Long {
        val d = db.writableDatabase
        val maxOrder = d.rawQuery("SELECT IFNULL(MAX(sort_order),0) FROM categories WHERE type=?", arrayOf(type.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        return d.insert("categories", null, ContentValues().apply {
            put("name", name.trim())
            put("emoji", emoji.ifBlank { if (type == TYPE_INCOME) "✨" else "📦" })
            put("type", type)
            put("sort_order", maxOrder + 1)
            put("builtin", 0)
            put("parent_id", parentId)
        })
    }

    @Synchronized
    fun addTemplate(name: String, type: Int, amountCents: Long, categoryId: Long, note: String): Long {
        awaitReady()
        val id = db.writableDatabase.insert("templates", null, ContentValues().apply {
            put("name", name.trim())
            put("type", type)
            put("amount_cents", amountCents)
            put("category_id", categoryId)
            put("note", CryptoBox.encrypt(note))
        })
        reloadInternal()
        return id
    }

    @Synchronized
    fun deleteTemplate(id: Long) {
        awaitReady()
        db.writableDatabase.delete("templates", "id=?", arrayOf(id.toString()))
        reloadInternal()
    }

    @Synchronized
    fun setBudget(month: String, amountCents: Long) {
        awaitReady()
        if (amountCents <= 0) {
            db.writableDatabase.delete("budgets", "month=?", arrayOf(month))
        } else {
            db.writableDatabase.insertWithOnConflict("budgets", null, ContentValues().apply {
                put("month", month)
                put("amount_cents", amountCents)
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
        reloadInternal()
    }

    /**
     * v1.40：一键补漏核对商户名后，把命中的账本已有流水改成核对后的商户名（必要时补备注、重算分类）。
     * 只由补漏流程调用，返回实际更新的行数。
     */
    @Synchronized
    fun applyMerchantFixes(fixes: List<CatchupMerchantFix>): Int {
        awaitReady()
        if (fixes.isEmpty()) return 0
        val d = db.writableDatabase
        var updated = 0
        d.beginTransaction()
        try {
            for (f in fixes) {
                if (f.id <= 0L) continue
                val merchant = f.merchant.trim().take(40)
                if (merchant.isEmpty() && f.note == null && f.categoryId == null && f.amountCents == null && f.type == null) continue
                val cv = ContentValues()
                if (merchant.isNotEmpty()) cv.put("merchant", CryptoBox.encrypt(merchant))
                f.note?.trim()?.take(80)?.let { cv.put("note", CryptoBox.encrypt(it)) }
                f.categoryId?.takeIf { it > 0L }?.let { cv.put("category_id", it) }
                // v1.47：屏幕补漏旧记录金额记错（记成优惠 / 杂金额）时修正回主金额
                f.amountCents?.takeIf { it > 0L }?.let { cv.put("amount_cents", it) }
                f.type?.takeIf { it == 0 || it == 1 }?.let { cv.put("type", it) }
                if (cv.size() == 0) continue
                updated += d.update("transactions", cv, "id=?", arrayOf(f.id.toString()))
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        if (updated > 0) reloadInternal()
        return updated
    }

    /** 批量导入（账单文件/备份恢复），返回 Pair(成功写入, 跳过重复) */
    @Synchronized
    fun addRecordsBulk(incoming: List<TxRecord>): Pair<Int, Int> {
        awaitReady()
        return addRecordsBulkInternal(incoming)
    }

    private fun addRecordsBulkInternal(incoming: List<TxRecord>): Pair<Int, Int> {
        // v1.23：统一去重器。除了交易单号 / 完全相同时间，还能识别「付款时自动记的一笔 + 之后导入账单」
        // 之间相差几秒的同一笔交易，以及跨年度重叠账单里带 #2 后缀的同一单号。
        val deduper = RecordDedupe.Deduper(_records.value)
        val d = db.writableDatabase
        var inserted = 0
        var skipped = 0
        d.beginTransaction()
        try {
            for (r in incoming) {
                if (deduper.isDuplicate(r)) {
                    skipped++
                    continue
                }
                d.insert("transactions", null, recordValues(r))
                deduper.add(r)
                inserted++
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        // v1.32：批量导入的分类是自动猜测出来的，不写入商户记忆（只有用户手动记账 / 手动改分类才记）
        reloadInternal()
        return inserted to skipped
    }

    /**
     * v1.42：生成某个月的奶蛙月度总结，并把纯离线 HTML 保存到 filesDir/monthly_reports/。
     * 只读本地已解锁的 _records/_categories/_budgets，不联网；必须在后台线程调用（会 awaitReady）。
     */
    @Synchronized
    fun generateMonthlyReport(yearMonth: String, generatedAt: Long = System.currentTimeMillis()): MonthlyReportData {
        awaitReady()
        val data = MonthlyReportBuilder.build(
            yearMonth = yearMonth,
            records = _records.value,
            categories = _categories.value,
            budgets = _budgets.value,
            generatedAt = generatedAt,
        )
        val html = MonthlyReportHtml.render(data, MonthlyReportAssets.load(appContext))
        MonthlyReportStore.saveHtml(appContext, yearMonth, html)
        return data
    }

    /** 导出备份（v2）：分类带 id/name 对齐、流水/模板带分类名，跨手机恢复不会错位；可选密码加密 */
    /** v1.19：更新前自动备份当前账本（同时在本机私有目录留一份快照）；失败返回 null，不阻断更新 */
    @Synchronized
    fun exportPreUpdateBackup(): String? {
        return try {
            awaitReady()
            writeLocalSnapshot("更新前自动备份")
            buildPlainBackupJson()
        } catch (_: Throwable) {
            null
        }
    }

    fun exportJson(password: String = ""): String {
        awaitReady()
        return BackupCodec.protect(buildPlainBackupJson(), password)
    }

    /**
     * v1.38：导出成其他主流记账软件可导入的格式（钱迹 / 随手记 / 鲨鱼记账 / 通用模板）。
     * 只读当前内存中的流水与分类，不改任何数据，不需要密码。
     */
    fun exportCompat(formatKey: String): ByteArray {
        awaitReady()
        val format = CompatFormat.fromKey(formatKey)
        val catName = _categories.value.associate { it.id to it.name }
        val rows = _records.value.map { r ->
            ExportTx(
                type = r.type,
                amountCents = r.amountCents,
                categoryName = catName[r.categoryId] ?: "",
                note = r.note,
                merchant = r.merchant,
                timeMillis = r.timeMillis,
            )
        }
        return LedgerExporter.build(format, rows)
    }

    private fun buildPlainBackupJson(): String {
        val catById = _categories.value.associateBy { it.id }
        val catName = _categories.value.associate { it.id to it.name }
        fun catPath(id: Long): String {
            val c = catById[id] ?: return ""
            val parent = c.parentId.takeIf { it > 0 }?.let { catById[it] }
            return if (parent != null) "${parent.name}/${c.name}" else c.name
        }
        val root = JSONObject()
        root.put("app", "lightledger")
        root.put("version", 2)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("categories", JSONArray().apply {
            for (c in _categories.value) put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("emoji", c.emoji); put("type", c.type)
                put("sortOrder", c.sortOrder); put("builtin", c.builtin)
                put("parentId", c.parentId)
                put("parentName", catById[c.parentId]?.name ?: "")
            })
        })
        root.put("templates", JSONArray().apply {
            for (t in _templates.value) put(JSONObject().apply {
                put("name", t.name); put("type", t.type); put("amountCents", t.amountCents)
                put("categoryId", t.categoryId); put("categoryName", catName[t.categoryId] ?: "")
                put("categoryPath", catPath(t.categoryId))
                put("note", t.note)
            })
        })
        root.put("transactions", JSONArray().apply {
            for (r in _records.value) put(JSONObject().apply {
                put("type", r.type); put("amountCents", r.amountCents); put("categoryId", r.categoryId)
                put("categoryName", catName[r.categoryId] ?: "")
                put("categoryPath", catPath(r.categoryId))
                put("note", r.note); put("merchant", r.merchant); put("timeMillis", r.timeMillis)
                put("source", r.source); put("extId", r.extId)
            })
        })
        root.put("budgets", JSONObject().apply { for ((m, v) in _budgets.value) put(m, v) })
        return root.toString(2)
    }

    /**
     * 恢复备份（自动合并、去重、跨手机分类对齐），返回 Pair(恢复的流水数, 跳过的重复数)。
     * 支持明文备份、密码加密备份、以及 v1 旧格式备份。
     */
    @Synchronized
    fun importJson(text: String, password: String = ""): Pair<Int, Int> {
        awaitReady()
        val plain = BackupCodec.unprotect(text, password)
        val root = try {
            JSONObject(plain)
        } catch (_: Exception) {
            throw IllegalArgumentException("bad backup json")
        }
        if (root.optString("app") != "lightledger") throw IllegalArgumentException("not a lightledger backup")

        // 恢复前先在本机私有目录留一份快照，万一合并错了还能找回（最多保留 3 份）
        runCatching { writeLocalSnapshot("恢复前自动备份") }

        val d = db.writableDatabase
        val catById = _categories.value.associateBy { it.id }
        val catIdByKey = HashMap<String, Long>()
        val catIdByPath = HashMap<String, Long>()
        val localCatNameById = HashMap<Long, String>()
        for (c in _categories.value) {
            localCatNameById[c.id] = c.name
            val parentName = catById[c.parentId]?.name
            val path = if (c.parentId > 0 && parentName != null) "$parentName/${c.name}" else c.name
            catIdByKey["${c.type}:${c.parentId}:${c.name}"] = c.id
            if (c.parentId == 0L || !catIdByKey.containsKey("${c.type}:${c.name}")) {
                catIdByKey["${c.type}:${c.name}"] = c.id
            }
            catIdByPath["${c.type}:$path"] = c.id
        }

        // 分类：按 类型+父分类+名称 对齐，缺的补上；同时记录旧 id → 本机 id 的映射
        val oldIdMap = HashMap<Long, Long>()
        val catArray = root.optJSONArray("categories") ?: JSONArray()
        val catObjects = ArrayList<JSONObject>()
        for (i in 0 until catArray.length()) {
            val o = catArray.optJSONObject(i) ?: continue
            if (o.optString("name").trim().isNotEmpty()) catObjects.add(o)
        }
        fun importCategory(o: JSONObject, forceParentLocal: Long? = null) {
            val type = o.optInt("type")
            val name = o.optString("name").trim()
            val emoji = o.optString("emoji", if (type == TYPE_INCOME) "✨" else "📦")
            val oldId = o.optLong("id", -1L)
            val oldParentId = o.optLong("parentId", 0L)
            val parentName = o.optString("parentName").trim()
            val parentLocal = forceParentLocal ?: when {
                oldParentId <= 0L -> 0L
                oldIdMap.containsKey(oldParentId) -> oldIdMap[oldParentId]!!
                parentName.isNotEmpty() -> catIdByKey["$type:0:$parentName"] ?: 0L
                else -> 0L
            }
            val key = "$type:$parentLocal:$name"
            var localId = catIdByKey[key]
            if (localId == null) {
                localId = addCategoryInternal(name, emoji, type, parentLocal)
                catIdByKey[key] = localId
                localCatNameById[localId] = name
                if (parentLocal == 0L) {
                    // 兼容旧格式（无 parentId 的备份）按 类型+名称 查找一级分类
                    if (!catIdByKey.containsKey("$type:$name")) catIdByKey["$type:$name"] = localId
                    catIdByPath["$type:$name"] = localId
                } else {
                    val pName = parentName.ifEmpty { localCatNameById[parentLocal] ?: "" }
                    if (pName.isNotEmpty()) catIdByPath["$type:$pName/$name"] = localId
                }
            }
            if (oldId > 0) oldIdMap[oldId] = localId
        }
        // 先导入一级分类，再导入二级分类，保证父分类 id 已建立
        catObjects.filter { it.optLong("parentId", 0L) <= 0L }.forEach { importCategory(it) }
        catObjects.filter { it.optLong("parentId", 0L) > 0L }.forEach { importCategory(it) }
        fun fallbackCat(type: Int): Long =
            catIdByKey["$type:0:其他"] ?: catIdByKey["$type:其他"]
                ?: _categories.value.firstOrNull { it.type == type && it.parentId == 0L }?.id
                ?: catIdByKey.values.firstOrNull()
                ?: 0L

        fun resolveCat(oldId: Long, type: Int, name: String, path: String = ""): Long {
            if (path.isNotBlank()) catIdByPath["$type:$path"]?.let { return it }
            if (name.isNotBlank()) {
                catIdByKey["$type:0:$name"]?.let { return it }
                catIdByKey["$type:$name"]?.let { return it }
            }
            if (oldId > 0) oldIdMap[oldId]?.let { return it }
            return fallbackCat(type)
        }

        // 模板：按「名称+类型+金额+分类」去重，避免多次恢复/合并重复出现
        val existingTpl = _templates.value.map { "${it.name}|${it.type}|${it.amountCents}|${it.categoryId}" }.toHashSet()
        val tplArray = root.optJSONArray("templates") ?: JSONArray()
        for (i in 0 until tplArray.length()) {
            val o = tplArray.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            if (name.isEmpty()) continue
            val type = o.optInt("type")
            val amount = o.optLong("amountCents")
            val cat = resolveCat(o.optLong("categoryId"), type, o.optString("categoryName"), o.optString("categoryPath"))
            val sig = "$name|$type|$amount|$cat"
            if (sig in existingTpl) continue
            existingTpl.add(sig)
            d.insert("templates", null, ContentValues().apply {
                put("name", name); put("type", type)
                put("amount_cents", amount); put("category_id", cat)
                put("note", CryptoBox.encrypt(o.optString("note")))
            })
        }

        // 预算：按月份覆盖
        val budgetObj = root.optJSONObject("budgets")
        if (budgetObj != null) {
            for (key in budgetObj.keys()) {
                d.insertWithOnConflict("budgets", null, ContentValues().apply {
                    put("month", key); put("amount_cents", budgetObj.optLong(key))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }

        // 流水
        val txArray = root.optJSONArray("transactions") ?: JSONArray()
        val incoming = ArrayList<TxRecord>(txArray.length())
        for (i in 0 until txArray.length()) {
            val o = txArray.optJSONObject(i) ?: continue
            val type = o.optInt("type")
            val amount = o.optLong("amountCents")
            val time = o.optLong("timeMillis")
            // v1.24：损坏或被手工改坏的备份里可能有 0/负金额、非法收支类型或非法时间，直接跳过而不是写进账本
            if ((type != TYPE_EXPENSE && type != TYPE_INCOME) || amount <= 0L || time <= 0L) continue
            incoming.add(
                TxRecord(
                    type = type,
                    amountCents = amount,
                    categoryId = resolveCat(o.optLong("categoryId"), type, o.optString("categoryName"), o.optString("categoryPath")),
                    note = o.optString("note"),
                    merchant = o.optString("merchant"),
                    timeMillis = time,
                    source = o.optString("source", "manual").ifBlank { "manual" },
                    extId = o.optString("extId"),
                )
            )
        }
        if (incoming.isEmpty()) {
            reloadInternal()
            return 0 to 0
        }
        return addRecordsBulkInternal(incoming)
    }

    /** 在 App 私有目录（禁止系统云备份 / 换机迁移）写一份自动快照，供恢复前兜底 */
    private fun writeLocalSnapshot(prefix: String) {
        try {
            backupsDir.mkdirs()
            val file = File(backupsDir, "$prefix-${System.currentTimeMillis()}.json")
            file.writeText(buildPlainBackupJson())
            val old = backupsDir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
                ?.sortedByDescending { it.lastModified() }
                ?: return
            old.drop(3).forEach { runCatching { it.delete() } }
        } catch (_: Exception) {
        }
    }

    private fun recordValues(r: TxRecord) = ContentValues().apply {
        put("type", r.type)
        put("amount_cents", r.amountCents)
        put("category_id", r.categoryId)
        put("note", CryptoBox.encrypt(r.note))
        put("merchant", CryptoBox.encrypt(r.merchant))
        put("time_millis", r.timeMillis)
        put("source", r.source)
        put("ext_id", r.extId)
    }
}