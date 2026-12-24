package com.zhaoyao.lightledger.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** 手机「下载 / 文档」目录里找到的账单文件（v1.17 免手动移动到文件夹） */
data class DiskBill(
    val file: File,
    val name: String,
    val lastModified: Long,
    val size: Long,
) {
    val sig: String get() = "$name|$size|$lastModified|${file.absolutePath}"
}

/**
 * v1.17：下载账单期间自动发现手机「下载 / 文档」里的新账单文件。
 *
 *  - 需要用户在系统设置里手动授予「所有文件访问权限」（MANAGE_EXTERNAL_STORAGE）；
 *    轻记只扫描 Download / Documents 及常见下载子目录（微信、QQ、浏览器、夸克、UC 等），
 *    只看文件名匹配「账单 / 微信 / 支付宝 / 订单 / 导出」的 csv / xlsx / zip，最多 15MB；
 *    不遍历相册（DCIM/Pictures）、聊天记录、其他应用私有目录，也不上传任何文件。
 *  - 导入成功后把原账单直接移动到用户授权的 SAF 文件夹（优先）或「下载/轻记账单」，
 *    移动成功后原位置不再保留重复文件；目标已有相同文件时只清理原文件。
 */
object BillAutoDiscovery {

    private const val MAX_SIZE = 15 * 1024 * 1024L
    private const val MAX_DEPTH = 3
    private const val MAX_ENTRIES_PER_DIR = 1500
    private val TEMP_SUFFIXES = listOf(".tmp", ".part", ".crdownload", ".download", ".temp")
    private val SKIP_DIR_NAMES = setOf(
        "Android", "DCIM", "Pictures", "Music", "Movies", "Alarms", "Ringtones", "Notifications",
        "Podcasts", "Audiobooks", "Recordings", "Screenshots", "log", "logs", "cache", "Cache",
    )

    @Suppress("DEPRECATION")
    private fun downloadsDir(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    @Suppress("DEPRECATION")
    private fun documentsDir(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)

    fun archiveDir(): File = File(downloadsDir(), "轻记账单")

    /** 是否已获得读取「下载」目录的权限 */
    fun hasAccess(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun roots(): List<File> {
        val ext = Environment.getExternalStorageDirectory()
        val list = ArrayList<File>()
        list.add(downloadsDir())
        list.add(documentsDir())
        list.add(File(ext, "Downloads"))
        list.add(File(ext, "UCDownloads"))
        list.add(File(ext, "QQBrowser"))
        list.add(File(ext, "BaiduNetdiskDownload"))
        list.add(File(ext, "WeiXin"))
        list.add(File(ext, "Tencent/QQfile_recv"))
        return list.filter { it.exists() && it.isDirectory }.distinctBy { it.absolutePath }
    }

    private fun looksLikeBillFile(name: String): Boolean {
        val lower = name.lowercase()
        if (lower.startsWith(".")) return false
        if (TEMP_SUFFIXES.any { lower.endsWith(it) }) return false
        return BillScanner.matches(name)
    }

    /** 列出当前所有匹配的账单文件（只读文件名/大小/修改时间，不读内容） */
    fun listMatching(): List<DiskBill> {
        val out = ArrayList<DiskBill>()
        val seen = HashSet<String>()
        for (root in roots()) {
            walk(root, 0, out, seen)
        }
        return out.sortedByDescending { it.lastModified }
    }

    fun baselineSignatures(): Set<String> = listMatching().map { it.sig }.toSet()

    /** 刚出现（修改时间不早于开始扫描前 2 分钟）且不在基线里的新账单文件 */
    fun listNew(freshSinceWall: Long, baseline: Set<String>): List<DiskBill> {
        if (!hasAccessSafe()) return emptyList()
        return listMatching().filter { b ->
            b.sig !in baseline && b.lastModified >= freshSinceWall - 120_000L && b.size in 1..MAX_SIZE
        }
    }

    private fun hasAccessSafe(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true
    } catch (_: Throwable) {
        false
    }

    private fun walk(dir: File, depth: Int, out: MutableList<DiskBill>, seen: HashSet<String>) {
        if (depth > MAX_DEPTH) return
        val children = try {
            dir.listFiles() ?: return
        } catch (_: Throwable) {
            return
        }
        var count = 0
        for (f in children) {
            if (++count > MAX_ENTRIES_PER_DIR) break
            val name = f.name
            if (name.startsWith(".")) continue
            try {
                if (f.isDirectory) {
                    if (SKIP_DIR_NAMES.contains(name)) continue
                    walk(f, depth + 1, out, seen)
                } else if (f.isFile) {
                    if (!looksLikeBillFile(name)) continue
                    val size = f.length()
                    if (size <= 0 || size > MAX_SIZE) continue
                    val path = f.absolutePath
                    if (!seen.add(path)) continue
                    out.add(DiskBill(f, name, f.lastModified(), size))
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun readBytes(file: File): ByteArray? {
        return runCatching {
            if (!file.exists() || file.length() <= 0 || file.length() > MAX_SIZE) return null
            FileInputStream(file).use { it.readBytes() }
        }.getOrNull()
    }

    /** 把账单直接移动到已授权的 SAF 文件夹（优先）或「下载/轻记账单」；返回移动说明，无需移动时返回 null */
    fun archive(context: Context, treeUri: Uri?, source: File?, name: String, bytes: ByteArray): String? {
        val safeName = sanitizeName(name)
        if (safeName.isBlank() || bytes.isEmpty()) return null

        // 优先：移入用户选择的账单文件夹
        if (treeUri != null) {
            if (source != null && isSourceInsideTree(treeUri, source)) return null
            val targetName = uniqueTreeName(context, treeUri, safeName, bytes.size.toLong())
            val alreadyExists = targetName == safeName && treeHasSameFile(context, treeUri, safeName, bytes.size.toLong())
            val ok = alreadyExists || archiveToTree(context, treeUri, targetName, bytes)
            if (ok) {
                val deleted = if (source != null && source.exists()) runCatching { source.delete() }.getOrDefault(false) else true
                return if (deleted) "已移动到已授权账单文件夹/${if (alreadyExists) "$safeName（目标已有相同文件，已清理原文件）" else targetName}"
                else "已复制到已授权账单文件夹/$targetName（原文件无删除权限，未删除）"
            }
        }

        // 未授权文件夹或写入失败：移到「下载/轻记账单」
        if (source != null && isInsideArchiveDir(source)) return null
        if (!hasAccessSafe() && source != null) return null
        return try {
            val dir = archiveDir()
            if (!dir.exists()) dir.mkdirs()
            var dst = File(dir, safeName)
            var sameExists = false
            if (dst.exists()) {
                if (dst.length() == bytes.size.toLong()) {
                    sameExists = true
                } else {
                    dst = File(dir, "${safeName.substringBeforeLast('.')}_${System.currentTimeMillis()}.${safeName.substringAfterLast('.')}")
                }
            }
            if (sameExists) {
                val deleted = if (source != null && source.exists()) runCatching { source.delete() }.getOrDefault(false) else true
                return if (deleted) "已移动到 下载/轻记账单/${dst.name}（目标已有相同文件，已清理原文件）"
                else "已存在于 下载/轻记账单/${dst.name}（原文件无删除权限，未删除）"
            }
            // 同分区优先 renameTo 真移动，失败再退回复制后删除原文件
            val movedByRename = source != null && runCatching {
                val src = source.canonicalPath
                val target = dst.canonicalPath
                src != target && source.renameTo(dst)
            }.getOrDefault(false)
            if (!movedByRename) {
                FileOutputStream(dst).use { it.write(bytes) }
            }
            val deleted = if (source != null && source.exists()) runCatching { source.delete() }.getOrDefault(false) else true
            if (deleted) "已移动到 下载/轻记账单/${dst.name}"
            else "已复制到 下载/轻记账单/${dst.name}（原文件无删除权限，未删除）"
        } catch (_: Throwable) {
            null
        }
    }

    private fun archiveDirCanonical(): String? = runCatching { archiveDir().canonicalPath }.getOrNull()

    private fun isInsideArchiveDir(source: File): Boolean {
        val src = runCatching { source.canonicalPath }.getOrNull() ?: return false
        val dst = archiveDirCanonical() ?: return false
        return src == dst || src.startsWith("$dst${File.separator}")
    }

    /** 源文件是否已经在用户选择的 SAF 文件夹里（避免同目录复制后再删除把文件弄丢） */
    private fun isSourceInsideTree(treeUri: Uri, source: File): Boolean {
        return try {
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            val volume = treeId.substringBefore(':', "").lowercase()
            val treePath = treeId.substringAfter(':', "").trim('/')
            if (treePath.isEmpty()) return false
            val ext = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull() ?: return false
            val src = source.canonicalPath
            if (!src.startsWith("$ext${File.separator}")) return false
            val rel = src.removePrefix("$ext${File.separator}")
            val parent = rel.substringBeforeLast('/', "")
            // 只对主存储卷（primary 或空卷标）做路径比对
            if (volume.isNotEmpty() && volume != "primary") return false
            parent == treePath || parent.startsWith("$treePath/")
        } catch (_: Throwable) {
            false
        }
    }

    private fun treeHasSameFile(context: Context, treeUri: Uri, name: String, size: Long): Boolean {
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            var found = false
            context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(0) == name && c.getLong(1) == size) {
                        found = true
                        break
                    }
                }
            }
            found
        } catch (_: Throwable) {
            false
        }
    }

    /** 目标文件夹已有同名不同大小的文件时换一个名字，避免覆盖旧账单 */
    private fun uniqueTreeName(context: Context, treeUri: Uri, name: String, size: Long): String {
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            var sameNameOtherSize = false
            context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(0) == name && c.getLong(1) != size) {
                        sameNameOtherSize = true
                        break
                    }
                }
            }
            if (sameNameOtherSize) {
                val dot = name.lastIndexOf('.')
                if (dot > 0) "${name.substring(0, dot)}_${System.currentTimeMillis()}${name.substring(dot)}"
                else "${name}_${System.currentTimeMillis()}"
            } else name
        } catch (_: Throwable) {
            name
        }
    }

    private fun archiveToTree(context: Context, treeUri: Uri, name: String, bytes: ByteArray): Boolean {
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val created = DocumentsContract.createDocument(context.contentResolver, parentUri, mimeOf(name), name) ?: return false
            val written = context.contentResolver.openOutputStream(created, "w")?.use { it.write(bytes); true } ?: false
            if (!written) runCatching { DocumentsContract.deleteDocument(context.contentResolver, created) }
            written
        } catch (_: Throwable) {
            false
        }
    }

    private fun sanitizeName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').replace("\u0000", "")
        return base.take(120)
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "csv" -> "text/csv"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }
}