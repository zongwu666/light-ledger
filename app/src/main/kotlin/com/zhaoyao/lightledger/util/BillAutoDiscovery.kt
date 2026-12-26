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

    internal fun roots(): List<File> {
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
        list.add(File(ext, "MobileQQ/Tencent/QQfile_recv"))
        return list.filter { it.exists() && it.isDirectory }.distinctBy { it.absolutePath }
    }

    /**
     * v1.22：从系统文件选择器 / 其他 App 分享的 Uri 读取内容，严格限制大小（默认 15MB）防止选错大文件导致内存溢出。
     * @throws java.io.IOException 文件打不开或超过上限时抛出，message 可直接展示给用户。
     */
    fun readUriBytesLimited(context: Context, uri: Uri, maxBytes: Int = MAX_SIZE.toInt()): ByteArray {
        val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("无法打开所选文件")
        input.use { inp ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw java.io.IOException("文件超过 ${maxBytes / (1024 * 1024)}MB 上限，已取消读取")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    /**
     * v1.22：给 FileObserver 用的目录列表（只监听下载/文档及其常见子目录，不碰相册/聊天目录）。
     * 最多下探 2 层，足够覆盖 Download/WeiXin、Download/QQMail、Download/轻记账单 等。
     */
    fun watchDirs(): List<File> {
        val out = ArrayList<File>()
        fun add(dir: File, depth: Int) {
            if (depth > 2) return
            if (!dir.exists() || !dir.isDirectory) return
            if (dir.name in SKIP_DIR_NAMES || dir.name.startsWith(".")) return
            if (out.none { it.absolutePath == dir.absolutePath }) out.add(dir)
            if (depth == 2) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            var n = 0
            for (c in children) {
                if (++n > 120) break
                if (c.isDirectory && !c.name.startsWith(".") && c.name !in SKIP_DIR_NAMES) add(c, depth + 1)
            }
        }
        for (r in roots()) add(r, 0)
        return out
    }

    /** 判断用户是否真的还持有这个 SAF 文件夹的持久读写权限（避免“显示已授权但写入失败”） */
    fun hasTreeWriteAccess(context: Context, treeUri: Uri?): Boolean {
        if (treeUri == null) return false
        return try {
            context.contentResolver.persistedUriPermissions.any { p ->
                p.uri == treeUri && p.isWritePermission
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun hasTreeReadAccess(context: Context, treeUri: Uri?): Boolean {
        if (treeUri == null) return false
        return try {
            context.contentResolver.persistedUriPermissions.any { p -> p.uri == treeUri && (p.isReadPermission || p.isWritePermission) }
        } catch (_: Throwable) {
            false
        }
    }

    /** 只检查当前文件系统里可访问的候选（纯函数式，供单测使用） */
    internal fun listMatchingIn(roots: List<File>): List<DiskBill> {
        val out = ArrayList<DiskBill>()
        val seen = HashSet<String>()
        for (root in roots) {
            walk(root, 0, out, seen)
        }
        return out.sortedByDescending { it.lastModified }
    }

    internal fun looksLikeBillFile(name: String): Boolean {
        val lower = name.lowercase()
        if (lower.startsWith(".")) return false
        if (TEMP_SUFFIXES.any { lower.endsWith(it) }) return false
        return BillScanner.matches(name)
    }

    /** 列出当前所有匹配的账单文件（只读文件名/大小/修改时间，不读内容） */
    fun listMatching(): List<DiskBill> = listMatchingIn(roots())

    fun baselineSignatures(): Set<String> = listMatching().map { it.sig }.toSet()

    /**
     * v1.22：真正的新文件只看「是否在基线里」，不再要求修改时间必须晚于开始扫描。
     * 因为从邮箱/网盘解压出来的账单可能保留旧修改时间，v1.17 的时间门槛会让它永远检测不到。
     */
    fun listNew(freshSinceWall: Long, baseline: Set<String>): List<DiskBill> {
        if (!hasAccessSafe()) return emptyList()
        return listMatching().filter { b ->
            b.sig !in baseline && b.size in 1..MAX_SIZE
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
            FileInputStream(file).use { inp ->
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

    /** 把账单直接移动到已授权的 SAF 文件夹（优先）或「下载/轻记账单」；返回移动说明，无需移动时返回 null */
    fun archive(context: Context, treeUri: Uri?, source: File?, name: String, bytes: ByteArray): String? {
        val safeName = sanitizeName(name)
        if (safeName.isBlank() || bytes.isEmpty()) return null

        // 优先：移入用户选择的账单文件夹
        if (treeUri != null) {
            if (source != null && isSourceDirectlyInsideTree(treeUri, source)) return null
            val existingNames = treeChildNames(context, treeUri)
            val sameContent = safeName in existingNames && treeHasSameFile(context, treeUri, safeName, bytes)
            // v1.31：只要同名但内容不同就换名，哪怕文件大小碰巧一样，也绝不覆盖旧账单
            val targetName = if (!sameContent && safeName in existingNames) uniqueNameFor(safeName, existingNames) else safeName
            val alreadyExists = sameContent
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
                // v1.22：同名同大小也要比内容，避免“大小碰巧一样但内容不同”的旧账单被当成重复删掉
                val sameContent = dst.length() == bytes.size.toLong() &&
                    runCatching { dst.readBytes().contentEquals(bytes) }.getOrDefault(false)
                if (sameContent) {
                    sameExists = true
                } else {
                    val taken = dir.listFiles()?.map { it.name }?.toSet() ?: emptySet()
                    dst = File(dir, uniqueNameFor(safeName, taken))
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

    /**
     * 源文件是否已经「直接」位于用户选择的 SAF 文件夹根目录。
     * v1.22 修复：之前把子文件夹也算作“已在所选文件夹”，导致 Download/WeiXin/账单.csv 不会移动到所选文件夹根目录。
     */
    private fun isSourceDirectlyInsideTree(treeUri: Uri, source: File): Boolean {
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
            parent == treePath
        } catch (_: Throwable) {
            false
        }
    }

    private fun treeHasSameFile(context: Context, treeUri: Uri, name: String, bytes: ByteArray): Boolean {
        return try {
            val size = bytes.size.toLong()
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            var found = false
            context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == name && c.getLong(2) == size) {
                        val docId = c.getString(0)
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val existing = runCatching {
                            context.contentResolver.openInputStream(docUri)?.use { input ->
                                // 只读到 bytes.size + 1，避免同名大文件整份读入内存
                                val buf = ByteArray(bytes.size + 1)
                                var off = 0
                                while (off < buf.size) {
                                    val n = input.read(buf, off, buf.size - off)
                                    if (n < 0) break
                                    off += n
                                }
                                if (off == bytes.size) buf.copyOf(off) else null
                            }
                        }.getOrNull()
                        if (existing != null && existing.contentEquals(bytes)) {
                            found = true
                            break
                        }
                    }
                }
            }
            found
        } catch (_: Throwable) {
            false
        }
    }

    /** 列出目标文件夹根目录里的文件名（用于安全改名；查询失败返回空集合） */
    private fun treeChildNames(context: Context, treeUri: Uri): Set<String> {
        val out = HashSet<String>()
        try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            context.contentResolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out.add(it) }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** 同名文件已存在（且内容不同）时生成不冲突的新文件名，保留扩展名 */
    internal fun uniqueNameFor(name: String, taken: Set<String>, stamp: Long = System.currentTimeMillis()): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val stem: String
        val ext: String
        if (dot > 0) {
            stem = name.substring(0, dot)
            ext = name.substring(dot)
        } else {
            stem = name
            ext = ""
        }
        var candidate = "${stem}_$stamp$ext"
        var n = 2
        while (candidate in taken) {
            candidate = "${stem}_${stamp}_$n$ext"
            n++
        }
        return candidate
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