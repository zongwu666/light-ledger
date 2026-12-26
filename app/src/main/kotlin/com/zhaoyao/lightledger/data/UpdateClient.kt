package com.zhaoyao.lightledger.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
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
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.CompletionService
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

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

    /**
     * v1.22：GitHub Raw 主源 + 多个 jsDelivr 节点并发请求。
     * v1.27：加入 ghfast.top / gh-proxy.com / ghproxy.net 代理的 Raw 源——jsDelivr 对 @main 有较长 CDN 缓存，
     *        刚发版时可能仍是旧 update.json；这些加速代理直接取 Raw，国内网络也能尽快看到新版本。
     */
    private fun updateJsonUrls(): List<String> {
        val bust = System.currentTimeMillis() / 300_000L
        val raw = "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/update.json"
        val path = "$REPO_OWNER/$REPO_NAME@main/update.json"
        return listOf(
            // v1.34：直连 Raw 也带时间戳穿透 Fastly 缓存（刚推送 update.json 后旧缓存可能还停留几分钟）；
            // 加速代理的 URL 本身不能再带 ?t= 查询参数，否则部分代理会返回 404/403，所以代理仍用不带参数的 raw
            "$raw?t=$bust",
            "https://ghfast.top/$raw",
            "https://gh-proxy.com/$raw",
            "https://ghproxy.net/$raw",
            "https://cdn.jsdelivr.net/gh/$path?t=$bust",
            "https://fastly.jsdelivr.net/gh/$path?t=$bust",
            "https://gcore.jsdelivr.net/gh/$path?t=$bust",
        )
    }

    /** v1.35：历史版本清单 releases.json 的多源地址（与 update.json 同源同镜像） */
    private fun releasesJsonUrls(): List<String> {
        val bust = System.currentTimeMillis() / 300_000L
        val raw = "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/releases.json"
        val path = "$REPO_OWNER/$REPO_NAME@main/releases.json"
        return listOf(
            "$raw?t=$bust",
            "https://ghfast.top/$raw",
            "https://gh-proxy.com/$raw",
            "https://ghproxy.net/$raw",
            "https://cdn.jsdelivr.net/gh/$path?t=$bust",
            "https://fastly.jsdelivr.net/gh/$path?t=$bust",
            "https://gcore.jsdelivr.net/gh/$path?t=$bust",
        )
    }

    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 6500
    private const val PROBE_RANGE_BYTES = 256 * 1024
    private const val SEGMENT_COUNT = 6
    private const val MIN_SEGMENT_SIZE = 2L * 1024L * 1024L
    private const val UA = "LightLedger-Android-UpdateChecker"

    /**
     * 并发请求所有更新源，取「版本号最高」的有效结果；避免某个 CDN 节点还缓存着旧 update.json 时，
     * 旧版本先返回就把真正的新版本盖掉。v1.34：Raw 带时间戳穿透缓存，并等最多 1.8 秒收齐镜像结果。
     */
    suspend fun fetchLatest(): Result<RemoteRelease> = withContext(Dispatchers.IO) {
        val urls = updateJsonUrls()
        val pool = Executors.newFixedThreadPool(urls.size)
        try {
            val cs: CompletionService<Pair<String, Result<RemoteRelease>>> = ExecutorCompletionService(pool)
            urls.forEach { url ->
                cs.submit(Callable {
                    url to runCatching { parseRelease(httpGetText(url, READ_TIMEOUT_MS)) }
                })
            }
            val deadline = System.currentTimeMillis() + 6000L
            val mirrorSettleMs = 1800L
            var best: RemoteRelease? = null
            var firstSuccessAt = 0L
            var lastError: Throwable? = null
            var remaining = urls.size
            while (remaining > 0) {
                val now = System.currentTimeMillis()
                val stopAt = if (best != null) minOf(deadline, firstSuccessAt + mirrorSettleMs) else deadline
                val left = stopAt - now
                if (left <= 0) break
                val done = cs.poll(left, TimeUnit.MILLISECONDS) ?: break
                remaining--
                val (url, res) = done.get()
                val r = res.getOrNull()
                if (r != null) {
                    if (best == null) firstSuccessAt = System.currentTimeMillis()
                    best = pickNewerRelease(best, r)
                    // v1.34：不再因为 Raw 先返回就提前结束——Raw 节点可能还缓存着旧版本，
                    // 统一等镜像最多 1.8 秒把更高的 versionCode 带回来，避免刚发版时误报「已是最新版本」
                } else {
                    lastError = res.exceptionOrNull() ?: lastError
                }
            }
            val result = best
            if (result != null) Result.success(result)
            else Result.failure(lastError ?: IOException("无法连接更新服务器"))
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * v1.35：拉取全部历史版本（releases.json），并与 update.json 的最新版本合并；
     * 任一来源失败时尽量返回另一来源的结果，方便用户选择任意版本。
     */
    suspend fun fetchReleases(): Result<List<RemoteRelease>> = withContext(Dispatchers.IO) {
        val multi = runCatching { fetchReleasesList() }
        val latest = fetchLatest()
        val merged = LinkedHashMap<Int, RemoteRelease>()
        latest.getOrNull()?.let { merged[it.versionCode] = it }
        multi.getOrNull()?.forEach { r -> if (!merged.containsKey(r.versionCode)) merged[r.versionCode] = r }
        if (merged.isEmpty()) {
            Result.failure(
                latest.exceptionOrNull() ?: multi.exceptionOrNull() ?: IOException("无法连接更新服务器")
            )
        } else {
            Result.success(merged.values.sortedByDescending { it.versionCode })
        }
    }

    private fun fetchReleasesList(): List<RemoteRelease>? {
        val urls = releasesJsonUrls()
        val pool = Executors.newFixedThreadPool(urls.size)
        try {
            val cs: CompletionService<Pair<String, Result<List<RemoteRelease>>>> = ExecutorCompletionService(pool)
            urls.forEach { url ->
                cs.submit(Callable {
                    url to runCatching { parseReleases(httpGetText(url, READ_TIMEOUT_MS)) }
                })
            }
            val deadline = System.currentTimeMillis() + 6000L
            var best: List<RemoteRelease>? = null
            var firstAt = 0L
            var remaining = urls.size
            while (remaining > 0) {
                val stopAt = if (best != null) minOf(deadline, firstAt + 1500L) else deadline
                val left = stopAt - System.currentTimeMillis()
                if (left <= 0) break
                val done = cs.poll(left, TimeUnit.MILLISECONDS) ?: break
                remaining--
                val list = done.get().second.getOrNull().orEmpty()
                if (list.isNotEmpty()) {
                    if (best == null) firstAt = System.currentTimeMillis()
                    val score = (list.maxOf { it.versionCode }).toLong() * 1000L + list.size
                    val bestScore = best?.let { (it.maxOf { r -> r.versionCode }).toLong() * 1000L + it.size } ?: -1L
                    if (score > bestScore) best = list
                }
            }
            return best
        } finally {
            pool.shutdownNow()
        }
    }

    /** 解析 releases.json：既支持 {"releases":[...]}，也支持直接的版本数组 */
    fun parseReleases(jsonText: String): List<RemoteRelease> {
        val t = jsonText.trimStart()
        val arr = if (t.startsWith("[")) {
            JSONArray(t)
        } else {
            JSONObject(t).optJSONArray("releases") ?: JSONArray()
        }
        val out = ArrayList<RemoteRelease>(arr.length())
        val seen = HashSet<Int>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val r = runCatching { parseReleaseObject(o) }.getOrNull() ?: continue
            if (seen.add(r.versionCode)) out.add(r)
        }
        out.sortByDescending { it.versionCode }
        return out
    }

    fun parseRelease(jsonText: String): RemoteRelease = parseReleaseObject(JSONObject(jsonText))

    private fun parseReleaseObject(o: JSONObject): RemoteRelease {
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
        if (verifyApkForInstall(context, f, release.versionCode) != null) return null
        return f
    }

    private fun signingDigests(context: Context, info: android.content.pm.PackageInfo): Set<String> {
        val out = HashSet<String>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val si = info.signingInfo
                if (si != null) {
                    val signers = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                    signers?.forEach { sig ->
                        val md = MessageDigest.getInstance("SHA-256")
                        out.add(md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) })
                    }
                }
            }
        } catch (_: Throwable) {
        }
        if (out.isEmpty()) {
            try {
                @Suppress("DEPRECATION")
                info.signatures?.forEach { sig ->
                    val md = MessageDigest.getInstance("SHA-256")
                    out.add(md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) })
                }
            } catch (_: Throwable) {
            }
        }
        return out
    }

    /**
     * v1.35：安装前核对 APK 是否为「轻记」本体、版本号与目标版本一致、签名与当前安装一致。
     * 历史旧版本没有发布 SHA-256，这一步可防止下错版本或装到被替换的包；返回 null 表示通过，否则为原因。
     */
    fun verifyApkForInstall(context: Context, apk: File, expectedVersionCode: Int): String? {
        if (!apk.isFile || apk.length() <= 0L) return "安装包不存在或为空"
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                android.content.pm.PackageManager.GET_SIGNATURES
            }
            var archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            if (archive == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                archive = pm.getPackageArchiveInfo(apk.absolutePath, android.content.pm.PackageManager.GET_SIGNATURES)
            }
            archive ?: return "无法读取安装包信息，文件可能已损坏"
            if (archive.packageName != context.packageName) return "安装包不是轻记（${archive.packageName}）"
            val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archive.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                archive.versionCode
            }
            if (expectedVersionCode > 0 && archiveCode != expectedVersionCode) {
                return "安装包版本不一致（目标 versionCode $expectedVersionCode，实际 $archiveCode）"
            }
            val installed = pm.getPackageInfo(context.packageName, flags)
            val cur = signingDigests(context, installed)
            val apkSigs = signingDigests(context, archive)
            if (cur.isNotEmpty() && apkSigs.isNotEmpty() && cur.intersect(apkSigs).isEmpty()) {
                return "安装包签名与当前轻记不一致，无法覆盖安装"
            }
            null
        } catch (t: Throwable) {
            "安装包校验失败：${t.message ?: t.javaClass.simpleName}"
        }
    }

    /**
     * v1.35：把下载好的 APK 另存一份到公共「下载/轻记更新」，卸载重装旧版本后仍可在文件管理里找到。
     * Android 10+ 走 MediaStore，不需要存储权限；返回给用户看的位置，失败返回 null。
     */
    suspend fun copyApkToPublicDownloads(context: Context, apk: File, versionName: String): String? = withContext(Dispatchers.IO) {
        val safeName = versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val name = "轻记-v$safeName-安装包.apk"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var uri: Uri? = null
            try {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/轻记更新")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        apk.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IOException("open apk output failed")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return@withContext "下载/轻记更新/$name"
                }
            } catch (_: Throwable) {
                try { uri?.let { context.contentResolver.delete(it, null, null) } } catch (_: Throwable) {}
            }
        }
        return@withContext try {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "轻记更新")
            dir.mkdirs()
            val f = File(dir, name)
            apk.copyTo(f, overwrite = true)
            f.absolutePath
        } catch (_: Throwable) {
            null
        }
    }

    private data class MirrorProbe(val url: String, val bytesPerSec: Long, val rangeOk: Boolean)

    /**
     * 下载 APK（v1.13 提速版）：
     * 1) 同时探测所有下载源（GitHub Release / 镜像 / 加速代理）各自前 256KB 的实时速度；
     * 2) 只从最快的源下载；
     * 3) 源支持 Range 时开 6 个连接分段并行下载，并由进度条实时汇总；
     * 4) 失败或过慢自动切换下一个源，最终仍做大小 + SHA-256 校验。
     * 只读 GET，不携带账号、Cookie 或账本内容；镜像只看到 IP 与文件请求，校验可防止内容被篡改。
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
        val urls = (listOf(release.apkUrl) + release.apkMirrorUrls)
            .filter { it.startsWith("https://") }
            .distinct()
        if (urls.isEmpty()) throw IOException("更新源没有提供 APK 下载地址")
        val target = apkFileFor(context, release)
        val tmp = File(target.parentFile, target.name + ".part")
        val probes = probeMirrors(urls)
        val ordered = if (probes.isNotEmpty()) {
            probes.sortedByDescending { it.bytesPerSec }
        } else {
            urls.map { MirrorProbe(it, 0L, false) }
        }
        var lastError: Throwable? = null
        for (mirror in ordered) {
            try {
                if (tmp.exists()) tmp.delete()
                var done = false
                if (mirror.rangeOk && release.apkSize >= MIN_SEGMENT_SIZE * 2) {
                    done = tryParallelDownload(mirror.url, tmp, release, onProgress)
                    if (!done && tmp.exists()) tmp.delete()
                }
                if (!done) {
                    singleStreamDownload(mirror.url, tmp, release, onProgress)
                }
                if (release.apkSize > 0 && tmp.length() != release.apkSize) {
                    throw IOException("文件大小不一致")
                }
                if (release.sha256.isNotEmpty()) {
                    val actual = sha256Of(tmp)
                    if (actual != release.sha256) throw IOException("SHA-256 校验失败")
                }
                verifyApkForInstall(context, tmp, release.versionCode)?.let { throw IOException(it) }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                onProgress(1f)
                return@withContext target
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

    /** 并发测速：每个源 GET Range 前 256KB，记录耗时与是否支持分段 */
    private fun probeMirrors(urls: List<String>): List<MirrorProbe> {
        val pool = Executors.newFixedThreadPool(minOf(8, urls.size))
        try {
            val futures = urls.map { u ->
                pool.submit(Callable { runCatching { probeMirror(u) }.getOrNull() })
            }
            return futures.mapNotNull { f ->
                try {
                    f.get(8, TimeUnit.SECONDS)
                } catch (_: Throwable) {
                    null
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun probeMirror(url: String): MirrorProbe {
        val t0 = System.nanoTime()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3500
            readTimeout = 4500
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Range", "bytes=0-${PROBE_RANGE_BYTES - 1}")
        }
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            val rangeOk = code == 206
            var read = 0
            val buf = ByteArray(32 * 1024)
            conn.inputStream.use { input ->
                while (read < PROBE_RANGE_BYTES) {
                    val n = input.read(buf, 0, minOf(buf.size, PROBE_RANGE_BYTES - read))
                    if (n <= 0) break
                    read += n
                }
            }
            if (read <= 0) throw IOException("empty probe")
            val seconds = System.nanoTime().minus(t0).coerceAtLeast(50_000_000L) / 1_000_000_000.0
            return MirrorProbe(url, (read / seconds).toLong(), rangeOk)
        } finally {
            conn.disconnect()
        }
    }

    /** 6 连接分段并行下载；任一连接失败返回 false，由上层回退到单连接 */
    private fun tryParallelDownload(
        url: String,
        tmp: File,
        release: RemoteRelease,
        onProgress: (Float) -> Unit,
    ): Boolean {
        val size = release.apkSize
        if (size <= 0L) return false
        val segCount = SEGMENT_COUNT.coerceAtMost(((size + MIN_SEGMENT_SIZE - 1) / MIN_SEGMENT_SIZE).toInt())
        if (segCount < 2) return false
        val segSize = (size + segCount - 1) / segCount
        val failed = AtomicBoolean(false)
        val err = AtomicReference<Throwable?>(null)
        val done = AtomicLong(0L)
        val lastPct = AtomicInteger(-1)
        val latch = java.util.concurrent.CountDownLatch(segCount)
        try {
            // v1.24：分段数据用位置写（write(buf, pos)）直接写入预分配文件，避免先 setLength 再被 FileOutputStream 截断；
            // 每个分段按剩余长度精确读取，防止服务器多给数据时越界覆盖相邻分段
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(size)
                val channel = raf.channel
                val pool = Executors.newFixedThreadPool(segCount)
                try {
                    repeat(segCount) { idx ->
                        pool.submit {
                            try {
                                val start = idx * segSize
                                val end = minOf(size - 1, start + segSize - 1)
                                val len = end - start + 1
                                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                                    requestMethod = "GET"
                                    connectTimeout = 5000
                                    readTimeout = 15000
                                    instanceFollowRedirects = true
                                    setRequestProperty("User-Agent", UA)
                                    setRequestProperty("Range", "bytes=$start-$end")
                                }
                                try {
                                    val code = conn.responseCode
                                    if (code != 206) throw IOException("HTTP $code")
                                    val buf = ByteArray(128 * 1024)
                                    var pos = start
                                    var read = 0L
                                    val t0 = System.currentTimeMillis()
                                    conn.inputStream.use { input ->
                                        while (read < len && !failed.get()) {
                                            val toRead = minOf(buf.size.toLong(), len - read).toInt()
                                            val n = input.read(buf, 0, toRead)
                                            if (n <= 0) break
                                            channel.write(ByteBuffer.wrap(buf, 0, n), pos)
                                            pos += n
                                            read += n
                                            val d = done.addAndGet(n.toLong())
                                            val pct = ((d * 100) / size).toInt().coerceIn(0, 99)
                                            if (lastPct.getAndSet(pct) != pct) onProgress(pct / 100f)
                                            val now = System.currentTimeMillis()
                                            if (read < len && now - t0 > 10000 && read * 1000 / (now - t0) < 6000) {
                                                throw IOException("下载过慢")
                                            }
                                        }
                                    }
                                    if (read != len) throw IOException("分段不完整")
                                } finally {
                                    conn.disconnect()
                                }
                            } catch (t: Throwable) {
                                failed.set(true)
                                err.compareAndSet(null, t)
                            } finally {
                                latch.countDown()
                            }
                        }
                    }
                    // 35MB 在 150KB/s 左右的校园网/4G 下也能在 240 秒内完成；超时再退回单连接
                    val finished = latch.await(240, TimeUnit.SECONDS)
                    if (!finished) failed.set(true)
                    pool.shutdownNow()
                } catch (t: Throwable) {
                    pool.shutdownNow()
                    throw t
                }
            }
            if (failed.get()) return false
            if (tmp.length() != size) return false
            return true
        } catch (_: Throwable) {
            return false
        }
    }

    /** 单连接流式下载，带低速熔断（10 秒后均速低于 6KB/s 切源） */
    private fun singleStreamDownload(
        url: String,
        tmp: File,
        release: RemoteRelease,
        onProgress: (Float) -> Unit,
    ) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
            var downloaded = 0L
            val t0 = System.currentTimeMillis()
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        if (total > 0) onProgress((downloaded.toFloat() / total).coerceIn(0f, 0.99f))
                        val now = System.currentTimeMillis()
                        if (now - t0 > 10000 && downloaded * 1000 / (now - t0) < 6000) {
                            throw IOException("下载过慢")
                        }
                    }
                    out.flush()
                }
            }
            if (downloaded <= 0L) throw IOException("下载内容为空")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 调起系统安装器。
     * @return true 表示已打开系统安装确认界面；false 表示还没有「安装未知应用」权限，已跳转设置页。
     */
    /**
     * v1.19：安装更新前把当前账本自动备份到用户可见的「下载/轻记备份」。
     * Android 10+ 走 MediaStore，不申请存储权限；旧系统或失败时退回应用专属外部目录。
     * 返回给用户看的位置；失败返回 null，不影响更新。
     */
    suspend fun savePreUpdateBackup(context: Context, json: String): String? = withContext(Dispatchers.IO) {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val name = "轻记-更新前自动备份-$stamp.json"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var uri: Uri? = null
            try {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/json")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/轻记备份")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: throw IOException("open backup output failed")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return@withContext "下载/轻记备份/$name"
                }
            } catch (_: Throwable) {
                try { uri?.let { context.contentResolver.delete(it, null, null) } } catch (_: Throwable) {}
            }
        }
        return@withContext try {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "轻记备份")
            dir.mkdirs()
            val f = File(dir, name)
            f.writeText(json)
            f.absolutePath
        } catch (_: Throwable) {
            null
        }
    }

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
        // 固定 Locale.US，避免部分地区把小数点显示成逗号或输出非拉丁数字
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024f / 1024f)
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024f)
        else -> "$bytes B"
    }
}

/** 多更新源并发时保留 versionCode 更高的那一个；同版本保留先到的（v1.26） */
internal fun pickNewerRelease(current: RemoteRelease?, candidate: RemoteRelease): RemoteRelease =
    if (current == null || candidate.versionCode > current.versionCode) candidate else current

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