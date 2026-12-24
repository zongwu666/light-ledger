package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.AppLanguage
import com.zhaoyao.lightledger.i18n.Lang
import com.zhaoyao.lightledger.i18n.tr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zhaoyao.lightledger.MockBillActivity
import com.zhaoyao.lightledger.MockPayActivity
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.Template
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService
import com.zhaoyao.lightledger.util.centsToPlain
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.monthKeyOf
import com.zhaoyao.lightledger.util.parseYuanToCents
import java.time.LocalDate

private fun isListenerEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
    return enabled.split(':').any { it.contains(context.packageName) }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    var name = tr("账单文件")
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
    } catch (_: Exception) {
    }
    return name
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    vm: LedgerViewModel,
    categories: List<Category>,
    templates: List<Template>,
    budgets: Map<String, Long>,
    themeMode: Int,
    dynamicColor: Boolean,
    onThemeModeChange: (Int) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    secureScreen: Boolean = true,
    onSecureScreenChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val (_, appVersionName) = remember { installedAppVersion(context) }
    val today = LocalDate.now()
    val monthKey = remember { monthKeyOf(today) }
    val budget = budgets[monthKey] ?: 0L

    var showBudget by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var resultMsg by remember { mutableStateOf<String?>(null) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var autoRecord by remember { mutableStateOf(prefs.getBoolean("auto_record", true)) }
    var listenerOn by remember { mutableStateOf(isListenerEnabled(context)) }
    var a11yOn by remember { mutableStateOf(AutoBillAccessibilityService.isServiceEnabled(context)) }
    val scanState by AutoBillAccessibilityService.state.collectAsState()
    val records by vm.records.collectAsState()
    var showScanConfirm by remember { mutableStateOf(false) }
    var showA11yGuide by remember { mutableStateOf(false) }
    var scanSourceChoice by remember { mutableStateOf("wechat") }
    var pendingFolderFlowSource by remember { mutableStateOf<String?>(null) }
    var pendingStartSource by remember { mutableStateOf<String?>(null) }
    var billFolderAuthorized by remember { mutableStateOf(!prefs.getString("bill_tree_uri", null).isNullOrBlank()) }
    // 进程被杀或重启后，仍显示上一次扫描结果（从本地 pref 读取）
    val persistedScanMsg = prefs.getString("last_scan_message", "") ?: ""
    val shownScanMsg = scanState.message.ifBlank { persistedScanMsg }

    // v1.7 付款后自动识别 + 隐私与安全中心
    var payWatchEnabled by remember { mutableStateOf(prefs.getBoolean("pay_watch_enabled", true)) }
    var payWatchWechat by remember { mutableStateOf(prefs.getBoolean("pay_watch_wechat", true)) }
    var payWatchAlipay by remember { mutableStateOf(prefs.getBoolean("pay_watch_alipay", true)) }
    var payWatchDetail by remember { mutableStateOf(prefs.getBoolean("pay_watch_detail", true)) }
    val payState by AutoBillAccessibilityService.payState.collectAsState()

    fun savePayPref(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        AutoBillAccessibilityService.refreshWatch(context)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerOn = isListenerEnabled(context)
                a11yOn = AutoBillAccessibilityService.isServiceEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val billPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri)
            val bytes = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            } catch (_: Exception) {
                ByteArray(0)
            }
            if (bytes.isEmpty()) resultMsg = tr("读取文件失败") else vm.importBill(name, bytes) { msg -> resultMsg = msg }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            prefs.edit().putString("bill_tree_uri", uri.toString()).apply()
            vm.importBillsFromFolder(uri) { msg -> resultMsg = msg }
        }
    }
    fun startAutoImport() {
        val saved = prefs.getString("bill_tree_uri", null)
        if (saved != null) {
            vm.importBillsFromFolder(Uri.parse(saved)) { msg -> resultMsg = msg }
        } else {
            folderPicker.launch(null)
        }
    }

    // 专给「下载并导入」用的账单文件夹授权：只存授权、不立刻批量导入旧文件；授权完自动继续刚才的流程
    val folderAuthPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            prefs.edit().putString("bill_tree_uri", uri.toString()).commit()
            billFolderAuthorized = true
            val src = pendingFolderFlowSource
            pendingFolderFlowSource = null
            if (src != null) {
                pendingStartSource = src
            } else {
                resultMsg = tr("账单文件夹已授权：以后把下载解压出的账单文件放进这个文件夹，轻记就能自动发现并导入。")
            }
        } else {
            pendingFolderFlowSource = null
        }
    }

    // 只负责“跳到系统无障碍列表 / 应用信息”，开关由用户在系统页面里自己打开——轻记绝不替你改任何设置
    fun openA11ySettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            resultMsg = tr("这台手机找不到无障碍设置页，请手动到：设置 → 更多设置 → 无障碍 → 无障碍功能，找到「轻记 · 下载并导入账单」并打开。")
        }
    }

    fun openAppDetails() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            )
        } catch (_: Exception) {
            resultMsg = tr("请手动打开：设置 → 应用设置 → 应用管理 → 轻记 → 右上角 ⋮")
        }
    }

    fun copyScanDiagnostic() {
        val txt = buildString {
            appendLine("轻记下载并导入诊断")
            appendLine("时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
            appendLine("系统：Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）/ ${Build.MANUFACTURER} ${Build.MODEL} / ${Build.DISPLAY}")
            appendLine("无障碍开关：${if (a11yOn) "已开启" else "未开启"}（isServiceEnabled=${AutoBillAccessibilityService.isServiceEnabled(context)}）")
            appendLine("账单文件夹：${if (billFolderAuthorized) "已授权" else "未授权"}")
            appendLine("流程状态：running=${scanState.running} stage=${scanState.stage} imported=${scanState.imported} skipped=${scanState.skipped}")
            appendLine("结果：${shownScanMsg.ifBlank { "（无）" }}")
            if (scanState.actions.isNotEmpty()) {
                appendLine("操作记录：")
                scanState.actions.forEach { appendLine("· $it") }
            }
        }
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("LightLedger scan diagnostic", txt))
            resultMsg = tr("诊断信息已复制，可直接粘贴发给我排查。")
        } catch (_: Exception) {
            resultMsg = txt
        }
    }

    fun beginAutoScan(mock: Boolean, source: String = "wechat") {
        showScanConfirm = false
        if (!AutoBillAccessibilityService.isServiceEnabled(context)) {
            a11yOn = false
            showA11yGuide = true
            return
        }
        a11yOn = true
        // 真实流程需要先授权账单文件夹：没授权就弹系统文件夹选择器，选完自动继续
        if (!mock && prefs.getString("bill_tree_uri", null).isNullOrBlank()) {
            pendingFolderFlowSource = source
            try {
                folderAuthPicker.launch(null)
            } catch (_: Exception) {
                pendingFolderFlowSource = null
                resultMsg = tr("打不开系统文件夹选择器，请到下方「账单文件导入与备份（备用）」里先授权文件夹，再回来重试。")
            }
            return
        }
        // 关键：在轻记还是前台时，直接由 Activity 打开目标 App。
        // 澎湃 OS 会拦截后台服务拉起其他 App（后台弹出界面），这样就不会出现「点了没反应」。
        var prelaunch: String? = null
        try {
            if (mock) {
                context.startActivity(Intent(context, MockBillActivity::class.java))
                prelaunch = AutoBillAccessibilityService.MOCK_PACKAGE
            } else {
                val pkg = AutoBillAccessibilityService.targetPackageFor(context, source)
                if (pkg != null) {
                    val li = context.packageManager.getLaunchIntentForPackage(pkg)
                    if (li != null) {
                        context.startActivity(li)
                        prelaunch = pkg
                    }
                } else {
                    val label = if (source == "alipay") "支付宝" else "微信"
                    resultMsg = tr("没有检测到$label，请先安装并登录后再试。")
                    return
                }
            }
        } catch (_: Exception) {
            prelaunch = null
        }
        if (!AutoBillAccessibilityService.requestScan(context, mock, prelaunch, if (mock) null else source)) {
            a11yOn = AutoBillAccessibilityService.isServiceEnabled(context)
            showA11yGuide = true
        }
    }

    LaunchedEffect(pendingStartSource) {
        val s = pendingStartSource ?: return@LaunchedEffect
        pendingStartSource = null
        beginAutoScan(mock = false, source = s)
    }

    val backupCreate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val json = pendingExportJson
        if (uri != null && json != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                resultMsg = tr("备份已导出成功")
            } catch (e: Exception) {
                resultMsg = tr("导出失败：${e.message ?: tr("无法写入文件")}")
            }
        }
        pendingExportJson = null
    }

    val backupOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = try {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (_: Exception) {
                ""
            }
            if (text.isBlank()) resultMsg = tr("读取备份文件失败") else vm.importBackup(text) { msg -> resultMsg = msg }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("我的"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        // 预算
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("本月预算"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (budget > 0) centsToYuan(budget) else tr("还没设置"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = { showBudget = true }) { Text(tr("设置")) }
            }
        }

        // 效率工具
        SectionCard {
            Text(tr("效率工具"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("🧩 分类管理"), modifier = Modifier.weight(1f))
                TextButton(onClick = { showCategories = true }) { Text(tr("管理")) }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("⚡ 常用模板"), modifier = Modifier.weight(1f))
                TextButton(onClick = { showTemplates = true }) { Text(tr("管理")) }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(tr("📱 桌面小组件"))
                    Text(
                        tr("长按桌面空白处 → 小部件 → 轻记"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 自动记账
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("付款后提醒记账"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("检测到微信 / 支付宝 / 淘宝 / 京东 / 拼多多 / 美团等付款成功，弹出通知（澎湃岛 / 悬浮横幅）让你选「记一笔」或「不记」。点「记一笔」才会保存，不点不会偷偷记；锁屏只显示脱敏文案，不显示金额和商户"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoRecord,
                    onCheckedChange = { checked ->
                        autoRecord = checked
                        prefs.edit().putBoolean("auto_record", checked).apply()
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (listenerOn) tr("✅ 通知使用权已开启") else tr("⚠️ 还没开启通知使用权"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (listenerOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Exception) {
                        resultMsg = tr("这台手机找不到通知使用权设置，请到 设置 → 通知 → 通知使用权 里手动打开「轻记」")
                    }
                }) { Text(if (listenerOn) tr("查看") else tr("去开启")) }
            }
        }

// 无障碍下载并导入账单（v1.15：多窗口 + 锚点校验 + 手势兜底，走真实「右上角更多」路径）
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("无障碍下载并导入账单"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("开启无障碍后，轻记自动打开微信 / 支付宝：若停在聊天页会先按「返回」回到首页（绝不点聊天内容），再按白名单逐页导航（微信：我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账；支付宝：我的 → 账单 → 右上角更多 → 开具交易流水证明 → 用于个人对账）。每一步都校验页面锚点，点不动时用手势兜底，遇到身份验证 / 邮箱 / 密码 / 申请按钮立即停手；后续由你自己完成，轻记只监听已授权文件夹里的新账单文件并自动解析、分类去重、导入。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (a11yOn) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        if (a11yOn) tr("已开启") else tr("未开启"),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (a11yOn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                tr("v1.16：微信新版会屏蔽无障碍节点，改用本机离线 OCR 认页面文字并逐页点白名单；自动把账单时间设为「自定义时间」：结束=当天、开始=去年今天（正好一年），每次按当天重新计算；截图只在内存识别，不保存、不上传。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(tr("🛡 下载并导入，五条硬规矩"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("① 启动时若停在聊天页，只按系统「返回」回首页（最多 5 次），绝不点聊天文字 / 头像 / 输入框；\n") +
                            tr("② 只点白名单导航：我 / 我的 / 服务 / 钱包 / 账单 / 更多 / 下载账单 / 常见问题 / 开具交易流水证明 / 用于个人对账；每一步核对页面锚点，点不动才用手势兜底；\n") +
                            tr("③ 绝不点「申请」、下一步、支付、转账、确认、密码、验证码、开通、设置等按钮，不输入一个字；页面出现身份验证 / 邮箱 / 输入框 / 密码立即停手；\n") +
                            tr("④ 到「用于个人对账」后的页面只监听你授权文件夹里的新账单文件，解析入库、自动分类去重；\n") +
                            tr("⑤ 随时能停：通知栏和这里都能一键停止，15 分钟没等到文件自动结束。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (a11yOn) tr("✅ 无障碍服务已开启") else tr("⚠️ 还没开启无障碍服务"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (a11yOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { if (a11yOn) openA11ySettings() else showA11yGuide = true }) { Text(if (a11yOn) tr("查看") else tr("去开启")) }
            }
            if (!a11yOn) {
                Text(
                    tr("点「去开启」只会跳到系统的无障碍列表，由你自己打开「轻记 · 下载并导入账单」；轻记不会替你改任何开关。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { showA11yGuide = true }) {
                    Text(tr("开关是灰色的 / 打不开？点我看澎湃 OS 开启步骤"))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (billFolderAuthorized) tr("✅ 已授权账单文件夹") else tr("⚠️ 还没授权账单文件夹"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (billFolderAuthorized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = {
                    pendingFolderFlowSource = null
                    folderAuthPicker.launch(null)
                }) { Text(if (billFolderAuthorized) tr("更换文件夹") else tr("去授权")) }
            }
            Text(
                tr("建议在手机「下载」里新建「轻记账单」文件夹并授权给它；轻记只读取这个文件夹里你放进去的账单文件。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (scanState.running) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(
                    scanState.stage.ifBlank { tr("下载并导入中…") },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (scanState.actions.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(tr("正在执行："), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    scanState.actions.takeLast(8).forEach { a ->
                        Text("· $a", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { AutoBillAccessibilityService.requestStop() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(tr("停止")) }
            } else {
                Button(
                    onClick = {
                        if (a11yOn) {
                            scanSourceChoice = "wechat"
                            showScanConfirm = true
                        } else showA11yGuide = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("微信：一键下载并导入账单")) }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        if (a11yOn) {
                            scanSourceChoice = "alipay"
                            showScanConfirm = true
                        } else showA11yGuide = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("支付宝：一键下载并导入账单")) }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { if (a11yOn) beginAutoScan(mock = true) else showA11yGuide = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("🧪 先演练：从模拟聊天页回首页并下载账单")) }
                Text(
                    tr("演练只打开轻记自带的模拟页（先故意停在聊天页），完整模拟真机路径：返回首页 → 我 → 服务 → 钱包 → 账单 → 右上角「更多」（故意只能用手指点）→ 独立弹层窗口里的「下载账单」→「用于个人对账」→ 时间页，再点「模拟下载账单文件」自动解析导入，校验后自动清掉演练记录，不会污染真实账本。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (shownScanMsg.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(tr("上次导入结果"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(shownScanMsg, style = MaterialTheme.typography.bodySmall)
                        if (scanState.actions.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(tr("操作记录（只做了这些）："), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            scanState.actions.takeLast(14).forEach { a ->
                                Text("· $a", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        TextButton(onClick = { copyScanDiagnostic() }) {
                            Text(tr("复制诊断信息（排查失败用）"))
                        }
                    }
                }
            }
        }

        // 付款后自动识别（v1.7）
        SectionCard {
            val payChipOk = a11yOn && payWatchEnabled && payState.listening
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("付款后自动识别（支付成功页）"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("付完款后，轻记只读当前「支付成功 / 账单详情」页上的文字，识别金额和商户，立刻在屏幕底部弹出确认卡（同时发通知 / 澎湃岛）。点「记一笔」才会打开记账面板，点保存才入库；不点不记。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = when {
                        payChipOk -> MaterialTheme.colorScheme.primaryContainer
                        payWatchEnabled && a11yOn -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                ) {
                    Text(
                        when {
                            !a11yOn -> tr("未开无障碍")
                            !payWatchEnabled -> tr("已暂停")
                            payState.listening -> tr("🟢 监听中")
                            else -> tr("等待连接")
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (payChipOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!a11yOn) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("⚠️ 需要先在系统无障碍列表里开启「轻记 · 下载并导入账单」"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { showA11yGuide = true }) { Text(tr("去开启")) }
                }
                Text(
                    tr("点「去开启」只会跳到系统无障碍列表，由你自己打开；轻记不会替你改任何开关。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            PaySwitchRow(
                title = tr("付款后自动识别总开关"),
                subtitle = tr("关闭后完全不读支付页面，常驻通知也一起收起"),
                checked = payWatchEnabled,
            ) { checked ->
                payWatchEnabled = checked
                savePayPref("pay_watch_enabled", checked)
            }
            HorizontalDivider()
            PaySwitchRow(
                title = tr("支付宝"),
                subtitle = tr("识别支付成功页与账单详情页（大字号金额在「交易成功」上方也能读）"),
                checked = payWatchAlipay,
            ) { checked ->
                payWatchAlipay = checked
                savePayPref("pay_watch_alipay", checked)
            }
            HorizontalDivider()
            PaySwitchRow(
                title = tr("微信"),
                subtitle = tr("微信 8.0.81 起限制第三方无障碍读取账单 / 成功页，读不到时会提示改用账单文件导入（不做任何绕过）"),
                checked = payWatchWechat,
            ) { checked ->
                payWatchWechat = checked
                savePayPref("pay_watch_wechat", checked)
            }
            HorizontalDivider()
            PaySwitchRow(
                title = tr("也识别账单详情页（补录）"),
                subtitle = tr("只补录 24 小时内的新账单；账本里已有同金额记录时静默跳过，不打扰"),
                checked = payWatchDetail,
            ) { checked ->
                payWatchDetail = checked
                savePayPref("pay_watch_detail", checked)
            }
            Spacer(Modifier.height(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(tr("识别状态"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            !a11yOn -> tr("⚪ 还没开启无障碍服务：先在系统无障碍列表里打开「轻记 · 下载并导入账单」")
                            !payWatchEnabled -> tr("⚪ 已暂停：打开总开关后恢复只读识别")
                            payState.listening -> tr("🟢 正在监听：付完款看到支付成功页或账单详情页就会弹确认卡")
                            else -> tr("🟡 开关已开，等待系统连接无障碍服务…")
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (payState.lastHeadline.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(tr("上次识别：${payState.lastHeadline}"), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        if (payState.lastAction.isNotBlank()) {
                            Text(payState.lastAction, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (payState.wechatBlank) {
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("⚠️ 微信当前版本可能限制了第三方无障碍读取（连续读到空白页面）。这不是轻记故障，也不会去绕过：微信账单请用下方「账单文件导入」，或直接手动记一笔。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val mockPayCount = records.count { it.source == "mockpay" }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    when {
                        !a11yOn -> openA11ySettings()
                        !payWatchEnabled -> resultMsg = tr("请先打开上面的「付款后自动识别总开关」，再点演练。")
                        else -> try {
                            context.startActivity(Intent(context, MockPayActivity::class.java))
                        } catch (_: Exception) {
                            resultMsg = tr("打不开演练页，请从「我的」页重试。")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("🧪 演练：打开模拟支付宝支付成功页")) }
            if (mockPayCount > 0) {
                TextButton(onClick = {
                    vm.deleteBySource("mockpay") { n -> resultMsg = tr("已清理 $n 笔演练记录（不会动你的真实账本）") }
                }) { Text(tr("清理 $mockPayCount 笔演练记录")) }
            }
            Text(
                tr("演练只打开轻记自带的假页面（3 组假金额 / 商户），不会产生任何真实扣款，也不碰真实微信 / 支付宝；由此产生的记录来源是「演练支付」，可随时一键清理。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(tr("🛡 只读识别的安全边界"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("① 只读屏幕文字：付款识别全程零点击、零输入、不返回、不切页；\n") +
                            tr("② 检测到「请输入支付密码 / 确认支付 / 立即支付 / 付款码」等页面立即放弃，绝不打扰付款；\n") +
                            tr("③ 微信聊天 / 朋友圈 / 通讯录等页面连文字都不读，其他 App 的事件一律忽略；\n") +
                            tr("④ 同一页面 10 分钟内不重复提醒，120 秒内同金额不重复弹卡；\n") +
                            tr("⑤ 只改轻记自己的开关，不改系统 / 微信 / 支付宝任何设置；通知栏常驻通知可一键「暂停」。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 账单导入与备份
        SectionCard {
            Text(tr("账单文件导入与备份（备用）"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("微信：我 → 服务 → 钱包 → 账单 → 右上角 … → 下载账单 → 用于个人对账\n") +
                    tr("支付宝：我的 → 账单 → 右上角 … → 开具交易流水证明 → 用于个人对账\n") +
                    tr("京东：我的 → 我的钱包 → 我的账单 → 右上角 … → 导出账单\n") +
                    tr("淘宝 / 天猫 / 拼多多：电脑端「已买到的宝贝 / 我的订单」→ 导出订单（xlsx / csv）"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                tr("微信、支付宝发来的是带密码的压缩包，先解压出里面的 csv / xlsx。在手机「下载」里新建一个文件夹（如「轻记账单」），把账单都放进去，再点一键导入——系统不允许直接选「下载」根目录，选这个子文件夹就行。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { startAutoImport() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("从文件夹批量导入账单文件（备用）")) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("首次使用会请你选一次存放账单的文件夹，之后点一下就自动导入"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    prefs.edit().remove("bill_tree_uri").apply()
                    folderPicker.launch(null)
                }) { Text(tr("更换文件夹")) }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { billPicker.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("选择单个账单文件导入（csv / xlsx / zip）")) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        vm.exportBackup { json ->
                            pendingExportJson = json
                            backupCreate.launch(tr("轻记备份-${LocalDate.now()}.json"))
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("导出备份")) }
                OutlinedButton(
                    onClick = { backupOpen.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("从备份恢复")) }
            }
        }

        // 外观
        SectionCard {
            Text(tr("外观"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = themeMode == 0, onClick = { onThemeModeChange(0) }, label = { Text(tr("跟随系统")) })
                FilterChip(selected = themeMode == 1, onClick = { onThemeModeChange(1) }, label = { Text(tr("浅色")) })
                FilterChip(selected = themeMode == 2, onClick = { onThemeModeChange(2) }, label = { Text(tr("深色")) })
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("动态取色"), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        tr("Material You：跟随壁纸颜色（Android 12+）"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = dynamicColor, onCheckedChange = onDynamicColorChange)
            }
        }

        // 语言（v1.11：简体中文 / 繁體中文 / English / 한국어 / 日本語 / Русский / Français）
        SectionCard {
            Text(tr("语言"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("选择应用显示语言，立即生效"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = Lang.current == lang,
                        onClick = {
                            if (Lang.current != lang) {
                                Lang.set(context, lang)
                                (context as? android.app.Activity)?.recreate()
                            }
                        },
                        label = { Text("${lang.badge}  ${lang.nativeName}") },
                    )
                }
            }
        }

        // 隐私与安全中心（v1.7）
        SectionCard {
            Text(tr("隐私与安全中心"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("🛡 防截屏 / 防录屏保护"), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        tr("开启后：最近任务不显示账目缩略图、阻挡悬浮窗盖住轻记、Android 14+ 其他非读屏无障碍服务读不到轻记界面；读屏软件（TalkBack）不受影响，个别系统截屏提示受限属正常。默认开。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = secureScreen, onCheckedChange = onSecureScreenChange)
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(tr("🔒 本地加密与最小权限"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("· 商户名、备注、模板备注：用 Android Keystore 的 AES-256-GCM 加密后存储（密钥不可导出，旧数据首次启动自动迁移）；\n") +
                            tr("· 已禁用系统云备份与换机迁移（allowBackup=false + dataExtractionRules），账本不会被同步上云；\n") +
                            tr("· 默认离线：只有「检测更新 / 自动检查更新」时才访问 GitHub 更新源并下载 APK（校验 SHA-256），不携带账号、设备标识或账本内容；无账号、无第三方 SDK；通知锁屏只显示脱敏文案；\n") +
                            tr("· 未设置应用锁（打开即用）；\n") +
                            tr("· 金额、时间、分类仍明文存在本机数据库，方便排序与统计；导出的备份文件是明文 JSON，请妥善保管。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 检测更新（v1.10）
        UpdateCheckCard()

        // 关于
        SectionCard {
            Text(tr("关于轻记"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("v$appVersionName · 记账数据只存在本机，无账号\n") +
                    tr("更新源：github.com/${com.zhaoyao.lightledger.data.UpdateClient.REPO_OWNER}/${com.zhaoyao.lightledger.data.UpdateClient.REPO_NAME}\n") +
                    tr("适配 Redmi K70E / 澎湃OS 4（Android 17）"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showBudget) {
        BudgetDialog(
            initialCents = budget,
            monthLabel = "${today.monthValue}月",
            onDismiss = { showBudget = false },
            onConfirm = { cents ->
                vm.setBudget(monthKey, cents)
                showBudget = false
            },
        )
    }
    if (showCategories) {
        CategoryManagerDialog(
            categories = categories,
            onDismiss = { showCategories = false },
            onAdd = { name, emoji, type -> vm.addCategory(name, emoji, type) },
            onDelete = { id -> vm.deleteCategory(id) },
        )
    }
    if (showTemplates) {
        TemplateManagerDialog(
            templates = templates,
            categories = categories,
            onDismiss = { showTemplates = false },
            onAdd = { name, type, amountCents, categoryId, note -> vm.addTemplate(name, type, amountCents, categoryId, note) },
            onDelete = { id -> vm.deleteTemplate(id) },
        )
    }
    if (showA11yGuide) {
        AlertDialog(
            onDismissRequest = { showA11yGuide = false },
            title = { Text(tr("开启无障碍服务（澎湃 OS 4 / 小米）")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        tr("1. 打开「无障碍」：设置 → 更多设置 → 无障碍 → 无障碍功能，找到「轻记 · 下载并导入账单」并打开。\n") +
                            tr("2. 列表里没有 / 开关是灰色 / 打开又自动弹回：这是 Android 13+ 对侧载安装 App 的「受限设置」保护，不是轻记故障。点下面「打开应用信息」→ 右上角 ⋮（或「更多」）→ 允许受限设置，再回来打开无障碍。\n") +
                            tr("3. 回到轻记「我的」页，看到「✅ 无障碍服务已开启」后再点「微信 / 支付宝：一键下载并导入账单」。\n") +
                            tr("4. 若系统弹「轻记将查看屏幕内容」之类提示，选允许 / 继续。\n") +
                            tr("5. 若微信 / 支付宝能打开但没被自动操作，可在 应用信息 → 权限 里允许轻记「后台弹出界面」（可选）。\n") +
                            tr("6. 轻记只负责按白名单把页面带到「用于个人对账」用途页并自动导入授权文件夹里的账单文件；支付宝只选中用途卡片、绝不点「申请」，微信的下一步 / 时间 / 邮箱、身份验证、解压密码全部由你自己完成，轻记不碰、不输入、不读取。"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        tr("以上都只是在系统设置里跳转，轻记不会替你改任何开关，也不会碰支付、转账、密码等任何按钮。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { openAppDetails() }) { Text(tr("打开应用信息")) }
                    Button(onClick = { openA11ySettings() }) { Text(tr("去无障碍设置")) }
                }
            },
            dismissButton = { TextButton(onClick = { showA11yGuide = false }) { Text(tr("知道了")) } },
        )
    }
    if (showScanConfirm) {
        AlertDialog(
            onDismissRequest = { showScanConfirm = false },
            title = { Text(tr("开始下载并导入？")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("接下来轻记会："), fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("1. 打开微信 / 支付宝：若停在聊天页，只用系统「返回」回到首页（最多 5 次，绝不点聊天内容）；\n") +
                            tr("2. 只点白名单导航并逐页校验锚点：微信「我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账」，支付宝「我的 → 账单 → 右上角更多 → 开具交易流水证明 → 用于个人对账」（只选中用途卡片，绝不点「申请」）；点不动时自动改用手势点击兜底；\n") +
                            tr("3. 到「用于个人对账」后的页面立即停手：微信的时间选择 / 邮箱 / 身份验证，支付宝的「申请」、支付密码、时间范围、邮箱，全部由你自己完成；官方邮件里的加密压缩包由你自己解压；\n") +
                            tr("4. 把解压出的 csv / xlsx / zip 放进已授权文件夹，轻记自动发现新文件 → 解析 → 自动分类、去重 → 写入账本。"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        tr("不会做的：不读取聊天内容、不逐屏扫描、不输入任何文字、不点「申请」/ 下一步 / 支付 / 转账 / 确认 / 密码 / 验证码 / 设置等按钮；页面出现身份验证、邮箱、支付密码、输入框会立刻停手；不改任何设置，不碰邮箱。中途可在通知栏或这里点「停止」。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            confirmButton = { Button(onClick = { beginAutoScan(mock = false, source = scanSourceChoice) }) { Text(tr("我了解，开始")) } },
            dismissButton = { TextButton(onClick = { showScanConfirm = false }) { Text(tr("取消")) } },
        )
    }
    resultMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { resultMsg = null },
            title = { Text(tr("提示")) },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { resultMsg = null }) { Text(tr("知道了")) } },
        )
    }
}

@Composable
private fun PaySwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun BudgetDialog(initialCents: Long, monthLabel: String, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var text by remember { mutableStateOf(if (initialCents > 0) centsToPlain(initialCents) else "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("${monthLabel}预算")) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(tr("预算金额（元）")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("填 0 或留空表示取消预算"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(parseYuanToCents(text) ?: 0L) }) { Text(tr("保存")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryManagerDialog(
    categories: List<Category>,
    onDismiss: () -> Unit,
    onAdd: (String, String, Int) -> Unit,
    onDelete: (Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var emoji by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TYPE_EXPENSE) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier
                    .padding(16.dp)
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(tr("分类管理"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                for (t in listOf(TYPE_EXPENSE, TYPE_INCOME)) {
                    Text(
                        if (t == TYPE_EXPENSE) tr("支出分类") else tr("收入分类"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                    )
                    categories.filter { it.type == t }.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${c.emoji} ${tr(c.name)}", modifier = Modifier.weight(1f))
                            IconButton(onClick = { onDelete(c.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = tr("删除"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(tr("新增分类"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = emoji,
                        onValueChange = { emoji = it.take(2) },
                        label = { Text(tr("图标")) },
                        singleLine = true,
                        modifier = Modifier.width(84.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(tr("分类名")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = type == TYPE_EXPENSE, onClick = { type = TYPE_EXPENSE }, label = { Text(tr("支出")) })
                    FilterChip(selected = type == TYPE_INCOME, onClick = { type = TYPE_INCOME }, label = { Text(tr("收入")) })
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onAdd(name, emoji, type)
                            name = ""
                            emoji = ""
                        }
                    },
                    enabled = name.isNotBlank(),
                ) { Text(tr("添加分类")) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateManagerDialog(
    templates: List<Template>,
    categories: List<Category>,
    onDismiss: () -> Unit,
    onAdd: (String, Int, Long, Long, String) -> Unit,
    onDelete: (Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TYPE_EXPENSE) }
    var categoryId by remember { mutableLongStateOf(-1L) }
    val cats = categories.filter { it.type == type }
    if (cats.none { it.id == categoryId }) categoryId = cats.firstOrNull()?.id ?: -1L

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier
                    .padding(16.dp)
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(tr("常用模板"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("记一笔时点一下模板即可自动填好分类和金额"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (templates.isEmpty()) {
                    Text(tr("还没有模板"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                templates.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("${tr(t.name)} · ${centsToYuan(t.amountCents)} · ${tr(categories.firstOrNull { it.id == t.categoryId }?.name ?: "未分类")}"),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        IconButton(onClick = { onDelete(t.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = tr("删除"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(tr("新增模板"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(tr("名称")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it },
                        label = { Text(tr("金额")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.width(110.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = type == TYPE_EXPENSE, onClick = { type = TYPE_EXPENSE }, label = { Text(tr("支出")) })
                    FilterChip(selected = type == TYPE_INCOME, onClick = { type = TYPE_INCOME }, label = { Text(tr("收入")) })
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    cats.forEach { c ->
                        FilterChip(
                            selected = categoryId == c.id,
                            onClick = { categoryId = c.id },
                            label = { Text("${c.emoji} ${tr(c.name)}") },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val cents = parseYuanToCents(amount) ?: 0L
                        if (name.isNotBlank() && cents > 0 && categoryId > 0) {
                            onAdd(name, type, cents, categoryId, "")
                            name = ""
                            amount = ""
                        }
                    },
                    enabled = name.isNotBlank() && (parseYuanToCents(amount) ?: 0L) > 0,
                ) { Text(tr("添加模板")) }
            }
        }
    }
}