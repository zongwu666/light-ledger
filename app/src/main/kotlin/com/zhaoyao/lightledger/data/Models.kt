package com.zhaoyao.lightledger.data

const val TYPE_EXPENSE = 0
const val TYPE_INCOME = 1

data class Category(
    val id: Long = 0,
    val name: String,
    val emoji: String,
    val type: Int = TYPE_EXPENSE,
    val sortOrder: Int = 0,
    val builtin: Boolean = false,
    /** 0 表示一级分类；大于 0 表示挂在对应一级分类下的二级分类 */
    val parentId: Long = 0,
)

data class TxRecord(
    val id: Long = 0,
    val type: Int,
    val amountCents: Long,
    val categoryId: Long,
    val note: String = "",
    val merchant: String = "",
    val timeMillis: Long,
    val source: String = "manual",
    val extId: String = "",
)

data class Template(
    val id: Long = 0,
    val name: String,
    val type: Int,
    val amountCents: Long,
    val categoryId: Long,
    val note: String = "",
)