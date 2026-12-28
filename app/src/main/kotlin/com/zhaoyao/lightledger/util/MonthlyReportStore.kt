package com.zhaoyao.lightledger.util

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** v1.42：奶蛙月度总结本地文件读写（只写 App 私有目录；导出/分享由用户主动点击才触发） */
object MonthlyReportStore {
    private const val DIR_NAME = "monthly_reports"
    private const val PREFIX = "lightledger-monthly-"
    private const val SUFFIX = ".html"
    private val YM_REGEX = Regex("\\d{4}-\\d{2}")

    fun reportDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) runCatching { dir.mkdirs() }
        return dir
    }

    fun fileName(yearMonth: String): String = "$PREFIX$yearMonth$SUFFIX"

    fun saveHtml(context: Context, yearMonth: String, html: String): File {
        val f = File(reportDir(context), fileName(yearMonth))
        f.writeText(html, Charsets.UTF_8)
        return f
    }

    fun readHtml(context: Context, yearMonth: String): String? {
        val f = File(reportDir(context), fileName(yearMonth))
        if (!f.isFile) return null
        return runCatching { f.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun hasReport(context: Context, yearMonth: String): Boolean = File(reportDir(context), fileName(yearMonth)).isFile

    /** 已保存的月份，倒序（最新在前） */
    fun savedMonths(context: Context): List<String> {
        val files = reportDir(context).listFiles() ?: return emptyList()
        return files.filter { it.isFile && it.name.startsWith(PREFIX) && it.name.endsWith(SUFFIX) }
            .mapNotNull { f ->
                val ym = f.name.removePrefix(PREFIX).removeSuffix(SUFFIX)
                ym.takeIf { YM_REGEX.matches(it) }
            }
            .distinct()
            .sortedDescending()
    }

    fun latestSavedMonth(context: Context): String? = savedMonths(context).firstOrNull()

    /**
     * 用户主动点「导出」时，把 HTML 保存到下载目录（Android 10+ 用 MediaStore，不需要存储权限）；
     * 老系统尽量写公共下载目录，失败就落到 App 专属文档目录。返回给用户看的位置文案。
     */
    fun exportToDownloads(context: Context, yearMonth: String, html: String): String {
        val app = context.applicationContext
        val safeName = "轻记奶蛙月报-$yearMonth.html"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, "text/html")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/轻记月报")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法在下载目录创建文件")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(html.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: throw IOException("无法写入下载目录")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            return "下载/轻记月报/$safeName"
        }
        // Android 8/9：先试公共下载目录，没有写权限就落到 App 专属目录，绝不崩溃
        val publicDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "轻记月报")
        val publicTry = runCatching {
            if (!publicDir.exists()) publicDir.mkdirs()
            val f = File(publicDir, safeName)
            f.writeText(html, Charsets.UTF_8)
            f
        }.getOrNull()
        if (publicTry != null) return "下载/轻记月报/$safeName"
        val base = app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: app.filesDir
        val fallbackDir = File(base, "轻记月报")
        if (!fallbackDir.exists()) fallbackDir.mkdirs()
        val f = File(fallbackDir, safeName)
        f.writeText(html, Charsets.UTF_8)
        return f.absolutePath
    }

    /** 分享前把当前报告写到 cacheDir/monthly_reports/（FileProvider 已配置该目录） */
    fun cacheForShare(context: Context, yearMonth: String, html: String): File {
        val dir = File(context.applicationContext.cacheDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, "轻记奶蛙月报-$yearMonth.html")
        f.writeText(html, Charsets.UTF_8)
        return f
    }
}