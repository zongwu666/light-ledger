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
 *  - 导入成功后可把原文件复制一份到「下载/轻记账单」或用户授权的 SAF 文件夹归档。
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

    /** 把账单复制一份到「下载/轻记账单」或已授权的 SAF 文件夹；返回归档说明，无需复制时返回 null */
    fun archive(context: Context, treeUri: Uri?, source: File?, name: String, bytes: ByteArray): String? {
        val safeName = sanitizeName(name)
        if (safeName.isBlank() || bytes.isEmpty()) return null
        // 已经在「下载/轻记账单」里的文件不用再复制
        if (source != null) {
            val src = runCatching { source.canonicalPath }.getOrNull()
            val dst = runCatching { archiveDir().canonicalPath }.getOrNull()
            if (src != null && dst != null && (src == dst || src.startsWith("$dst${File.separator}"))) return null
        }
        // 优先放进用户授权的账单文件夹
        if (treeUri != null) {
            val ok = archiveToTree(context, treeUri, safeName, bytes)
            if (ok) return "已归档到已授权账单文件夹"
        }
        if (!hasAccessSafe()) return null
        return try {
            val dir = archiveDir()
            if (!dir.exists()) dir.mkdirs()
            var dst = File(dir, safeName)
            if (dst.exists()) {
                if (dst.length() == bytes.size.toLong()) return null
                dst = File(dir, "${safeName.substringBeforeLast('.')}_${System.currentTimeMillis()}.${safeName.substringAfterLast('.')}")
            }
            FileOutputStream(dst).use { it.write(bytes) }
            "已复制到 下载/轻记账单/${dst.name}"
        } catch (_: Throwable) {
            null
        }
    }

    private fun archiveToTree(context: Context, treeUri: Uri, name: String, bytes: ByteArray): Boolean {
        return try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val created = DocumentsContract.createDocument(context.contentResolver, parentUri, mimeOf(name), name) ?: return false
            context.contentResolver.openOutputStream(created, "w")?.use { it.write(bytes) } ?: return false
            true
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