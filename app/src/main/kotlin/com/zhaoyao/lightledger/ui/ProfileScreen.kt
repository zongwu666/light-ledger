package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.AppLanguage
import com.zhaoyao.lightledger.i18n.Lang
import com.zhaoyao.lightledger.i18n.tr

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zhaoyao.lightledger.MockBillActivity
import com.zhaoyao.lightledger.MockPayActivity
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.Template
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService
import com.zhaoyao.lightledger.service.PayNotificationListener
import com.zhaoyao.lightledger.util.A11ySetup
import com.zhaoyao.lightledger.util.BackupCodec
import com.zhaoyao.lightledger.util.CompatFormat
import com.zhaoyao.lightledger.util.LedgerExporter
import com.zhaoyao.lightledger.util.BillAutoDiscovery
import com.zhaoyao.lightledger.util.BillInboxWatcher
import com.zhaoyao.lightledger.util.MonthlyReportManager
import com.zhaoyao.lightledger.util.MonthlyReportSchedule
import com.zhaoyao.lightledger.util.MonthlyReportStore
import com.zhaoyao.lightledger.util.UsbStayAwake
import com.zhaoyao.lightledger.util.centsToPlain
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.monthKeyOf
import com.zhaoyao.lightledger.util.parseYuanToCents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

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
    val scope = rememberCoroutineScope()

    var showBudget by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var resultMsg by remember { mutableStateOf<String?>(null) }
    var autoRecord by remember { mutableStateOf(prefs.getBoolean("auto_record", true)) }
    var listenerOn by remember { mutableStateOf(PayNotificationListener.isListenerEnabled(context)) }
    // v1.32：「通知使用权已开」不等于监听服务真的连上了；订阅服务真实连接状态用于状态提示
    val notifyConnected by PayNotificationListener.connectedFlow.collectAsState()
    val xiaomiDevice = remember { PayNotificationListener.isXiaomiDevice() }
    var a11yOn by remember { mutableStateOf(AutoBillAccessibilityService.isServiceEnabled(context)) }
    var diskAccess by remember { mutableStateOf(BillAutoDiscovery.hasAccess(context)) }
    var persistedCatchupMsg by remember { mutableStateOf(prefs.getString("catchup_last_message", "") ?: "") }
    var batteryOk by remember { mutableStateOf(A11ySetup.isIgnoringBatteryOptimizations(context)) }
    // v1.37：权限中心逐项状态（每项一个按钮，需要哪个按哪个）
    var notificationOk by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    var installPermOk by remember {
        mutableStateOf(runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false))
    }
    var usbStayAwake by remember { mutableStateOf(UsbStayAwake.isEnabled(context)) }
    val scanState by AutoBillAccessibilityService.state.collectAsState()
    val records by vm.records.collectAsState()
    var showScanConfirm by remember { mutableStateOf(false) }
    var showA11yGuide by remember { mutableStateOf(false) }
    var showDiskGuide by remember { mutableStateOf(false) }
    var showImportSettings by remember { mutableStateOf(false) }
    var showStabilityGuide by remember { mutableStateOf(false) }
    var showScanResult by remember { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    var showPayDialog by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var scanSourceChoice by remember { mutableStateOf("wechat") }
    var billFolderAuthorized by remember {
        mutableStateOf(
            prefs.getString("bill_tree_uri", null)?.takeIf { it.isNotBlank() }?.let {
                BillAutoDiscovery.hasTreeReadAccess(context, Uri.parse(it))
            } ?: false
        )
    }
    var billFolderWritable by remember {
        mutableStateOf(
            BillAutoDiscovery.hasTreeWriteAccess(
                context,
                prefs.getString("bill_tree_uri", null)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            )
        )
    }
    // v1.22：区分「从未选择文件夹」和「选过但授权已失效」
    var savedFolderConfigured by remember {
        mutableStateOf(!prefs.getString("bill_tree_uri", null).isNullOrBlank())
    }
    val persistedScanMsg = prefs.getString("last_scan_message", "") ?: ""
    val shownScanMsg = scanState.message.ifBlank { persistedScanMsg }
    // v1.35：无障碍补漏最近账单的结果（优先显示本次运行总结，否则显示上次保存结果）
    val shownCatchupMsg = when {
        scanState.operation == "catchup" && scanState.message.isNotBlank() -> scanState.message
        persistedCatchupMsg.isNotBlank() -> persistedCatchupMsg
        else -> ""
    }
    // v1.22：常驻自动检测状态
    val watcherMsg by BillInboxWatcher.lastMessage.collectAsState()
    var persistedWatchMsg by remember { mutableStateOf(prefs.getString(BillInboxWatcher.KEY_LAST_MSG, "") ?: "") }
    var persistedWatchAt by remember { mutableLongStateOf(prefs.getLong(BillInboxWatcher.KEY_LAST_AT, 0L)) }
    val shownWatchMsg = watcherMsg.ifBlank { persistedWatchMsg }
    val watchReady = diskAccess || billFolderAuthorized
    val watchCanMove = diskAccess || billFolderWritable

    // 导出与备份
    var showExportDialog by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var exportPwd2 by remember { mutableStateOf("") }
    var exportError by remember { mutableStateOf<String?>(null) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var pendingExportName by remember { mutableStateOf("轻记备份.json") }
    var restoreCandidate by remember { mutableStateOf<IncomingBackup?>(null) }
    var restorePassword by remember { mutableStateOf("") }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var restoreBusy by remember { mutableStateOf(false) }
    // v1.38：导出给其他记账软件（钱迹 / 随手记 / 鲨鱼记账 / 通用模板）
    var showCompatDialog by remember { mutableStateOf(false) }
    var compatChoice by remember { mutableStateOf(CompatFormat.GENERIC) }
    var pendingCompatBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingCompatName by remember { mutableStateOf("") }

    // v1.42：奶蛙月度总结（默认关闭，用户可自行开启；每月最后一天 23:00 本地生成）
    var monthlyReportOn by remember { mutableStateOf(MonthlyReportManager.isEnabled(context)) }
    var monthlyNextLabel by remember { mutableStateOf(MonthlyReportSchedule.nextTriggerLabel(System.currentTimeMillis())) }
    var savedReportMonths by remember { mutableStateOf(MonthlyReportStore.savedMonths(context)) }
    var showReportHistory by remember { mutableStateOf(false) }

    // 付款后自动识别
    var payWatchEnabled by remember { mutableStateOf(prefs.getBoolean("pay_watch_enabled", true)) }
    var payWatchWechat by remember { mutableStateOf(prefs.getBoolean("pay_watch_wechat", true)) }
    var payWatchAlipay by remember { mutableStateOf(prefs.getBoolean("pay_watch_alipay", true)) }
    var payWatchDetail by remember { mutableStateOf(prefs.getBoolean("pay_watch_detail", true)) }
    val payState by AutoBillAccessibilityService.payState.collectAsState()

    fun savePayPref(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        AutoBillAccessibilityService.refreshWatch(context)
        runCatching { PayNotificationListener.requestRebindIfNeeded(context) }
    }

    val incomingBackup by BackupInbox.incoming.collectAsState()
    LaunchedEffect(incomingBackup) {
        val inc = incomingBackup ?: return@LaunchedEffect
        restorePassword = ""
        restoreError = null
        restoreCandidate = inc
        BackupInbox.consume()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerOn = PayNotificationListener.isListenerEnabled(context)
                a11yOn = AutoBillAccessibilityService.isServiceEnabled(context)
                // v1.31：回到页面时同步无障碍监听状态与通知监听绑定，避免已开启却显示「需权限 / 等待连接」
                runCatching { AutoBillAccessibilityService.refreshWatch(context) }
                runCatching { PayNotificationListener.requestRebindIfNeeded(context) }
                diskAccess = BillAutoDiscovery.hasAccess(context)
                val savedTree = prefs.getString("bill_tree_uri", null)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                savedFolderConfigured = savedTree != null
                billFolderAuthorized = savedTree != null && BillAutoDiscovery.hasTreeReadAccess(context, savedTree)
                billFolderWritable = BillAutoDiscovery.hasTreeWriteAccess(context, savedTree)
                persistedWatchMsg = prefs.getString(BillInboxWatcher.KEY_LAST_MSG, "") ?: ""
                persistedWatchAt = prefs.getLong(BillInboxWatcher.KEY_LAST_AT, 0L)
                persistedCatchupMsg = prefs.getString("catchup_last_message", "") ?: ""
                batteryOk = A11ySetup.isIgnoringBatteryOptimizations(context)
                notificationOk = NotificationManagerCompat.from(context).areNotificationsEnabled()
                installPermOk = runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
                usbStayAwake = UsbStayAwake.isEnabled(context)
                monthlyReportOn = MonthlyReportManager.isEnabled(context)
                monthlyNextLabel = MonthlyReportSchedule.nextTriggerLabel(System.currentTimeMillis())
                savedReportMonths = MonthlyReportStore.savedMonths(context)
                // 用户可能刚从系统设置开启「所有文件访问」或去文件管理下载完账单回来，立刻重挂监听 + 扫一次
                runCatching { BillInboxWatcher.refresh(context) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val billPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                var err: String? = null
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val n = queryDisplayName(context, uri)
                    val b = try {
                        BillAutoDiscovery.readUriBytesLimited(context, uri)
                    } catch (e: Exception) {
                        err = e.message
                        ByteArray(0)
                    }
                    n to b
                }
                if (bytes.isEmpty()) {
                    resultMsg = tr("读取文件失败") + (err?.takeIf { it.isNotBlank() }?.let { "：$it" } ?: "")
                } else {
                    vm.importBill(name, bytes) { msg -> resultMsg = msg }
                }
            }
        }
    }

    fun persistFolderGrant(uri: Uri, refreshWatcher: Boolean = true) {
        try {
            // v1.22 修复：必须同时申请持久「读写」权限，只拿读权限会导致之后自动移动 / 合并写入静默失败
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: Exception) {
            // 少数文件管理器只授予读权限：退回只申请读，至少保证能读取/导入；页面会提示只读需重新授权
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
        prefs.edit().putString("bill_tree_uri", uri.toString()).apply()
        savedFolderConfigured = true
        billFolderAuthorized = BillAutoDiscovery.hasTreeReadAccess(context, uri)
        billFolderWritable = BillAutoDiscovery.hasTreeWriteAccess(context, uri)
        if (refreshWatcher) runCatching { BillInboxWatcher.refresh(context) }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            // v1.22：先完成本次文件夹导入再启动常驻监听，避免后台扫描和手动导入同时处理刚选的文件夹、提示重复或相互抢文件
            persistFolderGrant(uri, refreshWatcher = false)
            vm.importBillsFromFolder(uri) { msg ->
                resultMsg = msg
                runCatching { BillInboxWatcher.refresh(context) }
            }
        }
    }

    val folderAuthPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            persistFolderGrant(uri)
            resultMsg = if (billFolderWritable) {
                tr("账单文件夹已授权（可读写）：自动检测到的账单会直接移动到所选文件夹；合并后只保留「轻记合并账单.csv」。")
            } else {
                tr("文件夹只拿到了只读权限：自动移动/合并可能失败。请重新选择该文件夹，并在系统弹窗里点「允许修改」或换一个文件夹。")
            }
        }
    }

    val legacyStoragePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        diskAccess = BillAutoDiscovery.hasAccess(context)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationOk = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** v1.37：通知权限——Android 13+ 先弹系统授权，已拒绝过或旧系统则直达轻记通知设置页 */
    fun openNotificationPermission() {
        val needsRuntime = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsRuntime && !prefs.getBoolean("notif_perm_asked", false)) {
            prefs.edit().putBoolean("notif_perm_asked", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        try {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            )
        } catch (_: Exception) {
            A11ySetup.openAppDetails(context)
        }
    }

    /** v1.37：允许安装未知应用——应用内检查更新下载 APK 后需要它点「安装」 */
    fun openInstallPermission() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            )
        } catch (_: Exception) {
            A11ySetup.openAppDetails(context)
        }
    }

    fun openAutoDiscoverySettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                    )
                } catch (_: Exception) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                legacyStoragePermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        } catch (_: Exception) {
            resultMsg = tr("这台手机打不开该权限页，请手动到：设置 → 应用设置 → 应用管理 → 轻记 → 权限 → 文件和媒体 / 所有文件访问权限，允许轻记读取下载目录。")
        }
    }

    fun openA11ySettings() {
        // v1.36：已通过 ADB 授予权限时真正一键打开轻记自己的无障碍服务；否则直达系统详情页 / 辅助功能页
        if (A11ySetup.enableAccessibilityDirectly(context)) {
            val tip = tr("✅ 已一键开启无障碍模式，付款 / 转账识别和自动补漏已就绪。")
            resultMsg = tip
            Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
            return
        }
        val ok = A11ySetup.openAccessibilityDetails(context)
        if (ok) {
            val tip = if (A11ySetup.canEnableDirectly(context)) {
                tr("已打开系统辅助功能页：请找到「轻记 · 下载并导入账单」并打开开关（澎湃 OS 通常在页面底部「已下载的应用」里）。")
            } else {
                tr("已打开系统辅助功能页：请找到「轻记 · 下载并导入账单」并打开开关（澎湃 OS 通常在页面底部「已下载的应用」里）。连接电脑时运行一次 ADB 授权后，可实现真正一键开启。")
            }
            resultMsg = tip
            Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
        } else {
            try {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
                resultMsg = tr("这台手机找不到无障碍设置页，请手动到：设置 → 辅助功能 → 已下载的应用，找到「轻记 · 下载并导入账单」并打开。")
            }
        }
    }

    fun openNotificationSettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
            resultMsg = tr("这台手机打不开通知使用权设置，请手动到：设置 → 通知与控制中心 → 通知使用权 → 找到轻记并打开。")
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
            appendLine("时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine("系统：Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）/ ${Build.MANUFACTURER} ${Build.MODEL} / ${Build.DISPLAY}")
            appendLine("无障碍开关：${if (a11yOn) "已开启" else "未开启"}（isServiceEnabled=${AutoBillAccessibilityService.isServiceEnabled(context)}）")
            appendLine("通知使用权：${if (listenerOn) "已开启" else "未开启"}（监听服务已连接=$notifyConnected，小米/澎湃系=${xiaomiDevice}）")
            appendLine("下载目录自动识别：${if (diskAccess) "已开启" else "未开启"}")
            appendLine("账单文件夹：${if (billFolderAuthorized) "已授权" else "未授权"}（可写=$billFolderWritable）")
            appendLine("常驻自动检测：${if (watchReady) "运行中（4秒轮询 + FileObserver）" else "未就绪"}")
            appendLine("最近自动检测：${if (shownWatchMsg.isBlank()) "（尚无）" else shownWatchMsg.replace("\n", " / ")}")
            if (persistedWatchAt > 0L) appendLine("最近检测时间：${SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(persistedWatchAt))}")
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

    fun startAutoImport() {
        val saved = prefs.getString("bill_tree_uri", null)
        if (saved != null) {
            vm.importBillsFromFolder(Uri.parse(saved)) { msg -> resultMsg = msg }
        } else {
            folderPicker.launch(null)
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
        // 真实流程：下载目录自动识别 或 已授权账单文件夹，满足任意一个就能自动导入；都没有就先引导开启
        if (!mock && !BillAutoDiscovery.hasAccess(context) && prefs.getString("bill_tree_uri", null).isNullOrBlank()) {
            showDiskGuide = true
            return
        }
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
                    resultMsg = tr("没有检测到%s，请先安装并登录后再试。").replace("%s", label)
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

    val backupCreate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val json = pendingExportJson
        val name = pendingExportName
        pendingExportJson = null
        if (uri != null && json != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    // v1.25：openOutputStream 返回 null 时不能算成功（旧写法 runCatching{ null }.isSuccess 会误报成功）
                    val out = try { context.contentResolver.openOutputStream(uri) } catch (_: Throwable) { null }
                    if (out == null) false else runCatching {
                        out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        true
                    }.getOrDefault(false)
                }
                resultMsg = if (ok) tr("备份已导出成功：%s").replace("%s", name) else tr("导出失败：无法写入文件")
            }
        }
    }

    fun shareBackup(json: String, name: String) {
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "backups").apply { mkdirs() }
                    val f = File(dir, name)
                    f.writeText(json)
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                }.getOrNull()
            }
            if (uri == null) {
                resultMsg = tr("分享失败：无法创建备份文件")
                return@launch
            }
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, name)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, tr("分享账本备份")))
            } catch (e: Exception) {
                resultMsg = tr("分享失败：${e.message ?: tr("没有可用的分享应用")}")
            }
        }
    }

    fun startExport(share: Boolean) {
        val pwd = exportPassword
        val err = when {
            pwd.isNotEmpty() && pwd.length < 4 -> tr("备份密码至少 4 位")
            pwd != exportPwd2 -> tr("两次输入的密码不一致")
            else -> null
        }
        if (err != null) {
            exportError = err
            return
        }
        val name = "轻记备份-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.json"
        showExportDialog = false
        vm.exportBackup(pwd) { json ->
            if (share) {
                shareBackup(json, name)
            } else {
                pendingExportJson = json
                pendingExportName = name
                backupCreate.launch(name)
            }
        }
    }

    // v1.38：把兼容格式的字节写入用户选好的文件（SAF），并提示结果
    fun finishCompatSave(uri: Uri?) {
        val bytes = pendingCompatBytes
        val name = pendingCompatName
        pendingCompatBytes = null
        if (uri == null || bytes == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val out = try { context.contentResolver.openOutputStream(uri) } catch (_: Throwable) { null }
                if (out == null) false else runCatching {
                    out.use { it.write(bytes) }
                    true
                }.getOrDefault(false)
            }
            resultMsg = if (ok) {
                tr("已导出兼容格式：%s").replace("%s", name)
            } else {
                tr("导出失败：无法写入文件")
            }
        }
    }

    val compatCreateCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        finishCompatSave(uri)
    }
    val compatCreateXlsx = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        finishCompatSave(uri)
    }

    fun shareCompat(bytes: ByteArray, name: String, mime: String) {
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "backups").apply { mkdirs() }
                    val f = File(dir, name)
                    f.writeBytes(bytes)
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                }.getOrNull()
            }
            if (uri == null) {
                resultMsg = tr("分享失败：无法创建备份文件")
                return@launch
            }
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, name)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = ClipData.newRawUri(name, uri)
                }
                context.startActivity(Intent.createChooser(send, tr("分享给对方记账软件")))
            } catch (e: Exception) {
                resultMsg = tr("分享失败：${e.message ?: tr("没有可用的分享应用")}")
            }
        }
    }

    fun startCompatExport(format: CompatFormat, share: Boolean) {
        val name = LedgerExporter.suggestFileName(format)
        showCompatDialog = false
        vm.exportCompat(format.key) { bytes ->
            if (bytes == null) {
                resultMsg = tr("导出失败：无法写入文件")
                return@exportCompat
            }
            if (share) {
                shareCompat(bytes, name, format.mime)
            } else {
                pendingCompatBytes = bytes
                pendingCompatName = name
                if (format.ext == "xlsx") compatCreateXlsx.launch(name) else compatCreateCsv.launch(name)
            }
        }
    }

    val backupOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                var readErr: String? = null
                val (name, text) = withContext(Dispatchers.IO) {
                    val n = queryDisplayName(context, uri)
                    val t = try {
                        // v1.22：限制备份文件大小（20MB），避免误选大文件时把内存撑爆闪退
                        val bytes = BillAutoDiscovery.readUriBytesLimited(context, uri, 20 * 1024 * 1024)
                        String(bytes, Charsets.UTF_8)
                    } catch (e: Exception) {
                        readErr = e.message
                        ""
                    }
                    n to t
                }
                if (text.isBlank()) {
                    resultMsg = tr("读取备份文件失败") + (readErr?.takeIf { it.isNotBlank() }?.let { "：$it" } ?: "")
                } else if (!BackupCodec.looksLikeBackup(text)) {
                    resultMsg = tr("这不是轻记的备份文件（需要「导出备份」生成的 .json 文件）")
                } else {
                    restorePassword = ""
                    restoreError = null
                    restoreCandidate = IncomingBackup(name, text)
                }
            }
        }
    }

    fun doRestore(cand: IncomingBackup, pwd: String) {
        restoreBusy = true
        restoreError = null
        vm.importBackup(cand.text, pwd) { msg, ok ->
            restoreBusy = false
            if (ok) {
                restoreCandidate = null
                restorePassword = ""
                restoreError = null
                resultMsg = msg
            } else {
                restoreError = msg
                if (cand.text.isNotBlank() && !BackupCodec.isEncrypted(cand.text)) resultMsg = msg
            }
        }
    }

    val themeText = when (themeMode) {
        1 -> tr("浅色")
        2 -> tr("深色")
        else -> tr("跟随系统")
    }
    val listenerReady = listenerOn && notifyConnected
    val payStatusText = when {
        !payWatchEnabled -> tr("已暂停")
        autoRecord && listenerReady && payState.listening -> tr("自动入账中")
        // v1.26：通知监听本身就能自动入账，无障碍没开时不再误显示成「等待连接」
        autoRecord && listenerReady -> tr("自动入账中（通知）")
        autoRecord && listenerOn && !notifyConnected -> tr("已开启 · 通知监听未连接")
        autoRecord && payState.listening -> tr("自动入账中（无障碍）")
        autoRecord && a11yOn -> tr("已开启 · 无障碍连接中")
        autoRecord -> tr("已开启 · 需通知/无障碍权限")
        !a11yOn -> tr("确认提醒 · 未开无障碍")
        payState.listening -> tr("确认提醒 · 监听中")
        else -> tr("等待连接")
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("我的"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${tr("轻记")} v$appVersionName", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 1. 本月预算（紧凑）
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("本月预算"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (budget > 0) centsToYuan(budget) else tr("还没设置"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = { showBudget = true }) { Text(tr("设置")) }
            }
        }

        // 1.5 软件所需权限（v1.37：逐项一个按钮，需要哪个按哪个）
        SectionCard {
            Text(tr("软件所需权限"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                tr("每个权限单独一个按钮，需要哪个就按哪个；点按钮会直达对应的系统页面，返回后自动刷新状态。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            PermissionActionRow(
                title = tr("通知权限"),
                desc = tr("付款入账、预算提醒、导入结果都需要发通知"),
                ok = notificationOk,
                status = if (notificationOk) tr("已开启") else tr("未开启"),
                actionText = if (notificationOk) tr("查看设置") else tr("去开启"),
                onClick = { openNotificationPermission() },
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            PermissionActionRow(
                title = tr("无障碍服务"),
                desc = tr("自动记账、一键补漏、自动下载账单都依赖它"),
                ok = a11yOn,
                status = if (a11yOn) tr("已开启") else tr("未开启"),
                actionText = if (a11yOn) tr("查看设置") else tr("去开启"),
                onClick = { openA11ySettings() },
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            PermissionActionRow(
                title = tr("通知使用权"),
                desc = tr("读取微信 / 支付宝付款、转账通知并自动记一笔"),
                ok = listenerOn && notifyConnected,
                status = when {
                    listenerOn && notifyConnected -> tr("已连接")
                    listenerOn -> tr("已授权·未连接")
                    else -> tr("未开启")
                },
                actionText = if (listenerOn) tr("查看设置") else tr("去开启"),
                onClick = { openNotificationSettings() },
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            PermissionActionRow(
                title = tr("电池优化白名单"),
                desc = tr("防止后台被省电策略清理，保证自动记账和补漏稳定"),
                ok = batteryOk,
                status = if (batteryOk) tr("已开启") else tr("未开启"),
                actionText = if (batteryOk) tr("查看设置") else tr("去开启"),
                onClick = { A11ySetup.requestIgnoreBatteryOptimizations(context) },
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            PermissionActionRow(
                title = tr("所有文件访问权限（下载目录自动识别）"),
                desc = tr("自动发现并导入「下载 / 文档」里的微信、支付宝账单文件"),
                ok = diskAccess,
                status = if (diskAccess) tr("已开启") else tr("未开启"),
                actionText = if (diskAccess) tr("查看设置") else tr("去开启"),
                onClick = { openAutoDiscoverySettings() },
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            PermissionActionRow(
                title = tr("允许安装未知应用"),
                desc = tr("应用内检测更新下载 APK 后，直接点「安装」升级新版本（不会丢数据）"),
                ok = installPermOk,
                status = if (installPermOk) tr("已开启") else tr("未开启"),
                actionText = if (installPermOk) tr("查看设置") else tr("去开启"),
                onClick = { openInstallPermission() },
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            PermissionActionRow(
                title = tr("自启动 / 后台运行（") + A11ySetup.oemDisplayName() + "）",
                desc = tr("重启手机或清理后台后自动恢复通知监听和无障碍，不用每次手动开"),
                ok = false,
                optional = true,
                status = tr("需手动确认"),
                actionText = tr("去设置"),
                onClick = { A11ySetup.openAutoStartSettings(context) },
            )
        }

        // 2. 导出与备份（v1.17 新：跨手机共用账本）
        SectionCard {
            Text(tr("导出与备份"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("把全部流水、分类、模板和预算打包成一个备份文件；发到另一台手机后用轻记打开即可合并，自动去重、分类对齐。可选密码加密。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                tr("换到别的记账软件？点「导出给其他记账软件」，可生成钱迹、随手记、鲨鱼记账、一羽通用模板格式，对方 App 直接导入。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        exportPassword = ""
                        exportPwd2 = ""
                        exportError = null
                        showExportDialog = true
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("导出备份")) }
                OutlinedButton(
                    onClick = { backupOpen.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("从备份恢复")) }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showCompatDialog = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("导出给其他记账软件")) }
        }

        // 2.5 奶蛙月度总结（v1.42，可选开启，纯本地生成）
        SectionCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("🐸 奶蛙月度总结"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("可选开启 · 每月月底 23:00 自动在本地生成"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = monthlyReportOn,
                    onCheckedChange = { checked ->
                        monthlyReportOn = checked
                        MonthlyReportManager.setEnabled(context, checked)
                        monthlyNextLabel = MonthlyReportSchedule.nextTriggerLabel(System.currentTimeMillis())
                        savedReportMonths = MonthlyReportStore.savedMonths(context)
                        resultMsg = if (checked) {
                            tr("已开启奶蛙月度总结：下次自动生成时间 %s（只保存在本机，不联网）").replace("%s", monthlyNextLabel)
                        } else {
                            tr("已关闭奶蛙月度总结；已生成的本地月报仍保留。")
                        }
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                tr("开启后，每月最后一天 23:00 自动生成本月的奶蛙主题报告并保存在手机本地；不开启就不会自动生成。报告里点一下奶蛙就会捧腹大笑，还有奶蛋、奶鼠、奶豆、奶狗、奶粉、奶鸡、豆奶、小奶蛙一起出镜。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (monthlyReportOn) {
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("⏰ 下次自动生成：%s").replace("%s", monthlyNextLabel),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.viewMonthlyReport(monthKey, forceGenerate = true) },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("👀 看本月奶蛙月报")) }
                OutlinedButton(
                    onClick = {
                        savedReportMonths = MonthlyReportStore.savedMonths(context)
                        if (savedReportMonths.isEmpty()) {
                            resultMsg = tr("还没有已保存的月报：开启后每月月底 23:00 自动生成，也可以先点左边看本月实时预览。")
                        } else {
                            showReportHistory = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("📂 往期月报")) }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                tr("报告是纯本地 HTML：点一下奶蛙会捧腹大笑，连点 5 下还有奶家人彩蛋；不联网、不上传任何账本数据。"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 3. 账单自动导入（主功能保持显眼，但把长说明收进「导入设置与安全规则」）
        SectionCard {
            Text(tr("账单自动导入"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("微信 / 支付宝自动导航设好近一年日期并导入；拼多多 / 淘宝 / 京东支持导入订单导出文件；点「自动导入并合并」会把重复日期的多份账单合成一份并删掉旧文件。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusChip(a11yOn, if (a11yOn) tr("无障碍已开") else tr("无障碍未开"))
                StatusChip(diskAccess, if (diskAccess) tr("下载目录自动识别已开") else tr("下载目录自动识别未开"))
                StatusChip(listenerOn && notifyConnected, if (listenerOn && notifyConnected) tr("通知监听已连接") else tr("通知监听未连接"))
                StatusChip(batteryOk, if (batteryOk) tr("电池白名单已开") else tr("电池白名单未开"))
                if (billFolderAuthorized) {
                    StatusChip(billFolderWritable, if (billFolderWritable) tr("账单文件夹可读写") else tr("账单文件夹只读，需重新授权"))
                } else if (savedFolderConfigured) {
                    StatusChip(false, tr("账单文件夹授权已失效"))
                }
            }
            Spacer(Modifier.height(8.dp))
            if (!a11yOn) {
                Button(
                    onClick = { openA11ySettings() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("⚡ 一键开启无障碍模式")) }
                Spacer(Modifier.height(4.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { openA11ySettings() }) { Text(if (a11yOn) tr("打开无障碍服务页") else tr("去开启无障碍")) }
                TextButton(onClick = { A11ySetup.openNotificationListenerSettings(context) }) { Text(tr("通知使用权")) }
                TextButton(onClick = {
                    A11ySetup.requestIgnoreBatteryOptimizations(context)
                }) { Text(if (batteryOk) tr("电池白名单已开") else tr("一键忽略电池优化")) }
                TextButton(onClick = { A11ySetup.openAutoStartSettings(context) }) { Text(tr("自启动 / 后台运行")) }
            }
            // v1.22：真正持续运行的账单自动检测状态
            if (watchReady) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(
                            tr("✅ 自动检测运行中"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (watchCanMove) tr("轻记运行期间会持续监听「下载 / 文档」和已授权账单文件夹，检测到新账单自动导入并移入所选文件夹，不再只在点「下载并导入账单」时临时等待。")
                            else tr("轻记正在监听已授权的只读账单文件夹：检测到新账单会自动导入账本；当前文件夹没有写权限，无法自动移动或合并，请按下方提示重新授权可写文件夹。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (shownWatchMsg.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                tr("上次自动检测：") + shownWatchMsg,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
                Text(
                    tr("自动检测未开启：开启「下载目录自动识别」或授权可写的账单文件夹后，轻记会在后台持续检测新账单。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (savedFolderConfigured && !billFolderWritable) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (billFolderAuthorized) tr("账单文件夹只有只读权限") else tr("账单文件夹授权已失效"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (billFolderAuthorized) tr("自动移动和合并写不进去。请重新选择该文件夹，并在系统弹窗里允许修改内容。")
                                else tr("之前选择的账单文件夹已无法读写（可能被清理或权限已回收），无法自动移入账单。请重新选择文件夹并允许修改内容。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { folderAuthPicker.launch(null) }) {
                            Text(if (billFolderAuthorized) tr("重新授权") else tr("重新选择"))
                        }
                    }
                }
            }
            if (!diskAccess) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("免手动移动：自动识别下载的账单"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                tr("开启后常驻检测「下载 / 文档」里的账单文件，识别到就自动导入并直接移动到所选账单文件夹（未选择则移到「下载/轻记账单」）。你自己从邮箱/浏览器下载的账单也会自动处理。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { showDiskGuide = true }) { Text(tr("开启")) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (scanState.running) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(scanState.stage.ifBlank { tr("下载并导入中…") }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val wasCatchup = scanState.operation == "catchup"
                        AutoBillAccessibilityService.requestStop(
                            if (wasCatchup) "已手动停止补漏（没有做任何多余操作）"
                            else "已手动停止（没有做任何多余操作）"
                        )
                        resultMsg = if (wasCatchup) tr("已停止补漏。30 分钟内不会自动补漏；需要时仍可手动点「一键补漏最近账单」。") else tr("已停止扫描。")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(if (scanState.operation == "catchup") tr("⏹ 一键停止补漏") else tr("⏹ 一键停止扫描")) }
            } else {
                Button(
                    onClick = {
                        if (a11yOn) {
                            scanSourceChoice = "wechat"
                            showScanConfirm = true
                        } else showA11yGuide = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("微信：下载并导入账单")) }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        if (a11yOn) {
                            scanSourceChoice = "alipay"
                            showScanConfirm = true
                        } else showA11yGuide = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("支付宝：下载并导入账单")) }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        resultMsg = tr("正在扫描并合并账单，请稍候…")
                        vm.autoImportAndMerge { msg ->
                            resultMsg = msg
                            runCatching { BillInboxWatcher.refresh(context) }
                            persistedWatchMsg = prefs.getString(BillInboxWatcher.KEY_LAST_MSG, "") ?: ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("立即扫描并合并账单（下载 / 文档 + 文件夹）")) }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { billPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("拼多多 / 淘宝 / 京东：选择订单导出文件")) }
                Text(
                    tr("拼多多 / 淘宝 / 京东手机 App 不提供买家一键导出：请在电脑端导出订单 xlsx / csv 后发到手机，放到「下载」目录可自动识别，也可点上面按钮手动选择。合并时会按订单号 / 交易单号去重。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (shownScanMsg.isNotBlank() && !scanState.running) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("上次导入结果"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { showScanResult = true }) { Text(tr("详情")) }
                        }
                        Text(
                            shownScanMsg,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { folderAuthPicker.launch(null) }) {
                    Text(if (billFolderAuthorized) tr("更换账单文件夹") else tr("选择账单文件夹（识别后自动移入）"))
                }
                if (shownWatchMsg.isNotBlank()) {
                    TextButton(onClick = { resultMsg = tr("最近自动检测结果：") + "\n" + shownWatchMsg }) { Text(tr("检测详情")) }
                }
                TextButton(onClick = { showStabilityGuide = true }) { Text(tr("后台稳定运行设置")) }
                TextButton(onClick = {
                    scope.launch {
                        if (!diskAccess && !billFolderAuthorized) {
                            resultMsg = tr("自动检测未开启：开启「下载目录自动识别」或授权可写的账单文件夹后，轻记会在后台持续检测新账单。")
                        } else {
                            var msg = runCatching { BillInboxWatcher.scanNow(context, includeKnown = false, notify = true) }.getOrDefault("")
                            if (msg.isBlank()) {
                                // 新文件第一次扫描要先记录「首次发现」并等待 0.9 秒确认写完，所以再补扫一次
                                delay(1000)
                                msg = runCatching { BillInboxWatcher.scanNow(context, includeKnown = false, notify = true) }.getOrDefault("")
                            }
                            resultMsg = if (msg.isBlank()) tr("刚刚检测过：没有发现新账单") else tr("立即检测结果：") + "\n" + msg
                        }
                    }
                }) { Text(tr("立即检测")) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Spacer(Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    Text(tr("手动补漏（不会自动启动）"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tr("v1.41 起移除了自动补漏：打开轻记、切回前台、通知监听恢复都不会自己跳转。只有你手动点下方「一键补漏最近账单」时才会启动；只读当前屏幕文字，不点任何账单详情、不支付、不转账。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = {
                    if (!a11yOn) {
                        showA11yGuide = true
                    } else {
                        val started = AutoBillAccessibilityService.requestCatchup(context, automatic = false)
                        resultMsg = if (started) tr("正在依次打开微信、支付宝账单列表补漏最近账单，请稍候…") else tr("补漏没有开始：请确认已开启无障碍服务，并且当前没有正在进行的补漏 / 扫描。")
                    }
                },
                enabled = !scanState.running,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("🔎 一键补漏最近账单（只读账单列表）")) }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    if (scanState.running) {
                        AutoBillAccessibilityService.requestStop("已手动停止补漏（没有做任何多余操作）")
                        resultMsg = tr("已停止补漏。需要时仍可手动点「一键补漏最近账单」。")
                    } else {
                        resultMsg = tr("当前没有正在进行的补漏。")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(tr("⏹ 一键停止补漏")) }
            Text(
                tr("补漏只把列表屏幕上真实出现、且账本里没有的流水写入；同一笔会自动跳过，不会重复记账；补漏时会顺便核对商户名（乱码、错字、被误认成「商户消费 / 一卡通 / 转账」等）并自动修正；全程不点开账单详情、不点支付 / 转账。"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (shownCatchupMsg.isNotBlank() && !scanState.running) {
                Spacer(Modifier.height(6.dp))
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(tr("最近一次补漏结果"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(shownCatchupMsg, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { showImportSettings = true }) {
                Text(tr("导入设置与安全规则（文件夹 / 单个文件 / 演练 / 诊断）"))
            }
        }

        // 4. 常用设置（其余功能统一收进二级弹窗，主页面保持简洁）
        SectionCard {
            Text(tr("常用设置"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            CompactRow(tr("分类管理"), tr("当前 %s 个分类").replace("%s", categories.size.toString()), onClick = { showCategories = true })
            HorizontalDivider()
            CompactRow(tr("常用模板"), tr("当前 %s 个模板").replace("%s", templates.size.toString()), onClick = { showTemplates = true })
            HorizontalDivider()
            CompactRow(tr("外观与语言"), "$themeText · ${Lang.current.nativeName}", onClick = { showAppearance = true })
            HorizontalDivider()
            CompactRow(tr("付款后自动识别"), payStatusText, onClick = {
                listenerOn = PayNotificationListener.isListenerEnabled(context)
                a11yOn = AutoBillAccessibilityService.isServiceEnabled(context)
                runCatching { AutoBillAccessibilityService.refreshWatch(context) }
                runCatching { PayNotificationListener.requestRebindIfNeeded(context) }
                showPayDialog = true
            })
            HorizontalDivider()
            PaySwitchRow(
                tr("USB 连接时屏幕常亮"),
                tr("连着电脑数据线时保持亮屏方便调试；拔掉数据线立即恢复系统原本的息屏时间（不改任何系统设置）"),
                usbStayAwake,
            ) { checked ->
                usbStayAwake = checked
                UsbStayAwake.setEnabled(context, checked)
                resultMsg = if (checked) tr("已开启：连接 USB 时屏幕保持常亮，拔线自动恢复。") else tr("已关闭 USB 屏幕常亮。")
            }
            HorizontalDivider()
            CompactRow(
                tr("隐私与安全"),
                tr("可正常截图 · 本地加密 · 无云备份"),
                onClick = { showPrivacy = true },
            )
        }

        // 5. 检测更新
        UpdateCheckCard()

        // 6. 关于
        SectionCard {
            Text(tr("关于轻记"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "v$appVersionName · " + tr("记账数据只存在本机，无账号") + "\n" +
                    
                    tr("更新源：") + "github.com/${com.zhaoyao.lightledger.data.UpdateClient.REPO_OWNER}/${com.zhaoyao.lightledger.data.UpdateClient.REPO_NAME}\n" +
                    tr("仅实测 Redmi K70E / 澎湃OS 4（Android 17），其他 Android 8+ 机型未逐一实测，并非只支持这一部手机"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // ------------------------------------------------------------ 预算 / 分类 / 模板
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
            onAdd = { name, emoji, type, parentId -> vm.addCategory(name, emoji, type, parentId) },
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

    // ------------------------------------------------------------ 导出备份
    if (showExportDialog) {
        Dialog(onDismissRequest = { showExportDialog = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(18.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("导出账本备份"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("备份包含全部流水、分类、模板和预算。发到另一台手机后，用轻记打开或点「从备份恢复」即可合并，重复流水自动跳过。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = exportPassword,
                        onValueChange = { exportPassword = it.take(64); exportError = null },
                        label = { Text(tr("备份密码（可选）")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (exportPassword.isNotEmpty()) {
                        OutlinedTextField(
                            value = exportPwd2,
                            onValueChange = { exportPwd2 = it.take(64); exportError = null },
                            label = { Text(tr("再输一次备份密码")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        tr("留空：普通 JSON（拿到文件就能查看）；填写至少 4 位：AES-256-GCM 加密，另一台手机必须输入同一密码才能恢复。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    exportError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { startExport(false) }, modifier = Modifier.weight(1f)) { Text(tr("保存到文件")) }
                        Button(onClick = { startExport(true) }, modifier = Modifier.weight(1f)) { Text(tr("分享给其他手机")) }
                    }
                    TextButton(onClick = { showExportDialog = false }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(tr("取消")) }
                }
            }
        }
    }

    // ------------------------------------------------------------ 导出给其他记账软件（v1.38）
    if (showCompatDialog) {
        Dialog(onDismissRequest = { showCompatDialog = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(18.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("导出给其他记账软件"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("只导出流水（时间、收支、分类、金额、备注），不含预算和模板。选好目标软件后保存或分享文件，在对方 App 里导入即可。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CompatFormat.entries.forEach { fmt ->
                        Row(
                            Modifier.fillMaxWidth().clickable { compatChoice = fmt }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = compatChoice == fmt, onClick = { compatChoice = fmt })
                            Column(Modifier.padding(start = 4.dp)) {
                                Text(tr(fmt.title), fontWeight = FontWeight.Medium)
                                Text(
                                    tr(fmt.hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { startCompatExport(compatChoice, false) }, modifier = Modifier.weight(1f)) { Text(tr("保存到文件"), maxLines = 1) }
                        Button(onClick = { startCompatExport(compatChoice, true) }, modifier = Modifier.weight(1f)) { Text(tr("分享文件"), maxLines = 1) }
                    }
                    TextButton(onClick = { showCompatDialog = false }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(tr("取消")) }
                }
            }
        }
    }

    // ------------------------------------------------------------ 从备份恢复（文件选择 / 外部打开 / 密码）
    restoreCandidate?.let { cand ->
        val encrypted = remember(cand) { BackupCodec.isEncrypted(cand.text) }
        if (encrypted) {
            AlertDialog(
                onDismissRequest = {
                    if (!restoreBusy) {
                        restoreCandidate = null
                        restorePassword = ""
                        restoreError = null
                    }
                },
                title = { Text(tr("输入备份密码")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("「%s」是加密备份，请输入导出时设置的密码。").replace("%s", cand.name), style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = restorePassword,
                            onValueChange = { restorePassword = it; restoreError = null },
                            label = { Text(tr("备份密码")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        restoreError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        if (restoreBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !restoreBusy && restorePassword.isNotEmpty(),
                        onClick = { doRestore(cand, restorePassword) },
                    ) { Text(tr("解密并恢复")) }
                },
                dismissButton = {
                    TextButton(
                        enabled = !restoreBusy,
                        onClick = {
                            restoreCandidate = null
                            restorePassword = ""
                            restoreError = null
                        },
                    ) { Text(tr("取消")) }
                },
            )
        } else {
            AlertDialog(
                onDismissRequest = { if (!restoreBusy) restoreCandidate = null },
                title = { Text(tr("从备份恢复？")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            tr("将把「%s」合并到当前账本：新增流水自动去重、分类按名称对齐、模板不重复、预算按月份覆盖；恢复前还会在本机自动留一份当前账本快照。").replace("%s", cand.name),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        restoreError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        if (restoreBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    TextButton(enabled = !restoreBusy, onClick = { doRestore(cand, "") }) { Text(tr("确认恢复")) }
                },
                dismissButton = {
                    TextButton(
                        enabled = !restoreBusy,
                        onClick = {
                            restoreCandidate = null
                            restoreError = null
                        },
                    ) { Text(tr("取消")) }
                },
            )
        }
    }

    // ------------------------------------------------------------ 外观与语言
    if (showAppearance) {
        Dialog(onDismissRequest = { showAppearance = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(18.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(tr("外观与语言"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(tr("主题"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = themeMode == 0, onClick = { onThemeModeChange(0) }, label = { Text(tr("跟随系统")) })
                        FilterChip(selected = themeMode == 1, onClick = { onThemeModeChange(1) }, label = { Text(tr("浅色")) })
                        FilterChip(selected = themeMode == 2, onClick = { onThemeModeChange(2) }, label = { Text(tr("深色")) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("动态取色"), style = MaterialTheme.typography.bodyLarge)
                            Text(tr("Material You：跟随壁纸颜色（Android 12+）"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = dynamicColor, onCheckedChange = onDynamicColorChange)
                    }
                    HorizontalDivider()
                    Text(tr("语言"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(tr("选择应用显示语言，立即生效"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = Lang.current == lang,
                                onClick = {
                                    if (Lang.current != lang) {
                                        Lang.set(context, lang)
                                        runCatching { com.zhaoyao.lightledger.widget.LightLedgerWidgetProvider.refreshAll(context) }
                                        (context as? android.app.Activity)?.recreate()
                                    }
                                },
                                label = { Text("${lang.badge}  ${lang.nativeName}") },
                            )
                        }
                    }
                    TextButton(onClick = { showAppearance = false }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(tr("关闭")) }
                }
            }
        }
    }

    // ------------------------------------------------------------ 付款后自动识别
    if (showPayDialog) {
        val mockPayCount = records.count { it.source == "mockpay" }
        Dialog(onDismissRequest = { showPayDialog = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(18.dp).heightIn(max = 640.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("付款后自动记账"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("付完款 / 转完账后，轻记读取「支付成功 / 转账成功 / 账单详情」页或支付通知里的金额与商户 / 收款人，直接自动记一笔（按店名智能分类，同一笔 2 分钟内只记一次），并在通知栏留一个「撤销」按钮；关掉下面的「付款完成后自动入账」则退回确认提醒。全程不点付款、不输入、不改任何设置。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!a11yOn) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("⚠️ 需要先在系统无障碍里开启「轻记 · 下载并导入账单」"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { showPayDialog = false; showA11yGuide = true }) { Text(tr("去开启")) }
                        }
                    }
                    PaySwitchRow(tr("付款完成后自动入账"), tr("开启后不再弹确认卡，直接写入账本；通知栏可撤销"), autoRecord) { checked ->
                        autoRecord = checked
                        savePayPref("auto_record", checked)
                    }
                    HorizontalDivider()
                    PaySwitchRow(tr("付款后自动识别总开关"), tr("关闭后完全不读支付页面和支付通知，常驻通知也一起收起"), payWatchEnabled) { checked ->
                        payWatchEnabled = checked
                        savePayPref("pay_watch_enabled", checked)
                    }
                    HorizontalDivider()
                    PaySwitchRow(tr("通知使用权"), tr("读取微信 / 支付宝 / 淘宝 / 京东 / 拼多多的支付成功与转账通知（不读聊天内容）"), listenerOn) { _ ->
                        openNotificationSettings()
                    }
                    HorizontalDivider()
                    PaySwitchRow(tr("支付宝"), tr("识别支付成功、转账成功页与账单详情页"), payWatchAlipay) { checked ->
                        payWatchAlipay = checked
                        savePayPref("pay_watch_alipay", checked)
                    }
                    HorizontalDivider()
                    PaySwitchRow(tr("微信"), tr("识别支付成功、转账成功页；新版微信清空无障碍节点时用本机离线 OCR 兜底（只读当前屏幕，不保存不上传）"), payWatchWechat) { checked ->
                        payWatchWechat = checked
                        savePayPref("pay_watch_wechat", checked)
                    }
                    HorizontalDivider()
                    PaySwitchRow(tr("也识别账单详情页（补录）"), tr("只补录 24 小时内的新账单；已有同金额记录时静默跳过"), payWatchDetail) { checked ->
                        payWatchDetail = checked
                        savePayPref("pay_watch_detail", checked)
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(tr("识别状态"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    !payWatchEnabled -> tr("⚪ 已暂停：打开总开关后恢复识别")
                                    autoRecord && listenerOn && !notifyConnected ->
                                        tr("🟡 通知使用权已开，但通知监听服务当前未连接：请在下方打开系统设置，把轻记的「通知使用权」关掉再打开一次")
                                    autoRecord && listenerReady && payState.listening -> tr("🟢 自动记账中：支付成功页 / 支付通知 / 账单详情页都会直接入账，可在通知栏撤销")
                                    autoRecord && listenerReady -> tr("🟢 通知自动记账中：支付成功通知会直接入账，可在通知栏撤销；无障碍未开启，暂时读不到支付成功页")
                                    autoRecord && payState.listening -> tr("🟢 无障碍自动记账中：支付成功页 / 账单详情页会直接入账；通知使用权未开，微信新版可能屏蔽无障碍节点，建议同时开启作为备用")
                                    autoRecord && a11yOn -> tr("🟡 无障碍已授权，等待系统连接服务；开启通知使用权可立即自动入账")
                                    autoRecord -> tr("🔴 还没开启权限：请至少开启「通知使用权」或下方无障碍服务，付款后才能自动入账")
                                    !a11yOn -> tr("⚪ 还没开启无障碍服务")
                                    payState.listening -> tr("🟢 正在监听：付完款会弹确认卡，点「记一笔」才会入库")
                                    else -> tr("🟡 开关已开，等待系统连接无障碍服务…")
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (payWatchEnabled && listenerOn && !notifyConnected) {
                                Text(
                                    if (xiaomiDevice) {
                                        tr("小米 / 红米 / 澎湃 OS 提示：请到系统设置把轻记的「通知使用权」关掉再打开一次（系统会重新绑定监听）；并确认轻记已开启自启动、省电策略为「无限制」。")
                                    } else {
                                        tr("覆盖安装或系统清理后台后可能出现这种情况：打开系统设置把轻记的「通知使用权」关掉再打开一次即可重新连接。")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                OutlinedButton(onClick = { openNotificationSettings() }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("打开通知使用权设置（把轻记关掉再打开一次）"))
                                }
                            }
                            if (payState.lastHeadline.isNotBlank()) {
                                Text(tr("上次识别：") + payState.lastHeadline, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (payState.wechatBlank) {
                        Text(
                            tr("⚠️ 微信当前版本屏蔽了无障碍节点：轻记会用本机离线 OCR 尝试识别支付成功页 / 转账成功页（图片只在内存处理、不保存不上传）；若仍没识别，请同时开启通知使用权，或稍后用微信账单导入。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            when {
                                !a11yOn -> openA11ySettings()
                                !payWatchEnabled -> resultMsg = tr("请先打开「付款后自动识别总开关」，再点演练。")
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
                            vm.deleteBySource("mockpay") { n -> resultMsg = tr("已清理 %s 笔演练记录（不会动你的真实账本）").replace("%s", n.toString()) }
                        }) { Text(tr("清理 %s 笔演练记录").replace("%s", mockPayCount.toString())) }
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(tr("🛡 只读识别的安全边界"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                tr("① 只读屏幕文字：付款识别全程零点击、零输入、不返回、不切页；\n") +
                                    tr("② 检测到「请输入支付密码 / 确认支付 / 立即支付 / 付款码」等页面立即放弃，绝不打扰付款；\n") +
                                    tr("③ 微信聊天 / 朋友圈 / 通讯录等页面连文字都不读，其他 App 的事件一律忽略；\n") +
                                    tr("④ 同一页面 10 分钟内不重复提醒，120 秒内同金额不重复弹卡；\n") +
                                    tr("⑤ 只改轻记自己的开关，不改系统 / 微信 / 支付宝任何设置。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        tr("演练只打开轻记自带的假页面（3 组假金额 / 商户），不会产生任何真实扣款，也不碰真实微信 / 支付宝；演练记录可一键清理。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { showPayDialog = false }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(tr("关闭")) }
                }
            }
        }
    }

    // ------------------------------------------------------------ 隐私与安全
    if (showPrivacy) {
        Dialog(onDismissRequest = { showPrivacy = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(18.dp).heightIn(max = 640.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(tr("隐私与安全"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("🛡 防悬浮窗遮挡保护"), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                tr("开启后：阻挡悬浮窗盖住轻记，Android 14+ 其他非读屏无障碍服务读不到轻记界面；读屏软件（TalkBack）不受影响；不限制截图和录屏，随时可以正常截图。默认开。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = secureScreen, onCheckedChange = onSecureScreenChange)
                    }
                    HorizontalDivider()
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(tr("🔒 本地加密与最小权限"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                tr("· 商户名、备注、模板备注：Keystore 包裹的 AES-256-GCM 信封加密（v1.17 起批量加解密不再逐字段调用 Keystore，旧数据首次启动后台自动迁移）；\n") +
                                    tr("· 已禁用系统云备份与换机迁移（allowBackup=false + dataExtractionRules），账本不会被同步上云；\n") +
                                    tr("· 默认离线：只有「检测更新 / 自动检查更新」时才访问 GitHub 更新源并下载 APK（校验 SHA-256），不携带账号、设备标识或账本内容；无账号、无第三方 SDK；通知锁屏只显示脱敏文案；\n") +
                                    tr("· 未设置应用锁（打开即用）；\n") +
                                    tr("· 金额、时间、分类仍明文存在本机数据库，方便排序与统计；导出备份可选密码加密（PBKDF2 + AES-256-GCM），不填密码的普通 JSON 为明文，请妥善保管。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    TextButton(onClick = { showPrivacy = false }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(tr("关闭")) }
                }
            }
        }
    }

    // ------------------------------------------------------------ 上次导入结果详情
    if (showScanResult && shownScanMsg.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showScanResult = false },
            title = { Text(tr("上次导入结果")) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(shownScanMsg, style = MaterialTheme.typography.bodySmall)
                    if (scanState.actions.isNotEmpty()) {
                        Text(tr("操作记录（只做了这些）："), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        scanState.actions.takeLast(30).forEach { a ->
                            Text("· $a", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { copyScanDiagnostic() }) { Text(tr("复制诊断信息")) } },
            dismissButton = { TextButton(onClick = { showScanResult = false }) { Text(tr("关闭")) } },
        )
    }

    // ------------------------------------------------------------ 导入设置与安全规则
    if (showImportSettings) {
        Dialog(onDismissRequest = { showImportSettings = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(18.dp).heightIn(max = 660.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("导入设置与安全规则"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

                    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("权限与文件夹"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (a11yOn) tr("✅ 无障碍服务已开启") else tr("⚠️ 无障碍服务未开启"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (a11yOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { if (a11yOn) openA11ySettings() else { showImportSettings = false; showA11yGuide = true } }) {
                                    Text(if (a11yOn) tr("查看") else tr("去开启"))
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (diskAccess) tr("✅ 下载目录自动识别已开启（免手动移动）") else tr("⚠️ 下载目录自动识别未开启"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (diskAccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { if (diskAccess) openAutoDiscoverySettings() else { showImportSettings = false; showDiskGuide = true } }) {
                                    Text(if (diskAccess) tr("查看") else tr("去开启"))
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (billFolderAuthorized) tr("✅ 已授权备用账单文件夹") else tr("⚪ 未授权备用账单文件夹（可选）"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (billFolderAuthorized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { folderAuthPicker.launch(null) }) {
                                    Text(if (billFolderAuthorized) tr("更换") else tr("授权"))
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            showImportSettings = false
                            if (a11yOn) beginAutoScan(mock = true) else showA11yGuide = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("🧪 演练：从模拟聊天页回首页并下载账单")) }

                    HorizontalDivider()
                    Text(tr("备用导入方式"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OutlinedButton(onClick = { startAutoImport() }, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("从文件夹批量导入账单文件（备用）"))
                    }
                    OutlinedButton(onClick = { billPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("选择单个账单文件导入（csv / xlsx / zip / 备份）"))
                    }
                    Text(
                        tr("支持微信 / 支付宝 / 京东账单（csv、xlsx、zip）和淘宝 / 天猫 / 拼多多订单导出（xlsx、csv）。微信、支付宝发来的是带密码的压缩包，请先解压出 csv / xlsx；下载目录自动识别会直接发现并导入，不需要手动移动。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider()
                    Text(tr("v1.18：下载期间自动发现、自动合并去重"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(
                        tr("1. 微信：我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账；支付宝：我的 → 账单 → 右上角更多 → 开具交易流水证明 → 用于个人对账。\n") +
                            tr("2. 微信新版会屏蔽无障碍节点，改用本机离线 OCR 认页面文字并逐页点白名单；截图只在内存识别，不保存、不上传。\n") +
                            tr("3. 微信自动把时间设为「自定义时间」，支付宝自动点「申请 → 全部交易 → 自定义」：结束 = 当天，开始 = 去年今天（正好一年），每次按当天重新计算。\n") +
                            tr("4. 微信时间页、支付宝「下一步」之后即停手：邮箱、身份验证、解压密码全部由你自己完成（轻记不输入邮箱 / 密码 / 验证码）。\n") +
                            tr("5. 等待期间同时监听手机「下载 / 文档」目录（需开启自动识别）和已授权文件夹：只按文件名匹配账单关键词的 csv / xlsx / zip（≤15MB），稳定写入后自动解析、去重、分类入库，并直接移动到所选账单文件夹（未选择则移到「下载 / 轻记账单」），原位置不留重复文件。\n") +
                            tr("6. 以后每次下载新账单都会重复同样的流程，不用再授权；15 分钟没等到文件才自动结束，随时可停止。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(tr("🛡 下载并导入，五条硬规矩"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                tr("① 启动时若停在聊天页，只按系统「返回」回首页（最多 5 次），绝不点聊天文字 / 头像 / 输入框；\n") +
                                    tr("② 只点白名单导航：我 / 我的 / 服务 / 钱包 / 账单 / 更多 / 下载账单 / 常见问题 / 开具交易流水证明 / 用于个人对账；支付宝流水证明额外只允许「申请 / 全部交易 / 自定义 / 确定 / 日期相关」，每一步核对页面锚点；\n") +
                                    tr("③ 绝不点发送、支付、转账、密码、验证码、开通、设置等按钮，不输入一个字；页面出现邮箱输入框 / 身份验证 / 支付密码立即停手；\n") +
                                    tr("④ 只把时间设为近一年（结束=今天、开始=去年今天）：微信在时间页设完即停，支付宝设到「交易流水范围」后由你自己确认日期、点下一步并填邮箱；\n") +
                                    tr("⑤ 随时能停：通知栏和这里都能一键停止；下载完成后的新账单自动识别、归档、入库；不碰付款、转账，不改任何系统或第三方 App 设置。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        tr("隐私说明：自动识别只扫描 Download / Documents 与常见下载子目录里文件名匹配「账单 / 微信 / 支付宝 / 订单 / 导出」的 csv / xlsx / zip，不遍历相册、聊天记录或其他应用私有目录，不保存截图、不上传文件；「所有文件访问权限」由你在系统设置里手动开启，可随时收回。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { copyScanDiagnostic() }, modifier = Modifier.weight(1f)) { Text(tr("复制诊断信息")) }
                        Button(onClick = { showImportSettings = false }, modifier = Modifier.weight(1f)) { Text(tr("关闭")) }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ 开启无障碍引导
    if (showA11yGuide) {
        AlertDialog(
            onDismissRequest = { showA11yGuide = false },
            title = { Text(tr("开启无障碍服务（澎湃 OS 4 / 小米）")) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        tr("1. 打开「无障碍」：设置 → 更多设置 → 无障碍 → 无障碍功能，找到「轻记 · 下载并导入账单」并打开。\n") +
                            tr("2. 列表里没有 / 开关是灰色 / 打开又自动弹回：这是 Android 13+ 对侧载安装 App 的「受限设置」保护，不是轻记故障。点下面「打开应用信息」→ 右上角 ⋮（或「更多」）→ 允许受限设置，再回来打开无障碍。\n") +
                            tr("3. 回到轻记「我的」，看到「无障碍已开」后再点「微信 / 支付宝：下载并导入账单」。\n") +
                            tr("4. 若系统弹「轻记将查看屏幕内容」之类提示，选允许 / 继续。\n") +
                            tr("5. 若想在下载完成后自动识别账单，再到「我的 → 账单自动导入」点「开启自动识别」，在系统设置里允许轻记读取下载目录（只扫描账单文件）。\n") +
                            tr("6. 轻记只负责白名单导航并等待新账单文件；支付宝到交易流水范围后停下，下一步、邮箱、身份验证、解压密码全部由你自己完成，轻记不碰、不输入、不读取。"),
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
                    Button(onClick = { openA11ySettings() }) { Text(tr("⚡ 一键去开启")) }
                }
            },
            dismissButton = { TextButton(onClick = { showA11yGuide = false }) { Text(tr("知道了")) } },
        )
    }

    // ------------------------------------------------------------ 开启下载目录自动识别引导
    if (showDiskGuide) {
        AlertDialog(
            onDismissRequest = { showDiskGuide = false },
            title = { Text(tr("开启自动识别下载的账单")) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        tr("开启后，轻记运行期间会持续监听手机「下载 / 文档」里的新账单文件（csv / xlsx / zip，≤15MB），也会兜底每 4 秒检查一次；识别到就自动导入，并直接移动到所选账单文件夹（未选择则移到「下载 / 轻记账单」），合并后只保留一份「轻记合并账单.csv」。\n\n") +
                            tr("· 只按文件名匹配「账单 / 微信 / 支付宝 / 订单 / 导出」等关键词，不读相册、聊天记录或其他应用数据；\n") +
                            tr("· 不自动改任何系统设置；权限随时可以在系统设置里收回；\n") +
                            tr("· 不填写邮箱 / 密码 / 验证码，不点发送，不碰付款转账。"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        tr("点下面的按钮只会跳到系统设置页，由你自己打开「所有文件访问权限」（或「文件和媒体」里的允许管理所有文件）。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showDiskGuide = false
                    openAutoDiscoverySettings()
                }) { Text(tr("去系统设置开启")) }
            },
            dismissButton = { TextButton(onClick = { showDiskGuide = false }) { Text(tr("先不用")) } },
        )
    }

    // ------------------------------------------------------------ 开始下载并导入确认
    if (showScanConfirm) {
        AlertDialog(
            onDismissRequest = { showScanConfirm = false },
            title = { Text(tr("开始下载并导入？")) },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("接下来轻记会："), fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("1. 打开微信 / 支付宝（支付宝优先用官方「开具交易流水证明」入口直达）；若停在聊天页，只用系统「返回」回到首页（最多 5 次，绝不点聊天内容）；\n") +
                            tr("2. 只点白名单导航并逐页校验锚点：微信「我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账」；支付宝「选择申请用途 → 用于个人对账 → 申请 → 全部交易 → 自定义」；每一步核对页面锚点；\n") +
                            tr("3. 时间范围自动设为近一年：结束 = 当天、开始 = 去年今天（正好一年）；微信设完即停，支付宝到「交易流水范围」后停下，由你自己确认日期 / 点下一步 / 填邮箱完成申请；\n") +
                            tr("4. 下载期间以及之后轻记运行期间都会持续自动识别手机「下载 / 文档」和已授权文件夹里的新账单：解析 → 分类去重 → 写入账本 → 合并为一份，并直接移动到所选账单文件夹（未选择则移到「轻记账单」），原位置不留重复文件。"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        tr("不会做的：不读取聊天内容、不逐屏扫描、不输入任何文字、不点支付 / 转账 / 发送 / 密码 / 验证码 / 设置等按钮；支付宝只点流水证明白名单（用于个人对账 / 申请 / 全部交易 / 自定义 / 确定）；页面出现邮箱输入框、身份验证、支付密码会立刻停手；不改任何设置，不碰付款。中途可在通知栏或这里点「停止」。"),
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

    // ------------------------------------------------------------ v1.22：小米 / 红米等机型后台稳定运行引导（只解释 + 打开本应用信息，不改系统开关）
    if (showStabilityGuide) {
        AlertDialog(
            onDismissRequest = { showStabilityGuide = false },
            title = { Text(tr("让自动检测在后台稳定运行")) },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (xiaomiDevice) {
                            tr("小米 / 红米（MIUI、澎湃 OS）默认会限制后台应用：如果轻记被系统清理，「下载账单后自动导入」要等下次打开轻记才触发。按下面 4 步设置后，轻记被切到后台也能及时识别：")
                        } else {
                            tr("当前机型：") + A11ySetup.oemDisplayName() +
                                tr("。这类系统默认会限制后台应用：按下面 4 步允许轻记后台运行后，自动记账和自动导入会更稳定：")
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(tr("1. 自启动：应用信息 → 自启动 → 打开"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(tr("2. 省电策略：应用信息 → 电量消耗 / 省电策略 → 选「无限制」（澎湃 OS 2.0 在「应用信息 → 电量消耗」里）"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(tr("3. 最近任务锁定：打开多任务界面，长按轻记卡片 → 点锁图标锁定，清理后台时就不会被清掉"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(tr("4. 无障碍保活：应用信息 → 允许受限制的设置 → 打开（若为灰色），并在无障碍里保持「轻记 · 下载并导入账单」开启"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("轻记不会自己修改任何系统设置；这 4 步需要你在系统界面手动点一下。设置后回到轻记，常驻检测和每 15 分钟一次的后台兜底扫描都会更稳定。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Throwable) {
                    }
                }) { Text(tr("打开轻记应用信息")) }
            },
            dismissButton = { TextButton(onClick = { showStabilityGuide = false }) { Text(tr("知道了")) } },
        )
    }

    // ------------------------------------------------------------ v1.42：往期奶蛙月报列表
    if (showReportHistory) {
        AlertDialog(
            onDismissRequest = { showReportHistory = false },
            title = { Text(tr("往期奶蛙月报")) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (savedReportMonths.isEmpty()) {
                        Text(tr("还没有已保存的月报。"), style = MaterialTheme.typography.bodySmall)
                    }
                    savedReportMonths.forEach { ym ->
                        val parts = ym.split("-")
                        val title = if (parts.size == 2) "${parts[0]}年${parts[1].toIntOrNull() ?: parts[1]}月" else ym
                        TextButton(
                            onClick = {
                                showReportHistory = false
                                vm.viewMonthlyReport(ym, forceGenerate = false)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("🐸 $title · 本地月报") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showReportHistory = false }) { Text(tr("关闭")) } },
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
private fun StatusChip(ok: Boolean, text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun CompactRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        title = { Text(tr("本月预算")) },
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
    onAdd: (String, String, Int, Long) -> Unit,
    onDelete: (Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var emoji by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TYPE_EXPENSE) }
    var parentId by remember { mutableLongStateOf(0L) }
    val topForType = categories.filter { it.type == type && it.parentId == 0L }
    if (parentId > 0L && topForType.none { it.id == parentId }) parentId = 0L
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier
                    .padding(16.dp)
                    .heightIn(max = 620.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(tr("分类管理"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                for (t in listOf(TYPE_EXPENSE, TYPE_INCOME)) {
                    val typeCats = categories.filter { it.type == t }
                    val topCats = typeCats.filter { c -> c.parentId == 0L || typeCats.none { it.id == c.parentId } }
                    Text(
                        if (t == TYPE_EXPENSE) tr("支出分类") else tr("收入分类"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                    )
                    topCats.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${c.emoji} ${tr(c.name)}", modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    type = t
                                    parentId = c.id
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text(tr("＋子分类"), style = MaterialTheme.typography.labelMedium) }
                            IconButton(onClick = { onDelete(c.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = tr("删除"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        typeCats.filter { it.parentId == c.id }.forEach { child ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 22.dp),
                            ) {
                                Text(
                                    "└ ${child.emoji} ${tr(child.name)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onDelete(child.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = tr("删除"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Text(
                    tr("删除一级分类会连同其二级分类一起移除，相关流水会归到「其他」。"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                    FilterChip(selected = type == TYPE_EXPENSE, onClick = { type = TYPE_EXPENSE; parentId = 0L }, label = { Text(tr("支出")) })
                    FilterChip(selected = type == TYPE_INCOME, onClick = { type = TYPE_INCOME; parentId = 0L }, label = { Text(tr("收入")) })
                }
                Spacer(Modifier.height(4.dp))
                Text(tr("归属"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = parentId == 0L,
                        onClick = { parentId = 0L },
                        label = { Text(tr("一级分类")) },
                    )
                    topForType.forEach { p ->
                        FilterChip(
                            selected = parentId == p.id,
                            onClick = { parentId = p.id },
                            label = { Text("${p.emoji} ${tr(p.name)}") },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onAdd(name, emoji, type, parentId)
                            name = ""
                            emoji = ""
                        }
                    },
                    enabled = name.isNotBlank(),
                ) { Text(if (parentId > 0L) tr("添加二级分类") else tr("添加一级分类")) }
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

/** v1.37：权限中心的一行——权限名 + 状态 + 说明 + 独立按钮 */
@Composable
private fun PermissionActionRow(
    title: String,
    desc: String,
    ok: Boolean,
    status: String,
    actionText: String,
    onClick: () -> Unit,
    optional: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (ok) "✅" else "⚪", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(4.dp))
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(1.dp))
            Text(
                status + " · " + desc,
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    ok -> MaterialTheme.colorScheme.primary
                    optional -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.error
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        ) { Text(actionText, style = MaterialTheme.typography.labelMedium, maxLines = 1) }
    }
}