package com.zhaoyao.lightledger.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

data class FoundBill(val name: String, val lastModified: Long, val bytes: ByteArray)

/** 在用户授权的文件夹（比如「下载」）里递归找账单文件：微信/支付宝/京东账单、淘宝等订单导出 */
object BillScanner {

    private val KEYWORDS = listOf(
        "微信", "wechat", "weixin", "支付宝", "alipay", "交易流水", "账单", "订单", "导出",
        "淘宝", "taobao", "天猫", "tmall", "京东", "jd", "拼多多", "pdd", "美团", "meituan", "已买到"
    )
    private val EXTS = listOf("csv", "xlsx", "zip")
    private const val MAX_SIZE = 15 * 1024 * 1024L
    private const val MAX_DEPTH = 3
    private const val MAX_FILES = 20

    fun findBills(context: Context, treeUri: Uri): List<FoundBill> {
        val out = ArrayList<FoundBill>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        collect(context, treeUri, rootDocId, 0, out)
        return out.sortedByDescending { it.lastModified }.take(MAX_FILES)
    }

    private fun collect(context: Context, treeUri: Uri, parentDocId: String, depth: Int, out: MutableList<FoundBill>) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                val lastMod = c.getLong(3)
                val size = c.getLong(4)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < MAX_DEPTH && !name.startsWith(".") && name != "Android" && name != "DCIM" && name != "Music" && name != "Movies") {
                        runCatching { collect(context, treeUri, docId, depth + 1, out) }
                    }
                } else {
                    if (!matches(name) || size <= 0 || size > MAX_SIZE) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val bytes = runCatching {
                        context.contentResolver.openInputStream(docUri)?.use { it.readBytes() }
                    }.getOrNull() ?: continue
                    if (bytes.isNotEmpty()) out.add(FoundBill(name, lastMod, bytes))
                }
            }
        }
    }

    fun matches(name: String): Boolean {
        val lower = name.lowercase()
        val ext = lower.substringAfterLast('.', "")
        if (ext !in EXTS) return false
        return KEYWORDS.any { lower.contains(it) }
    }
}