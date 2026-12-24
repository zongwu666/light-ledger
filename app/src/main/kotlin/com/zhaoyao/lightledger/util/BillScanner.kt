package com.zhaoyao.lightledger.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

data class FoundBill(val name: String, val lastModified: Long, val bytes: ByteArray)

/** 只含元数据（不读文件内容），供「下载并导入」轮询新账单文件用，避免反复读大文件 */
data class BillCandidate(
    val name: String,
    val lastModified: Long,
    val size: Long,
    val docUri: Uri,
)

/** 在用户授权的文件夹（比如「下载」里的子文件夹）里递归找账单文件：微信/支付宝/京东账单、淘宝等订单导出 */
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
        return listCandidates(context, treeUri).mapNotNull { c ->
            val bytes = readBytes(context, c.docUri) ?: return@mapNotNull null
            if (bytes.isEmpty()) null else FoundBill(c.name, c.lastModified, bytes)
        }
    }

    /** 只列元数据：匹配账单文件名、大小在限制内的文件，按修改时间倒序，最多 MAX_FILES 个 */
    fun listCandidates(context: Context, treeUri: Uri): List<BillCandidate> {
        val out = ArrayList<BillCandidate>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        runCatching { collectMeta(context, treeUri, rootDocId, 0, out) }
        return out.sortedByDescending { it.lastModified }.take(MAX_FILES)
    }

    fun readBytes(context: Context, docUri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(docUri)?.use { it.readBytes() }
        }.getOrNull()
    }

    private fun collectMeta(context: Context, treeUri: Uri, parentDocId: String, depth: Int, out: MutableList<BillCandidate>) {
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
                        runCatching { collectMeta(context, treeUri, docId, depth + 1, out) }
                    }
                } else {
                    if (!matches(name) || size <= 0 || size > MAX_SIZE) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    out.add(BillCandidate(name, lastMod, size, docUri))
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