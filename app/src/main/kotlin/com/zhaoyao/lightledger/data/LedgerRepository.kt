package com.zhaoyao.lightledger.data

import android.content.ContentValues
import android.content.Context
import com.zhaoyao.lightledger.util.AutoCategory
import com.zhaoyao.lightledger.util.CryptoBox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class LedgerRepository(context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDb(appContext)
    private val settingsPrefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _records = MutableStateFlow<List<TxRecord>>(emptyList())
    val records: StateFlow<List<TxRecord>> = _records.asStateFlow()

    private val _categories = MutableStateFlow<List<Category>>(emptyList())
    val categories: StateFlow<List<Category>> = _categories.asStateFlow()

    private val _templates = MutableStateFlow<List<Template>>(emptyList())
    val templates: StateFlow<List<Template>> = _templates.asStateFlow()

    private val _budgets = MutableStateFlow<Map<String, Long>>(emptyMap())
    val budgets: StateFlow<Map<String, Long>> = _budgets.asStateFlow()

    init {
        migrateSensitiveFields()
        reload()
    }

    /**
     * v1.7 字段级加密迁移：把 v1.6 及以前以明文存储的 note / merchant / 模板备注一次性加密成 enc1: 密文。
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
                if (note.startsWith(CryptoBox.PREFIX) && merchant.startsWith(CryptoBox.PREFIX)) continue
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
                if (note.isEmpty() || note.startsWith(CryptoBox.PREFIX)) continue
                d.update("templates", ContentValues().apply { put("note", CryptoBox.encrypt(note)) }, "id=?", arrayOf(id.toString()))
            }
            settingsPrefs.edit().putBoolean("field_enc_migrated_v1", true).apply()
        } catch (_: Exception) {
            // 迁移失败不影响使用，下次启动重试
        }
    }

    /** 支付成功页 / 账单详情页识别用：账本里是否已有同金额、同类型、时间相近的一笔 */
    fun recentSimilar(amountCents: Long, type: Int, timeMillis: Long, windowMs: Long = 120_000L): Boolean =
        _records.value.any {
            it.amountCents == amountCents && it.type == type && kotlin.math.abs(it.timeMillis - timeMillis) <= windowMs
        }

    /** 自动识别选分类：优先用你以前给这个商户改过的分类（商户记忆），其次关键词猜，最后「其他」 */
    fun categoryForAuto(merchant: String, note: String, type: Int): com.zhaoyao.lightledger.data.Category? {
        val cats = _categories.value
        rememberedCategoryId(merchant, type)?.let { id ->
            cats.firstOrNull { it.id == id && it.type == type }?.let { return it }
        }
        val guess = AutoCategory.categoryNameFor("$merchant $note", type)
        return cats.firstOrNull { it.type == type && it.name == guess }
            ?: cats.firstOrNull { it.type == type && it.name == "其他" }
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
        if (categoryId <= 0) return
        val key = merchantKey(merchant, type) ?: return
        try {
            val map = readMerchantMap()
            if (map.optLong(key, -1L) == categoryId) return
            map.put(key, categoryId)
            if (map.length() > 200) {
                val keys = map.keys()
                while (map.length() > 200 && keys.hasNext()) {
                    val k = keys.next()
                    if (k != key) map.remove(k)
                }
            }
            settingsPrefs.edit().putString("merchant_cat_map", map.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun reload() {
        val d = db.readableDatabase
        _categories.value = d.rawQuery(
            "SELECT id,name,emoji,type,sort_order,builtin FROM categories ORDER BY type, sort_order, id", null
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Category(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4), c.getInt(5) == 1))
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

    fun addRecord(record: TxRecord): Long {
        val id = db.writableDatabase.insert("transactions", null, recordValues(record))
        if (id > 0) rememberMerchant(record.merchant, record.type, record.categoryId)
        reload()
        return id
    }

    fun updateRecord(record: TxRecord) {
        db.writableDatabase.update("transactions", recordValues(record), "id=?", arrayOf(record.id.toString()))
        rememberMerchant(record.merchant, record.type, record.categoryId)
        reload()
    }

    fun deleteRecord(id: Long) {
        db.writableDatabase.delete("transactions", "id=?", arrayOf(id.toString()))
        reload()
    }

    /** 按来源删除（内置演练页校验写入链路后，清掉 source="mock" 的演练数据，避免污染真实账本） */
    fun deleteBySource(source: String): Int {
        val n = db.writableDatabase.delete("transactions", "source=?", arrayOf(source))
        if (n > 0) {
            reload()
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

    fun addCategory(name: String, emoji: String, type: Int): Long {
        val d = db.writableDatabase
        val maxOrder = d.rawQuery("SELECT IFNULL(MAX(sort_order),0) FROM categories WHERE type=?", arrayOf(type.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val id = d.insert("categories", null, ContentValues().apply {
            put("name", name.trim())
            put("emoji", emoji.ifBlank { if (type == TYPE_INCOME) "✨" else "📦" })
            put("type", type)
            put("sort_order", maxOrder + 1)
            put("builtin", 0)
        })
        reload()
        return id
    }

    fun renameCategory(id: Long, name: String) {
        db.writableDatabase.update("categories", ContentValues().apply { put("name", name.trim()) }, "id=?", arrayOf(id.toString()))
        reload()
    }

    fun deleteCategory(id: Long) {
        val category = _categories.value.firstOrNull { it.id == id } ?: return
        val fallback: Long = _categories.value
            .firstOrNull { it.type == category.type && it.name == "其他" && it.id != id }?.id
            ?: addCategory("其他", if (category.type == TYPE_INCOME) "✨" else "📦", category.type)
        if (fallback != id) {
            val values = ContentValues().apply { put("category_id", fallback) }
            db.writableDatabase.update("transactions", values, "category_id=?", arrayOf(id.toString()))
            db.writableDatabase.update("templates", values, "category_id=?", arrayOf(id.toString()))
        }
        db.writableDatabase.delete("categories", "id=?", arrayOf(id.toString()))
        reload()
    }

    fun addTemplate(name: String, type: Int, amountCents: Long, categoryId: Long, note: String): Long {
        val id = db.writableDatabase.insert("templates", null, ContentValues().apply {
            put("name", name.trim())
            put("type", type)
            put("amount_cents", amountCents)
            put("category_id", categoryId)
            put("note", CryptoBox.encrypt(note))
        })
        reload()
        return id
    }

    fun deleteTemplate(id: Long) {
        db.writableDatabase.delete("templates", "id=?", arrayOf(id.toString()))
        reload()
    }

    fun setBudget(month: String, amountCents: Long) {
        if (amountCents <= 0) {
            db.writableDatabase.delete("budgets", "month=?", arrayOf(month))
        } else {
            db.writableDatabase.insertWithOnConflict("budgets", null, ContentValues().apply {
                put("month", month)
                put("amount_cents", amountCents)
            }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        }
        reload()
    }

    /** 批量导入（账单文件/备份恢复），返回 Pair(成功写入, 跳过重复) */
    fun addRecordsBulk(incoming: List<TxRecord>): Pair<Int, Int> {
        val existingExt = _records.value.map { it.extId }.filter { it.isNotBlank() }.toHashSet()
        val existingKeys = _records.value.map { Triple(it.timeMillis, it.amountCents, it.type) }.toHashSet()
        val d = db.writableDatabase
        var inserted = 0
        var skipped = 0
        d.beginTransaction()
        try {
            for (r in incoming) {
                val duplicate =
                    (r.extId.isNotBlank() && existingExt.contains(r.extId)) ||
                        Triple(r.timeMillis, r.amountCents, r.type) in existingKeys
                if (duplicate) {
                    skipped++
                    continue
                }
                d.insert("transactions", null, recordValues(r))
                rememberMerchant(r.merchant, r.type, r.categoryId)
                if (r.extId.isNotBlank()) existingExt.add(r.extId)
                existingKeys.add(Triple(r.timeMillis, r.amountCents, r.type))
                inserted++
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        reload()
        return inserted to skipped
    }

    fun exportJson(): String {
        val root = JSONObject()
        root.put("app", "lightledger")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("categories", JSONArray().apply {
            for (c in _categories.value) put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("emoji", c.emoji); put("type", c.type)
                put("sortOrder", c.sortOrder); put("builtin", c.builtin)
            })
        })
        root.put("templates", JSONArray().apply {
            for (t in _templates.value) put(JSONObject().apply {
                put("name", t.name); put("type", t.type); put("amountCents", t.amountCents)
                put("categoryId", t.categoryId); put("note", t.note)
            })
        })
        root.put("transactions", JSONArray().apply {
            for (r in _records.value) put(JSONObject().apply {
                put("type", r.type); put("amountCents", r.amountCents); put("categoryId", r.categoryId)
                put("note", r.note); put("merchant", r.merchant); put("timeMillis", r.timeMillis)
                put("source", r.source); put("extId", r.extId)
            })
        })
        root.put("budgets", JSONObject().apply { for ((m, v) in _budgets.value) put(m, v) })
        return root.toString(2)
    }

    /** 恢复备份，返回 Pair(恢复的流水数, 跳过的重复数) */
    fun importJson(text: String): Pair<Int, Int> {
        val root = JSONObject(text)
        val d = db.writableDatabase

        // 分类：按 名称+类型 对齐，缺的补上
        val catIdByName = HashMap<String, Long>()
        for (c in _categories.value) catIdByName["${c.type}:${c.name}"] = c.id
        val catArray = root.optJSONArray("categories") ?: JSONArray()
        for (i in 0 until catArray.length()) {
            val o = catArray.getJSONObject(i)
            val key = "${o.optInt("type")}:${o.optString("name")}"
            if (!catIdByName.containsKey(key)) {
                val id = d.insert("categories", null, ContentValues().apply {
                    put("name", o.optString("name")); put("emoji", o.optString("emoji", "📦"))
                    put("type", o.optInt("type")); put("sort_order", o.optInt("sortOrder", 99)); put("builtin", 1)
                })
                catIdByName[key] = id
            }
        }

        // 模板
        val tplArray = root.optJSONArray("templates") ?: JSONArray()
        for (i in 0 until tplArray.length()) {
            val o = tplArray.getJSONObject(i)
            d.insert("templates", null, ContentValues().apply {
                put("name", o.optString("name")); put("type", o.optInt("type"))
                put("amount_cents", o.optLong("amountCents")); put("category_id", o.optLong("categoryId"))
                put("note", CryptoBox.encrypt(o.optString("note")))
            })
        }

        // 预算
        val budgetObj = root.optJSONObject("budgets")
        if (budgetObj != null) {
            for (key in budgetObj.keys()) {
                d.insertWithOnConflict("budgets", null, ContentValues().apply {
                    put("month", key); put("amount_cents", budgetObj.optLong(key))
                }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            }
        }

        // 流水（复用去重逻辑）
        val txArray = root.optJSONArray("transactions") ?: JSONArray()
        val incoming = ArrayList<TxRecord>()
        for (i in 0 until txArray.length()) {
            val o = txArray.getJSONObject(i)
            incoming.add(
                TxRecord(
                    type = o.optInt("type"), amountCents = o.optLong("amountCents"),
                    categoryId = o.optLong("categoryId"), note = o.optString("note"),
                    merchant = o.optString("merchant"), timeMillis = o.optLong("timeMillis"),
                    source = o.optString("source", "manual"), extId = o.optString("extId"),
                )
            )
        }
        return addRecordsBulk(incoming)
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