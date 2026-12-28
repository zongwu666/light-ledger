package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhaoyao.lightledger.data.Changelog
import com.zhaoyao.lightledger.data.ChangelogEntry
import com.zhaoyao.lightledger.data.RemoteRelease
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.data.UpdateClient
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService
import com.zhaoyao.lightledger.util.A11ySetup
import com.zhaoyao.lightledger.util.MonthlyReportManager
import com.zhaoyao.lightledger.util.centsToYuan
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class TabItem(val label: String, val icon: ImageVector)

@Composable
fun AppRoot(
    vm: LedgerViewModel = viewModel(),
    themeMode: Int,
    dynamicColor: Boolean,
    onThemeModeChange: (Int) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    secureScreen: Boolean = true,
    onSecureScreenChange: (Boolean) -> Unit = {},
) {
    val records by vm.records.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val repoReady by vm.ready.collectAsStateWithLifecycle()
    val migrationProgress by vm.migrationProgress.collectAsStateWithLifecycle()
    val incomingBackup by BackupInbox.incoming.collectAsStateWithLifecycle()
    // v1.37：补漏 / 扫描进行中时在页面顶部显示进度 + 一键停止补漏按钮
    val billScanState by AutoBillAccessibilityService.state.collectAsStateWithLifecycle()
    // v1.42：奶蛙月度总结查看器（通知点击 / 我的页按钮 / 往期列表都走这里）
    val monthlyReport by vm.monthlyReport.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(incomingBackup) {
        if (incomingBackup != null) tab = 3
    }
    var hideAmounts by rememberSaveable { mutableStateOf(false) }
    var sheetOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TxRecord?>(null) }
    var prefill by remember { mutableStateOf<TxRecord?>(null) }
    var presetDate by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val snackbarHostState = remember { SnackbarHostState() }
    val confetti = rememberConfettiState()
    val scope = rememberCoroutineScope()

    // v1.10 更新检查：
    // 1) 刚安装新版 APK 后首次打开 → 自动弹「新版本更新提示」（离线，读内置更新日志）；
    // 2) 每次启动后台静默查一次 GitHub update.json → 有更新版本则自动弹窗，可直接下载校验安装。
    val appContext = LocalContext.current
    val updatePrefs = remember { appContext.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val (installedCode, _) = remember { installedAppVersion(appContext) }
    var startupLocalEntry by remember { mutableStateOf<ChangelogEntry?>(null) }
    var startupLocalFrom by remember { mutableStateOf<String?>(null) }
    var startupRemote by remember { mutableStateOf<RemoteRelease?>(null) }
    var showA11yRestore by remember { mutableStateOf(false) }
    // v1.42：账本加载完成后，如果用户开启过奶蛙月度总结，重排下一次月底 23:00 并补生成漏掉的月份（只读本地，不弹界面）
    LaunchedEffect(repoReady) {
        if (repoReady) {
            runCatching { MonthlyReportManager.scheduleAndCatchUpAsync(appContext) }
        }
    }

    LaunchedEffect(Unit) {
        val seen = updatePrefs.getInt("seen_version_code", 0)
        if (installedCode > 0 && installedCode > seen) {
            delay(380)
            startupLocalFrom = if (seen > 0) Changelog.forCode(seen)?.versionName else null
            startupLocalEntry = Changelog.currentFor(installedCode)
            // v1.35：部分小米/澎湃系统在覆盖升级后会自动关闭第三方无障碍；如果用户之前开过，更新后提醒重新开启
            // v1.36：已通过 ADB 授权时直接自动恢复，不再打扰；没授权才弹窗引导
            if (updatePrefs.getBoolean("a11y_ever_on", false) &&
                !AutoBillAccessibilityService.isServiceEnabled(appContext)
            ) {
                if (!A11ySetup.autoRestoreIfAllowed(appContext)) {
                    showA11yRestore = true
                }
            }
        }
        delay(500)
        // 自动检查失败时保持安静（离线 / 网络受限时不影响使用），手动检测会给出明确提示
        UpdateClient.fetchLatest().onSuccess { r ->
            if (r.versionCode > installedCode &&
                r.versionCode > updatePrefs.getInt("prompted_remote_code", 0)
            ) {
                startupRemote = r
            }
        }
    }

    // 智能预选：取该类型最近一笔记录的分类（records 已按时间倒序）
    val defaultCategoryForType: (Int) -> Long = remember(records) {
        { t -> records.firstOrNull { it.type == t }?.categoryId ?: -1L }
    }

    // 点了付款提醒通知里的「记一笔」：打开记账面板并预填金额 / 分类 / 商户
    val quick by vm.quickPrefill.collectAsStateWithLifecycle()
    LaunchedEffect(quick) {
        val q = quick ?: return@LaunchedEffect
        editing = null
        prefill = TxRecord(
            id = 0,
            type = q.type,
            amountCents = q.amountCents,
            categoryId = q.categoryId,
            note = q.note,
            merchant = q.merchant,
            timeMillis = q.timeMillis,
            source = q.source,
            extId = q.extId,
        )
        presetDate = q.timeMillis
        sheetOpen = true
        vm.consumeQuickAdd()
    }

    val openAdd: (Long) -> Unit = { date ->
        editing = null
        prefill = null
        presetDate = date
        sheetOpen = true
    }
    val openEdit: (TxRecord) -> Unit = { rec ->
        editing = rec
        prefill = null
        sheetOpen = true
    }

    // v1.26：桌面小组件点击 → 直接打开记一笔面板
    val openAddReq by vm.openAddRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openAddReq) {
        if (openAddReq > 0L) {
            openAdd(System.currentTimeMillis())
            vm.consumeOpenAdd()
        }
    }

    val tabs = listOf(
        TabItem(tr("明细"), Icons.Default.ReceiptLong),
        TabItem(tr("统计"), Icons.Default.PieChart),
        TabItem(tr("日历"), Icons.Default.DateRange),
        TabItem(tr("我的"), Icons.Default.Person),
    )

    CompositionLocalProvider(LocalHideAmounts provides hideAmounts) {
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (billScanState.running) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, tonalElevation = 2.dp) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (billScanState.operation == "catchup") tr("正在补漏最近账单…") else tr("正在处理账单…"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    billScanState.stage.ifBlank { if (billScanState.operation == "catchup") tr("只读账单列表，可随时停止") else tr("可随时停止") },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    maxLines = 1,
                                )
                            }
                            TextButton(onClick = {
                                AutoBillAccessibilityService.requestStop(
                                    if (billScanState.operation == "catchup") "已手动停止补漏（没有做任何多余操作）"
                                    else "已手动停止（没有做任何多余操作）"
                                )
                                scope.launch { snackbarHostState.showSnackbar(tr("已停止")) }
                            }) { Text(tr("⏹ 一键停止补漏"), fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            },
            bottomBar = {
                NavigationBar {
                    tabs.forEachIndexed { i, item ->
                        val selected = tab == i
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.18f else 1f,
                            animationSpec = spring(dampingRatio = 0.38f, stiffness = 420f),
                            label = "tab_icon_scale",
                        )
                        NavigationBarItem(
                            selected = selected,
                            onClick = { tab = i },
                            icon = {
                                Icon(
                                    item.icon,
                                    contentDescription = item.label,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                                )
                            },
                            label = { Text(item.label) },
                        )
                    }
                }
            },
            floatingActionButton = {
                AnimatedVisibility(
                    visible = tab != 3,
                    enter = scaleIn(spring(dampingRatio = 0.50f, stiffness = 380f)) + fadeIn(tween(200)),
                    exit = scaleOut(tween(140)) + fadeOut(tween(140)),
                ) {
                    ExtendedFloatingActionButton(
                        onClick = { openAdd(System.currentTimeMillis()) },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text(tr("记一笔")) },
                    )
                }
            },
        ) { innerPad ->
            Box(Modifier.fillMaxSize().padding(innerPad)) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (fadeIn(tween(220)) + slideInHorizontally(
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                        ) { dir * it / 8 }) togetherWith
                            (fadeOut(tween(150)) + slideOutHorizontally(
                                animationSpec = spring<IntOffset>(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
                            ) { -dir * it / 12 })
                    },
                    label = "tab_content",
                ) { t ->
                    when (t) {
                        0 -> HomeScreen(
                            records = records,
                            categories = categories,
                            budgets = budgets,
                            onToggleHide = { hideAmounts = !hideAmounts },
                            onEdit = openEdit,
                            onDelete = { rec ->
                                val cat = categories.firstOrNull { it.id == rec.categoryId }
                                scope.launch {
                                    // 先等删除落库，再显示撤销，避免「删除 / 恢复」异步乱序
                                    vm.deleteRecordAndWait(rec.id)
                                    val result = snackbarHostState.showSnackbar(
                                        message = tr("已删除 · ${cat?.emoji ?: "📦"} ${tr(cat?.name ?: "未分类")} ${if (hideAmounts) "¥••••" else centsToYuan(rec.amountCents)}"),
                                        actionLabel = tr("撤销"),
                                        duration = SnackbarDuration.Short,
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        // 幂等恢复：沿用原 id，连点多次也只恢复一条
                                        vm.restoreRecordAndWait(rec)
                                    }
                                }
                            },
                            onAdd = openAdd,
                        )
                        1 -> StatsScreen(records, categories)
                        2 -> CalendarScreen(records, categories, onEdit = openEdit)
                        else -> ProfileScreen(
                            vm = vm,
                            categories = categories,
                            templates = templates,
                            budgets = budgets,
                            themeMode = themeMode,
                            dynamicColor = dynamicColor,
                            onThemeModeChange = onThemeModeChange,
                            onDynamicColorChange = onDynamicColorChange,
                            secureScreen = secureScreen,
                            onSecureScreenChange = onSecureScreenChange,
                        )
                    }
                }
            }
        }
        // 保存成功后的撒花 + 金币庆祝层（不拦截触摸）
        ConfettiBurst(trigger = confetti.trigger, modifier = Modifier.fillMaxSize())
    }
    }

    // v1.42：奶蛙月度总结全屏查看器
    monthlyReport?.let { state ->
        MonthlyReportDialog(
            yearMonth = state.yearMonth,
            html = state.html,
            onClose = { vm.closeMonthlyReport() },
        )
    }

    if (sheetOpen) {
        AddTransactionSheet(
            record = editing,
            prefill = prefill,
            categories = categories,
            templates = templates,
            initialDate = presetDate,
            defaultCategoryForType = defaultCategoryForType,
            onDismiss = {
                sheetOpen = false
                prefill = null
            },
            onSave = { rec ->
                val isNew = rec.id <= 0L
                sheetOpen = false
                prefill = null
                if (isNew) {
                    val cat = categories.firstOrNull { it.id == rec.categoryId }
                    val msg = tr("已记一笔 · ${cat?.emoji ?: "📦"} ${tr(cat?.name ?: "未分类")} ${if (hideAmounts) "¥••••" else centsToYuan(rec.amountCents)}")
                    scope.launch {
                        val id = vm.addRecordAndWait(rec)
                        if (id > 0) {
                            confetti.launch()
                            val result = snackbarHostState.showSnackbar(
                                message = msg,
                                actionLabel = tr("撤销"),
                                duration = SnackbarDuration.Short,
                            )
                            // 每条提示只绑定自己刚写入的那条 id，连续记多笔也不会误删
                            if (result == SnackbarResult.ActionPerformed) {
                                vm.deleteRecordAndWait(id)
                            }
                        }
                    }
                } else {
                    vm.updateRecord(rec)
                    scope.launch { snackbarHostState.showSnackbar(tr("已更新")) }
                }
            },
            onDelete = { rec ->
                vm.deleteRecord(rec.id)
                sheetOpen = false
                prefill = null
            },
        )
    }

    // v1.17：后台加载 / 旧版加密数据迁移期间显示阻塞式进度框，主线程保持流畅不 ANR
    if (!repoReady) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                Column(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator()
                    Text(
                        if (migrationProgress != null) tr("正在首次升级本地加密") else tr("正在载入账本…"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (migrationProgress != null) {
                        Text(
                            tr("旧账单较多，升级只需这一次（约几十秒），请不要关闭轻记；升级后导入和启动都会很快。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val p = (migrationProgress ?: 0) / 100f
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(6.dp))
                        Text(
                            "${migrationProgress ?: 0}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }

    // 启动自动更新提示：本地新装版本优先，其次是在线发现的新版本
    val localEntry = startupLocalEntry
    if (localEntry != null) {
        UpdatePromptDialog(
            entry = localEntry,
            previousVersionName = startupLocalFrom,
            autoMode = true,
            onDismiss = {
                updatePrefs.edit().putInt("seen_version_code", installedCode).apply()
                startupLocalEntry = null
            },
        )
    } else {
        val remoteEntry = startupRemote
        if (remoteEntry != null) {
            UpdatePromptDialog(
                entry = remoteEntry.toEntry(),
                autoMode = false,
                remote = remoteEntry,
                installedCode = installedCode,
                onDismiss = {
                    updatePrefs.edit().putInt("prompted_remote_code", remoteEntry.versionCode).apply()
                    startupRemote = null
                },
            )
        }
    }

    // v1.35：更新后若发现系统把轻记无障碍关了，一键引导重新开启（避免付款识别一直没反应）
    if (startupLocalEntry == null && startupRemote == null && showA11yRestore) {
        AlertDialog(
            onDismissRequest = { showA11yRestore = false },
            title = { Text(tr("更新后需要重新开启无障碍")) },
            text = {
                Text(
                    tr("部分小米 / 澎湃系统会在更新轻记后自动关闭轻记的无障碍服务，导致付款、转账自动记账和自动补漏暂时失效。点「一键开启」会直接打开轻记无障碍服务；若系统不允许直达，会跳到辅助功能页，请找到「轻记 · 下载并导入账单」并打开开关（澎湃 OS 通常在页面底部「已下载的应用」里）。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showA11yRestore = false
                    if (!A11ySetup.enableAccessibilityDirectly(appContext)) {
                        A11ySetup.openAccessibilityDetails(appContext)
                    }
                }) { Text(tr("一键开启")) }
            },
            dismissButton = {
                TextButton(onClick = { showA11yRestore = false }) { Text(tr("稍后再说")) }
            },
        )
    }
}