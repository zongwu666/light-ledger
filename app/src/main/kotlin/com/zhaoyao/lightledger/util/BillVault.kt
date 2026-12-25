package com.zhaoyao.lightledger.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MergeSummary(
    val filesMerged: Int = 0,
    val mergedRecords: Int = 0,
    val deletedFiles: Int = 0,
    val freedBytes: Long = 0L,
    val mergedWritten: Boolean = false,
    val keptFiles: List<String> = emptyList(),
    val mergedName: String = BillVault.MERGED_NAME,
)

/**
 * v1.18：把文件夹里多份（日期重复的）账单 / 订单文件合并成一份 CSV，并删除旧的源账单文件，只保留合并后的新账单。
 *
 * 安全边界：
 *  - 只处理文件名匹配账单关键词、且能被 BillImporter 成功解析出至少 1 条记录的 csv / xlsx / zip（≤15MB）；
 *  - 解析失败 / 没有记录 / 加密压缩包等文件一律保留原样，不删除；
 *  - 先把合并后的 CSV 写稳，再删除旧文件；绝不删除其他无关文件，也不读相册 / 聊天记录；
 *  - 只在轻记自己的「下载 / 轻记账单」目录或用户已授权的账单文件夹里操作。
 */
object BillVault {
    const val MERGED_NAME = "轻记合并账单.csv"
    private const val HEADER = "平台,交易时间,收支类型,金额(元),商户/店铺,商品说明,分类,交易单号"

    private data class SourceFile(
        val name: String,
        val size: Long,
        val lastModified: Long,
        val file: File? = null,
        val docUri: Uri? = null,
        val origin: String,
        val bytes: ByteArray,
        val records: List<TxRecord>,
        val existingMerged: Boolean = false,
    )

    private data class Candidate(
        val name: String,
        val size: Long,
        val lastModified: Long,
        val file: File? = null,
        val docUri: Uri? = null,
        val origin: String,
    )

    /**
     * 合并并清理旧账单。调用方负责在 IO 线程执行。
     * @return 合并摘要（同时返回合并后的去重 records，供调用方补写进账本）
     */
    fun consolidate(
        context: Context,
        treeUri: Uri?,
        categories: List<Category>,
        deleteSources: Boolean = true,
        /** v1.22：自动检测只合并目标文件夹时传 false，避免把下载目录里尚未处理的历史账单一起卷进来 */
        includeDisk: Boolean = true,
        /** 只合并这个硬盘目录（通常是「下载/轻记账单」）里的文件；null 表示全部扫描根目录 */
        diskScope: File? = null,
        /** 只合并授权文件夹根目录，不递归子目录（避免用户授权「下载」根目录时把历史子文件夹里的账单全卷进来） */
        safRootOnly: Boolean = false,
    ): Pair<MergeSummary, List<TxRecord>> {
        val diskAccess = runCatching { BillAutoDiscovery.hasAccess(context) }.getOrDefault(false)
        val candidates = ArrayList<Candidate>()
        val seenMeta = HashSet<String>()
        val mergedFileDisk = File(BillAutoDiscovery.archiveDir(), MERGED_NAME)

        if (diskAccess && includeDisk) {
            val archivePath = runCatching { mergedFileDisk.parentFile?.canonicalPath }.getOrNull()
            val scopePath = diskScope?.let { runCatching { it.canonicalPath }.getOrNull() }
            for (d in runCatching { BillAutoDiscovery.listMatching() }.getOrDefault(emptyList())) {
                val parentPath = runCatching { d.file.parentFile?.canonicalPath }.getOrNull()
                if (scopePath != null && parentPath != scopePath) continue
                val inArchive = parentPath == archivePath
                val isMerged = d.file.name == MERGED_NAME && inArchive
                // 已存在于 archiveDir 的合并账单也作为输入之一；其他同名文件不碰
                if (d.file.name == MERGED_NAME && !isMerged) continue
                val key = "${d.name}|${d.size}|${d.lastModified}"
                if (seenMeta.add(key)) candidates.add(Candidate(d.name, d.size, d.lastModified, file = d.file, origin = "disk"))
            }
        }
        if (treeUri != null) {
            // v1.24：自动检测只合并授权文件夹时，也要把「下载/轻记账单/轻记合并账单.csv」里的历史合并记录带上，
            // 否则合并结果写进授权文件夹后，旧合并账单会被删掉，里面的历史行就丢出合并文件了（账本数据库不受影响）
            if (diskAccess && !includeDisk && mergedFileDisk.isFile) {
                val len = runCatching { mergedFileDisk.length() }.getOrDefault(-1L)
                val key = "${MERGED_NAME}|$len|${mergedFileDisk.lastModified()}"
                if (len in 1..(15L * 1024 * 1024) && seenMeta.add(key)) {
                    candidates.add(
                        Candidate(MERGED_NAME, len, mergedFileDisk.lastModified(), file = mergedFileDisk, origin = "disk")
                    )
                }
            }
            val saf = runCatching {
                BillScanner.listCandidates(context, treeUri, maxDepth = if (safRootOnly) 0 else 3)
            }.getOrDefault(emptyList())
            for (c in saf) {
                val key = "${c.name}|${c.size}|${c.lastModified}"
                if (seenMeta.add(key)) candidates.add(Candidate(c.name, c.size, c.lastModified, docUri = c.docUri, origin = "saf"))
            }
        }

        val sources = ArrayList<SourceFile>()
        val kept = ArrayList<String>()
        var parsedRows = 0
        for (c in candidates) {
            val isExistingMerged = c.name == MERGED_NAME
            val bytes = try {
                if (c.origin == "disk") c.file?.let { BillAutoDiscovery.readBytes(it) }
                else c.docUri?.let { BillScanner.readBytes(context, it) }
            } catch (_: Throwable) {
                null
            }
            if (bytes == null || bytes.isEmpty()) {
                if (!isExistingMerged) kept.add(c.name)
                continue
            }
            val parsed = try {
                BillImporter.parse(c.name, bytes, categories)
            } catch (_: Throwable) {
                if (!isExistingMerged) kept.add(c.name)
                continue
            }
            if (parsed.records.isEmpty()) {
                if (!isExistingMerged) kept.add(c.name)
                continue
            }
            parsedRows += parsed.records.size
            sources.add(
                SourceFile(
                    name = c.name, size = c.size, lastModified = c.lastModified,
                    file = c.file, docUri = c.docUri, origin = c.origin,
                    bytes = bytes, records = parsed.records, existingMerged = isExistingMerged,
                )
            )
        }

        if (sources.isEmpty()) {
            return MergeSummary(keptFiles = kept) to emptyList()
        }

        // v1.23：与账本共用 RecordDedupe 去重口径（交易单号规范化 + 跨文件 #n 后缀 + 自动记账时间差 + 无单号模糊匹配）
        val deduper = RecordDedupe.Deduper()
        val uniqueRecords = ArrayList<TxRecord>()
        var dupCount = 0
        for (s in sources) {
            for (r in s.records) {
                if (deduper.isDuplicate(r)) {
                    dupCount++
                } else {
                    deduper.add(r)
                    uniqueRecords.add(r)
                }
            }
        }
        val records = uniqueRecords.sortedBy { it.timeMillis }
        val categoryNames = categories.associate { it.id to it.name }
        val csv = buildMergedCsv(records, categoryNames).toByteArray(Charsets.UTF_8)

        // 先写稳合并后的账单
        var mergedWritten = false
        var wroteToTree = false
        var mergedLocation = ""
        // 优先写进用户选择的账单文件夹；没授权或写入失败再退回「下载/轻记账单」
        if (treeUri != null) {
            mergedWritten = writeSafMerged(context, treeUri, csv)
            wroteToTree = mergedWritten
            if (mergedWritten) mergedLocation = "已授权账单文件夹/$MERGED_NAME"
        }
        if (!mergedWritten && diskAccess) {
            mergedWritten = writeDiskMerged(mergedFileDisk, csv)
            if (mergedWritten) mergedLocation = "下载/轻记账单/$MERGED_NAME"
        }
        if (!mergedWritten) {
            return MergeSummary(
                filesMerged = 0,
                mergedRecords = records.size,
                keptFiles = kept + sources.map { it.name },
            ) to records
        }

        // 合并账单写稳后再删除旧源文件；解析失败 / 无记录的文件已在 kept 里保持原样
        var deleted = 0
        var freed = 0L
        // v1.22：已成功把新合并账单写进授权文件夹时，清掉「下载/轻记账单」里旧的合并账单，避免两份合并账单长期占双份空间。
        // 如果授权文件夹本身就是「下载/轻记账单」（SAF 与磁盘是同一个文件），内容相同就保留不动。
        if (wroteToTree && diskAccess && mergedFileDisk.exists()) {
            val sameFile = runCatching {
                mergedFileDisk.length() == csv.size.toLong() && mergedFileDisk.readBytes().contentEquals(csv)
            }.getOrDefault(false)
            if (!sameFile) {
                val oldLen = mergedFileDisk.length()
                if (runCatching { mergedFileDisk.delete() }.getOrDefault(false)) freed += oldLen
            }
        }
        val notDeleted = ArrayList<String>()
        if (deleteSources) {
            for (s in sources) {
                if (s.existingMerged) continue
                if (s.name == MERGED_NAME && s.origin == "disk") continue
                val ok = try {
                    if (s.origin == "disk") s.file?.delete() == true
                    else s.docUri?.let { DocumentsContract.deleteDocument(context.contentResolver, it) } == true
                } catch (_: Throwable) {
                    false
                }
                if (ok) {
                    deleted++
                    freed += s.size
                } else {
                    notDeleted.add(s.name)
                }
            }
        }
        val summary = MergeSummary(
            filesMerged = sources.count { !it.existingMerged },
            mergedRecords = records.size,
            deletedFiles = deleted,
            freedBytes = freed,
            mergedWritten = true,
            keptFiles = kept + notDeleted,
        )
        // mergedLocation 通过文件名体现；不额外暴露内部路径
        return summary to records
    }

    fun platformLabel(source: String): String = when {
        source.startsWith("wechat") -> "微信"
        source.startsWith("alipay") -> "支付宝"
        source.startsWith("tmall") -> "天猫"
        source.startsWith("taobao") -> "淘宝"
        source.startsWith("pdd") -> "拼多多"
        source.startsWith("jd") -> "京东"
        source.startsWith("mock") -> "演练"
        else -> "其他"
    }

    private fun buildMergedCsv(records: List<TxRecord>, catNames: Map<Long, String>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.append(HEADER).append("\r\n")
        for (r in records) {
            sb.append(csvCell(platformLabel(r.source))).append(',')
            sb.append(fmt.format(Date(r.timeMillis))).append(',')
            sb.append(if (r.type == TYPE_EXPENSE) "支出" else "收入").append(',')
            sb.append(String.format(Locale.US, "%.2f", r.amountCents / 100.0)).append(',')
            sb.append(csvCell(r.merchant)).append(',')
            sb.append(csvCell(r.note)).append(',')
            sb.append(csvCell(catNames[r.categoryId] ?: "其他")).append(',')
            sb.append(csvCell(r.extId)).append("\r\n")
        }
        return sb.toString()
    }

    private fun csvCell(v: String): String {
        val s = v.replace("\r", " ").replace("\n", " ").trim()
        return if (s.contains(',') || s.contains('"')) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    private fun writeDiskMerged(target: File, bytes: ByteArray): Boolean {
        return try {
            val dir = target.parentFile ?: return false
            if (!dir.exists() && !dir.mkdirs()) return false
            val tmp = File(dir, "$MERGED_NAME.tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                FileOutputStream(target).use { it.write(bytes) }
                tmp.delete()
            }
            target.exists() && target.length() > 0
        } catch (_: Throwable) {
            false
        }
    }

    private fun writeSafMerged(context: Context, treeUri: Uri, bytes: ByteArray): Boolean {
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            var target: Uri? = null
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            context.contentResolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == MERGED_NAME) {
                        target = DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(0))
                        break
                    }
                }
            }
            val out = target ?: DocumentsContract.createDocument(context.contentResolver, rootUri, "text/csv", MERGED_NAME)
            if (out == null) return false
            // 少数文件管理器不支持 "wt"（截断写）模式，退回普通 "w"
            val stream = runCatching { context.contentResolver.openOutputStream(out, "wt") }.getOrNull()
                ?: runCatching { context.contentResolver.openOutputStream(out, "w") }.getOrNull()
                ?: return false
            stream.use { it.write(bytes) }
            true
        } catch (_: Throwable) {
            false
        }
    }
}