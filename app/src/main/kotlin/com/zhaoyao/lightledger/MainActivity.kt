package com.zhaoyao.lightledger

import com.zhaoyao.lightledger.i18n.tr

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.ui.AppRoot
import com.zhaoyao.lightledger.ui.BackupInbox
import com.zhaoyao.lightledger.ui.LedgerViewModel
import com.zhaoyao.lightledger.ui.theme.LightLedgerTheme
import com.zhaoyao.lightledger.util.BackupCodec
import com.zhaoyao.lightledger.util.BillAutoDiscovery
import com.zhaoyao.lightledger.util.BillInboxWatcher
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService
import com.zhaoyao.lightledger.service.PayNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val vm: LedgerViewModel by viewModels()

    /**
     * v1.19：允许正常截图 / 录屏（不再设置 FLAG_SECURE，最近任务也允许显示缩略图）。
     * enabled 仅控制防悬浮窗遮挡 / 点按劫持 / 限制其他非读屏无障碍读取界面，与截图无关。
     */
    private fun applyWindowSecurity(enabled: Boolean) {
        try {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(true)
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(enabled)
        } catch (_: Throwable) {
        }
        try {
            window.decorView.filterTouchesWhenObscured = enabled
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                window.decorView.setAccessibilityDataSensitive(
                    if (enabled) View.ACCESSIBILITY_DATA_SENSITIVE_YES else View.ACCESSIBILITY_DATA_SENSITIVE_AUTO
                )
            }
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        // 某些系统或覆盖安装后可能恢复窗口标记，每次回到前台都确保截图不被拦截
        applyWindowSecurity(prefs.getBoolean("secure_screen", true))
        PayNotificationListener.requestRebindIfNeeded(this)
        // v1.35：HyperOS 等系统上通知使用权开关开着但监听可能没绑定（付款识别没反应的主因之一）。
        // 回到轻记前台时若发现「已授权但未连接」，节流地向系统请求重新绑定一次轻记自己的监听。
        if (!PayNotificationListener.connected && PayNotificationListener.isListenerEnabled(this)) {
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("resume_listener_rebind_at", 0L) > 20_000L) {
                prefs.edit().putLong("resume_listener_rebind_at", now).apply()
                runCatching { PayNotificationListener.requestRebindNow(this) }
            }
        }
        // v1.22：回到前台时重挂账单监听并立刻扫一次（用户可能刚从文件管理 / 邮箱下载完账单回来）
        runCatching { BillInboxWatcher.refresh(this) }
        // v1.35：打开轻记 / 从其他 App 返回且无障碍开着时，按策略自动补漏一次最近账单
        AutoBillAccessibilityService.setMainVisible(this, true)
    }

    override fun onPause() {
        AutoBillAccessibilityService.setMainVisible(this, false)
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // v1.41：升级后一次性重置旧版残留的「自动补漏」开关，打开 App 绝不自动补漏
        runCatching { AutoBillAccessibilityService.migrateCatchupAutoOff(this) }
        enableEdgeToEdge()
        // v1.19：截图始终允许；secure_screen 设置现在只控制防悬浮窗遮挡等隐私加固
        applyWindowSecurity(getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("secure_screen", true))
        Notifier.ensureChannel(this)
        // v1.8：应用锁已按用户要求移除——顺手清掉旧版本留下的 PIN 摘要 / 锁定状态，打开即用
        try {
            getSharedPreferences("security", Context.MODE_PRIVATE).edit().clear().apply()
        } catch (_: Throwable) {
        }
        handleIncoming(intent)
        setContent {
            val prefs = remember { getSharedPreferences("settings", Context.MODE_PRIVATE) }
            var themeMode by remember { mutableIntStateOf(prefs.getInt("theme_mode", 0)) }
            var dynamicColor by remember { mutableStateOf(prefs.getBoolean("dynamic_color", true)) }
            var secureScreen by remember { mutableStateOf(prefs.getBoolean("secure_screen", true)) }
            val dark = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }

            LaunchedEffect(secureScreen) { applyWindowSecurity(secureScreen) }

            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            LightLedgerTheme(darkTheme = dark, dynamicColor = dynamicColor) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(
                        vm = vm,
                        themeMode = themeMode,
                        dynamicColor = dynamicColor,
                        onThemeModeChange = {
                            themeMode = it
                            prefs.edit().putInt("theme_mode", it).apply()
                        },
                        onDynamicColorChange = {
                            dynamicColor = it
                            prefs.edit().putBoolean("dynamic_color", it).apply()
                        },
                        secureScreen = secureScreen,
                        onSecureScreenChange = { checked ->
                            secureScreen = checked
                            prefs.edit().putBoolean("secure_screen", checked).apply()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    /** 支持从文件管理 / 微信 / 支付宝里「用其他应用打开」或「分享」账单文件，直接导入轻记 */
    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return

        // v1.35：无障碍补漏结束回到轻记时，直接提示补记结果
        val catchupMsg = intent.getStringExtra(EXTRA_CATCHUP_MESSAGE)
        if (!catchupMsg.isNullOrBlank()) {
            intent.removeExtra(EXTRA_CATCHUP_MESSAGE)
            Toast.makeText(this, catchupMsg, Toast.LENGTH_LONG).show()
            return
        }

        // 调试包排查用动作（正式包不响应）：rebind = 请求重绑通知监听；catchup = 立即补漏最近账单
        val debugAction = intent.getStringExtra("debug_action")
        if (debugAction != null && (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            intent.removeExtra("debug_action")
            when (debugAction) {
                "rebind" -> {
                    val ok = PayNotificationListener.requestRebindNow(this)
                    Toast.makeText(this, "debug rebind attempted=$ok connected=${PayNotificationListener.connected}", Toast.LENGTH_LONG).show()
                }
                "catchup" -> {
                    val ok = AutoBillAccessibilityService.requestCatchup(this, automatic = false)
                    Toast.makeText(this, "debug catchup started=$ok", Toast.LENGTH_SHORT).show()
                }
                "stop_catchup" -> {
                    val ok = AutoBillAccessibilityService.stopCatchup()
                    Toast.makeText(this, "debug stop_catchup stopped=$ok", Toast.LENGTH_SHORT).show()
                }
                "a11y" -> {
                    val ok = com.zhaoyao.lightledger.util.A11ySetup.openAccessibilityDetails(this)
                    Toast.makeText(this, "debug a11y opened=$ok", Toast.LENGTH_SHORT).show()
                }
                "enable_a11y" -> {
                    val ok = com.zhaoyao.lightledger.util.A11ySetup.enableAccessibilityDirectly(this)
                    Toast.makeText(this, "debug enable_a11y direct=$ok enabled=${AutoBillAccessibilityService.isServiceEnabled(this)}", Toast.LENGTH_LONG).show()
                }
            }
            return
        }

        // v1.42：奶蛙月度总结通知点进来 → 打开对应月份的本地月报
        val reportMonth = intent.getStringExtra(EXTRA_OPEN_MONTHLY_REPORT)
        if (!reportMonth.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_MONTHLY_REPORT)
            vm.viewMonthlyReport(reportMonth, forceGenerate = false)
            return
        }

        // 桌面小组件点击：直接打开「记一笔」面板
        if (intent.getBooleanExtra(EXTRA_OPEN_ADD, false)) {
            intent.removeExtra(EXTRA_OPEN_ADD)
            vm.requestOpenAdd()
            return
        }

        // 付款提醒通知 / 悬浮确认卡点「记一笔」：校验随机令牌，防止其他 App 伪造预填内容
        if (intent.action == ACTION_QUICK_ADD) {
            val token = intent.getStringExtra(EXTRA_TOKEN)
            if (token == null || token != Notifier.quickToken(this)) return
            val amount = intent.getLongExtra(EXTRA_AMOUNT_CENTS, 0L)
            if (amount <= 0L) return
            vm.proposeQuickAdd(
                QuickAddPrefill(
                    amountCents = amount,
                    categoryId = intent.getLongExtra(EXTRA_CATEGORY_ID, -1L),
                    note = intent.getStringExtra(EXTRA_NOTE) ?: "",
                    merchant = intent.getStringExtra(EXTRA_MERCHANT) ?: "",
                    timeMillis = intent.getLongExtra(EXTRA_TIME_MILLIS, System.currentTimeMillis()),
                    source = intent.getStringExtra(EXTRA_SOURCE) ?: "notify",
                    extId = intent.getStringExtra(EXTRA_EXT_ID) ?: "",
                    type = intent.getIntExtra(EXTRA_TYPE, TYPE_EXPENSE),
                )
            )
            Notifier.cancelPayPrompt(this)
            return
        }

        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                val stream = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                // 部分 App（如文件管理器）把分享内容放在 clipData 而不是 EXTRA_STREAM
                stream ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                list?.firstOrNull() ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        }
        if (uri == null) return

        lifecycleScope.launch {
            var readError: String? = null
            // v1.24：备份文件上限与「我的」页读取保持一致（20MB），并把备份识别（JSON 解析）也放到 IO 线程，避免大文件卡主线程
            val resolved = withContext(Dispatchers.IO) {
                try {
                    var n = tr("账单文件")
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) n = c.getString(0) ?: n
                    }
                    val b = BillAutoDiscovery.readUriBytesLimited(this@MainActivity, uri, 20 * 1024 * 1024)
                    val text = if (b.isNotEmpty()) runCatching { String(b, Charsets.UTF_8) }.getOrNull() else null
                    val backup = text?.takeIf { BackupCodec.looksLikeBackup(it) }
                    Triple(n, b, backup)
                } catch (e: Exception) {
                    readError = e.message
                    Triple(tr("账单文件"), ByteArray(0), null)
                }
            }
            val name = resolved.first
            val bytes = resolved.second
            val backupText = resolved.third
            if (bytes.isEmpty()) {
                val hint = readError?.takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""
                Toast.makeText(this@MainActivity, tr("读取账单文件失败") + hint, Toast.LENGTH_LONG).show()
            } else if (backupText != null) {
                // v1.17：识别轻记备份文件（含密码加密备份），交给「我的」页弹确认/密码框恢复
                BackupInbox.offer(name, backupText)
                Toast.makeText(this@MainActivity, tr("已收到账本备份「$name」，请在弹出的窗口确认恢复"), Toast.LENGTH_LONG).show()
            } else {
                vm.importBill(name, bytes) { msg ->
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    companion object {
        const val ACTION_QUICK_ADD = "com.zhaoyao.lightledger.action.QUICK_ADD"
        const val EXTRA_OPEN_ADD = "open_add"
        const val EXTRA_TOKEN = "quick_token"
        const val EXTRA_AMOUNT_CENTS = "quick_amount_cents"
        const val EXTRA_CATEGORY_ID = "quick_category_id"
        const val EXTRA_NOTE = "quick_note"
        const val EXTRA_MERCHANT = "quick_merchant"
        const val EXTRA_TIME_MILLIS = "quick_time_millis"
        const val EXTRA_SOURCE = "quick_source"
        const val EXTRA_EXT_ID = "quick_ext_id"
        const val EXTRA_TYPE = "quick_type"
        const val EXTRA_CATCHUP_MESSAGE = "catchup_message"
        const val EXTRA_OPEN_MONTHLY_REPORT = "open_monthly_report"
    }
}