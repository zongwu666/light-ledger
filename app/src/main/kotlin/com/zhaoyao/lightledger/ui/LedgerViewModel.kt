package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.data.Template
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.util.BillAutoDiscovery
import com.zhaoyao.lightledger.util.BillImporter
import com.zhaoyao.lightledger.util.BillScanner
import com.zhaoyao.lightledger.util.BillVault
import com.zhaoyao.lightledger.util.MergeSummary
import com.zhaoyao.lightledger.util.MonthlyReportHtml
import com.zhaoyao.lightledger.util.MonthlyReportStore
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.monthKeyOf
import com.zhaoyao.lightledger.util.parseMonthKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

class LedgerViewModel(application: Application) : AndroidViewModel(application) {

    private val repo: LedgerRepository = (application as LightLedgerApp).repository

    val records: StateFlow<List<TxRecord>> = repo.records
    val categories: StateFlow<List<Category>> = repo.categories
    val templates: StateFlow<List<Template>> = repo.templates
    val budgets: StateFlow<Map<String, Long>> = repo.budgets
    val ready: StateFlow<Boolean> = repo.ready
    val migrationProgress: StateFlow<Int?> = repo.migrationProgress

    /** 从「付款后提醒」通知点「记一笔」带进来的预填内容，AppRoot 消费后弹记账面板 */
    private val _quickPrefill = MutableStateFlow<QuickAddPrefill?>(null)
    val quickPrefill: StateFlow<QuickAddPrefill?> = _quickPrefill

    fun proposeQuickAdd(prefill: QuickAddPrefill) {
        _quickPrefill.value = prefill
    }

    fun consumeQuickAdd() {
        _quickPrefill.value = null
    }

    /** v1.26：桌面小组件点击「记一笔」，AppRoot 消费后直接弹出新增记账面板 */
    private val _openAddRequest = MutableStateFlow(0L)
    val openAddRequest: StateFlow<Long> = _openAddRequest

    fun requestOpenAdd() {
        _openAddRequest.value = _openAddRequest.value + 1L
    }

    fun consumeOpenAdd() {
        _openAddRequest.value = 0L
    }

    /** v1.42：奶蛙月度总结查看器（HTML 由本地账本生成/读取，纯离线 WebView 展示） */
    data class MonthlyReportUiState(val yearMonth: String, val html: String)

    private val _monthlyReport = MutableStateFlow<MonthlyReportUiState?>(null)
    val monthlyReport: StateFlow<MonthlyReportUiState?> = _monthlyReport

    /**
     * 打开某个月的奶蛙月报：forceGenerate=true 时重新按当前账本生成（本月实时预览）；
     * 否则优先读取本地已保存的月报（通知点进来 / 往期列表），没有才现生成一份。
     */
    fun viewMonthlyReport(yearMonth: String, forceGenerate: Boolean = false) {
        viewModelScope.launch {
            val state = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                // v1.44：旧版 v1.42 手绘 SVG / v1.43 低清 GIF 月报直接视为过期，按当前 720p 3D 原片重新生成
                val cachedHtml = if (forceGenerate) null else MonthlyReportStore.readHtml(app, yearMonth)
                val cached = cachedHtml?.takeIf { it.contains(MonthlyReportHtml.VERSION_MARKER) }
                val html = cached ?: run {
                    runCatching {
                        repo.generateMonthlyReport(yearMonth, System.currentTimeMillis())
                        MonthlyReportStore.readHtml(app, yearMonth)
                    }.getOrNull()
                } ?: ""
                MonthlyReportUiState(yearMonth, html)
            }
            if (state.html.isNotBlank()) _monthlyReport.value = state
        }
    }

    fun closeMonthlyReport() {
        _monthlyReport.value = null
    }

    fun addRecord(record: TxRecord, onAdded: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) { repo.addRecord(record) }
            checkBudgetCrossed(record)
            onAdded(id)
        }
    }

    /** v1.19：等待写入完成并拿到 id，避免连续记多笔时「撤销」误删最新一笔 */
    suspend fun addRecordAndWait(record: TxRecord): Long {
        val id = withContext(Dispatchers.IO) { repo.addRecord(record) }
        if (id > 0) checkBudgetCrossed(record)
        return id
    }

    fun updateRecord(record: TxRecord) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.updateRecord(record) } }
    }

    fun deleteRecord(id: Long) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.deleteRecord(id) } }
    }

    /** v1.19：等删除真正落库后再显示可撤销提示，避免异步顺序错乱 */
    suspend fun deleteRecordAndWait(id: Long) {
        withContext(Dispatchers.IO) { repo.deleteRecord(id) }
    }

    /** v1.19：幂等恢复；沿用原 id，重复调用不会生成重复账单 */
    fun restoreRecord(record: TxRecord) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.restoreRecord(record) } }
    }

    suspend fun restoreRecordAndWait(record: TxRecord): Long =
        withContext(Dispatchers.IO) { repo.restoreRecord(record) }

    /** 清理内置演练页 / 演练支付页产生的记录（只删指定 source，不碰真实账本） */
    fun deleteBySource(source: String, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { repo.deleteBySource(source) }
            onDone(n)
        }
    }

    fun addCategory(name: String, emoji: String, type: Int, parentId: Long = 0L) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.addCategory(name, emoji, type, parentId) } }
    }

    fun renameCategory(id: Long, name: String) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.renameCategory(id, name) } }
    }

    fun deleteCategory(id: Long) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.deleteCategory(id) } }
    }

    fun addTemplate(name: String, type: Int, amountCents: Long, categoryId: Long, note: String) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.addTemplate(name, type, amountCents, categoryId, note) } }
    }

    fun deleteTemplate(id: Long) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.deleteTemplate(id) } }
    }

    fun setBudget(month: String, amountCents: Long) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.setBudget(month, amountCents) } }
    }

    /** 解析账单文件并导入，回调在主线程返回提示文案 */
    fun importBill(fileName: String, bytes: ByteArray, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    val result = BillImporter.parse(fileName, bytes, repo.categories.value)
                    if (result.records.isEmpty()) {
                        tr("「${result.label}」里没有可导入的收支记录（跳过 ${result.skipped} 条），可能文件格式不匹配")
                    } else {
                        val (inserted, dup) = repo.addRecordsBulk(result.records)
                        tr("已从${result.label}导入 $inserted 笔（自动分类完成），跳过重复 $dup 笔")
                    }
                } catch (e: Exception) {
                    tr("导入失败：${e.message ?: tr("无法解析该文件")}")
                }
            }
            onDone(msg)
        }
    }

    /** 扫描已授权的文件夹，把里面能识别的账单 / 订单文件一次性导入，回调在主线程返回明细 */
    fun importBillsFromFolder(treeUri: Uri, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    var fileCount = 0
                    var totalInserted = 0
                    var totalDup = 0
                    val sb = StringBuilder()
                    var pendingMsg: String? = null
                    com.zhaoyao.lightledger.util.BillInboxWatcher.exclusive {
                    val files = BillScanner.findBills(getApplication(), treeUri)
                    fileCount = files.size
                    if (files.isEmpty()) {
                        pendingMsg = tr("这个文件夹里没找到账单文件。\n\n支持：微信 / 支付宝 / 京东账单（csv、xlsx、zip）和淘宝等购物 App 的订单导出（xlsx、csv），文件名里要带「账单」「订单」「微信」「支付宝」「淘宝」「京东」等字样。\n\n换个文件夹试试，比如「下载」。")
                        return@exclusive
                    }
                    for (f in files) {
                        try {
                            val res = BillImporter.parse(f.name, f.bytes, repo.categories.value)
                            val (ins, dup) = repo.addRecordsBulk(res.records)
                            totalInserted += ins
                            totalDup += dup
                            if (res.records.isEmpty()) {
                                sb.append(tr("· ${f.name} → 没有可导入的记录（跳过 ${res.skipped} 条）\n"))
                            } else {
                                sb.append(tr("· ${f.name} → ${res.label}：新增 $ins 笔，重复 $dup 笔\n"))
                            }
                        } catch (e: Exception) {
                            sb.append(tr("· ${f.name} → 无法识别：${e.message ?: tr("格式不匹配")}\n"))
                        }
                    }
                    // v1.18：批量导入后顺手合并成一个账单并删除旧文件（无写权限时自动保留原文件）
                    val (sum, mergedRecs) = try {
                        BillVault.consolidate(getApplication(), treeUri, repo.categories.value, deleteSources = true)
                    } catch (_: Throwable) {
                        MergeSummary() to emptyList()
                    }
                    if (mergedRecs.isNotEmpty()) {
                        val (ins2, dup2) = repo.addRecordsBulk(mergedRecs)
                        totalInserted += ins2
                        totalDup += dup2
                    }
                    if (sum.mergedWritten) {
                        val line = tr("自动合并：{files} 份账单 → 轻记合并账单.csv，去重后 {records} 笔，删除旧账单 {del} 个，释放 {freed}").fill(
                            "files" to sum.filesMerged.toString(),
                            "records" to sum.mergedRecords.toString(),
                            "del" to sum.deletedFiles.toString(),
                            "freed" to formatBytes(sum.freedBytes),
                        )
                        sb.append("· ").append(line).append("\n")
                        if (sum.keptFiles.isNotEmpty()) {
                            sb.append("· ").append(tr("保留未合并文件：{names}").fill("names" to sum.keptFiles.take(4).joinToString("、")))
                                .append(if (sum.keptFiles.size > 4) "…" else "").append("\n")
                        }
                    } else if (files.size > 1) {
                        sb.append("· ").append(tr("暂时无法合并（文件夹没有写入/删除权限），原账单已保留；可到系统设置重新授权文件夹或开启自动识别。")).append("\n")
                    }
                    }
                    pendingMsg?.let { return@withContext it }
                    runCatching { com.zhaoyao.lightledger.util.BillInboxWatcher.markCurrentAsKnown(getApplication()) }
                    tr("扫描到 $fileCount 个账单文件：共新增 $totalInserted 笔，跳过重复 $totalDup 笔\n\n${sb.toString().trimEnd()}")
                } catch (e: Exception) {
                    tr("扫描文件夹失败：${e.message ?: tr("没有读取权限，请在下方点「更换扫描文件夹」重新授权")}")
                }
            }
            onDone(msg)
        }
    }

    /**
     * v1.18：一键「自动导入并合并账单」——扫描下载目录 / 轻记账单 / 已授权文件夹里的所有账单，
     * 去重导入后合并成一份「轻记合并账单.csv」，删除旧的重复账单文件，只留新的合并账单。
     */
    fun autoImportAndMerge(onDone: (String) -> Unit) {
        viewModelScope.launch {
            var shouldMarkKnown = false
            val msg = withContext(Dispatchers.IO) {
                try {
                    val app = getApplication<Application>()
                    val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
                    val savedTree = prefs.getString("bill_tree_uri", null)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    val tree = savedTree?.takeIf { BillAutoDiscovery.hasTreeReadAccess(app, it) }
                    val disk = runCatching { BillAutoDiscovery.hasAccess(app) }.getOrDefault(false)
                    if (!disk && tree == null) {
                        return@withContext if (savedTree != null) {
                            tr("之前选择的账单文件夹授权已失效，无法读取里面的账单。请在下方重新选择账单文件夹并允许修改内容，或开启自动识别后再试。")
                        } else {
                            tr("还没有开启「自动识别下载的账单」，也没有授权账单文件夹。请先在上面开启自动识别（系统设置里允许所有文件访问），或授权一个账单文件夹后再点自动导入。")
                        }
                    }
                    val pair = com.zhaoyao.lightledger.util.BillInboxWatcher.exclusive {
                        val (sum0, records0) = BillVault.consolidate(app, tree, repo.categories.value, deleteSources = true)
                        if (records0.isEmpty()) {
                            sum0 to (0 to 0)
                        } else {
                            sum0 to repo.addRecordsBulk(records0)
                        }
                    }
                    val sum = pair.first
                    val counts = pair.second
                    if (counts.first == 0 && counts.second == 0 && !sum.mergedWritten) {
                        return@withContext tr("没有找到可合并的账单文件。\n\n轻记只识别文件名含「账单 / 订单 / 导出 / 微信 / 支付宝 / 淘宝 / 京东 / 拼多多」等关键词的 csv / xlsx / zip（≤15MB），其他文件不会动。")
                    }
                    val ins = counts.first
                    val dup = counts.second
                    // v1.24：用布尔值记录合并是否成功，不再用翻译后的中文文案前缀判断（切换其他语言后旧判断会失效）
                    shouldMarkKnown = sum.mergedWritten || ins > 0 || dup > 0
                    val sb = StringBuilder()
                    if (sum.mergedWritten) {
                        sb.append(tr("已自动导入并合并：{files} 份账单合并成一份「轻记合并账单.csv」，去重后共 {records} 笔（本次新增 {ins} 笔，跳过重复 {dup} 笔）；删除旧账单 {del} 个，释放 {freed}。")
                            .fill(
                                "files" to sum.filesMerged.toString(),
                                "records" to sum.mergedRecords.toString(),
                                "ins" to ins.toString(),
                                "dup" to dup.toString(),
                                "del" to sum.deletedFiles.toString(),
                                "freed" to formatBytes(sum.freedBytes),
                            ))
                        sb.append("\n").append(tr("合并后的账单保存在已授权账单文件夹/轻记合并账单.csv（未授权则保存在「下载/轻记账单」），只保留这一份。"))
                    } else {
                        sb.append(tr("已识别 {records} 笔账单，但合并账单写入失败，原账单已保留。请开启自动识别或重新授权可写的账单文件夹后再试。")
                            .fill("records" to sum.mergedRecords.toString()))
                    }
                    if (sum.keptFiles.isNotEmpty()) {
                        sb.append("\n").append(tr("保留未合并文件：{names}（无法识别或没有删除权限）")
                            .fill("names" to (sum.keptFiles.take(5).joinToString("、") + if (sum.keptFiles.size > 5) "…" else "")))
                    }
                    sb.toString()
                } catch (e: Throwable) {
                    tr("自动导入并合并失败：{err}").fill("err" to (e.message ?: tr("未知错误")))
                }
            }
            if (shouldMarkKnown) {
                runCatching { com.zhaoyao.lightledger.util.BillInboxWatcher.markCurrentAsKnown(getApplication()) }
            }
            onDone(msg)
        }
    }

    fun exportBackup(password: String = "", onReady: (String) -> Unit) {
        viewModelScope.launch {
            val json = withContext(Dispatchers.IO) { repo.exportJson(password) }
            onReady(json)
        }
    }

    /** v1.38：导出为其他记账软件可导入的格式；失败时回调 null */
    fun exportCompat(formatKey: String, onReady: (ByteArray?) -> Unit) {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { repo.exportCompat(formatKey) }.getOrNull()
            }
            onReady(bytes)
        }
    }

    fun importBackup(text: String, password: String = "", onDone: (String, Boolean) -> Unit) {
        viewModelScope.launch {
            var ok = false
            val msg = withContext(Dispatchers.IO) {
                try {
                    val (inserted, dup) = repo.importJson(text, password)
                    ok = true
                    tr("恢复完成：新增 $inserted 笔流水，跳过重复 $dup 笔；分类、模板、预算已同步合并")
                } catch (e: com.zhaoyao.lightledger.util.BackupPasswordRequired) {
                    tr("这是加密备份，请输入备份密码后再恢复")
                } catch (e: com.zhaoyao.lightledger.util.BackupWrongPassword) {
                    tr("备份密码不正确，或备份文件已被改动，无法解密")
                } catch (e: IllegalArgumentException) {
                    tr("恢复失败：不是有效的轻记备份文件")
                } catch (e: Exception) {
                    tr("恢复失败：备份文件格式不正确")
                }
            }
            onDone(msg, ok)
        }
    }

    private fun checkBudgetCrossed(record: TxRecord) {
        if (record.type != TYPE_EXPENSE) return
        val month = monthKeyOf(record.timeMillis)
        val budget = repo.budgets.value[month] ?: return
        if (budget <= 0) return
        val ym: YearMonth = parseMonthKey(month)
        val start = ym.atDay(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val end = ym.plusMonths(1).atDay(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val total = repo.records.value
            .filter { it.type == TYPE_EXPENSE && it.timeMillis in start until end }
            .sumOf { it.amountCents }
        val before = total - record.amountCents
        if (before < budget && total >= budget) {
            val over = total > budget
            val text = if (over) {
                tr("${ym.monthValue}月已支出 ${centsToYuan(total)}，超出预算 ${centsToYuan(total - budget)}")
            } else {
                tr("${ym.monthValue}月已支出 ${centsToYuan(total)}，预算 ${centsToYuan(budget)} 已用完")
            }
            Notifier.notifyBudget(getApplication(), if (over) tr("预算超支了") else tr("本月预算已用完"), text)
        }
    }
}

private fun String.fill(vararg pairs: Pair<String, String>): String {
    var out = this
    for ((k, v) in pairs) out = out.replace("{$k}", v)
    return out
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 KB"
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
}
