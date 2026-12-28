package com.zhaoyao.lightledger.util

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.i18n.tr
import com.zhaoyao.lightledger.service.BillWatchJobService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * v1.22：常驻「账单收件箱」监听器。
 *
 * 之前 v1.17 只会在「下载并导入账单」流程的 15 分钟内轮询，流程结束或用户自己下载完账单后就不再检测；
 * 且要求文件修改时间晚于流程开始时间，邮箱解压出来保留旧时间戳的账单会被漏掉。
 * 这里改为进程级监听：
 *  - FileObserver 监听「下载 / 文档」及其常见子目录（WeiXin / QQMail / 浏览器下载等）；
 *  - MediaStore.Downloads ContentObserver 兜底（Android 10+ 下载文件统一进媒体库）；
 *  - 每 4 秒轻量轮询一次兜底，文件大小稳定后才处理；
 *  - 已处理签名持久化，重启 App 不会重复导入；首次启动把旧的下载文件记为基线，避免突然导入一堆历史文件；
 *  - 只处理文件名匹配账单关键词且能被 BillImporter 解析的 csv / xlsx / zip，不读相册、聊天记录。
 */
object BillInboxWatcher {

    private const val PREFS = "settings"
    private const val KEY_SEEDED = "bill_watch_seeded"
    private const val KEY_KNOWN = "bill_watch_known_sigs"
    private const val KEY_FAILED = "bill_watch_failed_sigs"
    const val KEY_LAST_MSG = "bill_watch_last_message"
    const val KEY_LAST_AT = "bill_watch_last_at"
    private const val POLL_MS = 4_000L
    private const val EVENT_DEBOUNCE_MS = 1_200L
    private const val MAX_KNOWN = 800
    private const val MAX_FAILED = 120
    private const val PERIODIC_JOB_ID = 7402

    data class InboxCandidate(
        val name: String,
        val size: Long,
        val lastModified: Long,
        val file: File? = null,
        val docUri: Uri? = null,
        val origin: String,
        val sig: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val setupLock = Any()
    private val observerLock = Any()
    private val pending = HashMap<String, Long>()
    private var observers = ArrayList<FileObserver>()
    private var observerKey = ""
    private var contentObserver: ContentObserver? = null
    private var pollJob: Job? = null
    private var debounceJob: Job? = null
    @Volatile private var started = false
    @Volatile private var scanFlowActive = false

    private val _lastMessage = MutableStateFlow("")
    val lastMessage: StateFlow<String> = _lastMessage.asStateFlow()
    private val _lastScanAt = MutableStateFlow(0L)
    val lastScanAt: StateFlow<Long> = _lastScanAt.asStateFlow()

    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (started) return
            started = true
        }
        appRes = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _lastMessage.value = prefs.getString(KEY_LAST_MSG, "") ?: ""
        _lastScanAt.value = prefs.getLong(KEY_LAST_AT, 0L)
        // v1.24：目录扫描 / 注册 FileObserver 全部放到 IO 线程，避免 Application.onCreate 和 onResume 在主线程扫下载目录造成卡顿
        scope.launch { runSetup(app) }
        schedulePeriodicJobAsync(app)
        pollJob = scope.launch {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            while (isActive) {
                // 没授权「所有文件访问」也没授权账单文件夹时，降到 30 秒才检查一次状态，避免空转耗电；
                // 用户去系统设置授权后回到轻记，MainActivity.onResume 会立刻调用 refresh() 恢复 4 秒监听
                val hasAny = runCatching {
                    BillAutoDiscovery.hasAccess(app) || BillAutoDiscovery.hasTreeReadAccess(app, treeUri(prefs))
                }.getOrDefault(false)
                delay(if (hasAny) POLL_MS else 30_000L)
                if (hasAny) runCatching { scanInternal(app, includeKnown = false, notify = true) }
            }
        }
    }

    private fun runSetup(app: Context) {
        synchronized(setupLock) {
            runCatching { seedIfNeeded(app) }
            runCatching { armObservers(app) }
            runCatching { schedulePeriodicJob(app) }
        }
    }

    private fun schedulePeriodicJobAsync(app: Context) {
        scope.launch { synchronized(setupLock) { runCatching { schedulePeriodicJob(app) } } }
    }

    /** 无障碍「下载并导入」流程运行期间暂停常驻监听，避免两套流程同时搬移同一个文件；结束后自动恢复 */
    fun setScanFlowActive(active: Boolean) {
        scanFlowActive = active
        if (!active) {
            appRes?.let { scheduleScan(it, 800L) }
        }
    }

    /** 权限 / 文件夹变化或回到前台时调用：重挂监听并立刻扫一次 */
    fun refresh(context: Context) {
        val app = context.applicationContext
        if (!started) start(app)
        // v1.24：不在主线程做目录枚举 / 读 SharedPreferences，全部放到 IO 协程
        scope.launch {
            runSetup(app)
            scheduleScan(app, 500L)
        }
    }

    /** 注册 15 分钟周期兜底任务：即使轻记进程被系统回收，也能被 JobScheduler 拉起后扫一次下载目录 */
    fun schedulePeriodicJob(context: Context) {
        val app = context.applicationContext
        runCatching {
            val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val hasAny = BillAutoDiscovery.hasAccess(app) || BillAutoDiscovery.hasTreeReadAccess(app, treeUri(prefs))
            if (!hasAny) {
                // 没有开启自动识别也没有授权账单文件夹：取消兜底任务，不空转耗电
                if (js.getPendingJob(PERIODIC_JOB_ID) != null) js.cancel(PERIODIC_JOB_ID)
                return
            }
            if (js.getPendingJob(PERIODIC_JOB_ID) != null) return
            val info = JobInfo.Builder(PERIODIC_JOB_ID, ComponentName(app, BillWatchJobService::class.java))
                .setPeriodic(15 * 60_000L)
                .setPersisted(true)
                .build()
            js.schedule(info)
        }
    }

    private fun scheduleScan(app: Context, delayMs: Long) {
        if (debounceJob?.isActive == true) return
        debounceJob = scope.launch {
            delay(delayMs)
            runCatching { scanInternal(app, includeKnown = false, notify = true) }
            // 新下载可能创建子目录，顺便重挂观察者
            armObservers(app)
        }
    }

    private fun seedIfNeeded(app: Context) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        val tree = treeUri(prefs)
        val hasAccess = BillAutoDiscovery.hasAccess(app) || BillAutoDiscovery.hasTreeReadAccess(app, tree)
        if (!hasAccess) return
        // 首次启动：14 天前的旧文件记为基线，最近下载的账单留作“待处理”，这样升级后刚下载的账单能立即被自动导入
        val twoWeeksAgo = System.currentTimeMillis() - 14L * 24 * 60 * 60 * 1000L
        val oldSigs = collectCandidates(app, tree)
            .filter { it.lastModified in 1 until twoWeeksAgo }
            .map { it.sig }
            .toSet()
        prefs.edit()
            .putStringSet(KEY_KNOWN, HashSet(oldSigs.toList().takeLast(MAX_KNOWN)))
            .putBoolean(KEY_SEEDED, true)
            .apply()
    }

    private fun treeUri(prefs: SharedPreferences): Uri? =
        prefs.getString("bill_tree_uri", null)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }

    private fun knownOf(prefs: SharedPreferences): MutableSet<String> =
        LinkedHashSet(prefs.getStringSet(KEY_KNOWN, emptySet()) ?: emptySet())

    private fun failedOf(prefs: SharedPreferences): MutableSet<String> =
        LinkedHashSet(prefs.getStringSet(KEY_FAILED, emptySet()) ?: emptySet())

    private fun saveSets(prefs: SharedPreferences, known: Set<String>, failed: Set<String>) {
        val k = LinkedHashSet(known.toList().takeLast(MAX_KNOWN))
        val f = LinkedHashSet(failed.toList().takeLast(MAX_FAILED))
        prefs.edit().putStringSet(KEY_KNOWN, k).putStringSet(KEY_FAILED, f).apply()
    }

    private fun collectCandidates(app: Context, tree: Uri?): List<InboxCandidate> {
        val out = ArrayList<InboxCandidate>()
        val seenMeta = HashSet<String>()
        val archivePath = runCatching { BillAutoDiscovery.archiveDir().canonicalPath }.getOrNull()
        if (BillAutoDiscovery.hasAccess(app)) {
            for (d in runCatching { BillAutoDiscovery.listMatchingIn(BillAutoDiscovery.roots()) }.getOrDefault(emptyList())) {
                if (d.name == BillVault.MERGED_NAME) continue
                // 已在「下载/轻记账单」里的文件由合并流程管理，不再当作新下载文件反复导入
                val parentPath = runCatching { d.file.parentFile?.canonicalPath }.getOrNull()
                if (archivePath != null && parentPath == archivePath) continue
                // v1.24：签名只由 文件名+大小+修改时间 组成（不带路径/来源）。
                // 旧签名带路径后，账单被移入授权文件夹 / 下载/轻记账单 换了路径，会以新签名被再次检测、重复导入一遍。
                if (!seenMeta.add("${d.name}|${d.size}|${d.lastModified}")) continue
                val sig = "${d.name}|${d.size}|${d.lastModified}"
                out.add(InboxCandidate(d.name, d.size, d.lastModified, file = d.file, origin = "disk", sig = sig))
            }
        }
        if (BillAutoDiscovery.hasTreeReadAccess(app, tree)) {
            for (c in runCatching { BillScanner.listCandidates(app, tree!!) }.getOrDefault(emptyList())) {
                if (c.name == BillVault.MERGED_NAME) continue
                val meta = "${c.name}|${c.size}|${c.lastModified}"
                if (!seenMeta.add(meta)) continue
                out.add(InboxCandidate(c.name, c.size, c.lastModified, docUri = c.docUri, origin = "saf", sig = meta))
            }
        }
        return out.sortedByDescending { it.lastModified }
    }

    /** v1.22：和常驻监听共用一个互斥锁，手动导入/合并时不会被后台扫描同时搬移同一个文件 */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    /**
     * 扫描并自动导入新账单；includeKnown=true 时忽略已知/失败记录并重新处理全部匹配文件。
     * 返回给 UI 的摘要；never throw。
     */
    suspend fun scanNow(context: Context, includeKnown: Boolean = false, notify: Boolean = true): String {
        return runCatching { scanInternal(context.applicationContext, includeKnown, notify) }
            .getOrElse { tr("自动检测失败：${it.message ?: "未知错误"}") }
    }

    private suspend fun scanInternal(app: Context, includeKnown: Boolean, notify: Boolean): String = mutex.withLock {
        if (scanFlowActive) return@withLock ""
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tree = treeUri(prefs)
        val hasDisk = BillAutoDiscovery.hasAccess(app)
        val hasTree = BillAutoDiscovery.hasTreeReadAccess(app, tree)
        if (!hasDisk && !hasTree) return@withLock ""

        val candidates = collectCandidates(app, tree)
        val known = knownOf(prefs)
        val failed = failedOf(prefs)
        val now = SystemClock.elapsedRealtime()

        val fresh = ArrayList<InboxCandidate>()
        for (c in candidates) {
            if (includeKnown) {
                fresh.add(c)
                continue
            }
            if (c.sig in known || c.sig in failed) continue
            // v1.39：刚写入 / 下载工具还在追加内容的文件先不读，避免读到半截文件（末尾截断会让解码和解析都出错）
            if (c.lastModified > 0 && System.currentTimeMillis() - c.lastModified < 1500L) {
                pending[c.sig] = now
                continue
            }
            val firstSeen = pending[c.sig]
            if (firstSeen == null) {
                pending[c.sig] = now
                continue
            }
            if (now - firstSeen < 900L) continue
            fresh.add(c)
        }
        val currentSigs = candidates.map { it.sig }.toSet()
        pending.keys.retainAll(currentSigs)

        if (fresh.isEmpty()) {
            if (includeKnown) {
                setLast(app, if (candidates.isEmpty()) tr("没有发现账单文件：请确认文件已保存到「下载 / 文档」且文件名含「账单 / 流水 / 明细 / 订单 / 导出」等关键词。") else tr("扫描完成：发现 ${candidates.size} 个账单文件，但均未通过解析或已在账本中。"))
            }
            return@withLock ""
        }

        val repo = (app as? LightLedgerApp)?.repository ?: return@withLock ""
        repo.awaitReady()
        val categories = repo.categories.value
        val treeWritable = tree != null && BillAutoDiscovery.hasTreeWriteAccess(app, tree)

        var totalAdded = 0
        var totalDup = 0
        var doneCount = 0
        var failCount = 0
        val details = ArrayList<String>()

        for (c in fresh) {
            // v1.22：同一批文件里，前一个文件触发的合并可能已经把它们合并进「轻记合并账单.csv」并删除原文件，
            // 这些文件的内容已经通过合并记录入库，不能再当成解析失败
            val alreadyMergedAway = when {
                c.origin == "disk" && c.file != null -> !c.file.exists()
                c.origin == "saf" && c.docUri != null -> isDocumentGone(app, c.docUri)
                else -> false
            }
            if (alreadyMergedAway) {
                known.add(c.sig); pending.remove(c.sig)
                continue
            }
            val bytes = try {
                if (c.origin == "disk" && c.file != null) BillAutoDiscovery.readBytes(c.file)
                else c.docUri?.let { BillScanner.readBytes(app, it) }
            } catch (_: Throwable) {
                null
            }
            if (bytes == null || bytes.isEmpty()) {
                failed.add(c.sig); pending.remove(c.sig); failCount++
                continue
            }
            val parsed = try {
                BillImporter.parse(c.name, bytes, categories)
            } catch (e: Throwable) {
                failed.add(c.sig); pending.remove(c.sig); failCount++
                details.add(tr("· ${c.name} → 无法解析：${e.message ?: tr("格式不匹配")}"))
                continue
            }
            if (parsed.records.isEmpty()) {
                failed.add(c.sig); pending.remove(c.sig); failCount++
                details.add(tr("· ${c.name} → 未发现收支记录（跳过 ${parsed.skipped} 条）"))
                continue
            }

            val (ins, dup) = repo.addRecordsBulk(parsed.records)
            totalAdded += ins
            totalDup += dup

            // 移动到用户选择的账单文件夹（优先）或 下载/轻记账单，再合并成一份
            var moveDesc: String? = null
            if (c.origin == "disk" && c.file != null) {
                moveDesc = BillAutoDiscovery.archive(app, tree, c.file, c.name, bytes)
            }
            var mergeSummary = MergeSummary()
            val mergePair: Pair<MergeSummary, List<com.zhaoyao.lightledger.data.TxRecord>> = if (treeWritable) {
                runCatching {
                    BillVault.consolidate(
                        app, tree, categories, deleteSources = true, includeDisk = false,
                        safRootOnly = c.origin == "disk",
                    )
                }.getOrDefault(MergeSummary() to emptyList())
            } else if (hasDisk) {
                runCatching {
                    BillVault.consolidate(
                        app, null, categories, deleteSources = true, includeDisk = true,
                        diskScope = BillAutoDiscovery.archiveDir(),
                    )
                }.getOrDefault(MergeSummary() to emptyList())
            } else {
                MergeSummary() to emptyList()
            }
            mergeSummary = mergePair.first
            // v1.22：合并时可能顺带并入同一文件夹里其它还没导入的账单（随后原文件会被删除），
            // 必须把合并账单里的记录也补写进账本（账本按交易单号 / 时间金额去重，不会重复），否则只留在文件里没记上账
            if (mergePair.second.isNotEmpty()) {
                runCatching { repo.addRecordsBulk(mergePair.second) }.getOrNull()?.let { (extraIn, extraDup) ->
                    totalAdded += extraIn
                    totalDup += extraDup
                }
            }

            // 处理完成后记为已知，避免同一文件被轮询重复导入
            known.add(c.sig)
            failed.remove(c.sig)
            pending.remove(c.sig)
            doneCount++

            val where = moveDesc ?: when {
                treeWritable && c.origin == "saf" -> tr("已合并到已授权账单文件夹")
                treeWritable -> tr("已合并到已授权账单文件夹")
                mergeSummary.mergedWritten -> tr("已合并到 下载/轻记账单/${BillVault.MERGED_NAME}")
                else -> tr("原文件保留在原位置")
            }
            details.add(tr("· ${c.name} → ${parsed.label}：新增 $ins 笔，重复 $dup 笔；$where"))
        }

        saveSets(prefs, known, failed)

        val msg = if (doneCount == 0) {
            val first = details.firstOrNull() ?: ""
            tr("检测到 ${fresh.size} 个疑似账单文件，但都未能导入（可能需要先解压加密压缩包或另存为 csv/xlsx）。$first")
        } else {
            buildString {
                append(tr("自动检测到 ${doneCount} 个账单文件：新增 $totalAdded 笔，跳过重复 $totalDup 笔"))
                if (failCount > 0) append(tr("；另有 $failCount 个未能解析（已保留原文件）"))
                append("。")
                if (details.isNotEmpty()) append("\n").append(details.take(4).joinToString("\n"))
            }
        }
        setLast(app, msg)
        if (notify && (doneCount > 0 || failCount > 0)) {
            val title = if (doneCount > 0) tr("账单已自动导入") else tr("检测到账单文件但无法解析")
            val text = if (doneCount > 0) tr("自动检测到 ${doneCount} 个账单文件：新增 $totalAdded 笔，已自动去重合并") else msg
            Notifier.notifyBillImport(app, title, text)
        }
        msg
    }

    /** 查询 SAF 文档是否已被删除 / 不再存在（合并后原文件被删时为 true） */
    private fun isDocumentGone(app: Context, docUri: Uri): Boolean {
        return try {
            app.contentResolver.query(
                docUri,
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null, null, null,
            )?.use { c -> !c.moveToFirst() } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private fun setLast(app: Context, msg: String) {
        val now = System.currentTimeMillis()
        _lastMessage.value = msg
        _lastScanAt.value = now
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_MSG, msg)
            .putLong(KEY_LAST_AT, now)
            .apply()
    }

    private fun armObservers(app: Context) {
        synchronized(observerLock) {
            armObserversLocked(app)
        }
    }

    private fun armObserversLocked(app: Context) {
        if (!BillAutoDiscovery.hasAccess(app)) {
            stopObserversLocked()
            return
        }
        val dirs = runCatching { BillAutoDiscovery.watchDirs() }.getOrDefault(emptyList())
        val key = dirs.joinToString("|") { it.absolutePath }
        if (key != observerKey) {
            stopObserversLocked()
            observerKey = key
            val mask = FileObserver.CREATE or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or
                FileObserver.MODIFY or FileObserver.MOVED_FROM or FileObserver.DELETE
            for (dir in dirs) {
                try {
                    @Suppress("DEPRECATION")
                    val obs = object : FileObserver(dir.absolutePath, mask) {
                        override fun onEvent(event: Int, path: String?) {
                            // 任意下载目录变化都去防抖扫描一次；扫描只匹配账单文件名
                            scheduleScan(app, EVENT_DEBOUNCE_MS)
                        }
                    }
                    obs.startWatching()
                    observers.add(obs)
                } catch (_: Throwable) {
                }
            }
        }
        if (contentObserver == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean, uri: Uri?) {
                        scheduleScan(app, EVENT_DEBOUNCE_MS)
                    }
                    override fun onChange(selfChange: Boolean, uri: Uri?, flags: Int) {
                        scheduleScan(app, EVENT_DEBOUNCE_MS)
                    }
                }
                app.contentResolver.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, obs)
                contentObserver = obs
            } catch (_: Throwable) {
            }
        }
    }

    private fun stopObserversLocked() {
        for (o in observers) runCatching { o.stopWatching() }
        observers.clear()
        observerKey = ""
        contentObserver?.let { obs -> appRes?.let { a -> runCatching { a.contentResolver.unregisterContentObserver(obs) } } }
        contentObserver = null
    }

    // 只保存 ApplicationContext 用于注销 ContentObserver，不会泄漏 Activity
    private var appRes: Context? = null

    /** 把当前匹配文件全部加入已知集合（手动合并 / 文件夹导入后调用，避免又被自动检测重复处理） */
    fun markCurrentAsKnown(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tree = treeUri(prefs)
        val known = knownOf(prefs)
        for (c in collectCandidates(app, tree)) known.add(c.sig)
        saveSets(prefs, known, failedOf(prefs))
    }
}
