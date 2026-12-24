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
import com.zhaoyao.lightledger.util.BillImporter
import com.zhaoyao.lightledger.util.BillScanner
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

    fun addRecord(record: TxRecord, onAdded: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) { repo.addRecord(record) }
            checkBudgetCrossed(record)
            onAdded(id)
        }
    }

    fun updateRecord(record: TxRecord) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.updateRecord(record) } }
    }

    fun deleteRecord(id: Long) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.deleteRecord(id) } }
    }

    /** 清理内置演练页 / 演练支付页产生的记录（只删指定 source，不碰真实账本） */
    fun deleteBySource(source: String, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { repo.deleteBySource(source) }
            onDone(n)
        }
    }

    fun addCategory(name: String, emoji: String, type: Int) {
        viewModelScope.launch { withContext(Dispatchers.IO) { repo.addCategory(name, emoji, type) } }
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
                    val files = BillScanner.findBills(getApplication(), treeUri)
                    if (files.isEmpty()) {
                        return@withContext tr("这个文件夹里没找到账单文件。\n\n支持：微信 / 支付宝 / 京东账单（csv、xlsx、zip）和淘宝等购物 App 的订单导出（xlsx、csv），文件名里要带「账单」「订单」「微信」「支付宝」「淘宝」「京东」等字样。\n\n换个文件夹试试，比如「下载」。")
                    }
                    val sb = StringBuilder()
                    var totalInserted = 0
                    var totalDup = 0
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
                    tr("扫描到 ${files.size} 个账单文件：共新增 $totalInserted 笔，跳过重复 $totalDup 笔\n\n${sb.toString().trimEnd()}")
                } catch (e: Exception) {
                    tr("扫描文件夹失败：${e.message ?: tr("没有读取权限，请在下方点「更换扫描文件夹」重新授权")}")
                }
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