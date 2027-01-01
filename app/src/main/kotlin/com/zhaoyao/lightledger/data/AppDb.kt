package com.zhaoyao.lightledger.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class AppDb(context: Context) : SQLiteOpenHelper(context, "lightledger.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE categories (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT NOT NULL, " +
                "emoji TEXT NOT NULL, " +
                "type INTEGER NOT NULL, " +
                "sort_order INTEGER NOT NULL DEFAULT 0, " +
                "builtin INTEGER NOT NULL DEFAULT 0, " +
                "parent_id INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE transactions (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "type INTEGER NOT NULL, " +
                "amount_cents INTEGER NOT NULL, " +
                "category_id INTEGER NOT NULL, " +
                "note TEXT NOT NULL DEFAULT '', " +
                "merchant TEXT NOT NULL DEFAULT '', " +
                "time_millis INTEGER NOT NULL, " +
                "source TEXT NOT NULL DEFAULT 'manual', " +
                "ext_id TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL("CREATE INDEX idx_tx_time ON transactions(time_millis)")
        db.execSQL(
            "CREATE TABLE templates (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT NOT NULL, " +
                "type INTEGER NOT NULL, " +
                "amount_cents INTEGER NOT NULL, " +
                "category_id INTEGER NOT NULL, " +
                "note TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE budgets (" +
                "month TEXT PRIMARY KEY, " +
                "amount_cents INTEGER NOT NULL)"
        )
        seed(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE categories ADD COLUMN parent_id INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun seed(db: SQLiteDatabase) {
        val expense = listOf(
            Triple("餐饮", "🍜", 0),
            Triple("交通", "🚌", 1),
            Triple("购物", "🛍️", 2),
            Triple("娱乐", "🎮", 3),
            Triple("居住", "🏠", 4),
            Triple("医疗", "💊", 5),
            Triple("学习", "📚", 6),
            Triple("通讯", "📱", 7),
            Triple("人情", "🎁", 8),
            Triple("其他", "📦", 9),
        )
        val income = listOf(
            Triple("工资", "💰", 0),
            Triple("奖金", "🏆", 1),
            Triple("理财", "📈", 2),
            Triple("兼职", "💼", 3),
            Triple("其他", "✨", 4),
        )
        val idByName = mutableMapOf<String, Long>()
        for ((list, type) in listOf(expense to TYPE_EXPENSE, income to TYPE_INCOME)) {
            for ((name, emoji, order) in list) {
                val values = ContentValues().apply {
                    put("name", name)
                    put("emoji", emoji)
                    put("type", type)
                    put("sort_order", order)
                    put("builtin", 1)
                }
                val id = db.insert("categories", null, values)
                if (type == TYPE_EXPENSE) idByName[name] = id
            }
        }
        val templates = listOf(
            listOf("早餐", "800", "餐饮", ""),
            listOf("午餐", "1500", "餐饮", ""),
            listOf("通勤", "200", "交通", "地铁/公交"),
            listOf("奶茶", "1200", "餐饮", ""),
            listOf("超市采购", "5000", "购物", ""),
        )
        for (t in templates) {
            val values = ContentValues().apply {
                put("name", t[0])
                put("type", TYPE_EXPENSE)
                put("amount_cents", t[1].toLong())
                put("category_id", idByName[t[2]] ?: 0L)
                put("note", t[3])
            }
            db.insert("templates", null, values)
        }
    }
}