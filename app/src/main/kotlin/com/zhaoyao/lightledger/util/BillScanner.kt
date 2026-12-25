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
        "微信", "wechat", "weixin", "支付宝", "alipay", "交易流水", "交易明细", "交易记录", "消费记录",
        "账单", "账单流水", "支付账单", "对账", "流水", "明细", "订单", "订单导出", "导出", "export",
        "淘宝", "taobao", "天猫", "tmall", "京东", "jd", "拼多多", "pdd", "美团", "meituan", "已买到",
        "record", "bill", "order"
    )
    private val EXTS = listOf("csv", "xlsx", "zip")
    private const val MAX_SIZE = 15 * 1024 * 1024L
    private const val MAX_DEPTH = 3
    private const val MAX_FILES = 60

    fun findBills(context: Context, treeUri: Uri): List<FoundBill> {
        return listCandidates(context, treeUri).mapNotNull { c ->
            val bytes = readBytes(context, c.docUri) ?: return@mapNotNull null
            if (bytes.isEmpty()) null else FoundBill(c.name, c.lastModified, bytes)
        }
    }

    /**
     * 只列元数据：匹配账单文件名、大小在限制内的文件，按修改时间倒序，最多 MAX_FILES 个。
     * maxDepth=0 只看所选文件夹根目录，不递归子目录（v1.22 自动合并移动到根目录的文件时用）。
     */
    fun listCandidates(context: Context, treeUri: Uri, maxDepth: Int = MAX_DEPTH): List<BillCandidate> {
        val out = ArrayList<BillCandidate>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        runCatching { collectMeta(context, treeUri, rootDocId, 0, out, maxDepth) }
        return out.sortedByDescending { it.lastModified }.take(MAX_FILES)
    }

    /** v1.22：读取时也按 15MB 上限截断保护（个别文件管理器返回的大小不可靠，防止读入超大文件导致内存溢出） */
    fun readBytes(context: Context, docUri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(docUri)?.use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_SIZE) return@use null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    private fun collectMeta(context: Context, treeUri: Uri, parentDocId: String, depth: Int, out: MutableList<BillCandidate>, maxDepth: Int = MAX_DEPTH) {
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
                    if (depth < maxDepth && !name.startsWith(".") && name != "Android" && name != "DCIM" && name != "Music" && name != "Movies") {
                        runCatching { collectMeta(context, treeUri, docId, depth + 1, out, maxDepth) }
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