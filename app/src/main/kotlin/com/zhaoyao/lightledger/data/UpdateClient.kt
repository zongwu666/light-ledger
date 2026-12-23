package com.zhaoyao.lightledger.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 轻记更新源（GitHub 公开仓库）。
 *
 * 隐私说明：这里只会向下列 GitHub 更新源发起只读 GET 请求（下载 update.json 与 APK），
 * 不携带账号、设备标识、账本内容或任何 Cookie；请求失败时静默降级，不影响记账。
 */
object UpdateClient {
    const val REPO_OWNER = "zongwu666"
    const val REPO_NAME = "light-ledger"
    const val REPO_URL = "https://github.com/$REPO_OWNER/$REPO_NAME"
    const val RELEASES_URL = "$REPO_URL/releases"

    /** 依次尝试：GitHub Raw 主源 → jsDelivr 镜像（国内访问更稳） */
    val updateJsonUrls: List<String> = listOf(
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/update.json",
        "https://cdn.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@main/update.json",
    )

    private const val CONNECT_TIMEOUT_MS = 6500
    private const val READ_TIMEOUT_MS = 6500
    private const val UA = "LightLedger-Android-UpdateChecker"

    suspend fun fetchLatest(): Result<RemoteRelease> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (url in updateJsonUrls) {
            try {
                val text = httpGetText(url, READ_TIMEOUT_MS)
                val release = parseRelease(text)
                return@withContext Result.success(release)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        Result.failure(lastError ?: IOException("无法连接更新服务器"))
    }

    fun parseRelease(jsonText: String): RemoteRelease {
        val o = JSONObject(jsonText)
        val points = ArrayList<String>()
        val arr = o.optJSONArray("points") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) points.add(s)
        }
        val mirrors = ArrayList<String>()
        val mArr = o.optJSONArray("apkMirrorUrls") ?: JSONArray()
        for (i in 0 until mArr.length()) {
            val s = mArr.optString(i).trim()
            if (s.startsWith("https://")) mirrors.add(s)
        }
        val apkUrl = o.optString("apkUrl").trim()
        val code = o.optInt("versionCode", 0)
        val name = o.optString("versionName").trim().ifEmpty { "0" }
        if (code <= 0) throw IOException("更新源版本号无效")
        if (apkUrl.isNotEmpty() && !apkUrl.startsWith("https://")) throw IOException("更新源下载地址无效")
        return RemoteRelease(
            versionCode = code,
            versionName = name,
            date = o.optString("date").trim(),
            title = o.optString("title").trim().ifEmpty { "新版本 v$name" },
            points = points,
            apkUrl = apkUrl,
            apkMirrorUrls = mirrors,
            apkSize = o.optLong("apkSize", 0L),
            sha256 = o.optString("sha256").trim().lowercase(),
            htmlUrl = o.optString("htmlUrl").trim().ifEmpty { RELEASES_URL },
        )
    }

    private fun httpGetText(url: String, readTimeoutMs: Int): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun updatesDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(base, "updates").apply { mkdirs() }
    }

    fun apkFileFor(context: Context, release: RemoteRelease): File =
        File(updatesDir(context), "light-ledger-v${release.versionName}.apk")

    fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 已下载且通过校验的缓存 APK；没有则返回 null */
    fun cachedValidApk(context: Context, release: RemoteRelease): File? {
        val f = apkFileFor(context, release)
        if (!f.isFile || f.length() <= 0L) return null
        if (release.apkSize > 0 && f.length() != release.apkSize) return null
        if (release.sha256.isNotEmpty() && sha256Of(f) != release.sha256) return null
        return f
    }

    /**
     * 下载 APK：依次尝试 apkUrl 与镜像；下载到应用专属目录，校验大小与 SHA-256。
     * 若已经存在校验通过的缓存文件则直接返回。
     */
    suspend fun downloadApk(
        context: Context,
        release: RemoteRelease,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        cachedValidApk(context, release)?.let {
            onProgress(1f)
            return@withContext it
        }
        val urls = (listOf(release.apkUrl) + release.apkMirrorUrls).filter { it.startsWith("https://") }
        if (urls.isEmpty()) throw IOException("更新源没有提供 APK 下载地址")
        val target = apkFileFor(context, release)
        var lastError: Throwable? = null
        for (url in urls) {
            val tmp = File(target.parentFile, target.name + ".part")
            try {
                if (tmp.exists()) tmp.delete()
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", UA)
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
                    var downloaded = 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                downloaded += n
                                if (total > 0) onProgress((downloaded.toFloat() / total).coerceIn(0f, 0.99f))
                            }
                            out.flush()
                        }
                    }
                    if (downloaded <= 0L) throw IOException("下载内容为空")
                    if (release.apkSize > 0 && downloaded != release.apkSize) {
                        throw IOException("文件大小不一致")
                    }
                    if (release.sha256.isNotEmpty()) {
                        val actual = sha256Of(tmp)
                        if (actual != release.sha256) throw IOException("SHA-256 校验失败")
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    onProgress(1f)
                    return@withContext target
                } finally {
                    conn.disconnect()
                    if (tmp.exists() && !target.exists()) tmp.delete()
                }
            } catch (t: Throwable) {
                lastError = t
                try {
                    if (tmp.exists()) tmp.delete()
                } catch (_: Throwable) {
                }
            }
        }
        throw IOException("APK 下载失败：${lastError?.message ?: "网络不可用"}")
    }

    /**
     * 调起系统安装器。
     * @return true 表示已打开系统安装确认界面；false 表示还没有「安装未知应用」权限，已跳转设置页。
     */
    fun installApk(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            } catch (_: Throwable) {
            }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / 1024f / 1024f)
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024f)
        else -> "$bytes B"
    }
}

/** 从 GitHub update.json 解析出的最新版本信息 */
data class RemoteRelease(
    val versionCode: Int,
    val versionName: String,
    val date: String,
    val title: String,
    val points: List<String>,
    val apkUrl: String,
    val apkMirrorUrls: List<String>,
    val apkSize: Long,
    val sha256: String,
    val htmlUrl: String,
) {
    fun toEntry(): ChangelogEntry = ChangelogEntry(
        versionCode = versionCode,
        versionName = versionName,
        date = date,
        title = title,
        points = points,
    )
}