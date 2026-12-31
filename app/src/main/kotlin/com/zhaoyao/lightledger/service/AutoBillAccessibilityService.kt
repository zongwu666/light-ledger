package com.zhaoyao.lightledger.service

import android.annotation.SuppressLint
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.util.Log
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.MainActivity
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.util.AutoCategory
import com.zhaoyao.lightledger.util.AutoRecorder
import com.zhaoyao.lightledger.util.BillAutoDiscovery
import com.zhaoyao.lightledger.util.BillCandidate
import com.zhaoyao.lightledger.util.BillImporter
import com.zhaoyao.lightledger.util.BillScreenParser
import com.zhaoyao.lightledger.util.BillInboxWatcher
import com.zhaoyao.lightledger.util.BillScanner
import com.zhaoyao.lightledger.util.BillVault
import com.zhaoyao.lightledger.util.MergeSummary
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.NavSafety
import com.zhaoyao.lightledger.util.ParsedBill
import com.zhaoyao.lightledger.util.PayPageParser
import com.zhaoyao.lightledger.util.CatchupPlanner
import com.zhaoyao.lightledger.util.CatchupPolicy
import com.zhaoyao.lightledger.util.ScreenBillExtractor
import com.zhaoyao.lightledger.util.ScreenTextNode
import com.zhaoyao.lightledger.util.ScreenOcr
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.RecordDedupe
import com.zhaoyao.lightledger.util.centsToYuan
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.resume

/** 「自动扫描账单」的实时进度，我的页直接订阅它显示 */
data class AutoScanState(
    val running: Boolean = false,
    val stage: String = "",
    val actions: List<String> = emptyList(),
    val imported: Int = 0,
    val skipped: Int = 0,
    val message: String = "",
    val finishedAt: Long = 0L,
    val isMock: Boolean = false,
    /** v1.35：download = 下载并导入账单；catchup = 无障碍补漏最近账单 */
    val operation: String = "download",
)

/** 「付款后自动识别」的实时状态，我的页直接订阅显示 */
data class PayWatchState(
    val enabled: Boolean = true,
    val listening: Boolean = false,
    val lastHeadline: String = "",
    val lastAction: String = "",
    val lastAt: Long = 0L,
    val wechatBlank: Boolean = false,
    val overlayShown: Boolean = false,
)

/**
 * 无障碍「下载并导入账单」（v1.14 起，替代旧的逐屏读取账单）。
 *
 * 硬性安全边界（代码层面强制，不靠自觉）：
 *  1. 启动微信后如果停在聊天页：只用系统返回键回到首页（最多 5 次），绝不点聊天文字 / 头像 / 输入框；
 *  2. 只在首页点亮白名单导航文字：「我」「我的」「服务」「钱包」「账单」「常见问题」「下载账单」
 *     「账单下载」「交易流水证明」「开具交易流水证明」，白名单之外一律不点；
 *  3. 点击前检查可点击容器文字，出现 支付/转账/确认/密码/验证码/设置/开通 等敏感词直接拒绝；
 *  4. 不往任何输入框输入文字，不点支付 / 密码 / 验证码 / 确认类按钮，不修改系统或第三方 App 设置；
 *  5. 到达账单下载页后停下，由用户自己完成身份验证 / 邮箱 / 解压；轻记只监听用户授权文件夹里
 *     新出现的账单文件（csv / xlsx / zip），解析、自动分类、去重后写入本机账本。
 *  6. 整个流程最长 15 分钟，通知栏和界面都有「停止」；结果只在本机写入轻记账本。
 */
class AutoBillAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanJob: Job? = null
    private var catchupJob: Job? = null
    @Volatile
    private var catchupInFlight = false
    @Volatile
    private var catchupAutomatic = false
    @Volatile
    private var lastContainerOcrAt = 0L
    @Volatile
    private var payRecordInFlight = false
    private var running = false
    private var stopRequested = false
    private var autoCancelled = false
    private val actions = ArrayList<String>()

    // ---- v1.7 付款后自动识别（只读文字 + 底部确认卡） ----
    private val parseHandler = Handler(Looper.getMainLooper())
    private val uiHandler = Handler(Looper.getMainLooper())
    private var pendingParse: Runnable? = null
    private var pendingParsePkg: String? = null
    // v1.30：微信 8.0.81+ 无障碍树被清空时，主容器/未知类不读无障碍文字，只用离线 OCR 看屏幕
    private var pendingOcrOnly: Runnable? = null
    private var pendingOcrOnlyPkg: String? = null
    @Volatile
    private var wechatOcrInFlight = false
    @Volatile
    private var lastListenerRebindAt = 0L
    private var overlayView: View? = null
    private var overlayHideRunnable: Runnable? = null
    private var lastShownPrefill: QuickAddPrefill? = null
    @Volatile
    private var inMockPay = false
    private var wechatBlankCount = 0
    @Volatile
    private var lastPayEventClass = ""
    private val recentPayEventTexts = LinkedHashSet<String>()
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    @Volatile
    private var flowStartWall: Long = 0L
    /** v1.15：当前导航目标包名与最近一次界面事件时间，用于「界面安静下来再点」而不是死等固定延时 */
    @Volatile
    private var activeNavPkg: String = ""
    @Volatile
    private var lastNavEventAt: Long = 0L
    /**
     * v1.36：由窗口切换事件记录最近的前台包名。微信账单 WebView 等页面会清空无障碍节点
     * （rootInActiveWindow / windows.root 为 null），这时仍能凭窗口事件判断目标 App 是否已在前台。
     */
    @Volatile
    private var trackedForegroundPkg: String = ""
    @Volatile
    private var trackedForegroundAt: Long = 0L
    /** v1.36：系统 takeScreenshot 对调用间隔有限制，过密会直接返回 null；统一节流 */
    @Volatile
    private var lastScreenshotAt: Long = 0L
    private var navRefusedForSafety = false
    private var navSafetyReason: String = ""

    private data class ScanTarget(
        val pkg: String,
        val activity: String?,
        val label: String,
        val source: String,
        val navLabels: List<String>,
        val optionalLabels: List<String> = emptyList(),
        /** 首页底部标签栏里应该出现的文字（用于区分「聊天页 / 子页面」与「首页」） */
        val mainTabHints: List<String> = emptyList(),
        /** 必须出现的底部标签文字（例如微信的「我」、支付宝的「我的」） */
        val mainTabMust: List<String> = emptyList(),
        val isMock: Boolean = false,
    )

    /** 等待中的新账单文件：可能来自已授权文件夹（saf）或手机下载目录（disk） */
    private data class WatchedBill(
        val origin: String,
        val name: String,
        val lastModified: Long,
        val sig: String,
        val docUri: Uri? = null,
        val file: File? = null,
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        migrateCatchupAutoOff(this)
        instance = this
        appContextRef = applicationContext
        // v1.35：记住用户确实开过轻记的无障碍——部分澎湃/小米机型在 App 覆盖升级后会自动关闭它，
        // 下次升级启动时据此提醒用户一键重新开启，避免付款后一直没反应。
        runCatching {
            getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("a11y_ever_on", true).apply()
        }
        ensureScanChannel()
        ensurePayChannel()
        val enabled = getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("pay_watch_enabled", true)
        _payState.value = _payState.value.copy(enabled = enabled, listening = enabled)
        if (enabled) syncPayWatchNotification() else cancelPayWatchNotification()
        // 覆盖安装 / 系统清理后台后，通知监听可能还没重新绑定；无障碍连上时顺手请求一次
        runCatching { PayNotificationListener.requestRebindIfNeeded(this) }
        // 用户在等系统连接时点了「开始自动扫描」：连上后自动接着跑
        val queuedAt = pendingScanAt
        if (queuedAt != 0L && SystemClock.uptimeMillis() - queuedAt <= 60_000L) {
            val mock = pendingScanMock
            val pre = pendingScanPrelaunch
            val src = pendingScanSource
            pendingScanAt = 0L
            beginScan(mock, pre, src)
        } else {
            pendingScanAt = 0L
            val queuedCatchup = pendingCatchupSources
            if (queuedCatchup.isNotEmpty() && !running) {
                pendingCatchupSources = emptyList()
                pendingCatchupAuto = false
                // v1.41：补漏只允许用户手动点按钮启动；pendingCatchupSources 只在手动点击后写入
                startCatchup(queuedCatchup, automatic = false)
            }
        }
    }

    /**
     * v1.7：只读当前窗口文字，识别「支付成功页 / 账单详情页」→ 底部悬浮确认卡（+ 通知）→ 用户点「记一笔」并保存才入库。
     * 本回调不执行任何点击 / 输入 / 返回 / 主页操作；自动扫描进行中或已暂停时直接忽略所有事件。
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        // v1.36：即使补漏/扫描正在运行也要记录窗口切换，供无无障碍节点的 WebView 页面兜底判断前台
        val evPkgForFg = ev.packageName?.toString().orEmpty()
        if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && evPkgForFg.isNotEmpty()) {
            trackedForegroundPkg = evPkgForFg
            trackedForegroundAt = SystemClock.uptimeMillis()
        }
        if (_state.value.running) {
            val p = ev.packageName?.toString().orEmpty()
            if (p.isNotEmpty() && (activeNavPkg.isEmpty() || p == activeNavPkg)) lastNavEventAt = SystemClock.uptimeMillis()
            return
        }
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        // v1.30：系统清理后台后通知监听可能没重新绑定；借着无障碍事件节流请求一次 rebind（只涉及轻记自己的通知监听）
        if (!PayNotificationListener.connected) {
            val nowUp = SystemClock.uptimeMillis()
            if (nowUp - lastListenerRebindAt > 15_000L) {
                lastListenerRebindAt = nowUp
                runCatching { PayNotificationListener.requestRebindIfNeeded(this) }
            }
        }
        val pkg = ev.packageName?.toString() ?: return
        if (pkg != "com.tencent.mm") cancelPendingWechatOcr()
        val cls = ev.className?.toString().orEmpty()
        when (pkg) {
            "com.tencent.mm" -> {
                if (!prefs.getBoolean("pay_watch_wechat", true)) return
                val qcls = cls.lowercase()
                // 聊天 / 朋友圈 / 通讯录等页面：连文字都不读，直接返回（隐私最小化）
                if (WECHAT_CHAT_CLASSES.any { qcls.contains(it.lowercase()) }) {
                    cancelPendingWechatOcr()
                    return
                }
                // v1.30：微信 8.0.81+ 会把无障碍节点内容清空，支付成功页 / 转账成功页的类名
                // 可能是通用容器 LauncherUI 或空类名。这里不读任何无障碍文字，只用本机离线 OCR 看屏幕；
                // v1.35：支付结果页常在容器内异步加载完成（只有 CONTENT_CHANGED 没有新的 WINDOW_STATE_CHANGED），
                // 所以两种事件都触发 OCR，并由 attemptWechatOcr 在页面未加载完时多次延迟重试。
                if (WECHAT_CONTAINER_CLASSES.any { qcls.contains(it.lowercase()) } || cls.isBlank()) {
                    if (ev.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                        ev.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    ) return
                    if (overlayView != null) return
                    lastPayEventClass = cls
                    if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) recentPayEventTexts.clear()
                    scheduleWechatOcrOnly(pkg)
                    return
                }
            }
            "com.eg.android.AlipayGphone" -> {
                if (!prefs.getBoolean("pay_watch_alipay", true)) return
                if (cls.contains("Chat", true) || cls.contains("Message", true)) return
            }
            MOCK_PACKAGE -> {
                if (cls == MOCK_PAY_ACTIVITY) {
                    inMockPay = true
                } else if (cls.contains("MainActivity") || cls.contains("MockBillActivity")) {
                    inMockPay = false
                    dismissOverlay()
                    return
                }
                if (!inMockPay) return
            }
            else -> return
        }
        if (overlayView != null) return
        if (ev.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            ev.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return
        lastPayEventClass = cls
        try {
            if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) recentPayEventTexts.clear()
            ev.text?.forEach { raw ->
                val t = PayPageParser.normalize(raw?.toString().orEmpty())
                if (t.isNotEmpty()) {
                    recentPayEventTexts.add(t)
                    while (recentPayEventTexts.size > 40) recentPayEventTexts.remove(recentPayEventTexts.first())
                }
            }
            PayPageParser.normalize(ev.contentDescription?.toString().orEmpty()).takeIf { it.isNotEmpty() }?.let {
                recentPayEventTexts.add(it)
                while (recentPayEventTexts.size > 40) recentPayEventTexts.remove(recentPayEventTexts.first())
            }
        } catch (_: Throwable) {
        }
        scheduleParse(pkg, ev.eventType)
    }

    override fun onInterrupt() {
        if (state.value.running) stopScan("无障碍服务被系统中断，流程已停止")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        if (instance === this) instance = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cleanup() {
        scanJob?.cancel()
        scanJob = null
        catchupJob?.cancel()
        catchupJob = null
        catchupInFlight = false
        catchupAutomatic = false
        // v1.22：无障碍服务被系统解绑/关闭时，必须把常驻监听从「流程暂停」状态恢复，否则自动检测会一直停着
        runCatching { BillInboxWatcher.setScanFlowActive(false) }
        pendingParse?.let { parseHandler.removeCallbacks(it) }
        pendingParse = null
        pendingParsePkg = null
        pendingOcrOnly?.let { parseHandler.removeCallbacks(it) }
        pendingOcrOnly = null
        pendingOcrOnlyPkg = null
        wechatOcrInFlight = false
        parseHandler.removeCallbacksAndMessages(null)
        uiHandler.removeCallbacksAndMessages(null)
        overlayHideRunnable = null
        overlayView = null
        lastShownPrefill = null
        if (instance === this) {
            cancelScanNotification()
            cancelPayWatchNotification()
            _payState.value = _payState.value.copy(listening = false, overlayShown = false)
            if (_state.value.running) {
                _state.value = _state.value.copy(
                    running = false, stage = "", message = "无障碍服务已关闭，流程已停止（没有做任何多余操作）",
                )
            }
        }
    }

    // ---------------------------------------------------------------- 对外入口

    companion object {
        const val ACTION_STOP_SCAN = "com.zhaoyao.lightledger.action.STOP_AUTO_SCAN"
        const val SCAN_CHANNEL_ID = "auto_scan"
        const val SCAN_NOTIFICATION_ID = 7201
        const val MOCK_PACKAGE = "com.zhaoyao.lightledger"
        const val MOCK_ACTIVITY = "com.zhaoyao.lightledger.MockBillActivity"
        const val MOCK_PAY_ACTIVITY = "com.zhaoyao.lightledger.MockPayActivity"

        // v1.7 付款后自动识别
        const val ACTION_PAUSE_PAY_WATCH = "com.zhaoyao.lightledger.action.PAUSE_PAY_WATCH"
        const val ACTION_CAPTURE_PAY_NOW = "com.zhaoyao.lightledger.action.CAPTURE_PAY_NOW"
        const val PAY_WATCH_CHANNEL_ID = "pay_watch"
        const val PAY_WATCH_NOTIFICATION_ID = 7202

        /** 微信聊天 / 朋友圈 / 通讯录等页面类名：命中就连文字都不读（隐私最小化） */
        private val WECHAT_CHAT_CLASSES = listOf(
            "ChattingUI", "SnsTimeLineUI", "ContactList", "Conversation", "Finder",
            "ContactInfoUI", "ChatroomContactUI",
        )

        /** 微信主容器类名：不读取无障碍文字，只允许在窗口切换时做本机离线 OCR 兜底 */
        private val WECHAT_CONTAINER_CLASSES = listOf("LauncherUI")

        @Volatile
        private var instance: AutoBillAccessibilityService? = null
        @Volatile
        private var appContextRef: Context? = null

        // 系统刚开启无障碍但服务还没绑定到进程时（HyperOS 上很常见），先把扫描请求排队，连上后自动开始
        @Volatile
        private var pendingScanAt: Long = 0L
        @Volatile
        private var pendingScanMock: Boolean = false
        @Volatile
        private var pendingScanPrelaunch: String? = null
        @Volatile
        private var pendingScanSource: String? = null
        @Volatile
        private var pendingCatchupSources: List<String> = emptyList()
        @Volatile
        private var pendingCatchupAuto: Boolean = false
        @Volatile
        private var mockBillBytes: ByteArray? = null
        private const val WATCH_TIMEOUT_MS = 30 * 60_000L
        private val pendingScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private val _state = MutableStateFlow(AutoScanState())
        val state: StateFlow<AutoScanState> = _state.asStateFlow()

        private val _payState = MutableStateFlow(PayWatchState())
        val payState: StateFlow<PayWatchState> = _payState.asStateFlow()

        /** 只改轻记自己的 pref，不碰系统 / 微信 / 支付宝的任何设置 */
        fun setPayWatchEnabled(context: Context, enabled: Boolean) {
            context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("pay_watch_enabled", enabled).apply()
        }

        /**
         * v1.30：常驻通知上的「识别当前页」按钮。只在用户主动点击时识别当前前台页面
         * （仅支持微信 / 支付宝），用本机离线 OCR 读当前屏幕并走同一套解析 / 自动入账流程。
         */
        fun captureCurrentPageNow(context: Context) {
            val svc = instance ?: return
            svc.uiHandler.post {
                try {
                    svc.captureCurrentPageFromAction()
                } catch (_: Throwable) {
                }
            }
        }

        /** 「我的」页拨动任一付款识别开关后调用：同步状态并刷新常驻通知 */
        fun refreshWatch(context: Context) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val enabled = prefs.getBoolean("pay_watch_enabled", true)
            val svc = instance
            _payState.value = _payState.value.copy(enabled = enabled, listening = enabled && svc != null)
            if (svc != null) {
                if (enabled) {
                    svc.syncPayWatchNotification()
                } else {
                    svc.cancelPayWatchNotification()
                    svc.dismissOverlay()
                }
            }
        }

        /** 无障碍服务是否已在系统里开启（只查询，绝不替用户修改任何开关） */
        fun isServiceEnabled(context: Context): Boolean {
            val expected = ComponentName(context.packageName, AutoBillAccessibilityService::class.java.name)
            try {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                val list = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                if (list != null && list.any { info ->
                        val comp = info.id?.let { ComponentName.unflattenFromString(it) }
                        comp != null && comp.packageName == expected.packageName && comp.className == expected.className
                    }
                ) return true
            } catch (_: Throwable) {
            }
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val short = expected.flattenToShortString()
                val full = expected.flattenToString()
                enabled.split(':').any { it.equals(short, true) || it.equals(full, true) }
            } catch (_: Throwable) {
                false
            }
        }

        /** 指定来源要打开的 App：wechat / alipay；都没装返回 null */
        fun targetPackageFor(context: Context, source: String?): String? {
            val list = when (source) {
                "wechat" -> listOf(WECHAT_TARGET.pkg)
                "alipay" -> listOf(ALIPAY_TARGET.pkg)
                else -> listOf(WECHAT_TARGET.pkg, ALIPAY_TARGET.pkg)
            }
            for (pkg in list) {
                try {
                    if (context.packageManager.getLaunchIntentForPackage(pkg) != null) return pkg
                } catch (_: Throwable) {
                }
            }
            return null
        }

        /** 演练页点了「模拟下载账单文件」后把文件内容交给等待中的流程 */
        fun submitMockBill(bytes: ByteArray) {
            mockBillBytes = bytes
            Log.d("LightLedgerFlow", "submitMockBill bytes=${bytes.size} instance=${instance != null} running=${_state.value.running}")
            _state.value = _state.value.copy(stage = "已生成演练账单文件，正在解析并导入…")
        }

        /**
         * 用户在界面点了「开始下载并导入」：
         * - 无障碍没开 → 返回 false（由界面弹「如何开启」引导）
         * - 服务已连接 → 立即开始，返回 true
         * - 服务已开但系统还没绑定 → 排队等待 onServiceConnected 自动开始（最多等 12 秒并给出可见提示），返回 true
         */
        fun requestScan(
            context: Context,
            mock: Boolean = false,
            prelaunchPkg: String? = null,
            source: String? = null,
        ): Boolean {
            if (!isServiceEnabled(context)) return false
            val svc = instance
            if (svc != null) {
                pendingScanAt = 0L
                svc.beginScan(mock, prelaunchPkg, source)
                return true
            }
            pendingScanMock = mock
            pendingScanPrelaunch = prelaunchPkg
            pendingScanSource = source
            pendingScanAt = SystemClock.uptimeMillis()
            // 让界面立刻有反馈，而不是点了没动静
            _state.value = AutoScanState(running = true, stage = "等待系统连接无障碍服务…", isMock = mock)
            pendingScope.launch {
                delay(12_000L)
                if (pendingScanAt != 0L && instance == null) {
                    pendingScanAt = 0L
                    _state.value = AutoScanState(
                        running = false,
                        message = "下载并导入没有开始：无障碍开关是开的，但系统一直没把服务连上。请到系统设置 → 更多设置 → 无障碍 → 无障碍功能，把「轻记 · 下载并导入账单」关掉再重新打开，然后回来重试。若开关是灰色的，请先到 应用信息 → 右上角 ⋮ → 允许受限设置。",
                        finishedAt = System.currentTimeMillis(),
                        isMock = mock,
                    )
                    cancelScanNotificationCompat(context)
                }
            }
            return true
        }

        /**
         * v1.41：彻底关闭旧版「自动补漏」残留状态。升级后首次运行、或无障碍服务重新连接时调用一次：
         * 把旧版本可能持久化过的 catchup_auto_enabled=true 重置为 false，清掉排队中的自动补漏与手动停止标记。
         * 补漏只能由用户在设置页点「一键补漏最近账单」手动启动，打开 App、回前台、通知监听恢复都不会再启动补漏。
         */
        fun migrateCatchupAutoOff(context: Context) {
            val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
            if (prefs.getBoolean("catchup_auto_reset_v141_done", false)) return
            prefs.edit()
                .putBoolean("catchup_auto_enabled", false)
                .remove("catchup_manual_stop_at")
                .putBoolean("catchup_auto_reset_v141_done", true)
                .apply()
            pendingCatchupSources = emptyList()
            pendingCatchupAuto = false
        }

        /**
         * v1.41：一键补漏最近账单（只读微信 / 支付宝账单列表，不点详情、不点支付）。
         * 只接受用户手动点击：`automatic=true` 一律拒绝，不再存在「打开轻记 / 通知恢复 / 通知触发」自动补漏。
         * @param automatic 仅保留参数兼容旧调用，v1.41 起恒为手动 false。
         */
        fun requestCatchup(
            context: Context,
            automatic: Boolean = false,
            sources: List<String> = listOf("wechat", "alipay"),
        ): Boolean {
            val app = context.applicationContext
            migrateCatchupAutoOff(app)
            // v1.41 硬闸门：无论哪里误传 automatic=true，都不允许自动启动补漏
            if (automatic) return false
            appContextRef = app
            val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
            if (!isServiceEnabled(app)) return false
            // v1.48：不再用 getLaunchIntentForPackage 预判「是否安装」来过滤平台——
            // HyperOS / 双开 / 隐藏桌面图标等情况下该探测可能返回 null，会把微信静默过滤掉、只打开支付宝。
            // 手动补漏默认微信在前、支付宝在后，两个都必须尝试；真的打不开会在补漏结果里明确提示。
            val wanted = CatchupPolicy.manualCatchupSources(sources)
            if (wanted.isEmpty()) return false
            Log.i("LightLedgerCatchup", "requestCatchup sources=$sources -> wanted=$wanted")
            // v1.49：微信「微信支付」会话可能被用户设为「不显示该聊天」，会话列表里找不到；
            // 补漏改走微信首页搜索「微信支付」进入。此刻轻记在前台，先把关键词写入剪贴板，
            // 之后到微信搜索页用无障碍「粘贴」动作填入（无需切换输入法、不代输密码）。
            if (wanted.contains("wechat")) {
                runCatching {
                    val cm = app.getSystemService(ClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText("微信支付", "微信支付"))
                }.onFailure {
                    Log.w("LightLedgerCatchup", "clipboard set failed: ${it.javaClass.simpleName}")
                }
            }
            // 用户主动点「一键补漏」：清除之前的手动停止标记，立即开始
            prefs.edit().remove("catchup_manual_stop_at").apply()
            val svc = instance
            if (_state.value.running) {
                // 正在下载账单或已有补漏在跑，不叠加第二个流程
                return false
            }
            if (svc != null) {
                pendingCatchupSources = emptyList()
                pendingCatchupAuto = false
                svc.startCatchup(wanted, automatic = false)
                return true
            }
            // 无障碍已开但系统还没绑定：排队，连上后由用户点击的这次手动补漏继续跑
            pendingCatchupSources = wanted
            pendingCatchupAuto = false
            _state.value = AutoScanState(
                running = true,
                stage = "等待系统连接无障碍服务后补漏最近账单…",
                operation = "catchup",
            )
            pendingScope.launch {
                delay(12_000L)
                if (pendingCatchupSources.isNotEmpty() && instance == null) {
                    pendingCatchupSources = emptyList()
                    pendingCatchupAuto = false
                    _state.value = AutoScanState(
                        running = false,
                        message = "补漏没有开始：无障碍开关是开的，但系统一直没把服务连上。请到系统设置 → 无障碍 → 轻记，把开关关掉再重新打开。",
                        finishedAt = System.currentTimeMillis(),
                        operation = "catchup",
                    )
                }
            }
            return true
        }

        /** v1.41：自动补漏已彻底移除，恒返回 false（仅保留兼容旧调用） */
        fun requestAutoCatchupIfDue(context: Context): Boolean = false

        /** v1.41：通知监听重新绑定成功时只记日志，不再触发任何补漏（补漏只能手动点按钮） */
        fun notifyListenerRestored(context: Context) {
            // no-op：v1.41 起禁止自动补漏
        }

        @Volatile
        private var mainVisible = false

        /** 轻记主界面前后台变化：v1.41 起只记录前后台，不触发补漏 */
        fun setMainVisible(context: Context, visible: Boolean) {
            mainVisible = visible
        }

        private fun cancelScanNotificationCompat(context: Context) {
            try {
                NotificationManagerCompat.from(context).cancel(SCAN_NOTIFICATION_ID)
            } catch (_: Throwable) {
            }
        }

        fun requestStop(reason: String = "已手动停止（没有做任何多余操作）") {
            pendingScanAt = 0L
            pendingCatchupSources = emptyList()
            pendingCatchupAuto = false
            val wasCatchup = (instance?.catchupInFlight == true) || _state.value.operation == "catchup"
            if (wasCatchup) {
                // v1.37：手动停止后 30 分钟内不再自动重启补漏，避免返回轻记又立刻弹出微信/支付宝
                runCatching {
                    appContextRef?.getSharedPreferences("settings", Context.MODE_PRIVATE)?.edit()
                        ?.putLong("catchup_manual_stop_at", System.currentTimeMillis())?.apply()
                }
            }
            val svc = instance
            if (svc != null) {
                svc.stopScan(reason)
            } else if (_state.value.running) {
                _state.value = _state.value.copy(
                    running = false,
                    stage = "",
                    message = reason,
                    finishedAt = System.currentTimeMillis(),
                )
            }
        }

        /** v1.40：关闭「自动补漏最近账单」开关时，取消排队的自动补漏，并停止正在进行的自动补漏（手动补漏不受影响） */
        fun onCatchupAutoSettingChanged(enabled: Boolean) {
            if (enabled) return
            if (pendingCatchupAuto && pendingCatchupSources.isNotEmpty()) {
                pendingCatchupSources = emptyList()
                pendingCatchupAuto = false
                if (instance == null && _state.value.running && _state.value.operation == "catchup") {
                    _state.value = AutoScanState(
                        running = false,
                        stage = "",
                        message = "自动补漏已关闭（不影响手动一键补漏）",
                        finishedAt = System.currentTimeMillis(),
                        operation = "catchup",
                    )
                }
            }
            val svc = instance ?: return
            if (svc.catchupInFlight && svc.catchupAutomatic) {
                svc.stopScan("自动补漏开关已关闭，已停止本次自动补漏")
            }
        }

        /** v1.37：一键停止补漏（只停当前补漏，不改任何开关/设置）；未在补漏时返回 false */
        fun stopCatchup(): Boolean {
            if (!_state.value.running && instance?.catchupInFlight != true && pendingCatchupSources.isEmpty()) return false
            requestStop("已手动停止补漏（没有做任何多余操作）")
            return true
        }

        // ---- v1.15 页面锚点（只用来判断「页面有没有真的跳过去」与「是不是敏感页」） ----
        private val WECHAT_MENU_ANCHORS = listOf("下载账单", "客服中心", "查找更多交易")
        private val WECHAT_PURPOSE_ANCHORS = listOf("用于个人对账", "用作证明材料", "用做证明材料", "下载记录")
        private val WECHAT_AFTER_PURPOSE_ANCHORS = listOf("账单时间", "近1月", "近3月", "自定义时间", "选择时间", "申请交易明细证明", "支持导出")
        private val ALIPAY_BILL_HUB_ANCHORS = listOf("筛选", "搜索", "全部账单", "账单分类")
        /** v1.36：微信「微信支付 → 我的账单 → 账单明细」WebView 账单页的锚点文字 */
        private val WECHAT_PAY_BILL_ANCHORS = listOf("筛选交易", "查找交易", "收支统计")
        private val ALIPAY_MENU_ANCHORS = listOf("开具交易流水证明", "交易流水证明", "账单设置")
        private val ALIPAY_PURPOSE_ANCHORS = listOf("用于个人对账", "选择申请用途", "用于材料证明")
    private val ALIPAY_RANGE_ANCHORS = listOf("交易流水范围", "时间范围", "最近一个月", "近一个月", "最近三个月", "自定义", "交易类型")


        private data class NavStep(val label: String, val isTab: Boolean, val anchors: List<String>)

        private val WECHAT_STEPS = listOf(
            NavStep("我", true, listOf("服务", "收付款", "朋友圈")),
            NavStep("服务", false, listOf("钱包", "收付款")),
            NavStep("钱包", false, listOf("零钱", "零钱通", "银行卡", "账单")),
            NavStep("账单", false, listOf("全部账单", "筛选", "统计", "搜索")),
        )

        private val WECHAT_TARGET = ScanTarget(
            pkg = "com.tencent.mm",
            activity = null,
            label = "微信",
            source = "wechat",
            navLabels = listOf("我", "服务", "钱包", "账单"),
            optionalLabels = listOf("常见问题", "下载账单"),
            mainTabHints = listOf("微信", "通讯录", "发现", "我"),
            mainTabMust = listOf("我"),
        )

        private val ALIPAY_TARGET = ScanTarget(
            pkg = "com.eg.android.AlipayGphone",
            activity = null,
            label = "支付宝",
            source = "alipay",
            navLabels = listOf("我的", "账单"),
            optionalLabels = listOf("账单下载", "开具交易流水证明"),
            mainTabHints = listOf("首页", "理财", "生活", "消息", "我的"),
            mainTabMust = listOf("我的"),
        )

        private val MOCK_TARGET = ScanTarget(
            pkg = MOCK_PACKAGE,
            activity = MOCK_ACTIVITY,
            label = "内置演练（模拟微信下载账单）",
            source = "mock",
            navLabels = listOf("我", "服务", "钱包", "账单"),
            optionalLabels = listOf("常见问题", "下载账单"),
            mainTabHints = listOf("微信", "通讯录", "发现", "我"),
            mainTabMust = listOf("我"),
            isMock = true,
        )
    }

    // ---------------------------------------------------------------- 状态 / 通知

    private fun setStage(stage: String) {
        _state.value = _state.value.copy(stage = stage)
        postScanNotification(stage)
    }

    private fun addAction(action: String) {
        val cur = _state.value
        if (cur.operation == "catchup") Log.i("LightLedgerCatchup", "action: $action")
        _state.value = cur.copy(actions = (cur.actions + action).takeLast(40))
    }

    private fun ensureScanChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            mgr.createNotificationChannel(
                NotificationChannel(SCAN_CHANNEL_ID, "下载并导入账单进度", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "只在下载并导入账单时显示，可随时点「停止」"
                    setShowBadge(false)
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun postScanNotification(text: String) {
        if (!Notifier.canPost(this)) return
        ensureScanChannel()
        val open = PendingIntent.getActivity(
            this, 7201,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getBroadcast(
            this, 7202,
            Intent(this, AutoBillStopReceiver::class.java).setAction(ACTION_STOP_SCAN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, SCAN_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(if (_state.value.operation == "catchup") "轻记 · 补漏最近账单" else "轻记 · 下载并导入账单")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(open)
            .addAction(0, "停止", stop)
            .build()
        try {
            NotificationManagerCompat.from(this).notify(SCAN_NOTIFICATION_ID, n)
        } catch (_: Exception) {
        }
    }

    private fun cancelScanNotification() {
        try {
            NotificationManagerCompat.from(this).cancel(SCAN_NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- v1.7 付款后自动识别

    private fun ensurePayChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            mgr.createNotificationChannel(
                NotificationChannel(PAY_WATCH_CHANNEL_ID, "付款识别运行状态", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "付款后自动识别开启时显示的低优先级常驻通知，可随时点「暂停」"
                    setShowBadge(false)
                }
            )
        }
    }

    /** 常驻低优先级通知：明确告知正在只读识别，并提供一键暂停（只关轻记自己的开关） */
    @SuppressLint("MissingPermission")
    private fun syncPayWatchNotification() {
        if (!Notifier.canPost(this)) return
        ensurePayChannel()
        val open = PendingIntent.getActivity(
            this, 7203,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pause = PendingIntent.getBroadcast(
            this, 7204,
            Intent(this, PayWatchActionReceiver::class.java).setAction(ACTION_PAUSE_PAY_WATCH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val captureNow = PendingIntent.getBroadcast(
            this, 7205,
            Intent(this, PayWatchActionReceiver::class.java).setAction(ACTION_CAPTURE_PAY_NOW),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, PAY_WATCH_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("轻记 · 付款/转账识别运行中（只读）")
            .setContentText("付完款或转完账会自动记账；没识别到时停在成功页点「识别当前页」")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(0, "识别当前页", captureNow)
            .addAction(0, "暂停", pause)
            .build()
        try {
            NotificationManagerCompat.from(this).notify(PAY_WATCH_NOTIFICATION_ID, n)
        } catch (_: Exception) {
        }
    }

    private fun cancelPayWatchNotification() {
        try {
            NotificationManagerCompat.from(this).cancel(PAY_WATCH_NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }

    private fun scheduleParse(pkg: String, eventType: Int) {
        // v1.19：同一 App 持续触发内容变化时不能不断重置计时器（旧逻辑会无限饿死解析），
        // 改为「已安排就等它跑完」，只有切换到别的 App 才重排。
        if (pendingParse != null && pendingParsePkg == pkg) return
        pendingParse?.let { parseHandler.removeCallbacks(it) }
        // 窗口切换先等 180ms 让页面首帧出来；内容变化等 450ms 等金额 / 状态文字渲染完整
        val delayMs = if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 180L else 450L
        val r = Runnable {
            pendingParse = null
            pendingParsePkg = null
            captureAndParse(pkg, retried = false)
        }
        pendingParse = r
        pendingParsePkg = pkg
        parseHandler.postDelayed(r, delayMs)
    }

    /**
     * v1.30：微信 8.0.81+ 清空无障碍节点后，主容器 / 未知类窗口切换时的纯 OCR 通道。
     * 不调用 collectTextsMulti，不读取任何无障碍文字；只把当前屏幕截图在本机内存做 OCR，
     * 解析不到已完成的支付 / 转账结果就完整丢弃。
     */
    private fun scheduleWechatOcrOnly(pkg: String) {
        if (_state.value.running || overlayView != null) return
        if (pendingOcrOnly != null && pendingOcrOnlyPkg == pkg) return
        pendingOcrOnly?.let { parseHandler.removeCallbacks(it) }
        // 避免容器内动画 / 频繁 CONTENT_CHANGED 时连续截图：两次 OCR 之间至少间隔约 1.2 秒
        val since = SystemClock.uptimeMillis() - lastContainerOcrAt
        val wait = if (since >= 1200L) 320L else (1200L - since).coerceAtLeast(320L)
        val r = Runnable {
            pendingOcrOnly = null
            pendingOcrOnlyPkg = null
            val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("pay_watch_enabled", true)) return@Runnable
            if (!prefs.getBoolean("pay_watch_wechat", true)) return@Runnable
            if (_state.value.running || overlayView != null) return@Runnable
            attemptWechatOcr(pkg, "wechat", "微信", retry = 0)
        }
        pendingOcrOnly = r
        pendingOcrOnlyPkg = pkg
        parseHandler.postDelayed(r, wait)
    }

    private fun cancelPendingWechatOcr() {
        pendingOcrOnly?.let { parseHandler.removeCallbacks(it) }
        pendingOcrOnly = null
        pendingOcrOnlyPkg = null
    }

    private fun isWechatContainerClass(cls: String): Boolean {
        val c = cls.lowercase()
        return c.isBlank() || WECHAT_CONTAINER_CLASSES.any { c.contains(it.lowercase()) }
    }

    /** 合并 rootInActiveWindow 与所有属于该包的交互窗口（微信 / 支付宝的账单文本常在兄弟 WebView 窗口里） */
    private fun collectTextsMulti(pkg: String): List<String> {
        val roots = LinkedHashMap<Int, AccessibilityNodeInfo>()
        try {
            val active = rootInActiveWindow
            if (active != null && active.packageName?.toString() == pkg) roots[active.windowId] = active
        } catch (_: Exception) {
        }
        try {
            val wins = windows
            if (wins != null) {
                for (w in wins) {
                    val r = try {
                        w.root
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    if (r.packageName?.toString() == pkg) roots.putIfAbsent(r.windowId, r)
                }
            }
        } catch (_: Exception) {
        }
        val out = ArrayList<String>()
        for (r in roots.values) collectTextsFrom(r, out)
        return out.map { PayPageParser.normalize(it) }.filter { it.isNotEmpty() }.distinct()
    }

    /** 只收集 text / contentDescription（不取 hint、不取输入内容以外的东西），最多 600 个节点、深度 40 防卡死 */
    private fun collectTextsFrom(root: AccessibilityNodeInfo, out: MutableList<String>) {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val (n, depth) = queue.removeFirst()
            visited++
            try {
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                val v = if (t.isNotEmpty()) t else d
                if (v.isNotEmpty()) out.add(v)
                if (depth < 40) {
                    for (i in 0 until n.childCount) {
                        val c = try {
                            n.getChild(i)
                        } catch (_: Exception) {
                            null
                        }
                        if (c != null) queue.add(c to depth + 1)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun captureAndParse(pkg: String, retried: Boolean) {
        if (!inMockPay && pkg == MOCK_PACKAGE) return
        if (_state.value.running) return
        if (overlayView != null) return
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        if (!isPkgAllowed(prefs, pkg)) return
        val isWechat = pkg == "com.tencent.mm"
        val sourceKey = when (pkg) {
            "com.tencent.mm" -> "wechat"
            "com.eg.android.AlipayGphone" -> "alipay"
            else -> "mockpay"
        }
        val sourceLabel = when (sourceKey) {
            "wechat" -> "微信"
            "alipay" -> "支付宝"
            else -> "演练"
        }

        // v1.30：主容器只走 OCR 通道，绝不从无障碍树读取文字
        val isWechatContainer = isWechat && isWechatContainerClass(lastPayEventClass)
        val a11yTexts = if (isWechatContainer) emptyList() else collectTextsMulti(pkg)
        // 微信 8.0.81+ 可能只返回空树，但内容变化事件本身仍带文字：把事件文字作为补充
        val texts = if (isWechat && !isWechatContainer) (a11yTexts + recentPayEventTexts).distinct() else a11yTexts
        if (texts.isEmpty()) {
            if (isWechat) {
                // 微信 8.0.81+ 对第三方无障碍做了限制，支付成功页 / WebView 可能返回空树：
                // 先统计提示，再用本机离线 OCR 兜底（图片只在内存处理，不落盘、不上传，聊天页已在事件入口过滤）
                wechatBlankCount++
                if (wechatBlankCount >= 3 && !_payState.value.wechatBlank) {
                    _payState.value = _payState.value.copy(wechatBlank = true)
                }
                if (!retried) attemptWechatOcr(pkg, sourceKey, sourceLabel)
            } else if (!retried) {
                // 支付宝成功页 / 详情页分两段渲染：空树时补抓一次
                parseHandler.postDelayed({ captureAndParse(pkg, retried = true) }, 700L)
            }
            return
        }
        if (isWechat) {
            wechatBlankCount = 0
            if (_payState.value.wechatBlank) _payState.value = _payState.value.copy(wechatBlank = false)
        }
        handleParsedTexts(pkg, sourceKey, sourceLabel, texts, retried)
    }

    /**
     * 只有支付 / 钱包 / WebView / 小程序这类页面才做离线 OCR，聊天列表等普通页面不会截图读取。
     * v1.19：部分机型 / 微信版本的支付成功页类名是通用 Activity，不在白名单里；
     * 此时仅当事件文字已经出现「支付成功 / 账单详情 / 收款方」等结果页关键词才允许 OCR，
     * 聊天页事件已在 onAccessibilityEvent 入口按类名过滤，这里再以关键词兜底，避免误读聊天内容。
     */
    private fun looksLikeWechatPayClass(cls: String): Boolean {
        val c = cls.lowercase()
        if (WECHAT_CHAT_CLASSES.any { c.contains(it.lowercase()) }) return false
        // v1.30：LauncherUI / 空类名只允许走「纯 OCR」通道；事件入口没有读取无障碍文字
        if (isWechatContainerClass(cls)) return true
        if (listOf(
                "wallet", "pay", "webview", "appbrand", "order", "trade", "success", "bill", "voucher",
                "remittance", "transfer", "receipt", "envelope", "redpacket", "hongbao", "withdraw",
                "recharge", "balance", "facetoface", "offlinepay",
            ).any { c.contains(it) }) return true
        return wechatPayHintsInEvents()
    }

    private fun wechatPayHintsInEvents(): Boolean {
        val hints = listOf(
            "支付成功", "付款成功", "交易成功", "支付完成", "已支付", "付款完成",
            "查看账单详情", "账单详情", "支付凭证", "微信支付凭证", "收款方", "支付金额",
            // v1.30：转账结果页关键词
            "转账成功", "转账完成", "已转账", "转账给", "对方已收款", "转账金额", "转账时间",
        )
        return recentPayEventTexts.any { t -> hints.any { t.contains(it) } }
    }

    /**
     * v1.19：微信支付成功页返回空无障碍树时，用本机离线 OCR 读取当前前台页面（不保存、不上传）。
     * v1.30：支持「转账成功 / 已转账 / 对方已收款」转账结果页，找不到结果时最多重试一次；
     * 主容器（LauncherUI）普通页面 OCR 文本很多但不像付款页时不重试，避免反复耗电。
     */
    /** 每一步 OCR 解析失败后的重试延迟：页面加载慢（支付结果页异步渲染）时多给几次机会 */
    private val wechatOcrRetryDelays = longArrayOf(380L, 850L, 1600L, 2800L)

    private fun attemptWechatOcr(pkg: String, sourceKey: String, sourceLabel: String, retry: Int = 0) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!looksLikeWechatPayClass(lastPayEventClass)) return
        if (_state.value.running || overlayView != null) return
        if (!isPkgForeground(pkg)) return
        if (wechatOcrInFlight) {
            if (retry == 0) {
                parseHandler.postDelayed({
                    if (!_state.value.running && overlayView == null && isPkgForeground(pkg)) {
                        attemptWechatOcr(pkg, sourceKey, sourceLabel, retry = 1)
                    }
                }, 600L)
            }
            return
        }
        wechatOcrInFlight = true
        lastContainerOcrAt = SystemClock.uptimeMillis()
        serviceScope.launch {
            var shouldRetry = false
            try {
                val lines = try {
                    visualSnapshotForPay(pkg)
                } catch (_: Throwable) {
                    null
                }
                val ocrTexts = lines?.map { PayPageParser.normalize(it.text) }
                    ?.filter { it.isNotEmpty() }?.distinct().orEmpty()
                if (ocrTexts.isNotEmpty()) {
                    val handled = handleParsedTexts(pkg, sourceKey, sourceLabel, ocrTexts, retried = true)
                    if (!handled) {
                        val container = isWechatContainerClass(lastPayEventClass)
                        val sawHint = CatchupPolicy.looksPayRelated(ocrTexts) || wechatPayHintsInEvents()
                        shouldRetry = CatchupPolicy.shouldRetryPayOcr(retry, container, ocrTexts.size, sawHint)
                    }
                } else {
                    // 截图/OCR 偶发失败（系统限流、页面正在切换）或 page 尚未加载出文字：重试
                    shouldRetry = CatchupPolicy.shouldRetryPayOcr(retry, container = true, textCount = 0, sawPayHint = false)
                }
            } finally {
                wechatOcrInFlight = false
            }
            if (shouldRetry) {
                val wait = wechatOcrRetryDelays.getOrElse(retry) { 2800L }
                parseHandler.postDelayed({
                    if (!_state.value.running && overlayView == null && isPkgForeground(pkg)) {
                        attemptWechatOcr(pkg, sourceKey, sourceLabel, retry + 1)
                    }
                }, wait)
            }
        }
    }

    private fun foregroundPayPackage(): String? {
        val candidates = ArrayList<String>(2)
        try {
            rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
        } catch (_: Throwable) {
        }
        try {
            windows?.firstOrNull { it.isActive }?.root?.packageName?.toString()?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
        } catch (_: Throwable) {
        }
        return candidates.firstOrNull { it == "com.tencent.mm" || it == "com.eg.android.AlipayGphone" }
    }

    /** 用户点常驻通知「识别当前页」：不依赖无障碍事件是否触发，直接 OCR 当前微信 / 支付宝页面 */
    private fun captureCurrentPageFromAction() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (_state.value.running || overlayView != null) return
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        val pkg = foregroundPayPackage() ?: return
        if (!isPkgAllowed(prefs, pkg)) return
        val sourceKey: String
        val sourceLabel: String
        when (pkg) {
            "com.tencent.mm" -> { sourceKey = "wechat"; sourceLabel = "微信" }
            "com.eg.android.AlipayGphone" -> { sourceKey = "alipay"; sourceLabel = "支付宝" }
            else -> return
        }
        // 微信聊天 / 朋友圈等隐私页面不提供手动识别（与自动通道相同的边界）
        if (pkg == "com.tencent.mm" && !looksLikeWechatPayClass(lastPayEventClass)) {
            // 允许手动识别当前微信页面：仅在当前活动类名不是聊天页时放行；类名未知/空则按容器放行
            val c = lastPayEventClass.lowercase()
            if (WECHAT_CHAT_CLASSES.any { c.contains(it.lowercase()) }) return
        }
        if (wechatOcrInFlight) return
        wechatOcrInFlight = true
        serviceScope.launch {
            try {
                val lines = try {
                    visualSnapshotForPay(pkg)
                } catch (_: Throwable) {
                    null
                }
                val ocrTexts = lines?.map { PayPageParser.normalize(it.text) }
                    ?.filter { it.isNotEmpty() }?.distinct().orEmpty()
                if (ocrTexts.isNotEmpty()) {
                    handleParsedTexts(pkg, sourceKey, sourceLabel, ocrTexts, retried = true)
                }
            } finally {
                wechatOcrInFlight = false
            }
        }
    }

    private suspend fun visualSnapshotForPay(pkg: String): List<ScreenOcr.Line>? {
        if (!currentCoroutineContext().isActive) return null
        if (!isPkgForeground(pkg)) return null
        val bmp = captureScreenBitmap() ?: return null
        try {
            if (!isPkgForeground(pkg)) return null
            return ScreenOcr.recognize(bmp)
        } catch (_: Throwable) {
            return null
        } finally {
            try { bmp.recycle() } catch (_: Throwable) {}
        }
    }

    private fun handleParsedTexts(
        pkg: String,
        sourceKey: String,
        sourceLabel: String,
        texts: List<String>,
        retried: Boolean,
    ): Boolean {
        if (_state.value.running) return false
        if (overlayView != null) return false
        if (payRecordInFlight) return true
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pay_watch_enabled", true)) return false
        if (!isPkgAllowed(prefs, pkg)) return false
        val isWechat = pkg == "com.tencent.mm"
        val now = System.currentTimeMillis()
        val allowDetail = prefs.getBoolean("pay_watch_detail", true)
        val parsed = PayPageParser.parse(texts, sourceKey, now, allowDetail = allowDetail)
        if (parsed == null) {
            if (!retried) {
                if (isWechat) {
                    // 无障碍节点只拿到少量文字或解析不全时，也尝试一次离线 OCR 补全
                    attemptWechatOcr(pkg, sourceKey, sourceLabel)
                } else if (texts.size <= 4) {
                    parseHandler.postDelayed({ captureAndParse(pkg, retried = true) }, 650L)
                }
            }
            return false
        }

        val app = applicationContext as? LightLedgerApp ?: return false
        val repo = app.repository

        if (parsed.kind == PayPageParser.KIND_DETAIL) {
            // 详情页只补录 24 小时内的新账单；更早的旧账单直接忽略，不打扰
            if (now - parsed.timeMillis > 24 * 3600_000L || parsed.timeMillis > now + 5 * 60_000L) return true
            if (repo.recentSimilar(parsed.amountCents, parsed.type, parsed.timeMillis, 120_000L, parsed.merchant)) {
                _payState.value = _payState.value.copy(
                    lastHeadline = headlineOf(parsed, sourceLabel, repo.categoryForAuto(parsed.merchant, parsed.note, parsed.type)?.name ?: "其他"),
                    lastAction = "账单详情在账本里已有同金额记录，静默跳过",
                    lastAt = now,
                )
                return true
            }
        }

        // 同一页面重渲染（成功页 → 详情页渐变）只需短时抑制：v1.24 从 10 分钟缩到 45 秒，
        // 真正防重复由账本 120 秒同金额同商户判重兜底；否则同店同价买第二笔会被误当成旧页面跳过。
        // 用户手动点「不记」的页面单独用 watch_skip_* 抑制 10 分钟，不影响同店同价的新付款。
        val skipSig = prefs.getString("watch_skip_sig", "").orEmpty()
        val skipAt = prefs.getLong("watch_skip_at", 0L)
        if (skipSig == parsed.signature && now - skipAt < 600_000L) return true
        val lastSig = prefs.getString("watch_last_sig", "").orEmpty()
        val lastAt = prefs.getLong("watch_last_at", 0L)
        if (lastSig == parsed.signature && now - lastAt < 45_000L) return true
        val recentAmt = prefs.getLong("watch_recent_amount", -1L)
        val recentType = prefs.getInt("watch_recent_type", -1)
        val recentAt = prefs.getLong("watch_recent_at", 0L)
        val recentMerchant = prefs.getString("watch_recent_merchant", "").orEmpty()
        // v1.24：商户名明显不同（例如刚在食堂花 9 元、又在另一家店花 9 元）不再被同金额窗口误拦
        val recentMerchantSame = recentMerchant.isBlank() || parsed.merchant.isBlank() ||
            RecordDedupe.merchantCompatible(recentMerchant, parsed.merchant)
        if (recentAmt == parsed.amountCents && recentType == parsed.type && recentMerchantSame && now - recentAt < 120_000L) return true

        val duplicatePossible = repo.recentSimilar(parsed.amountCents, parsed.type, parsed.timeMillis, 120_000L, parsed.merchant)
        val cat = repo.categoryForAuto(parsed.merchant, parsed.note, parsed.type)
        val categoryId = cat?.id ?: -1L
        val categoryName = cat?.name ?: "其他"
        val prefill = QuickAddPrefill(
            amountCents = parsed.amountCents,
            categoryId = categoryId,
            note = parsed.note,
            merchant = parsed.merchant,
            timeMillis = parsed.timeMillis,
            source = sourceKey,
            extId = parsed.extId,
            type = parsed.type,
        )
        // v1.35：只有真正入账成功 / 确认重复后才写入「已处理」抑制标记；
        // 如果后台入账失败或页面只是过渡态，下一次事件 / 重试 OCR 仍能正常识别，不会被 45 秒静默吞掉
        val rememberHandledPay = {
            prefs.edit()
                .putString("watch_last_sig", parsed.signature)
                .putLong("watch_last_at", now)
                .putLong("watch_recent_amount", parsed.amountCents)
                .putInt("watch_recent_type", parsed.type)
                .putLong("watch_recent_at", now)
                .putString("watch_recent_merchant", parsed.merchant)
                .apply()
        }

        // v1.18：真实付款默认直接自动入账（不再等用户点「记一笔」），通知里可以一键「撤销」；演练页仍走确认卡
        if (prefs.getBoolean("auto_record", true) && sourceKey != "mockpay") {
            payRecordInFlight = true
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val outcome = AutoRecorder.recordIfNew(repo, prefill, sourceLabel, categoryName, applicationContext)
                    if (outcome.recorded || outcome.duplicate) rememberHandledPay()
                    withContext(Dispatchers.Main) {
                        if (outcome.recorded) {
                            Notifier.cancelPayPrompt(this@AutoBillAccessibilityService)
                            Notifier.showAutoRecorded(
                                context = this@AutoBillAccessibilityService,
                                recordId = outcome.recordId,
                                amountCents = parsed.amountCents,
                                merchantLabel = parsed.merchant,
                                categoryName = outcome.categoryName,
                                timeMillis = parsed.timeMillis,
                            )
                            _payState.value = _payState.value.copy(
                                lastHeadline = headlineOf(parsed, sourceLabel, outcome.categoryName),
                                lastAction = "已自动记账并写入账本（通知栏可点「撤销」）",
                                lastAt = now,
                                overlayShown = false,
                            )
                        } else {
                            _payState.value = _payState.value.copy(
                                lastHeadline = headlineOf(parsed, sourceLabel, outcome.categoryName),
                                lastAction = if (outcome.duplicate) "账本里已有同金额记录，已跳过重复自动记账" else "金额无效，未自动记账",
                                lastAt = now,
                                overlayShown = false,
                            )
                        }
                    }
                } catch (_: Throwable) {
                    // 入账异常时不写 watch_last_sig，让后续事件 / 重试还有机会补上
                } finally {
                    payRecordInFlight = false
                }
            }
            return true
        }

        rememberHandledPay()
        val cardShown = showPayOverlay(prefill, parsed, categoryName, sourceLabel, duplicatePossible)
        var notified = false
        if (sourceKey != "mockpay" && Notifier.canPost(this)) {
            Notifier.showPayConfirm(this, prefill, sourceLabel, categoryName)
            notified = true
        }
        val action = when {
            cardShown && notified -> "已弹出确认卡 + 通知（含澎湃岛），等你点「记一笔」或「不记」"
            cardShown -> "已弹出确认卡，等你点「记一笔」或「不记」"
            notified -> "悬浮卡不可用（可能被系统支付保护挡住），已改发通知"
            else -> "已识别，但确认卡和通知都没能弹出（请检查通知权限）"
        }
        _payState.value = _payState.value.copy(
            lastHeadline = headlineOf(parsed, sourceLabel, categoryName),
            lastAction = action,
            lastAt = now,
            overlayShown = cardShown,
        )
        return true
    }

    private fun isPkgAllowed(prefs: android.content.SharedPreferences, pkg: String): Boolean = when (pkg) {
        "com.tencent.mm" -> prefs.getBoolean("pay_watch_wechat", true)
        "com.eg.android.AlipayGphone" -> prefs.getBoolean("pay_watch_alipay", true)
        MOCK_PACKAGE -> true
        else -> false
    }

    private fun headlineOf(parsed: PayPageParser.Result, sourceLabel: String, categoryName: String): String {
        val sign = if (parsed.type == TYPE_INCOME) "+" else "−"
        val kindLabel = if (parsed.kind == PayPageParser.KIND_DETAIL) "账单详情" else "支付成功页"
        return "$sign${centsToYuan(parsed.amountCents)} · ${parsed.merchant} → 自动分类：$categoryName（$sourceLabel · $kindLabel）"
    }

    /** 底部悬浮确认卡：TYPE_ACCESSIBILITY_OVERLAY 无需「显示在其他应用上层」权限；添加失败返回 false 由通知兜底 */
    private fun showPayOverlay(
        prefill: QuickAddPrefill,
        parsed: PayPageParser.Result,
        categoryName: String,
        sourceLabel: String,
        duplicatePossible: Boolean,
    ): Boolean {
        dismissOverlay()
        return try {
            val dm = resources.displayMetrics
            val d = dm.density
            val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val card = buildPayCard(prefill, categoryName, sourceLabel, duplicatePossible, dark, d)
            val lp = WindowManager.LayoutParams().apply {
                type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                format = PixelFormat.TRANSLUCENT
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                width = (dm.widthPixels - 28 * d).toInt().coerceAtLeast((240 * d).toInt())
                height = WindowManager.LayoutParams.WRAP_CONTENT
                x = 0
                y = (30 * d).toInt()
            }
            wm.addView(card, lp)
            overlayView = card
            lastShownPrefill = prefill
            val hide = Runnable {
                if (overlayView != null) {
                    dismissOverlay()
                    _payState.value = _payState.value.copy(lastAction = "确认卡 30 秒未操作已自动收起（没有记账）")
                }
            }
            overlayHideRunnable = hide
            uiHandler.postDelayed(hide, 30_000L)
            true
        } catch (t: Throwable) {
            overlayView = null
            lastShownPrefill = null
            false
        }
    }

    private fun buildPayCard(
        prefill: QuickAddPrefill,
        categoryName: String,
        sourceLabel: String,
        duplicatePossible: Boolean,
        dark: Boolean,
        d: Float,
    ): View {
        val accent = if (dark) Color.parseColor("#3DBB99") else Color.parseColor("#1F8A70")
        val bgColor = if (dark) Color.parseColor("#1F2124") else Color.WHITE
        val textColor = if (dark) Color.parseColor("#F2F3F5") else Color.parseColor("#1A1C1E")
        val subColor = if (dark) Color.parseColor("#A9AFB8") else Color.parseColor("#6B7280")
        val strokeColor = if (dark) Color.parseColor("#3A3E44") else Color.parseColor("#E3E6EA")
        val px = { v: Float -> (v * d).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18f), px(15f), px(18f), px(15f))
            background = GradientDrawable().apply {
                cornerRadius = 22f * d
                setColor(bgColor)
                setStroke(px(1f), strokeColor)
            }
            elevation = 14f * d
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "轻记 · 检测到一笔付款"
            textSize = 13f
            setTextColor(accent)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "×"
            textSize = 22f
            setTextColor(subColor)
            setPadding(px(12f), 0, 0, px(4f))
            setOnClickListener { skipFromOverlay() }
        })
        root.addView(header)

        root.addView(TextView(this).apply {
            val sign = if (prefill.type == TYPE_INCOME) "+" else "−"
            text = "$sign${centsToYuan(prefill.amountCents)}"
            textSize = 30f
            setTextColor(textColor)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, px(4f), 0, 0)
        })
        root.addView(TextView(this).apply {
            text = prefill.merchant.ifBlank { sourceLabel }
            textSize = 16f
            setTextColor(textColor)
            setPadding(0, px(2f), 0, 0)
        })
        root.addView(TextView(this).apply {
            text = "自动分类：$categoryName · 来源：$sourceLabel · 点保存前不会写入账本"
            textSize = 12.5f
            setTextColor(subColor)
            setPadding(0, px(5f), 0, 0)
        })
        if (duplicatePossible) {
            root.addView(TextView(this).apply {
                text = "⚠ 可能已记过：2 分钟内账本里有同金额记录，仍可继续记"
                textSize = 12f
                setTextColor(Color.parseColor("#B45309"))
                setPadding(0, px(7f), 0, 0)
            })
        }
        root.addView(TextView(this).apply {
            text = "只读识别 · 只在你点「记一笔」并保存后才会写入账本"
            textSize = 11f
            setTextColor(subColor)
            setPadding(0, px(8f), 0, 0)
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(12f), 0, 0)
        }
        row.addView(TextView(this).apply {
            text = "不记"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(subColor)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = 14f * d
                setColor(Color.TRANSPARENT)
                setStroke(px(1.2f), Color.parseColor("#9AA0A6"))
            }
            layoutParams = LinearLayout.LayoutParams(0, px(46f), 1f).apply { marginEnd = px(10f) }
            setOnClickListener { skipFromOverlay() }
        })
        row.addView(TextView(this).apply {
            text = "记一笔"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = 14f * d
                setColor(accent)
            }
            layoutParams = LinearLayout.LayoutParams(0, px(46f), 1f)
            setOnClickListener { addFromOverlay() }
        })
        root.addView(row)
        return root
    }

    private fun skipFromOverlay() {
        dismissOverlay()
        Notifier.cancelPayPrompt(this)
        val now = System.currentTimeMillis()
        // v1.24：只把这一个页面签名记入单独的「不记」抑制，10 分钟内不再为这页弹卡；
        // 不再拉长通用 watch_last_at，避免同店同价的下一笔新付款被一起拦掉
        val sig = getSharedPreferences("settings", Context.MODE_PRIVATE).getString("watch_last_sig", "").orEmpty()
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("watch_skip_sig", sig)
            .putLong("watch_skip_at", now)
            .apply()
        _payState.value = _payState.value.copy(
            lastAction = "你选了「不记」，10 分钟内不再提醒同一页面",
            lastAt = now,
            overlayShown = false,
        )
    }

    private fun addFromOverlay() {
        val p = lastShownPrefill
        dismissOverlay()
        Notifier.cancelPayPrompt(this)
        if (p == null) return
        try {
            startActivity(Notifier.quickAddIntent(this, p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            _payState.value = _payState.value.copy(
                lastAction = "已打开记账面板（确认保存后才会入库）",
                lastAt = System.currentTimeMillis(),
                overlayShown = false,
            )
        } catch (_: Exception) {
        }
    }

    private fun dismissOverlay() {
        overlayHideRunnable?.let { uiHandler.removeCallbacks(it) }
        overlayHideRunnable = null
        lastShownPrefill = null
        val v = overlayView ?: return
        overlayView = null
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (_: Throwable) {
        }
        if (_payState.value.overlayShown) _payState.value = _payState.value.copy(overlayShown = false)
    }

// ---------------------------------------------------------------- 主流程（v1.14 下载并导入）

    private fun beginScan(mock: Boolean = false, prelaunchPkg: String? = null, source: String? = null) {
        if (running) return
        running = true
        stopRequested = false
        autoCancelled = false
        mockBillBytes = null
        flowStartWall = System.currentTimeMillis()
        // v1.22：流程期间暂停常驻收件箱监听，避免和本流程同时搬移/合并同一个文件
        runCatching { BillInboxWatcher.setScanFlowActive(true) }
        _state.value = AutoScanState(running = true, stage = "正在安全启动…", isMock = mock)
        postScanNotification(if (mock) "轻记演练：正在从模拟聊天页回到首页…" else "轻记正在打开微信/支付宝并回到首页…")
        scanJob = serviceScope.launch {
            var message: String
            var fatal = false
            try {
                withTimeoutOrNull(if (mock) 3 * 60_000L else WATCH_TIMEOUT_MS + 60_000L) {
                    runScanFlow(mock, prelaunchPkg, source)
                }?.let { message = it } ?: run {
                    message = "已到 30 分钟等待上限，自动结束（没有再做任何点击）。常驻自动检测会继续留意新账单；也可以到下方点「导入账单文件（备用）」。"
                }
            } catch (e: CancellationException) {
                if (!autoCancelled) stopRequested = true
                throw e
            } catch (e: Exception) {
                fatal = true
                message = "下载并导入中断：${e.javaClass.simpleName}: ${e.message ?: ""}。没有做任何多余操作，可以直接重试或点「复制诊断」反馈。"
            }
            // 走到这里说明正常跑完了（Cancel 时 stopScan 已经落过状态）
            if (stopRequested) message = "已手动停止（没有做任何多余操作）"
            Log.d("LightLedgerFlow", "flow done: $message")
            running = false
            runCatching { BillInboxWatcher.setScanFlowActive(false) }
            _state.value = _state.value.copy(
                running = false,
                stage = "",
                message = message,
                finishedAt = System.currentTimeMillis(),
                actions = actions.toList(),
            )
            try {
                prefs.edit()
                    .putString("last_scan_message", message)
                    .putLong("last_scan_at", System.currentTimeMillis())
                    .commit()
            } catch (_: Throwable) {
            }
            cancelScanNotificationCompat(this@AutoBillAccessibilityService)
            // 正常结束后把用户带回轻记（只带轻记自己的页面，不碰其他 App）
            if (!stopRequested && !autoCancelled) {
                try {
                    startActivity(
                        Intent(this@AutoBillAccessibilityService, MainActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        )
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun stopScan(reason: String) {
        val wasCatchup = catchupInFlight || _state.value.operation == "catchup"
        stopRequested = true
        pendingCatchupSources = emptyList()
        pendingCatchupAuto = false
        scanJob?.cancel()
        catchupJob?.cancel()
        catchupInFlight = false
        catchupAutomatic = false
        running = false
        activeNavPkg = ""
        if (wasCatchup) {
            runCatching { prefs.edit().putLong("catchup_manual_stop_at", System.currentTimeMillis()).apply() }
        }
        runCatching { BillInboxWatcher.setScanFlowActive(false) }
        _state.value = _state.value.copy(
            running = false,
            stage = "",
            message = reason,
            finishedAt = System.currentTimeMillis(),
            actions = actions.toList(),
        )
        cancelScanNotificationCompat(this)
    }

    private suspend fun runScanFlow(mock: Boolean, prelaunchPkg: String?, targetSource: String?): String {
        val app = applicationContext as? LightLedgerApp ?: return "找不到轻记应用上下文，无法导入（没有写入任何数据）。"
        val repo = app.repository
        // v1.17：首次升级可能正在后台迁移旧加密数据，这里在 IO 线程等它完成，绝不阻塞主线程
        val cats: List<Category> = withContext(Dispatchers.IO) {
            repo.awaitReady()
            repo.categories.value
        }
        actions.clear()
        addAction("开始「下载并导入账单」（v1.17：本机离线 OCR 导航 + 自动选近一年日期 + 自动识别下载目录里的新账单）")

        // 先记录已授权文件夹 / 下载目录里现有的账单文件，稍后只处理开始之后“新出现/新修改”的文件
        val treeUri = prefs.getString("bill_tree_uri", null)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val diskMode = !mock && runCatching { BillAutoDiscovery.hasAccess(this) }.getOrDefault(false)
        val baseline: Set<String> = if (mock) emptySet() else {
            val safBase = treeUri?.let { u ->
                runCatching {
                    withContext(Dispatchers.IO) { BillScanner.listCandidates(this@AutoBillAccessibilityService, u) }
                        .map { c -> "saf:${sigOf(c)}" }.toSet()
                }.getOrDefault(emptySet())
            } ?: emptySet()
            val diskBase = if (diskMode) {
                withContext(Dispatchers.IO) {
                    runCatching { BillAutoDiscovery.baselineSignatures().map { "disk:$it" }.toSet() }.getOrDefault(emptySet())
                }
            } else emptySet()
            safBase + diskBase
        }

        val target: ScanTarget = when {
            mock -> MOCK_TARGET
            targetSource == "wechat" -> WECHAT_TARGET
            targetSource == "alipay" -> ALIPAY_TARGET
            targetPackageFor(this, null) == ALIPAY_TARGET.pkg -> ALIPAY_TARGET
            else -> WECHAT_TARGET
        }
        val pkg = prelaunchPkg ?: target.pkg
        activeNavPkg = pkg
        lastNavEventAt = SystemClock.uptimeMillis()
        navRefusedForSafety = false
        navSafetyReason = ""
        val notes = ArrayList<String>()
        val targetStage = if (mock) "演练：模拟聊天页回首页 → 我 → 服务 → 钱包 → 账单 → 更多 → 下载账单 → 用于个人对账"
        else "正在打开${target.label}并回到首页（停在聊天页会先按返回）…"
        _state.value = _state.value.copy(stage = targetStage)
        postScanNotification(targetStage)

        // mock 时还没打开页面前，先把演练包调到前台
        if (!bringPkgToFront(pkg, prelaunchPkg != null)) {
            notes.add("无法启动${target.label}（被系统拦截或未安装）")
        } else {
            awaitUiSettled(pkg, 320, 2200)
            // 微信新版本会屏蔽无障碍节点树（读到的窗口为空）；此时改用本机离线 OCR 识别导航文字，仍只点白名单
            if (target.source == "wechat" && !hasReadableA11yTree(pkg)) {
                return runWechatVisualFlow(target, treeUri, baseline, cats, repo, notes)
            }
            if (ensureMainPage(target)) {
                addAction("已在${target.label}首页（检测到底部标签栏）")
            } else {
                notes.add("${target.label}没有回到首页：轻记已尝试只按返回键（最多 5 次），页面仍不在首页。为避免误点聊天内容，已安全中止；请先手动回到${target.label}首页（底部有「微信/通讯录/发现/我」的页面）再重试。")
                return notes.joinToString("\n· ")
            }

            val landed = if (target.source == "alipay") {
                navigateAlipayBillPage(pkg, target, notes)
            } else {
                navigateWechatBillPage(pkg, target, mock, notes)
            }
            if (stopRequested) return "已手动停止"
            if (!landed) {
                return if (mock) notes.joinToString("\n· ")
                else finishNavigation(target, mock, treeUri, baseline, cats, repo, notes, landed = false)
            }

            val purposeOk = selectPersonalPurpose(pkg, target, mock, notes)
            if (stopRequested) return "已手动停止"
            addAction(
                if (purposeOk) "已到用途 / 时间选择页，停止自动点击，交给用户完成邮箱、身份验证与下载"
                else "已停止自动点击（不乱点其他内容），继续等待新账单文件"
            )
            if (mock && !purposeOk) return notes.joinToString("\n· ")
        }

        return finishNavigation(target, mock, treeUri, baseline, cats, repo, notes, landed = true)
    }

    // ------------------------------------------------ v1.35 无障碍补漏最近账单（只读账单列表）

    private fun startCatchup(sources: List<String>, automatic: Boolean) {
        if (running || catchupInFlight) return
        running = true
        catchupInFlight = true
        catchupAutomatic = automatic
        stopRequested = false
        autoCancelled = false
        cancelPendingWechatOcr()
        actions.clear()
        _state.value = AutoScanState(running = true, stage = "准备补漏最近账单…", operation = "catchup")
        postScanNotification("轻记：正在补漏最近账单…")
        catchupJob = serviceScope.launch {
            var summary: String
            try {
                summary = withTimeoutOrNull(4 * 60_000L) { runCatchupFlow(sources, automatic) }
                    ?: "补漏超时已自动结束（没有做任何多余点击）"
            } catch (e: CancellationException) {
                if (!autoCancelled) stopRequested = true
                throw e
            } catch (e: Exception) {
                summary = "补漏中断：${e.javaClass.simpleName}: ${e.message ?: ""}（没有做任何多余点击）"
            }
            catchupInFlight = false
            catchupAutomatic = false
            running = false
            activeNavPkg = ""
            _state.value = AutoScanState(
                running = false,
                stage = "",
                message = summary,
                finishedAt = System.currentTimeMillis(),
                operation = "catchup",
                actions = actions.toList(),
            )
            try {
                prefs.edit()
                    .putLong("catchup_last_at", System.currentTimeMillis())
                    .putString("catchup_last_message", summary)
                    .apply()
            } catch (_: Throwable) {
            }
            cancelScanNotificationCompat(this@AutoBillAccessibilityService)
            if (!stopRequested) {
                try {
                    startActivity(
                        Intent(this@AutoBillAccessibilityService, MainActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            )
                            putExtra(MainActivity.EXTRA_CATCHUP_MESSAGE, summary)
                        }
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }

    private suspend fun runCatchupFlow(sources: List<String>, automatic: Boolean): String {
        val app = applicationContext as? LightLedgerApp ?: return "找不到轻记应用上下文，未补漏"
        val repo = app.repository
        withContext(Dispatchers.IO) { repo.awaitReady() }
        val parts = ArrayList<String>()
        var totalInserted = 0
        var totalParsed = 0
        var totalDuplicate = 0
        var totalMerchantChecked = 0
        var totalMerchantCorrected = 0
        var totalAmountCorrected = 0
        var totalCleanedDuplicates = 0
        for (source in sources) {
            if (stopRequested) break
            Log.i("LightLedgerCatchup", "source=$source begin")
            val target = if (source == "wechat") WECHAT_TARGET else ALIPAY_TARGET
            val label = target.label
            val openStage = "正在打开${label}账单列表…"
            _state.value = _state.value.copy(stage = openStage)
            postScanNotification(openStage)
            activeNavPkg = target.pkg
            lastNavEventAt = SystemClock.uptimeMillis()
            navRefusedForSafety = false
            navSafetyReason = ""
            if (!bringPkgToFront(target.pkg, false)) {
                Log.w("LightLedgerCatchup", "source=$source cannot bring to front pkg=${target.pkg}")
                parts.add("$label：无法打开 App")
                continue
            }
            awaitUiSettled(target.pkg, 320, 2200)
            delay(450)
            val notes = ArrayList<String>()
            var opened = if (source == "wechat") openWechatBillListForCatchup(target.pkg, notes)
            else openAlipayBillListForCatchup(target.pkg, notes)
            if (stopRequested) break
            // v1.51：微信入口偶尔会因为截图瞬时拿不到 / 输入法浮层没退而第一次没打开。
            // 绝不因此跳过微信直接去查支付宝：退回首页后再完整重试一次微信。
            if (!opened && source == "wechat" && !stopRequested) {
                exitCredentialPageIfNeeded(target.pkg)
                val firstWhy = notes.firstOrNull() ?: "搜索 / 列表入口没打开"
                Log.w("LightLedgerCatchup", "source=wechat first open failed: $firstWhy | notes=$notes | retry once")
                addAction("微信入口第一次没打开（${firstWhy.take(30)}）→ 返回首页再试一次，不跳过微信")
                delay(500)
                notes.clear()
                opened = openWechatBillListForCatchup(target.pkg, notes)
                if (stopRequested) break
            }
            if (!opened) {
                // 如果误入身份验证页，先只按系统返回键退出来，绝不把用户留在密码 / 指纹页
                exitCredentialPageIfNeeded(target.pkg)
                val why = notes.firstOrNull() ?: "没有进入账单列表"
                Log.w("LightLedgerCatchup", "source=$source open bill list failed: $why | notes=$notes")
                addAction("$label 补漏：$why")
                parts.add("$label：${why.take(80)}")
                continue
            }
            addAction("$label：已进入账单列表，只读识别屏幕流水（不点任何账单详情 / 支付按钮）")

            val parsedAll = ArrayList<ParsedBill>()
            var fallbackDate: LocalDate? = null
            // v1.36：手动补漏最多翻 8 页（约 24~30 行，覆盖昨天 + 今天），自动补漏仍只读 1 页，避免打扰
            val maxPages = if (automatic) 1 else 8
            var prevSig = ""
            for (page in 0 until maxPages) {
                if (stopRequested) break
                val pageStage = "正在读取${label}账单列表（第 ${page + 1} 页）…"
                _state.value = _state.value.copy(stage = pageStage)
                postScanNotification(pageStage)
                val sb = screenBounds()
                val today = LocalDate.now()
                var parsed: List<ParsedBill> = emptyList()
                var pageSig = ""
                val pageStartedAt = SystemClock.uptimeMillis()
                for (attempt in 0..1) {
                    if (stopRequested) break
                    // v1.49：微信 / 支付宝账单列表统一走离线 OCR 截屏识别。
                    // 支付宝账单页 H5 无障碍树节点多、遍历慢且常常只给汇总行不给明细，改用 OCR 更快更稳。
                    val nodes = captureBillScreenNodes(target.pkg, forceOcr = true)
                    if (nodes.isNullOrEmpty()) {
                        delay(500)
                        continue
                    }
                    pageSig = nodes.map { it.text }.joinToString("|").take(4000)
                    val pageRes = ScreenBillExtractor.extractPage(
                        nodes, sb.width(), sb.height(), fallbackDate, today,
                        // 微信「账单明细」是 WebView 列表，底部没有 Tab 栏，可读到 0.95H 避免最下面一行的日期被切掉
                        bottomGuardFrac = if (source == "wechat") 0.955f else 0.91f,
                    )
                    fallbackDate = pageRes.lastDate ?: fallbackDate
                    parsed = BillScreenParser.parseRows(
                        pageRes.rows, System.currentTimeMillis(), ZoneId.systemDefault(), source,
                    )
                    if (parsed.isNotEmpty()) break
                    delay(450)
                }
                Log.i(
                    "LightLedgerCatchup",
                    "source=$source page=${page + 1} parsed=${parsed.size} costMs=${SystemClock.uptimeMillis() - pageStartedAt}",
                )
                if (page > 0 && pageSig.isNotEmpty() && pageSig == prevSig) {
                    addAction("$label：页面已到底（内容没有变化）")
                    break
                }
                if (pageSig.isNotEmpty()) prevSig = pageSig
                parsedAll.addAll(parsed)
                addAction("$label 第 ${page + 1} 页：识别到 ${parsed.size} 笔候选流水")
                if (page >= maxPages - 1) break
                if (!scrollBillListOnce(target.pkg, preferOcr = true)) {
                    addAction("$label：无法继续向下滚动，结束本页")
                    break
                }
                delay(600)
                awaitUiSettled(target.pkg, 200, 900)
            }
            if (parsedAll.isEmpty()) {
                Log.w("LightLedgerCatchup", "source=$source parsedAll empty")
                parts.add("$label：没有读到可用流水")
                continue
            }
            val applied = withContext(Dispatchers.IO) {
                repo.awaitReady()
                val categories = repo.categories.value
                val plan = CatchupPlanner.plan(
                    parsed = parsedAll,
                    existing = repo.records.value,
                    sourceKey = source,
                    now = System.currentTimeMillis(),
                    categoryIdFor = { m, n, t -> repo.categoryForAuto(m, n, t)?.id ?: -1L },
                    categoryNameOf = { id -> categories.firstOrNull { it.id == id }?.name },
                )
                // v1.40：先应用「核对商户名」对已有流水的修正，再写入新补记的流水
                val fixedCount = if (plan.merchantFixes.isNotEmpty()) repo.applyMerchantFixes(plan.merchantFixes) else 0
                // v1.47：先删掉本次核对出的错金额 / 重复屏幕副本，再写入新补记流水
                val removedWrong = if (plan.removeDuplicateIds.isNotEmpty()) repo.deleteRecordsByIds(plan.removeDuplicateIds) else 0
                val added = if (plan.newRecords.isNotEmpty()) repo.addRecordsBulk(plan.newRecords) else (0 to 0)
                // v1.47：补漏的同时检查并清理重复账单（同日重复 / 屏幕补漏跨天复制等），返回实际删除条数
                val cleaned = repo.cleanupDuplicatesNow()
                Triple(plan, added.first, added.second) to Triple(fixedCount, removedWrong + cleaned, cleaned)
            }
            val plan = applied.first.first
            val inserted = applied.first.second
            val moreSkipped = applied.first.third
            val fixedExisting = applied.second.first
            val removedDuplicates = applied.second.second
            totalParsed += plan.parsedCount
            totalDuplicate += plan.duplicateCount + moreSkipped
            totalInserted += inserted
            totalMerchantChecked += plan.merchantChecked
            totalAmountCorrected += plan.amountCorrected
            totalCleanedDuplicates += removedDuplicates
            // 旧流水实际修正数 + 新补记里被修正的商户数（merchantCorrected 含旧流水计划修正数，用实际更新数校正）
            val merchantFixedHere = (plan.merchantCorrected - plan.merchantFixes.size + fixedExisting).coerceAtLeast(0)
            totalMerchantCorrected += merchantFixedHere
            val extraBits = buildString {
                if (plan.amountCorrected > 0) append("，修正金额 ${plan.amountCorrected} 笔")
                if (removedDuplicates > 0) append("，清理重复账单 ${removedDuplicates} 笔")
            }
            addAction("$label 补漏结果：补记 $inserted 笔，跳过已有 ${plan.duplicateCount + moreSkipped} 笔；核对商户名 ${plan.merchantChecked} 笔，修正 $merchantFixedHere 笔$extraBits")
            parts.add("$label：补记 $inserted 笔，跳过已有 ${plan.duplicateCount + moreSkipped} 笔，核对商户名 ${plan.merchantChecked} 笔、修正 $merchantFixedHere 笔$extraBits")
        }
        activeNavPkg = ""
        if (stopRequested) {
            val extra = buildString {
                if (totalMerchantChecked > 0) append("，核对商户名 $totalMerchantChecked 笔、修正 $totalMerchantCorrected 笔")
                if (totalAmountCorrected > 0) append("，修正金额 $totalAmountCorrected 笔")
                if (totalCleanedDuplicates > 0) append("，清理重复账单 $totalCleanedDuplicates 笔")
            }
            return "已手动停止补漏（本次已补记 $totalInserted 笔$extra）"
        }
        val merchantTail = buildString {
            if (totalMerchantChecked > 0) append("，核对商户名 $totalMerchantChecked 笔、修正 $totalMerchantCorrected 笔")
            if (totalAmountCorrected > 0) append("，修正金额 $totalAmountCorrected 笔")
            if (totalCleanedDuplicates > 0) append("，清理重复账单 $totalCleanedDuplicates 笔")
        }
        val head = if (totalInserted > 0) {
            "无障碍补漏完成：共补记 $totalInserted 笔，跳过已有 $totalDuplicate 笔$merchantTail。"
        } else {
            "无障碍补漏完成：本次没有新增（跳过已有 $totalDuplicate 笔，识别候选 $totalParsed 笔）$merchantTail。"
        }
        return if (parts.isEmpty()) head else head + parts.joinToString("；", prefix = "（", postfix = "）")
    }

    /** 读取账单列表一屏：微信走本机离线 OCR；支付宝优先无障碍节点文本，失败 / 无金额锚点时也退回 OCR */
    private suspend fun captureBillScreenNodes(pkg: String, forceOcr: Boolean): List<ScreenTextNode>? {
        if (!forceOcr) {
            val a11y = collectScreenNodesMulti(pkg)
            if (a11y.any { ScreenBillExtractor.isAmountText(it.text) }) return a11y
        }
        val lines = visualSnapshotWait(pkg, 3200) ?: return null
        return lines.map { l ->
            ScreenTextNode(
                text = PayPageParser.normalize(l.text),
                left = l.rect.left, top = l.rect.top, right = l.rect.right, bottom = l.rect.bottom,
            )
        }.filter { it.text.isNotEmpty() }
    }

    /** 读取可见无障碍节点的文字与屏幕坐标（只用于账单列表页；不读密码 / 输入框内容） */
    private fun collectScreenNodesMulti(pkg: String): List<ScreenTextNode> {
        val out = ArrayList<ScreenTextNode>()
        val seen = HashSet<String>()
        val roots = safeRoots(pkg)
        for (root in roots) {
            val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            queue.add(root to 0)
            var visited = 0
            while (queue.isNotEmpty() && visited < 1200) {
                val (n, depth) = queue.removeFirst()
                visited++
                try {
                    if (n.isVisibleToUser && !n.isPassword) {
                        val raw = n.text?.toString()?.takeIf { it.isNotBlank() }
                            ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                        val t = raw?.let { PayPageParser.normalize(it) }.orEmpty()
                        if (t.isNotEmpty() && t.length <= 120) {
                            val r = Rect()
                            n.getBoundsInScreen(r)
                            if (r.width() > 0 && r.height() > 0) {
                                val key = "$t@${r.left},${r.top},${r.right},${r.bottom}"
                                if (seen.add(key)) out.add(ScreenTextNode(t, r.left, r.top, r.right, r.bottom))
                            }
                        }
                    }
                    if (depth < 40) {
                        for (i in 0 until n.childCount) {
                            val c = try { n.getChild(i) } catch (_: Throwable) { null }
                            if (c != null) queue.add(c to depth + 1)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return out
    }

    private suspend fun scrollBillListOnce(pkg: String, preferOcr: Boolean): Boolean {
        if (!isPkgForeground(pkg)) return false
        if (!preferOcr) {
            val roots = safeRoots(pkg)
            if (roots.isNotEmpty() && tryScrollForward(pkg, roots)) return true
        }
        val sb = screenBounds()
        // v1.36：微信账单 WebView 用慢速短距离滑动（约 0.28 屏 / 900ms），避免 360ms 快滑触发惯性滚动跳过整行流水
        val ok = if (preferOcr) {
            swipeVerticalAndWait(
                sb.exactCenterX(),
                sb.top + sb.height() * 0.70f,
                sb.top + sb.height() * 0.42f,
                900,
            )
        } else {
            swipeVerticalAndWait(
                sb.exactCenterX(),
                sb.top + sb.height() * 0.72f,
                sb.top + sb.height() * 0.34f,
                360,
            )
        }
        if (ok) delay(280)
        return ok
    }

    /**
     * v1.36：微信补漏改走「微信支付」会话 → 我的账单 → 账单明细（WebView 流水列表）。
     * 不再走「我 → 服务 → 钱包 → 账单」：这条路径在本机会触发微信「支付密码验证 / 验证指纹」，
     * 轻记绝不会代输密码 / 代按指纹，也不能把用户留在验证页。
     * 全程只点击 OCR 白名单文字（我的账单 / 账单明细），打开后只读识别屏幕，不点任何账单详情。
     */
    private suspend fun openWechatBillListForCatchup(pkg: String, notes: ArrayList<String>): Boolean {
        suspend fun stage(s: String) {
            _state.value = _state.value.copy(stage = s)
            postScanNotification(s)
        }
        // 0) 已经停在微信账单明细页（例如刚才补漏翻到了下面，或用户自己点开的）→ 先滑回列表顶部再只读识别
        if (waitWechatBillListLoaded(pkg, 900)) {
            scrollWechatBillToTop(pkg)
            addAction("OCR 识别到当前已在微信账单明细页 → 已回到顶部并只读识别")
            return true
        }
        // v1.48：已经停在「微信支付」会话页（例如上次点开了我的账单但没继续）→ 不再退回首页重找会话，直接点「我的账单」
        var inPayChat = visualWaitAnchors(pkg, listOf("我的账单", "支付服务"), 700, 1)
        if (!inPayChat) {
            if (!ensureWechatHomeVisual(pkg, notes)) {
                notes.add("微信没有回到首页，已停止（没有点聊天内容）")
                return false
            }
            // v1.49：真机发现「微信支付」常被设为不显示该聊天，会话列表里根本没有这一行，
            // 旧逻辑翻列表会误点别的会话（例如相似的 OCR 行）后报「没能打开微信支付会话」。
            // 先走微信首页搜索「微信支付」（轻记在点补漏按钮时已把关键词放进剪贴板），失败再退回列表查找。
            stage("OCR：正在搜索「微信支付」入口…")
            if (openWechatPayChatViaSearch(pkg, notes)) {
                inPayChat = true
            } else {
                addAction("微信搜索入口没打开「微信支付」会话 → 退回会话列表查找")
                // 搜索页可能还开着：最多按 3 次返回键回到微信首页（不退出微信，不点聊天内容）
                for (i in 0..2) {
                    val curLines = visualSnapshot(pkg)
                    if (curLines != null && isWechatHomeLines(curLines)) break
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(520)
                }
                if (!ensureWechatHomeVisual(pkg, notes)) {
                    notes.add("微信没有回到首页，已停止（没有点聊天内容）")
                    return false
                }
                stage("OCR：正在找「微信支付」会话…")
                val payChat = findWechatPayChatRow(pkg)
                if (payChat == null) {
                    notes.add("没找到「微信支付」入口（会话列表已隐藏，搜索也没打开）")
                    return false
                }
                val cx = payChat.rect.exactCenterX()
                val cy = payChat.rect.exactCenterY()
                addAction("OCR 匹配到「微信支付」会话行：${payChat.text.take(24)}（位置 ${cx.toInt()},${cy.toInt()}）")
                if (!tapAndWait(cx, cy)) {
                    notes.add("没点动「微信支付」会话")
                    return false
                }
                addAction("OCR 点击「微信支付」会话（文字位置 ${cx.toInt()},${cy.toInt()}）")
                inPayChat = visualWaitAnchors(pkg, listOf("我的账单", "支付服务"), 4600, 1)
                if (!inPayChat) {
                    notes.add("没能打开「微信支付」会话")
                    return false
                }
            }
        } else {
            addAction("OCR 识别到当前已在微信支付会话页 → 直接点「我的账单」")
        }
        stage("OCR：正在点「我的账单」…")
        if (!tapWechatMyBills(pkg)) {
            notes.add("OCR 没点动「我的账单」")
            return false
        }
        stage("OCR：正在点「账单明细」…")
        if (!visualTapLabel(
                pkg, "账单明细",
                expectAnchors = WECHAT_PAY_BILL_ANCHORS, waitMs = 6500,
                requireAnchors = listOf("账单明细"), attempts = 4,
                // 列表项左侧图标常被 OCR 读成「目 / 口 / 田」等汉字，允许标签前带 1~2 个字符
                longLabel = true,
                region = { r, _, h -> r.centerY() >= h * 0.05f && r.centerY() <= h * 0.68f },
                minAnchorMatches = 1,
            )
        ) {
            notes.add("OCR 没点动「账单明细」")
            return false
        }
        if (!waitWechatBillListLoaded(pkg, 9000)) {
            notes.add("微信账单明细加载超时")
            return false
        }
        delay(650)
        scrollWechatBillToTop(pkg)
        return true
    }

    /**
     * v1.49：通过微信首页右上角搜索框进入「微信支付」会话（微信支付会话被设为「不显示该聊天」时列表里没有入口）。
     * 只点 OCR 白名单：搜索图标坐标按顶部「微信」标题行推算 → 粘贴剪贴板里的「微信支付」→ 点搜索结果的「微信支付」功能入口；
     * 全程不输入密码 / 不点聊天消息 / 不点支付按钮。
     */
    private suspend fun openWechatPayChatViaSearch(pkg: String, notes: ArrayList<String>): Boolean {
        val sb = screenBounds()
        val w = sb.width()
        val h = sb.height()
        val home = visualSnapshotWait(pkg, 1600) ?: return false
        val title = home.filter {
            it.rect.centerY() < h * 0.13f && CatchupPolicy.isWechatHomeTitle(it.text)
        }.minByOrNull { it.rect.centerY() } ?: return false
        // 微信首页顶部：标题「微信」居中，放大镜搜索图标在其右侧约 0.815W 处（高度与标题行相同）
        val sx = w * 0.815f
        val sy = title.rect.exactCenterY()
        if (!tapAndWait(sx, sy)) {
            Log.w("LightLedgerCatchup", "wechat search icon tap failed at $sx,$sy")
            return false
        }
        addAction("OCR 点击微信首页右上角搜索图标（${sx.toInt()},${sy.toInt()}）")
        delay(520)
        if (!visualWaitAnchors(
                pkg,
                listOf("搜索本地或网络结果", "最近在搜", "搜索指定内容", "搜索网络结果"),
                2600, 1,
            )
        ) {
            addAction("OCR 没进入微信搜索页")
            return false
        }
        // 搜索框为空、已聚焦并弹出键盘：长按搜索框弹出「粘贴」工具条，再用 OCR 点「粘贴」填入剪贴板里的「微信支付」。
        // 不依赖输入法 / 不发送按键，遇到任何没有「粘贴」的情况就直接失败退回会话列表查找，不会乱点其他页面。
        val searchLines = visualSnapshot(pkg)
        val placeholder = searchLines?.firstOrNull {
            val cy = it.rect.centerY()
            cy >= h * 0.04f && cy <= h * 0.14f &&
                (it.text.contains("搜索本地或网络") || it.text.contains("搜索指定内容"))
        }
        val lx = placeholder?.rect?.exactCenterX() ?: (w * 0.50f)
        val ly = placeholder?.rect?.exactCenterY() ?: (h * 0.083f)
        // v1.51：优先点输入法顶部直接显示的剪贴板建议「微信支付」（刚复制关键词时搜狗等输入法会把它放在候选栏），
        // 比长按搜索框点「粘贴」更稳，也不会因为 OCR 把「粘贴」词框认偏而点到「常用语 / 自动填充」。
        var pastedViaChip = false
        val clipboardChip = searchLines?.filter { l ->
            val cy = l.rect.centerY()
            ocrToken(l.text) == "微信支付" &&
                cy >= h * 0.55f && cy <= h * 0.78f && l.rect.left <= w * 0.55f
        }?.minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
        if (clipboardChip != null) {
            val cx = clipboardChip.rect.exactCenterX()
            val cy = clipboardChip.rect.exactCenterY()
            if (tapAndWait(cx, cy)) {
                pastedViaChip = true
                addAction("OCR 点击输入法剪贴板建议「微信支付」（${cx.toInt()},${cy.toInt()}）")
            }
        }
        if (!pastedViaChip) {
            // 搜索框为空、已聚焦并弹出键盘：长按搜索框弹出「粘贴」工具条，再用 OCR 点「粘贴」填入剪贴板里的「微信支付」。
            // 不依赖输入法 / 不发送按键，遇到任何没有「粘贴」的情况就直接失败退回会话列表查找，不会乱点其他页面。
            if (!longPressAndWait(lx, ly, 700)) {
                addAction("微信搜索框长按失败")
                return false
            }
            addAction("OCR 长按微信搜索框（${lx.toInt()},${ly.toInt()}）呼出粘贴菜单")
            delay(450)
            var pastePoint: Pair<Float, Float>? = null
            var pasteLabel = ""
            val pasteEnd = SystemClock.uptimeMillis() + 2000
            while (SystemClock.uptimeMillis() < pasteEnd) {
                if (stopRequested || !currentCoroutineContext().isActive) return false
                val lines = visualSnapshot(pkg)
                if (lines != null) {
                    // OCR 常把输入法工具条读成整行「AI写作 粘贴 常用语」，不能要求 token 恰好等于「粘贴」；
                    // 用 ML Kit 行内元素坐标定位真正的「粘贴」按钮，行内没拆开时再按文字位置比例兜底。
                    val hit = lines.filter { l ->
                        val cy = l.rect.centerY()
                        val norm = normOcr(l.text)
                        norm.contains("粘贴") && norm.length <= 16 &&
                            cy >= h * 0.10f && cy <= h * 0.36f
                    }.minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
                    if (hit != null) {
                        val norm = normOcr(hit.text)
                        val idx = norm.indexOf("粘贴").coerceAtLeast(0)
                        val ratio = ((idx + 1f) / norm.length.coerceAtLeast(1)).coerceIn(0.18f, 0.82f)
                        val word = hit.elements.firstOrNull { normOcr(it.text).contains("粘贴") }
                        val wordRatio = word?.let { (it.rect.exactCenterX() - hit.rect.left) / hit.rect.width().toFloat().coerceAtLeast(1f) }
                        val px: Float
                        val py: Float
                        // v1.51：ML Kit 偶尔把「粘贴」词框偏到「常用语」上（真机曾点到 56% 位置），
                        // 只有词框落在整行中段偏左的合理范围才采信，否则按文字索引比例兜底。
                        if (word != null && wordRatio != null && wordRatio in 0.20f..0.50f) {
                            px = word.rect.exactCenterX()
                            py = word.rect.exactCenterY()
                        } else {
                            px = hit.rect.left + hit.rect.width() * ratio
                            py = hit.rect.exactCenterY()
                        }
                        pastePoint = px to py
                        pasteLabel = "${hit.text.trim().take(20)}@${hit.rect.toShortString()}"
                        break
                    }
                }
                delay(220)
            }
            val pp = pastePoint
            if (pp == null) {
                val diag = visualSnapshot(pkg)?.map { it.text.trim().take(12) }?.take(16)?.joinToString("|")
                Log.w("LightLedgerCatchup", "wechat paste menu not found: $diag")
                addAction("微信搜索框长按后没识别到「粘贴」按钮")
                return false
            }
            if (!tapAndWait(pp.first, pp.second)) {
                addAction("微信搜索页「粘贴」没点动")
                return false
            }
            addAction("OCR 点击「粘贴」填入搜索关键词「微信支付」（命中 $pasteLabel，点击 ${pp.first.toInt()},${pp.second.toInt()}）")
        }
        delay(700)
        var match: ScreenOcr.Line? = null
        val end = SystemClock.uptimeMillis() + 6500
        while (SystemClock.uptimeMillis() < end) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val lines = visualSnapshot(pkg)
            if (lines != null) {
                val hit = lines.filter { l ->
                    val t = ocrToken(l.text)
                    val cy = l.rect.centerY()
                    // 排除顶部搜索输入框里的「微信支付」和底部「搜索网络结果」，只认 0.145~0.60H 的搜索结果行
                    (t == "微信支付" || t == "微信支付功能") &&
                        cy >= h * 0.145f && cy <= h * 0.60f && l.rect.left <= w * 0.52f
                }.minByOrNull { it.rect.centerY() }
                if (hit != null) {
                    match = hit
                    break
                }
            }
            delay(260)
        }
        if (match == null) {
            val diag = visualSnapshot(pkg)?.map { it.text.trim().take(16) }?.take(16)?.joinToString("|")
            Log.w("LightLedgerCatchup", "wechat search no result: $diag")
            addAction("微信搜索页未识别到「微信支付」结果")
            return false
        }
        val cx = match.rect.exactCenterX()
        val cy = match.rect.exactCenterY()
        addAction("OCR 搜索命中「微信支付」入口：${match.text.trim().take(20)}（${cx.toInt()},${cy.toInt()}）")
        if (!tapAndWait(cx, cy)) return false
        if (!visualWaitAnchors(pkg, listOf("我的账单", "支付服务"), 4800, 1)) {
            addAction("OCR 点击搜索结果后未出现「我的账单 / 支付服务」")
            return false
        }
        addAction("OCR 已通过搜索打开「微信支付」会话")
        return true
    }

    /** v1.48：微信账单明细 WebView 是否已经加载出来（锚点文字，或标题含账单且屏幕已有多行金额） */
    private suspend fun waitWechatBillListLoaded(pkg: String, timeoutMs: Long): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val lines = visualSnapshot(pkg)
            if (lines != null && looksLikeWechatBillList(lines)) return true
            delay(260)
        }
        return false
    }

    private fun looksLikeWechatBillList(lines: List<ScreenOcr.Line>): Boolean {
        val norms = lines.map { normOcr(it.text) }
        if (WECHAT_PAY_BILL_ANCHORS.any { a -> norms.any { it.contains(normOcr(a)) } }) return true
        val hasBillTitle = norms.any { it.contains("账单") || it.contains("交易记录") }
        val amountRe = Regex("[+\\-−]\\s*[¥￥]?\\s*\\d{1,3}(?:,\\d{3})*\\d*(?:\\.\\d{2})?|^[¥￥]\\s*\\d+\\.\\d{2}$")
        val amountRows = lines.count { amountRe.containsMatchIn(it.text.trim()) }
        return hasBillTitle && amountRows >= 2
    }

    /**
     * 微信支付会话底部菜单「我的账单」：OCR 有时会把「我的账单 支付服务」识别成同一行，
     * 不能按整行中心点（会点到右边「支付服务」）；合并行时按底部三栏布局点左侧「我的账单」位置。
     */
    private suspend fun tapWechatMyBills(pkg: String): Boolean {
        val W = screenBounds().width()
        val H = screenBounds().height()
        for (attempt in 0..3) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val lines = visualSnapshotWait(pkg, 1800) ?: continue
            val norms = lines.map { normOcr(it.text) }
            if (NavSafety.hasCredentialWords(norms)) {
                navRefusedForSafety = true
                navSafetyReason = "OCR 检测到身份验证 / 邮箱 / 密码页面"
                return false
            }
            val line = lines.filter { l ->
                val t = ocrToken(l.text)
                (t == "我的账单" || t.contains("我的账单") || t.contains("我的帐单")) && l.rect.centerY() >= H * 0.78f
            }.minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
            if (line == null) {
                delay(360)
                continue
            }
            val token = ocrToken(line.text)
            val x = if (token == "我的账单" || token == "我的帐单") line.rect.exactCenterX() else W * 0.265f
            val y = line.rect.exactCenterY()
            if (!tapAndWait(x, y)) {
                delay(320)
                continue
            }
            addAction("OCR 点击「我的账单」（位置 ${x.toInt()},${y.toInt()}）")
            delay(300)
            if (visualWaitAnchors(pkg, listOf("账单明细", "记账统计", "筛选交易", "查找交易", "收支统计"), 5200, 1)) return true
        }
        return false
    }

    /** 微信账单明细 WebView：连续向下拉（手指从上往下）直到内容不再变化，确保从最新一行开始读 */
    private suspend fun scrollWechatBillToTop(pkg: String) {
        val sb = screenBounds()
        val h = sb.height()
        var prev = ""
        for (i in 0..15) {
            if (stopRequested || !currentCoroutineContext().isActive) return
            val lines = visualSnapshot(pkg) ?: return
            val sig = lines.map { it.text }.joinToString("|").take(1200)
            if (i > 0 && sig == prev) return
            prev = sig
            swipeVerticalAndWait(sb.exactCenterX(), sb.top + h * 0.34f, sb.top + h * 0.72f, 360)
            delay(430)
        }
    }

    /**
     * 在微信首页会话列表里找官方「微信支付」会话标题（只认标题列里以「微信支付」开头的行，
     * 允许 OCR 把右侧时间 / 未读数并进同一行；不认聊天消息预览里的「微信支付…」整句）。
     * 先看当前屏；不在则先回到列表顶部，再逐屏向下滚动最多 10 屏。
     */
    private suspend fun findWechatPayChatRow(pkg: String): ScreenOcr.Line? {
        val sb = screenBounds()
        val w = sb.width()
        val h = sb.height()
        fun pick(lines: List<ScreenOcr.Line>): ScreenOcr.Line? =
            lines.filter { l ->
                val cy = l.rect.centerY()
                // v1.48：标题列左边距约束 + 前缀匹配；合并时间后 rect.centerX 可能偏右，不能用中心 x 限制
                CatchupPolicy.isWechatPayChatTitle(l.text) &&
                    cy >= h * 0.13f && cy <= h * 0.90f && l.rect.left <= w * 0.35f
            }.minByOrNull { it.rect.centerY() }
        fun sig(lines: List<ScreenOcr.Line>?): String =
            lines?.map { it.text }?.joinToString("|")?.take(1200) ?: ""

        var lines = visualSnapshotWait(pkg, 2400)
        pick(lines ?: emptyList())?.let { return it }
        // 先回到会话列表顶部（连续向下拉，内容不变即说明到顶）
        // v1.36：拉到顶后继续下拉会打开微信「最近的小程序」页，检测到就按返回键退出并停止下拉
        var prev = sig(lines)
        for (i in 0..2) {
            if (stopRequested || !currentCoroutineContext().isActive) return null
            swipeVerticalAndWait(sb.exactCenterX(), sb.top + h * 0.34f, sb.top + h * 0.72f, 360)
            delay(430)
            lines = visualSnapshot(pkg)
            if (lines != null && isWechatMiniProgramDrawer(lines)) {
                addAction("下拉到顶时进入微信小程序页 → 按系统返回键回到会话列表顶部")
                performGlobalAction(GLOBAL_ACTION_BACK)
                delay(600)
                lines = visualSnapshot(pkg)
                prev = sig(lines)
                break
            }
            pick(lines ?: emptyList())?.let { return it }
            val cur = sig(lines)
            if (cur == prev) break
            prev = cur
        }
        // 再向下逐屏滚动查找
        var stagnant = 0
        for (i in 0..10) {
            if (stopRequested || !currentCoroutineContext().isActive) return null
            val before = prev
            val moved = swipeVerticalAndWait(
                sb.exactCenterX(), sb.top + h * 0.72f, sb.top + h * 0.32f, 380,
            )
            delay(520)
            if (!moved) break
            lines = visualSnapshot(pkg) ?: continue
            pick(lines)?.let { return it }
            val cur = sig(lines)
            if (cur == before) {
                stagnant++
                if (stagnant >= 2) break
            } else {
                stagnant = 0
                prev = cur
            }
        }
        return null
    }

    /** 若当前停在身份验证 / 支付密码页，只按系统返回键退出（绝不输入任何内容），避免把用户留在验证页 */
    private suspend fun exitCredentialPageIfNeeded(pkg: String) {
        for (i in 0..1) {
            val lines = visualSnapshot(pkg) ?: return
            if (!NavSafety.hasCredentialWords(lines.map { normOcr(it.text) })) return
            addAction("检测到身份验证页 → 按系统返回键退出（不输入任何内容）")
            performGlobalAction(GLOBAL_ACTION_BACK)
            delay(600)
        }
    }

    /** 支付宝：优先无障碍树 我的 → 账单，树不可读 / 点不动时退回 OCR 视觉点击，停在账单列表（不点更多） */
    private suspend fun openAlipayBillListForCatchup(pkg: String, notes: ArrayList<String>): Boolean {
        suspend fun stage(s: String) {
            _state.value = _state.value.copy(stage = s)
            postScanNotification(s)
        }
        var onMe = false
        for (round in 0..2) {
            if (stopRequested) return false
            stage("正在补漏 → 支付宝「我的」…")
            onMe = clickNavVerified(
                pkg, "我的", labels = listOf("我的"), isTab = true,
                expectAnchors = listOf("账单", "总资产", "余额"), waitMs = 3200, attempts = 5,
            )
            if (!onMe) {
                onMe = visualTapLabel(
                    pkg, "我的", expectAnchors = listOf("账单", "总资产", "余额"), waitMs = 3600,
                    region = { r, _, h -> r.centerY() >= h * 0.84f }, minAnchorMatches = 1, attempts = 2,
                )
            }
            if (onMe) break
            if (round < 2) {
                // 可能还停在支付宝的某个子页面：只按系统返回键退回上一级（遇到输入 / 验证码页会在循环开头被拦截）
                val texts = collectWindowTexts(safeRoots(pkg))
                if (NavSafety.hasCredentialWords(texts) || treeHasEditable(safeRoots(pkg))) {
                    notes.add("当前是身份验证 / 输入页面，已停止")
                    return false
                }
                performGlobalAction(GLOBAL_ACTION_BACK)
                delay(650)
                awaitUiSettled(pkg, 250, 1000)
            }
        }
        if (!onMe) {
            notes.add("没点到支付宝底部「我的」")
            return false
        }
        if (stopRequested) return false
        stage("正在补漏 → 支付宝「账单」…")
        var billOk = clickNavVerified(
            pkg, "账单", labels = listOf("账单"),
            expectAnchors = ALIPAY_BILL_HUB_ANCHORS, waitMs = 3600, attempts = 8, allowScroll = true,
        )
        if (!billOk) {
            if (visualWaitAnchors(pkg, ALIPAY_BILL_HUB_ANCHORS, 2200, 1)) {
                billOk = true
            } else {
                billOk = visualTapLabel(
                    pkg, "账单", expectAnchors = ALIPAY_BILL_HUB_ANCHORS, waitMs = 3800,
                    region = { r, _, h -> r.centerY().toFloat() in (h * 0.12f)..(h * 0.86f) },
                    minAnchorMatches = 1, attempts = 2,
                )
            }
        }
        if (!billOk) {
            notes.add("没点到支付宝「账单」列表")
            return false
        }
        if (!visualWaitAnchors(pkg, ALIPAY_BILL_HUB_ANCHORS, 3200, 1) &&
            !waitForAnchors(pkg, ALIPAY_BILL_HUB_ANCHORS, 1600)
        ) {
            notes.add("支付宝账单列表加载超时")
            return false
        }
        return true
    }

    // ------------------------------------------------ v1.16 微信可视化导航（本机离线 OCR，不保存/上传截图）

    private fun hasReadableA11yTree(pkg: String): Boolean {
        return try {
            safeRoots(pkg).any { it.childCount > 0 }
        } catch (_: Throwable) {
            false
        }
    }

    private fun normOcr(s: String): String = s.replace(Regex("\\s+"), "")

    /** OCR 常把图标 / 箭头识别成文字前后的「|」「>」等符号，比较标签时去掉首尾非文字数字符号 */
    private fun ocrToken(s: String): String = normOcr(s).trim { !it.isLetterOrDigit() }

    /** 只在当前前台确实是目标 App 时读取窗口包名，不读取其他应用内容 */
    private fun isPkgForeground(pkg: String): Boolean {
        var sawOther = false
        fun notePackage(p: CharSequence?) {
            val s = p?.toString().orEmpty()
            if (s.isNotEmpty() && s != pkg && s != "android" && s != "com.android.systemui") sawOther = true
        }
        try {
            val active = rootInActiveWindow
            if (active != null && active.packageName == pkg) return true
            notePackage(active?.packageName)
        } catch (_: Throwable) {
        }
        try {
            val w = windows?.firstOrNull { it.isActive }
            if (w?.root?.packageName == pkg) return true
            notePackage(w?.root?.packageName)
        } catch (_: Throwable) {
        }
        if (sawOther) return false
        // v1.36：微信账单 WebView 会清空无障碍节点（root 为 null），这时用窗口切换事件记录的前台包名兜底
        return trackedForegroundPkg == pkg && SystemClock.uptimeMillis() - trackedForegroundAt < 5 * 60_000L
    }

    /** 截图 + 本机离线 OCR；仅当目标 App 在前台时执行，图片只在内存中使用，不落盘、不上传 */
    private suspend fun visualSnapshot(pkg: String): List<ScreenOcr.Line>? {
        if (stopRequested || !currentCoroutineContext().isActive) return null
        if (!isPkgForeground(pkg)) {
            val rootPkg = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
            val winPkg = try { windows?.firstOrNull { it.isActive }?.root?.packageName?.toString() } catch (_: Throwable) { null }
            return null
        }
        val bmp = captureScreenBitmap() ?: run {
            return null
        }
        try {
            if (!isPkgForeground(pkg)) return null
            return ScreenOcr.recognize(bmp)
        } catch (_: Throwable) {
            return null
        } finally {
            try { bmp.recycle() } catch (_: Throwable) {}
        }
    }

    /** 截图 + OCR，并在短暂转场/截图失败时重试几秒（页面刚切换时前台判断/截图可能瞬时为空） */
    private suspend fun visualSnapshotWait(pkg: String, timeoutMs: Long = 3200): List<ScreenOcr.Line>? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (stopRequested || !currentCoroutineContext().isActive) return null
            val s = visualSnapshot(pkg)
            if (s != null && s.isNotEmpty()) return s
            delay(220)
        }
        return null
    }

    private fun isWechatHomeLines(lines: List<ScreenOcr.Line>): Boolean {
        val h = screenBounds().height()
        val bottom = lines.filter { it.rect.centerY() >= h * 0.84f }
        val bottomTexts = bottom.map { ocrToken(it.text) }
        // v1.48：OCR 可能把底部四个 Tab 合并成一行（微信 通讯录 发现 我），也要识别成首页
        val mergedTabs = bottom.any { CatchupPolicy.isWechatBottomBarText(it.text) }
        val hasMe = mergedTabs || bottomTexts.any { it == "我" || (it.startsWith("我") && it.length <= 3) }
        val hints = listOf("微信", "通讯录", "发现").count { hint -> bottomTexts.any { it == hint } }
        // 「我 / 通讯录 / 发现」页也有底部标签栏，必须同时看到顶部标题「微信」才算微信首页；
        // v1.36：有未读消息时顶部显示「微信(1)」，不能再要求完全等于「微信」
        val topWechat = lines.any { it.rect.centerY() < h * 0.13f && CatchupPolicy.isWechatHomeTitle(it.text) }
        return topWechat && (mergedTabs || (hasMe && hints >= 2))
    }

    /** v1.48：底部 Tab 点击位置：四个 Tab 被 OCR 合并成一行时按微信 4 等分栏位估算坐标 */
    private fun bottomTabPoint(lines: List<ScreenOcr.Line>, label: String): Pair<Float, Float>? {
        val sb = screenBounds()
        val h = sb.height()
        val bottom = lines.filter { it.rect.centerY() >= h * 0.84f }
        bottom.filter { ocrToken(it.text) == label }
            .minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
            ?.let { return it.rect.exactCenterX() to it.rect.exactCenterY() }
        val merged = bottom.firstOrNull { CatchupPolicy.isWechatBottomBarText(it.text) } ?: return null
        val frac = when (label) {
            "微信" -> 0.125f
            "通讯录" -> 0.375f
            "发现" -> 0.625f
            "我" -> 0.875f
            else -> return null
        }
        return sb.width() * frac to merged.rect.exactCenterY()
    }

    /** v1.36：微信会话列表顶部继续往下拉会进入「最近的小程序 / 搜索小程序」下拉页，识别后按返回键退回 */
    private fun isWechatMiniProgramDrawer(lines: List<ScreenOcr.Line>): Boolean {
        val norms = lines.map { normOcr(it.text) }
        if (norms.any { it.contains("搜索小程序") }) return true
        return norms.any { it.contains("最近使用的小程序") } && norms.any { it.contains("常用的小程序") }
    }

    private fun bottomTabLine(lines: List<ScreenOcr.Line>, label: String): ScreenOcr.Line? {
        val h = screenBounds().height()
        return lines.filter { it.rect.centerY() >= h * 0.84f && ocrToken(it.text) == label }
            .minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
    }

    private suspend fun ensureWechatHomeVisual(pkg: String, notes: ArrayList<String>): Boolean {
        for (attempt in 0..8) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            if (!isPkgForeground(pkg)) {
                addAction("微信不在前台 → 轻记重新打开微信")
                bringPkgToFront(pkg, false)
                delay(650)
            }
            val lines = visualSnapshot(pkg)
            if (lines != null) {
                if (isWechatMiniProgramDrawer(lines)) {
                    addAction("识别到微信小程序下拉页 → 按系统返回键回到会话列表")
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(700)
                    continue
                }
                if (isWechatHomeLines(lines)) {
                    addAction("OCR 识别到微信首页（顶部「微信」+ 底部 微信 / 通讯录 / 发现 / 我）")
                    return true
                }
                // 「我 / 通讯录 / 发现」页也有底部标签栏：直接点底部白名单「微信」标签回首页（不碰聊天列表）
                val wxTab = bottomTabPoint(lines, "微信")
                if (wxTab != null) {
                    val cx = wxTab.first
                    val cy = wxTab.second
                    if (tapAndWait(cx, cy)) {
                        addAction("OCR 识别到底部「微信」标签 → 点击回到微信首页（不使用返回键退出微信）")
                        delay(650)
                        continue
                    }
                }
            }
            if (attempt >= 6) break
            addAction("OCR 未识别到微信首页 → 只按系统返回键（第 ${attempt + 1} 次，不点任何内容）")
            performGlobalAction(GLOBAL_ACTION_BACK)
            delay(700)
        }
        return false
    }

    private suspend fun visualWaitAnchors(
        pkg: String,
        anchors: List<String>,
        timeoutMs: Long,
        minMatches: Int = 1,
    ): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        var lastTexts: List<String>? = null
        while (SystemClock.uptimeMillis() < end) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val lines = visualSnapshot(pkg)
            if (lines != null) {
                lastTexts = lines.map { it.text }
                val norm = lines.map { normOcr(it.text) }
                val hits = anchors.count { a -> norm.any { it.contains(normOcr(a)) } }
                if (hits >= minMatches) {
                    return true
                }
            }
            delay(260)
        }
        return false
    }

    /**
     * OCR 找到白名单文字 → 校验当前页与安全词 → 点击 → 等下一页锚点。
     * longLabel=true 用于「下载账单」「用于个人对账」等长文案（允许少量 OCR 误差/前后缀）。
     */
    private suspend fun visualTapLabel(
        pkg: String,
        label: String,
        expectAnchors: List<String>,
        waitMs: Long = 4200,
        requireAnchors: List<String>? = null,
        attempts: Int = 3,
        longLabel: Boolean = false,
        region: ((Rect, Int, Int) -> Boolean)? = null,
        minAnchorMatches: Int = 1,
    ): Boolean {
        if (!NavSafety.isAllowedLabel(label)) return false
        val W = screenBounds().width()
        val H = screenBounds().height()
        val nLabel = normOcr(label)
        for (attempt in 0 until attempts) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val lines = visualSnapshot(pkg)
            if (lines == null) {
                delay(320)
                continue
            }
            val norms = lines.map { normOcr(it.text) }
            if (NavSafety.hasCredentialWords(norms)) {
                navRefusedForSafety = true
                navSafetyReason = "OCR 检测到身份验证 / 邮箱 / 密码页面"
                addAction("OCR 检测到身份验证 / 邮箱 / 密码页面，立即停止自动点击")
                return false
            }
            if (requireAnchors != null && requireAnchors.none { a -> norms.any { it.contains(normOcr(a)) } }) {
                delay(320)
                continue
            }
            val cand = lines.filter { l ->
                val t = ocrToken(l.text)
                val matched = if (longLabel) (t == nLabel || (t.contains(nLabel) && t.length <= nLabel.length + 4)) else t == nLabel
                matched && (region == null || region(l.rect, W, H))
            }.minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
            if (cand == null) {
                delay(320)
                continue
            }
            val cx = cand.rect.exactCenterX()
            val cy = cand.rect.exactCenterY()
            if (cx !in 0f..W.toFloat() || cy !in 0f..H.toFloat()) continue
            if (!tapAndWait(cx, cy)) {
                delay(320)
                continue
            }
            addAction("OCR 点击「$label」（文字位置 ${cx.toInt()},${cy.toInt()}）")
            delay(280)
            val okNext = visualWaitAnchors(pkg, expectAnchors, waitMs, minAnchorMatches)
            if (okNext) {
                addAction("OCR 已校验「$label」后的页面文字变化")
                return true
            }
            delay(200)
        }
        return false
    }

    private suspend fun navigateWechatBillPageVisual(pkg: String, notes: ArrayList<String>): Boolean {
        suspend fun stage(s: String) {
            _state.value = _state.value.copy(stage = s)
            postScanNotification(s)
        }
        // 1) 底部 Tab「我」
        stage("OCR：正在找底部「我」…")
        if (!visualTapLabel(
                pkg, "我", expectAnchors = listOf("服务", "朋友圈", "收藏"), waitMs = 4200,
                region = { r, _, h -> r.centerY() >= h * 0.84f }, minAnchorMatches = 2,
            )
        ) {
            notes.add("OCR 没找到 / 没点动微信底部「我」：已停手，请自己回到微信首页后重试（没有乱点其他内容）。")
            return false
        }
        // 2) 我 → 服务
        stage("OCR：正在找「服务」…")
        if (!visualTapLabel(
                pkg, "服务", expectAnchors = listOf("钱包", "收付款"), waitMs = 4200,
                requireAnchors = listOf("服务"), region = { r, _, h -> r.centerY().toFloat() in (h * 0.10f)..(h * 0.80f) },
                minAnchorMatches = 1,
            )
        ) {
            notes.add("OCR 没找到 / 没点动「服务」：已停手，请自己点到「钱包 → 账单」，轻记会继续等待新账单文件。")
            return false
        }
        // 3) 服务 → 钱包
        stage("OCR：正在找「钱包」…")
        if (!visualTapLabel(
                pkg, "钱包", expectAnchors = listOf("零钱", "零钱通", "银行卡"), waitMs = 4200,
                requireAnchors = listOf("钱包"), region = { r, _, h -> r.centerY().toFloat() in (h * 0.10f)..(h * 0.80f) },
                minAnchorMatches = 2,
            )
        ) {
            notes.add("OCR 没找到 / 没点动「钱包」：已停手，请自己点到「账单」，轻记会继续等待新账单文件。")
            return false
        }
        // 4) 钱包 → 账单
        stage("OCR：正在找「账单」…")
        if (!visualTapLabel(
                pkg, "账单", expectAnchors = listOf("全部账单", "筛选", "统计", "搜索"), waitMs = 4200,
                requireAnchors = listOf("钱包", "零钱", "零钱通"), minAnchorMatches = 1,
            )
        ) {
            notes.add("OCR 没找到 / 没点动「账单」：已停手，请自己点开账单页右上角「··· → 下载账单」。")
            return false
        }
        // 等账单页首屏渲染稳定（避免刚跳转还是白屏/加载中）
        if (!visualWaitAnchors(pkg, listOf("筛选", "统计"), 3600, minMatches = 1)) {
            notes.add("OCR 点开了「账单」但页面一直没加载出内容：已停手，请自己点右上角「··· → 下载账单」。")
            return false
        }
        // 5) 账单页右上角「更多」：先确认账单页锚点，再点右上角图标
        stage("OCR：已到账单页，正在点右上角「更多」…")
        if (!visualTapWechatMore(pkg)) {
            notes.add("OCR 没能点开账单页右上角「更多」：已停手，请自己点「··· → 下载账单 → 用于个人对账」。")
            return false
        }
        // 6) 底部菜单 → 下载账单
        stage("OCR：正在点菜单里的「下载账单」…")
        if (!visualTapLabel(
                pkg, "下载账单", expectAnchors = WECHAT_PURPOSE_ANCHORS, waitMs = 4200,
                longLabel = true, region = { r, _, h -> r.centerY().toFloat() in (h * 0.25f)..(h * 0.98f) },
            )
        ) {
            notes.add("OCR 没识别到 / 没点动菜单里的「下载账单」：已停手，请自己点「下载账单」后继续。")
            return false
        }
        return true
    }

    private suspend fun visualTapWechatMore(pkg: String): Boolean {
        val W = screenBounds().width()
        val H = screenBounds().height()
        var lines: List<ScreenOcr.Line>? = null
        var title: ScreenOcr.Line? = null
        val billAnchors = listOf("筛选", "统计", "全部账单", "搜索")
        val waitEnd = SystemClock.uptimeMillis() + 5600
        while (SystemClock.uptimeMillis() < waitEnd) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val snap = visualSnapshot(pkg)
            if (snap != null) {
                val norms = snap.map { normOcr(it.text) }
                if (NavSafety.hasCredentialWords(norms)) {
                    navRefusedForSafety = true
                    navSafetyReason = "OCR 检测到身份验证 / 邮箱 / 密码页面"
                    addAction("OCR 检测到身份验证 / 邮箱 / 密码页面，立即停止自动点击")
                    return false
                }
                val onBill = billAnchors.count { a -> norms.any { it.contains(normOcr(a)) } } >= 2
                val t = snap.filter { ocrToken(it.text) == "账单" && it.rect.centerY() < H * 0.16f }
                    .minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() }
                if (onBill && t != null) {
                    lines = snap
                    title = t
                    break
                }
            }
            delay(350)
        }
        val pageLines = lines ?: return false
        val titleLine = title ?: return false
        val x = W * 0.918f
        val y = titleLine.rect.exactCenterY()
        if (y > H * 0.14f || x < W * 0.82f) return false
        if (!tapAndWait(x, y)) return false
        addAction("OCR 已确认账单页 → 点击右上角「更多」图标（${x.toInt()},${y.toInt()}）")
        delay(320)
        if (visualWaitAnchors(pkg, WECHAT_MENU_ANCHORS, 3600)) {
            addAction("OCR 已校验「更多」菜单弹出（识别到下载账单 / 客服中心等）")
            return true
        }
        return false
    }

    private suspend fun selectPersonalPurposeVisual(pkg: String, notes: ArrayList<String>): Boolean {
        val W = screenBounds().width()
        val H = screenBounds().height()
        // 刚点完「下载账单」页面可能还在转场：轮询几秒，避免一次读到空就放弃
        var lines: List<ScreenOcr.Line>? = null
        var norms: List<String> = emptyList()
        val waitEnd = SystemClock.uptimeMillis() + 4200
        while (SystemClock.uptimeMillis() < waitEnd) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val snap = visualSnapshot(pkg)
            if (snap != null) {
                val n = snap.map { normOcr(it.text) }
                if (NavSafety.hasCredentialWords(n) || n.any { it.contains("用于个人对账") } || n.any { it.contains("用作证明材料") }) {
                    lines = snap
                    norms = n
                    break
                }
            }
            delay(320)
        }
        val pageLines = lines
        if (pageLines == null) {
            notes.add("OCR 没能读到「下载账单」后的页面（可能还在加载或页面改版）：已停手，请自己选择「用于个人对账」继续。")
            return false
        }
        if (NavSafety.hasCredentialWords(norms)) {
            navRefusedForSafety = true
            navSafetyReason = "OCR 检测到身份验证 / 邮箱 / 密码页面"
            notes.add("OCR 检测到已进入邮箱 / 身份验证页面，已立即停手（没有点击、没有输入）。")
            return false
        }
        val nLabel = "用于个人对账"
        if (norms.none { it.contains(nLabel) }) {
            notes.add("OCR 已进入账单下载相关页面，但没看到「用于个人对账」：请自己继续完成下载（轻记已停手）。")
            return false
        }
        val cand = lines.filter { l ->
            val t = ocrToken(l.text)
            t == nLabel || (t.contains(nLabel) && t.length <= nLabel.length + 4)
        }.minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() } ?: return false
        val cx = cand.rect.exactCenterX()
        val cy = cand.rect.exactCenterY()
        if (cx !in 0f..W.toFloat() || cy !in 0f..H.toFloat()) return false
        if (!tapAndWait(cx, cy)) return false
        addAction("OCR 点击「用于个人对账」（文字位置 ${cx.toInt()},${cy.toInt()}）")
        delay(300)
        if (visualWaitAnchors(pkg, WECHAT_AFTER_PURPOSE_ANCHORS, 4200)) {
            addAction("OCR 已校验进入时间选择页")
            notes.add("OCR 已点击「用于个人对账」并到达下载账单流水页：轻记会继续点「自定义时间」把开始日期设为去年今天、结束日期设为今天（正好一年），然后停手；「下一步」、邮箱、密码、验证码轻记都不点也不填。")
            return true
        }
        val after = visualSnapshot(pkg)?.map { normOcr(it.text) } ?: emptyList()
        if (NavSafety.hasCredentialWords(after)) {
            notes.add("OCR 检测到已进入邮箱 / 身份验证页面，已立即停手（没有点击、没有输入）。")
            return true
        }
        notes.add("已点击「用于个人对账」，但 OCR 没识别到时间选择页（页面文案可能不同）：请自己继续完成后续；轻记已停手并等待新账单文件。")
        return false
    }

    // ------------------------------------------------ 自定义时间：结束=今天，开始=刚好往前推一年

    /** 只在「自定义时间」日期弹窗内成立：能看到标题、取消、确定（及开始日期标签或开始日期文字） */
    private fun isDateDialog(lines: List<ScreenOcr.Line>, W: Int, H: Int): Boolean {
        val norms = lines.map { normOcr(it.text) }
        val hasTitle = norms.any { it.contains("自定义时间") }
        val hasCancel = norms.any { it.contains("取消") }
        val hasOk = norms.any { it.contains("确定") }
        val hasStart = norms.any { it.contains("开始日期") } || parseBoxDate(lines, true, W, H) != null
        return hasTitle && hasCancel && hasOk && hasStart
    }

    /** 从开始 / 结束日期框里读出 OCR 文字（框内文字可能换行），解析成 LocalDate */
    private fun parseBoxDate(lines: List<ScreenOcr.Line>, startField: Boolean, W: Int, H: Int): LocalDate? {
        val xMax = if (startField) W * 0.44f else W.toFloat()
        val xMin = if (startField) 0f else W * 0.54f
        val boxLines = lines.filter { l ->
            val cx = l.rect.exactCenterX()
            val cy = l.rect.exactCenterY()
            cy in (H * 0.27f)..(H * 0.43f) && cx >= xMin && cx <= xMax
        }.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
        val joined = boxLines.joinToString("") { normOcr(it.text) }
        val m = Regex("(\\d{4})年(\\d{1,2})月(\\d{1,2})日?").find(joined) ?: return null
        return try {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        } catch (_: Throwable) {
            null
        }
    }

    /** 滚轮三列当前可见的 年 / 月 / 日 选项（只取弹窗滚轮区域 x/y 内的纯数字+年月日文字） */
    private fun wheelItems(lines: List<ScreenOcr.Line>, kind: String, W: Int, H: Int): List<Pair<Int, ScreenOcr.Line>> {
        val yMin = H * 0.42f
        val yMax = H * 0.80f
        return lines.mapNotNull { l ->
            val cx = l.rect.exactCenterX()
            val cy = l.rect.exactCenterY()
            if (cy !in yMin..yMax) return@mapNotNull null
            val t = ocrToken(l.text)
            val v: Int? = when (kind) {
                "year" -> if (cx < W * 0.36f) Regex("^(\\d{4})年$").find(t)?.groupValues?.get(1)?.toIntOrNull() else null
                "month" -> if (cx in W * 0.37f..W * 0.63f) Regex("^(\\d{1,2})月$").find(t)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..12 } else null
                "day" -> if (cx > W * 0.67f) Regex("^(\\d{1,2})日$").find(t)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..31 } else null
                else -> null
            }
            if (v == null) null else v to l
        }
    }

    /**
     * 把当前激活的日期滚轮（开始框或结束框）调到 target。
     * 只点 OCR 识别为「2025年 / 12月 / 24日」且位于滚轮区域的选项；每轮都重新确认日期弹窗存在。
     */
    private suspend fun setWheelDateTo(
        pkg: String,
        startField: Boolean,
        target: LocalDate,
        W: Int,
        H: Int,
    ): Boolean {
        var unchanged = 0
        var lastDate: LocalDate? = null
        for (iter in 0 until 34) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val lines = visualSnapshot(pkg)
            if (lines == null) {
                delay(320)
                continue
            }
            if (!isDateDialog(lines, W, H)) return false
            val cur = parseBoxDate(lines, startField, W, H)
            if (cur == null) {
                delay(320)
                continue
            }
            if (cur == target) return true
            if (cur == lastDate) unchanged++ else { unchanged = 0; lastDate = cur }
            if (unchanged >= 4) return false

            val kind: String
            val targetVal: Int
            val curVal: Int
            when {
                cur.year != target.year -> { kind = "year"; targetVal = target.year; curVal = cur.year }
                cur.monthValue != target.monthValue -> { kind = "month"; targetVal = target.monthValue; curVal = cur.monthValue }
                else -> { kind = "day"; targetVal = target.dayOfMonth; curVal = cur.dayOfMonth }
            }
            val items = wheelItems(lines, kind, W, H)
            if (items.isEmpty()) {
                delay(320)
                continue
            }
            val chosen = items.firstOrNull { it.first == targetVal } ?: run {
                val sorted = items.sortedBy { it.first }
                if (targetVal > curVal) {
                    sorted.lastOrNull { it.first > curVal } ?: sorted.last()
                } else {
                    sorted.firstOrNull { it.first < curVal } ?: sorted.first()
                }
            }
            val cx = chosen.second.rect.exactCenterX()
            val cy = chosen.second.rect.exactCenterY()
            if (cx !in 0f..W.toFloat() || cy !in 0f..H.toFloat()) return false
            if (!tapAndWait(cx, cy)) {
                delay(320)
                continue
            }
            val label = when (kind) {
                "year" -> "${chosen.first}年"
                "month" -> "${chosen.first}月"
                else -> "${chosen.first}日"
            }
            addAction("OCR 日期滚轮：点「$label」（${if (startField) "开始日期" else "结束日期"}）")
            delay(420)
        }
        return false
    }

    /**
     * 在「下载账单流水」页自动点「自定义时间」，把开始设为今天往前一年、结束设为今天，再点弹窗「确定」。
     * 不点「下一步」，不碰邮箱 / 密码 / 验证码；每次运行都会按当天日期重新计算。
     */
    private suspend fun selectOneYearRangeVisual(pkg: String, notes: ArrayList<String>): Boolean {
        val today = LocalDate.now()
        val start = today.minusYears(1)
        val W = screenBounds().width()
        val H = screenBounds().height()

        val pageLines = visualSnapshotWait(pkg)
        if (pageLines == null) {
            notes.add("OCR 没读到下载账单页（截图暂时失败）：已停手，请自己选择时间并继续。")
            return false
        }
        val pageNorms = pageLines.map { normOcr(it.text) }
        if (NavSafety.hasCredentialWords(pageNorms)) {
            navRefusedForSafety = true
            navSafetyReason = "OCR 检测到身份验证 / 邮箱 / 密码页面"
            notes.add("OCR 检测到身份验证 / 邮箱 / 密码页面，已立即停手（没有点击、没有输入）。")
            return false
        }
        if (pageNorms.none { it.contains("自定义时间") } || pageNorms.none { it.contains("下一步") }) {
            notes.add("OCR 已到下载账单页但没看到「自定义时间 / 下一步」（微信页面可能改版）：请自己选择时间并继续；轻记已停手。")
            return false
        }
        val custom = pageLines.filter { ocrToken(it.text) == "自定义时间" }
            .minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() } ?: return false
        val cx = custom.rect.exactCenterX()
        val cy = custom.rect.exactCenterY()
        if (cx !in 0f..W.toFloat() || cy !in 0f..H.toFloat()) return false
        if (!tapAndWait(cx, cy)) return false
        addAction("OCR 点击「自定义时间」：准备把结束设为今天 $today，开始设为去年今天 $start（正好一年）")
        delay(450)

        var dialogReady = false
        val waitEnd = SystemClock.uptimeMillis() + 6000
        while (SystemClock.uptimeMillis() < waitEnd) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val l = visualSnapshot(pkg)
            if (l != null && isDateDialog(l, W, H)) { dialogReady = true; break }
            delay(320)
        }
        if (!dialogReady) {
            notes.add("OCR 点了「自定义时间」但没等到日期弹窗：已停手，请自己设置开始/结束日期。")
            return false
        }

        // 先点开始日期框，确保滚轮操作的是「开始日期」
        if (!tapAndWait(W * 0.25f, H * 0.35f)) return false
        delay(420)
        if (!setWheelDateTo(pkg, startField = true, target = start, W = W, H = H)) {
            notes.add("轻记自动设置开始日期 $start 没成功（日期选择器可能改版），已停手，请自己手动选择后继续。")
            return false
        }
        addAction("OCR 已把开始日期设为 $start（去年今天）")

        val beforeEnd = visualSnapshotWait(pkg)
        if (beforeEnd == null || !isDateDialog(beforeEnd, W, H)) {
            notes.add("日期弹窗意外关闭：已停手，请自己确认账单时间。")
            return false
        }
        if (!tapAndWait(W * 0.75f, H * 0.35f)) return false
        addAction("OCR 点击「结束日期」日期框")
        delay(520)
        if (!setWheelDateTo(pkg, startField = false, target = today, W = W, H = H)) {
            notes.add("轻记自动设置结束日期 $today 没成功（日期选择器可能改版），已停手，请自己手动选择今天后继续。")
            return false
        }
        addAction("OCR 已把结束日期设为 $today（今天）")

        val finalLines = visualSnapshotWait(pkg)
        if (finalLines == null || !isDateDialog(finalLines, W, H)) {
            notes.add("日期弹窗意外关闭：已停手，请自己确认账单时间。")
            return false
        }
        val parsedStart = parseBoxDate(finalLines, true, W, H)
        val parsedEnd = parseBoxDate(finalLines, false, W, H)
        if (parsedStart != start || parsedEnd != today) {
            notes.add("OCR 复核日期不一致（识别到开始 $parsedStart / 结束 $parsedEnd），未点确定；请自己手动确认。")
            return false
        }
        val okLine = finalLines.filter { ocrToken(it.text) == "确定" }
            .minByOrNull { it.rect.width().toLong() * it.rect.height().toLong() } ?: return false
        val okX = okLine.rect.exactCenterX()
        val okY = okLine.rect.exactCenterY()
        if (!tapAndWait(okX, okY)) return false
        addAction("OCR 点击日期弹窗「确定」：账单时间 = $start 至 $today（刚好一年）")
        delay(500)

        val backEnd = SystemClock.uptimeMillis() + 5200
        var sawDateBack = false
        while (SystemClock.uptimeMillis() < backEnd) {
            if (stopRequested || !currentCoroutineContext().isActive) return false
            val l = visualSnapshot(pkg)
            if (l != null) {
                val norms = l.map { normOcr(it.text) }
                val joined = norms.joinToString("")
                // OCR 常把「下一步」识别成「下ー步 / 下—步」：把横线类字符统一成一再匹配
                val nextOk = norms.any { it.replace('ー', '一').replace('—', '一').replace('–', '一').contains("下一步") }
                val startOk = joined.contains("${start.year}年${start.monthValue}月${start.dayOfMonth}日") || joined.contains("${start.year}年${start.monthValue}月${start.dayOfMonth}至")
                val endOk = joined.contains("${today.year}年${today.monthValue}月${today.dayOfMonth}日")
                if (!isDateDialog(l, W, H) && ((startOk && endOk) || (nextOk && norms.any { it.contains("自定义时间") }))) {
                    sawDateBack = true
                    break
                }
            }
            delay(320)
        }
        if (sawDateBack) {
            notes.add("已自动把账单时间设为「自定义时间」：开始 $start（去年今天）→ 结束 $today（今天），正好一年。请你自己点「下一步」并完成身份验证/下载；轻记不点下一步、不填邮箱/密码、不输入验证码。")
            return true
        }
        notes.add("已点日期弹窗「确定」，但没识别到返回下载账单页：请自己确认日期为 $start 至 $today 后继续。")
        return false
    }

    private suspend fun runWechatVisualFlow(
        target: ScanTarget,
        treeUri: Uri?,
        baseline: Set<String>,
        cats: List<Category>,
        repo: LedgerRepository,
        notes: ArrayList<String>,
    ): String {
        val pkg = target.pkg
        _state.value = _state.value.copy(stage = "检测到微信屏蔽无障碍节点 → 使用本机离线文字识别导航（不保存、不上传截图）")
        postScanNotification("轻记使用本机离线文字识别微信页面（不保存、不上传截图）")
        if (!ensureWechatHomeVisual(pkg, notes)) {
            notes.add("OCR 没有识别到微信首页（底部「微信 / 通讯录 / 发现 / 我」），已安全停止，没有乱点。请先手动回到微信首页再重试。")
            return finishNavigation(target, false, treeUri, baseline, cats, repo, notes, landed = false)
        }
        addAction("OCR 已识别微信首页，开始白名单导航（我 → 服务 → 钱包 → 账单 → 更多 → 下载账单）")
        val landed = navigateWechatBillPageVisual(pkg, notes)
        if (stopRequested) return "已手动停止"
        if (!landed) {
            return finishNavigation(target, false, treeUri, baseline, cats, repo, notes, landed = false)
        }
        val purposeOk = selectPersonalPurposeVisual(pkg, notes)
        if (stopRequested) return "已手动停止"
        val rangeOk = if (purposeOk) {
            _state.value = _state.value.copy(stage = "OCR：正在选「自定义时间」：结束=今天，开始=去年今天（一年）…")
            postScanNotification("OCR：正在把账单时间设为近一年（结束=今天，开始=去年今天）…")
            selectOneYearRangeVisual(pkg, notes)
        } else false
        if (stopRequested) return "已手动停止"
        addAction(
            when {
                rangeOk -> "OCR 已把账单时间设为近一年（开始=去年今天，结束=今天），停止自动点击；请自己点「下一步」完成身份验证/下载"
                purposeOk -> "OCR 已到用途页，但没能自动设好近一年日期；已停手，请自己设置时间并继续"
                else -> "OCR 已停止自动点击（不乱点其他内容），继续等待新账单文件"
            }
        )
        return finishNavigation(target, false, treeUri, baseline, cats, repo, notes, landed = true)
    }

    /** 微信 / 内置演练：我(底部 Tab) → 服务 → 钱包 → 账单 → 右上角「更多」→ 下载账单（旧「常见问题」路径兜底） */
    private suspend fun navigateWechatBillPage(pkg: String, target: ScanTarget, mock: Boolean, notes: ArrayList<String>): Boolean {
        val prefix = if (mock) "演练：" else ""
        for (step in WECHAT_STEPS) {
            if (stopRequested) return false
            val stage = "${prefix}正在点「${step.label}」…"
            _state.value = _state.value.copy(stage = stage)
            postScanNotification(stage)
            val ok = clickNavVerified(
                pkg, step.label, labels = listOf(step.label), isTab = step.isTab,
                expectAnchors = step.anchors, waitMs = if (mock) 3200 else 3800, attempts = 20, allowScroll = true,
            )
            if (!ok) {
                if (navRefusedForSafety) {
                    notes.add("安全拦截：${navSafetyReason.ifBlank { "待点击的按钮附近出现敏感词" }}，已立即停止继续导航（没有乱点其他内容）。")
                } else {
                    notes.add("在${target.label}里没找到 / 没点动「${step.label}」（或页面没有变化），已停在当前页；请自己继续点到下载账单页，轻记会继续等待新账单文件。")
                }
                addAction("没找到 / 没点动「${step.label}」，停止继续导航（不乱点其他文字）")
                return false
            }
            addAction("点击「${step.label}」（已校验页面变化）")
            awaitUiSettled(pkg, 240, 900)
        }

        val stageMenu = "${prefix}已到账单页，正在点右上角「更多」…"
        _state.value = _state.value.copy(stage = stageMenu)
        postScanNotification(stageMenu)
        var entered = false

        val moreOk = clickNavVerified(
            pkg, "更多", labels = NavSafety.MORE_LABELS, isMore = true,
            expectAnchors = WECHAT_MENU_ANCHORS, waitMs = 2600, attempts = 16,
        )
        if (moreOk) {
            addAction("点击账单页右上角「更多」（已校验菜单弹出，跨窗口识别）")
            if (clickNavVerified(pkg, "下载账单", labels = listOf("下载账单"), expectAnchors = WECHAT_PURPOSE_ANCHORS, waitMs = 3600, attempts = 20)) {
                addAction("点击菜单里的「下载账单」（已校验进入用途页）")
                entered = true
            } else if (navRefusedForSafety) {
                notes.add("安全拦截：${navSafetyReason}；已停在当前页，请自己完成下载。")
                return false
            }
        } else if (navRefusedForSafety) {
            notes.add("安全拦截：${navSafetyReason}；请自己完成下载。")
            return false
        }

        if (!entered) {
            val roots = safeRoots(pkg)
            if (NavSafety.hasCredentialWords(collectWindowTexts(roots)) || treeHasEditable(roots)) return true
            addAction("右上角「更多」路径没走通，尝试旧入口「常见问题」（兜底）")
            val faqOk = clickNavVerified(pkg, "常见问题", labels = listOf("常见问题"), expectAnchors = listOf("下载账单"), waitMs = 2400, attempts = 10, allowScroll = true)
            if (faqOk) {
                addAction("点击「常见问题」（已校验页面变化）")
                if (clickNavVerified(pkg, "下载账单", labels = listOf("下载账单"), expectAnchors = WECHAT_PURPOSE_ANCHORS, waitMs = 3600, attempts = 20)) {
                    addAction("点击「下载账单」（已校验进入用途页）")
                    entered = true
                }
            }
        }

        if (!entered) {
            if (navRefusedForSafety) notes.add("安全拦截：${navSafetyReason}；已停手，请自己完成下载。")
            else notes.add("没能自动进入账单下载页（微信版本可能不同）：请自己点账单页右上角「… → 下载账单」；轻记已停手并在当前页等待新账单文件。")
            return false
        }
        return true
    }

    /** 支付宝：优先用官方「开具交易流水证明」小程序入口直达用途页，失败再走 我的→账单→更多 */
    private suspend fun openAlipayStatementPortal(): Boolean {
        return try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("alipays://platformapi/startapp?appId=68687823&url=%2Fwww%2Findex.html&startMultApp=YES&appClearTop=false"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            startActivity(intent)
            delay(1400)
            waitForAnchors("com.eg.android.AlipayGphone", ALIPAY_PURPOSE_ANCHORS, timeoutMs = 3600)
        } catch (_: Throwable) {
            false
        }
    }

    /** 支付宝：官方流水证明入口 → 用途页（备用：我的(底部 Tab) → 账单 → 右上角「更多」→ 开具交易流水证明） */
    private suspend fun navigateAlipayBillPage(pkg: String, target: ScanTarget, notes: ArrayList<String>): Boolean {
        if (stopRequested) return false
        if (openAlipayStatementPortal()) {
            addAction("通过支付宝官方「开具交易流水证明」入口直达用途页")
            return true
        }
        val sMe = "正在点「我的」…"
        _state.value = _state.value.copy(stage = sMe)
        postScanNotification(sMe)
        val meOk = clickNavVerified(pkg, "我的", labels = listOf("我的"), isTab = true, expectAnchors = listOf("账单", "总资产", "余额"), waitMs = 3800, attempts = 20)
        if (!meOk) {
            if (navRefusedForSafety) notes.add("安全拦截：${navSafetyReason}，已停止继续导航（没有乱点其他内容）。")
            else notes.add("在支付宝里没找到 / 没点动底部「我的」（或页面没有变化），已停在当前页；请自己点到「我的 → 账单」，轻记会继续等待新账单文件。")
            addAction("没找到 / 没点动「我的」，停止继续导航")
            return false
        }
        addAction("点击「我的」（已校验页面变化）")
        awaitUiSettled(pkg, 240, 900)

        val sBill = "正在点「账单」…"
        _state.value = _state.value.copy(stage = sBill)
        postScanNotification(sBill)
        val billOk = clickNavVerified(pkg, "账单", labels = listOf("账单"), expectAnchors = ALIPAY_BILL_HUB_ANCHORS, waitMs = 3800, attempts = 20, allowScroll = true)
        if (!billOk) {
            if (navRefusedForSafety) notes.add("安全拦截：${navSafetyReason}，已停止继续导航。")
            else notes.add("没找到 / 没点动支付宝「账单」（或页面没有变化），已停在当前页；请自己继续点到账单页，轻记会继续等待新账单文件。")
            addAction("没找到 / 没点动「账单」，停止继续导航")
            return false
        }
        addAction("点击「账单」（已校验页面变化）")
        awaitUiSettled(pkg, 240, 900)

        val sMenu = "已到账单页，正在点右上角「更多」…"
        _state.value = _state.value.copy(stage = sMenu)
        postScanNotification(sMenu)
        val moreOk = clickNavVerified(pkg, "更多", labels = NavSafety.MORE_LABELS, isMore = true, expectAnchors = ALIPAY_MENU_ANCHORS, waitMs = 2600, attempts = 16)
        if (!moreOk) {
            if (navRefusedForSafety) notes.add("安全拦截：${navSafetyReason}，已停手，请自己完成下载。")
            else notes.add("没找到账单页右上角「更多 / ···」（版本可能不同）：请自己点右上角「… → 开具交易流水证明」；轻记已停手并继续等待新账单文件。")
            addAction("没点开账单页右上角「更多」，停止继续导航")
            return false
        }
        addAction("点击账单页右上角「更多」（已校验菜单弹出，跨窗口识别）")

        val optOk = clickNavVerified(pkg, "开具交易流水证明", labels = listOf("开具交易流水证明", "交易流水证明"), expectAnchors = ALIPAY_PURPOSE_ANCHORS, waitMs = 3800, attempts = 20)
        if (!optOk) {
            if (navRefusedForSafety) notes.add("安全拦截：${navSafetyReason}，已停手，请自己完成下载。")
            else notes.add("没点上「开具交易流水证明」（菜单版本可能不同）：请自己点一下继续；轻记已停手并继续等待新账单文件。")
            addAction("没点上「开具交易流水证明」，停止继续导航")
            return false
        }
        addAction("点击「开具交易流水证明」（已校验进入用途页）")
        return true
    }

    /** 用途页只点「用于个人对账」；支付宝只选中卡片不点「申请」，微信进入时间页前停手 */
    private suspend fun selectPersonalPurpose(pkg: String, target: ScanTarget, mock: Boolean, notes: ArrayList<String>): Boolean {
        if (stopRequested) return false
        val prefix = if (mock) "演练：" else ""
        val roots = safeRoots(pkg)
        val texts = collectWindowTexts(roots)
        if (NavSafety.hasCredentialWords(texts) || treeHasEditable(roots)) {
            notes.add("检测到身份验证 / 邮箱 / 支付密码页面，已立即停手（没有点击、没有输入）。")
            addAction("检测到身份验证 / 输入框页面，停止自动点击")
            return false
        }
        if (texts.none { it.contains("用于个人对账") }) {
            notes.add("已进入账单下载相关页面，但没有看到「用于个人对账」：请自己继续完成下载（轻记已停手）。")
            return false
        }
        val isAlipay = target.source == "alipay"
        val stage = if (isAlipay) "${prefix}正在选中「用于个人对账」用途卡片…"
        else "${prefix}正在点「用于个人对账」（只点这一个，不点其他按钮）…"
        _state.value = _state.value.copy(stage = stage)
        postScanNotification(stage)

        val ok = clickNavVerified(
            pkg, "用于个人对账", labels = listOf("用于个人对账"),
            expectAnchors = if (isAlipay) null else WECHAT_AFTER_PURPOSE_ANCHORS,
            waitMs = if (isAlipay) 600 else 3400, attempts = if (isAlipay) 10 else 18,
        )
        if (ok) {
            if (isAlipay) {
                addAction("点击「用于个人对账」用途卡片")
                awaitUiSettled(pkg, 260, 1200)
                val step = advanceAlipayPersonalStatement(pkg, notes)
                return step
            }
            addAction("点击「用于个人对账」（已校验进入时间选择页）")
            if (!mock) {
                notes.add("已点「用于个人对账」并到达时间选择页：请自己选择账单时间、填邮箱并完成身份验证（「下一步」、邮箱、密码轻记都不点也不填）。")
            }
            return true
        }

        // 点击后页面已经跳走，但锚点识别没命中（例如微信版本文案不同）：再看一眼当前页
        val afterRoots = safeRoots(pkg)
        val after = collectWindowTexts(afterRoots)
        if (isAlipay) {
            notes.add("已到支付宝用途页但没点上「用于个人对账」：请自己点一下卡片，再点「申请」完成后续；轻记不会点「申请」、不会输入密码 / 邮箱。")
            return false
        }
        if (NavSafety.hasCredentialWords(after) || treeHasEditable(afterRoots)) {
            notes.add("已进入邮箱 / 身份验证页面，已立即停手（没有点击、没有输入）。")
            addAction("检测到身份验证 / 输入框页面，停止自动点击")
            return true
        }
        if (WECHAT_AFTER_PURPOSE_ANCHORS.any { a -> after.any { it.contains(a) } }) {
            addAction("点击「用于个人对账」（页面已变化）")
            if (!mock) notes.add("已点「用于个人对账」并到达时间选择页：请自己选择账单时间、填邮箱并完成身份验证（「下一步」、邮箱、密码轻记都不点也不填）。")
            return true
        }
        if (navRefusedForSafety) {
            notes.add("安全拦截：${navSafetyReason}。已停在用途页，请自己点「用于个人对账」并完成后续。")
        } else {
            notes.add("没点上「用于个人对账」（按钮位置或文案可能不同）：请自己点一下并完成后续；轻记已停手，等待新账单文件仍然有效。")
        }
        return false
    }

    /**
     * v1.18：支付宝「用于个人对账」之后继续走自己的流水证明申请：
     * 点「申请」→ 交易流水范围页（选自定义时间，见后续实现）；遇到密码 / 邮箱 / 输入框 / 身份验证立即停手。
     */
    private suspend fun advanceAlipayPersonalStatement(pkg: String, notes: ArrayList<String>): Boolean {
        if (stopRequested) return false
        val stage = "支付宝：正在点「申请」进入交易流水范围页…"
        _state.value = _state.value.copy(stage = stage)
        postScanNotification(stage)
        val applyOk = clickNavVerified(
            pkg, "申请", labels = listOf("申请"),
            expectAnchors = ALIPAY_RANGE_ANCHORS, waitMs = 4200, attempts = 18,
            alipayStatement = true, pageMustContain = listOf("用于个人对账"),
        )
        if (!applyOk) {
            if (navRefusedForSafety) notes.add("安全拦截：${navSafetyReason}，已停手（没有输入密码 / 邮箱）。")
            else notes.add("没点上支付宝「申请」（或页面没有变化）：请自己点底部「申请」继续；轻记已停手并继续等待新账单文件。")
            addAction("没点上「申请」，停止自动点击")
            return false
        }
        addAction("点击「申请」（已校验进入交易流水范围页）")
        awaitUiSettled(pkg, 260, 1300)
        val roots = safeRoots(pkg)
        val texts = collectWindowTexts(roots)
        if (NavSafety.hasCredentialWords(texts) || treeHasEditable(roots)) {
            notes.add("已点「申请」后遇到密码 / 邮箱 / 输入框页，已立即停手（没有输入任何内容）。")
            return true
        }
        val rangeOk = configureAlipayYearRange(pkg, notes)
        if (stopRequested) return true
        if (rangeOk) {
            notes.add("已把支付宝交易流水范围设为「自定义」近一年（结束=今天，开始=去年今天）；请自己填邮箱并完成身份验证后提交，账单会发到邮箱，下载附件后轻记会自动识别并合并。轻记不输入邮箱、密码、验证码，也不点最终提交。")
        } else {
            notes.add("已进入支付宝「交易流水范围」页但没能自动设好时间：请自己选择近一年（结束=今天，开始=去年今天）、填邮箱并完成身份验证后提交；轻记已停手并继续等待新账单文件。")
        }
        return true
    }

    /**
     * 支付宝交易流水范围页：保证「全部交易」→ 点「自定义」→ 尽量把开始设为去年今天、结束设为今天。
     * 只操作时间范围相关控件；遇到邮箱 / 密码 / 输入框 / 身份验证立即停手，绝不点最终发送或输入邮箱。
     */
    private suspend fun configureAlipayYearRange(pkg: String, notes: ArrayList<String>): Boolean {
        val today = LocalDate.now()
        val start = today.minusYears(1)
        val before = collectWindowTexts(safeRoots(pkg))
        if (before.none { it.contains("交易流水范围") || it.contains("时间范围") || it.contains("自定义") }) {
            notes.add("没看到支付宝「交易流水范围」页：请自己选择时间（开始=去年今天 $start，结束=今天 $today）。")
            return false
        }
        if (before.any { it.contains("全部交易") }) {
            clickNavVerified(
                pkg, "全部交易", labels = listOf("全部交易"),
                expectAnchors = null, waitMs = 450, attempts = 5, alipayStatement = true,
            )
        }
        val stage = "支付宝：正在选择时间范围「自定义」…"
        _state.value = _state.value.copy(stage = stage)
        postScanNotification(stage)
        val customOk = clickNavVerified(
            pkg, "自定义", labels = listOf("自定义"),
            expectAnchors = null, waitMs = 700, attempts = 10, alipayStatement = true,
        )
        if (!customOk) {
            notes.add("没点上支付宝「自定义」时间范围：请自己选择 开始=$start、结束=$today。")
            return false
        }
        addAction("点击时间范围「自定义」")
        awaitUiSettled(pkg, 260, 1100)

        // 有些版本自定义页会直接给「近一年 / 最近一年」快捷项
        val after = collectWindowTexts(safeRoots(pkg))
        val quick = listOf("近一年", "最近一年", "过去一年").firstOrNull { q -> after.any { it.contains(q) } }
        if (quick != null) {
            val ok = clickNavVerified(
                pkg, quick, labels = listOf(quick),
                expectAnchors = null, waitMs = 600, attempts = 8, alipayStatement = true,
            )
            if (ok) {
                addAction("选择「$quick」（结束=今天，开始=去年今天）")
                awaitUiSettled(pkg, 260, 900)
                return true
            }
        }

        // 若自定义日期框是可编辑文本（部分版本是输入框），直接填入开始=去年今天、结束=今天
        val roots = safeRoots(pkg)
        val texts = collectWindowTexts(roots)
        if (NavSafety.hasCredentialWords(texts)) {
            notes.add("自定义日期页出现密码 / 邮箱 / 身份验证字样，已立即停手。")
            return false
        }
        val edits = ArrayList<AccessibilityNodeInfo>()
        collectEditableNodes(roots, edits)
        if (edits.isNotEmpty() && !treeHasEditableExceptDates(edits)) {
            val ordered = edits.sortedWith(compareBy({ nodeScreenTop(it) }, { nodeScreenLeft(it) }))
            if (ordered.size >= 2) {
                val a = ordered[0]
                val b = ordered[1]
                val fmtStart = dateFormatLike(a, start)
                val fmtEnd = dateFormatLike(b, today)
                val set1 = setNodeText(a, fmtStart)
                val set2 = setNodeText(b, fmtEnd)
                addAction("填写自定义日期：开始 $fmtStart，结束 $fmtEnd（成功=${set1 && set2}）")
                if (set1 && set2) {
                    clickNavVerified(
                        pkg, "确定", labels = listOf("确定"),
                        expectAnchors = null, waitMs = 500, attempts = 5, alipayStatement = true,
                    )
                    awaitUiSettled(pkg, 260, 900)
                    val shown = collectWindowTexts(safeRoots(pkg)).joinToString(" ")
                    val y1 = start.year.toString(); val y2 = today.year.toString()
                    if (shown.contains(y1) && shown.contains(y2)) {
                        addAction("已校验日期范围包含 $y1 与 $y2")
                        return true
                    }
                }
            }
        }

        // 日期滚轮 / 日历弹窗版本：不盲目乱点日期，交给用户确认起止日期（已帮忙切到自定义）
        notes.add("已切到支付宝「自定义」时间范围：请在当前日期选择页确认 开始=$start、结束=$today，然后自己点下一步填邮箱完成申请（轻记不输入邮箱 / 密码）。")
        return false
    }

    private fun nodeScreenTop(node: AccessibilityNodeInfo): Int {
        val r = Rect(); node.getBoundsInScreen(r); return r.top
    }

    private fun nodeScreenLeft(node: AccessibilityNodeInfo): Int {
        val r = Rect(); node.getBoundsInScreen(r); return r.left
    }

    private fun collectEditableNodes(nodes: List<AccessibilityNodeInfo>, out: MutableList<AccessibilityNodeInfo>) {
        for (n in nodes) collectEditableNodes(n, out)
    }

    private fun collectEditableNodes(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        val cls = node.className?.toString().orEmpty()
        if (node.isEditable || cls.contains("EditText")) out.add(node)
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Throwable) { null }
            if (child != null) collectEditableNodes(child, out)
        }
    }

    private fun treeHasEditableExceptDates(edits: List<AccessibilityNodeInfo>): Boolean =
        edits.any { n ->
            val hint = "${n.hintText ?: ""} ${n.text ?: ""}"
            !Regex("日期|时间|开始|结束|\\d{4}").containsMatchIn(hint)
        }

    private fun dateFormatLike(node: AccessibilityNodeInfo, date: LocalDate): String {
        val sample = "${node.text ?: ""} ${node.hintText ?: ""}"
        return when {
            sample.contains("年") -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
            sample.contains("/") -> "%04d/%02d/%02d".format(date.year, date.monthValue, date.dayOfMonth)
            sample.contains(".") -> "%04d.%02d.%02d".format(date.year, date.monthValue, date.dayOfMonth)
            else -> "%04d-%02d-%02d".format(date.year, date.monthValue, date.dayOfMonth)
        }
    }

    private fun setNodeText(node: AccessibilityNodeInfo, value: String): Boolean {
        return try {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Throwable) {
            false
        }
    }

    /** 到达账单/下载账单页之后：mock 等待演练文件；真实流程监听授权文件夹里的新账单文件并自动导入 */
    private suspend fun finishNavigation(
        target: ScanTarget,
        mock: Boolean,
        treeUri: Uri?,
        baseline: Set<String>,
        cats: List<Category>,
        repo: LedgerRepository,
        notes: ArrayList<String>,
        landed: Boolean = false,
    ): String {
        if (mock) {
            _state.value = _state.value.copy(stage = "演练：请点模拟页里的「模拟下载账单文件」")
            postScanNotification("演练：请点模拟页里的「模拟下载账单文件」")
            val end = SystemClock.uptimeMillis() + 60_000L
            while (SystemClock.uptimeMillis() < end) {
                if (stopRequested) return "已手动停止"
                val b = mockBillBytes
                if (b != null) {
                    Log.d("LightLedgerFlow", "picked mock bytes=${b.size}")
                    mockBillBytes = null
                    _state.value = _state.value.copy(stage = "正在解析演练账单并校验导入…")
                    val parsed = try {
                        withContext(Dispatchers.IO) { BillImporter.parse("轻记演练账单.csv", b, cats) }
                    } catch (e: Exception) {
                        Log.d("LightLedgerFlow", "mock parse error: ${e.message}")
                        return "演练账单解析失败：${e.message ?: e.javaClass.simpleName}。没有写入任何数据。"
                    }
                    Log.d("LightLedgerFlow", "mock parsed records=${parsed.records.size} skipped=${parsed.skipped} source=${parsed.source}")
                    if (parsed.records.isEmpty()) {
                        return "演练账单里没有识别到记录（跳过 ${parsed.skipped} 条）。"
                    }
                    val (pair, cleaned) = withContext(Dispatchers.IO) {
                        val p = repo.addRecordsBulk(parsed.records)
                        p to cleanupMockRecords()
                    }
                    val (ins, sk) = pair
                    _state.value = _state.value.copy(imported = ins, skipped = sk)
                    notes.add("演练导入：识别 ${parsed.records.size} 笔，试写入新增 $ins 笔，重复跳过 $sk 笔；校验后清理演练记录 $cleaned 笔")
                    val sb = StringBuilder("演练完成：已从模拟聊天页自动按返回回到首页，点「我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账」到达演练下载页，自动解析演练账单：可导入 ${parsed.records.size} 笔（跳过 ${parsed.skipped} 条），试写入新增 $ins 笔、重复跳过 $sk 笔，校验后已清理 $cleaned 笔演练记录，不会写入你的真实账本。")
                    if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
                    sb.append("\n下方操作记录可逐条核对：只有返回键和白名单导航，没有任何支付/密码/设置操作。")
                    return sb.toString()
                }
                delay(300)
            }
            return "演练等超时（60 秒内没点「模拟下载账单文件」），没有写入任何数据。"
        }

        // ---- 真实流程：同时监听已授权文件夹 +（已授权时）手机下载/文档目录里的新账单文件 ----
        val diskAccess = runCatching { BillAutoDiscovery.hasAccess(this) }.getOrDefault(false)
        if (treeUri == null && !diskAccess) {
            return "还没有开启自动识别下载账单：请回到轻记「我的 → 账单自动导入」里点「开启自动识别」，在系统设置里允许轻记读取下载目录（只扫账单文件），或先授权一个账单文件夹，再重试。\n当前已安全停在${target.label}页，没有做其他操作。"
        }
        val diskBase = baseline.asSequence().filter { it.startsWith("disk:") }.map { it.removePrefix("disk:") }.toSet()
        val started = SystemClock.uptimeMillis()
        var lastStageAt = 0L
        var pendingSig: String? = null

        val rangeHint = if (notes.any { it.contains("自定义时间") && it.contains("去年今天") }) {
            "；账单时间已设为近一年（结束=今天，开始=去年今天），请自己点「下一步」并完成身份验证/下载"
        } else ""
        val watchHint = if (diskAccess) "下载到手机「下载」里的账单会自动识别并导入，不用手动移动" else "解压后的 csv/xlsx/zip 放进已授权文件夹即可自动导入"
        _state.value = _state.value.copy(
            stage = if (landed) "等待新账单文件… 请完成下载/身份验证$rangeHint；$watchHint" else "等待新账单文件…"
        )
        while (SystemClock.uptimeMillis() - started < WATCH_TIMEOUT_MS) {
            if (stopRequested) return "已手动停止（没有做任何多余操作）"
            val now = SystemClock.uptimeMillis()
            if (now - lastStageAt > 4000) {
                lastStageAt = now
                val remain = ((WATCH_TIMEOUT_MS - (now - started)) / 60000L).coerceAtLeast(0)
                val s = "等待新账单文件…（剩余约 $remain 分钟）请在${target.label}完成下载/身份验证$rangeHint；$watchHint"
                _state.value = _state.value.copy(stage = s)
                postScanNotification(s)
            }
            val fresh = ArrayList<WatchedBill>()
            if (treeUri != null) {
                val safCandidates = withContext(Dispatchers.IO) {
                    runCatching { BillScanner.listCandidates(this@AutoBillAccessibilityService, treeUri) }.getOrDefault(emptyList())
                }
                for (c in safCandidates) {
                    val s = "saf:${sigOf(c)}"
                    // v1.22：与下载目录统一，不再要求修改时间必须晚于流程开始（解压保留旧时间戳也能识别）
                    if (s !in baseline) {
                        fresh.add(WatchedBill("saf", c.name, c.lastModified, s, docUri = c.docUri))
                    }
                }
            }
            if (diskAccess) {
                val diskCandidates = withContext(Dispatchers.IO) {
                    runCatching { BillAutoDiscovery.listNew(flowStartWall, diskBase) }.getOrDefault(emptyList())
                }
                for (d in diskCandidates) {
                    val s = "disk:${d.sig}"
                    if (s !in baseline) {
                        fresh.add(WatchedBill("disk", d.name, d.lastModified, s, file = d.file))
                    }
                }
            }
            if (fresh.isEmpty()) {
                pendingSig = null
                delay(1500)
                continue
            }
            val cand = fresh.maxByOrNull { it.lastModified } ?: continue
            val sig = cand.sig
            if (pendingSig != sig) {
                // 第一次看到它：等 1.6 秒确认文件写完了（大小/时间不再变）再读
                pendingSig = sig
                delay(1600)
                continue
            }
            // 稳定了 → 在 IO 线程读取、解析、加密入库，主线程绝不干重活
            _state.value = _state.value.copy(stage = "发现新文件「${cand.name}」，正在解析并导入…")
            postScanNotification("发现新文件「${cand.name}」，正在解析并导入…")
            val bytes = withContext(Dispatchers.IO) {
                if (cand.origin == "disk") cand.file?.let { BillAutoDiscovery.readBytes(it) }
                else cand.docUri?.let { BillScanner.readBytes(this@AutoBillAccessibilityService, it) }
            }
            if (bytes == null || bytes.isEmpty()) {
                notes.add("新文件「${cand.name}」暂时读不到内容，稍后自动重试")
                delay(1500)
                pendingSig = null
                continue
            }
            val parsed = try {
                withContext(Dispatchers.IO) {
                    BillImporter.parse(cand.name, bytes, repo.categories.value.ifEmpty { cats })
                }
            } catch (e: Exception) {
                val msg = "发现账单文件「${cand.name}」但无法导入：${e.message ?: e.javaClass.simpleName}。如果是带密码的压缩包，请先解压出 csv/xlsx；旧版 xls 请在 Excel/WPS 里另存为 xlsx。"
                addAction("文件「${cand.name}」解析失败，已安全跳过")
                return msg
            }
            if (parsed.records.isEmpty()) {
                return "发现账单文件「${cand.name}」但没有识别到收支记录（跳过 ${parsed.skipped} 条）。若文件经过修改或不是微信/支付宝/京东账单导出文件，请到「我的 → 导入设置与安全规则」查看支持的格式。"
            }
            var archivedNote: String? = null
            var mergeSummary = MergeSummary()
            val (ins, sk) = withContext(Dispatchers.IO) {
                val counts = repo.addRecordsBulk(parsed.records)
                archivedNote = if (cand.origin == "disk") {
                    runCatching {
                        BillAutoDiscovery.archive(this@AutoBillAccessibilityService, treeUri, cand.file, cand.name, bytes)
                    }.getOrNull()
                } else null
                // v1.18：自动把下载目录 / 轻记账单 / 已授权文件夹里的旧账单一并合并成一份，删除旧文件腾出空间
                if (diskAccess || treeUri != null) {
                    mergeSummary = runCatching {
                        val (sum, recs) = if (treeUri != null) {
                            BillVault.consolidate(
                                this@AutoBillAccessibilityService, treeUri,
                                repo.categories.value.ifEmpty { cats }, deleteSources = true,
                                includeDisk = false, safRootOnly = cand.origin == "disk",
                            )
                        } else {
                            BillVault.consolidate(
                                this@AutoBillAccessibilityService, null,
                                repo.categories.value.ifEmpty { cats }, deleteSources = true,
                                includeDisk = true, diskScope = BillAutoDiscovery.archiveDir(),
                            )
                        }
                        if (recs.isNotEmpty()) repo.addRecordsBulk(recs)
                        sum
                    }.getOrDefault(MergeSummary())
                }
                counts
            }
            _state.value = _state.value.copy(imported = ins, skipped = sk)
            val source = parsed.label
            val from = if (cand.origin == "disk") "手机下载目录" else "已授权文件夹"
            val sb = StringBuilder("已自动导入：从${from}发现「${cand.name}」（$source），可导入 ${parsed.records.size} 笔（跳过 ${parsed.skipped} 条），新增 $ins 笔，重复跳过 $sk 笔，已自动分类去重。")
            if (!archivedNote.isNullOrBlank()) sb.append("\n· $archivedNote")
            if (mergeSummary.mergedWritten && mergeSummary.filesMerged > 0) {
                sb.append("\n· 已自动合并去重：${mergeSummary.filesMerged} 份账单 → 轻记合并账单.csv（去重后 ${mergeSummary.mergedRecords} 笔），删除旧账单 ${mergeSummary.deletedFiles} 个，释放 ${humanBytes(mergeSummary.freedBytes)}；只保留这一份合并账单。")
                if (mergeSummary.keptFiles.isNotEmpty()) {
                    sb.append("\n· 保留未合并文件：${mergeSummary.keptFiles.take(4).joinToString("、")}（无法识别或没有删除权限）")
                }
            } else if ((diskAccess || treeUri != null) && !mergeSummary.mergedWritten) {
                sb.append("\n· 新旧账单合并写入失败，原账单已保留；可到「我的 → 账单自动导入」点「自动导入并合并账单」重试。")
            }
            if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
            sb.append("\n回到「明细」就能看到新记的账。")
            return sb.toString()
        }
        return "本次等待已到 30 分钟上限，自动结束（没有再做任何点击）。之后轻记的常驻自动检测会继续识别下载目录里的新账单；也可以重新点「微信 / 支付宝：下载并导入账单」。"
    }

    private var launchPulseView: View? = null

    /**
     * v1.36：HyperOS 会拦截后台进程通过 startActivity 拉起另一个 App（日志 Abort background activity starts）。
     * 无障碍浮层（TYPE_ACCESSIBILITY_OVERLAY）属于轻记自己的可见窗口，短暂挂一个 4×4 透明浮层再 startActivity，
     * 满足系统「应用有可见窗口」的后台启动豁免；拉起到目标 App 后立刻移除，不影响界面、不申请额外权限。
     */
    private fun showLaunchPulseOverlay() {
        if (launchPulseView != null) return
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val v = View(this)
            val lp = WindowManager.LayoutParams().apply {
                type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                format = PixelFormat.TRANSPARENT
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                gravity = Gravity.TOP or Gravity.START
                width = 4
                height = 4
                x = 0
                y = 0
                alpha = 0.01f
            }
            wm.addView(v, lp)
            launchPulseView = v
        } catch (_: Throwable) {
            launchPulseView = null
        }
    }

    private fun hideLaunchPulseOverlay() {
        val v = launchPulseView ?: return
        launchPulseView = null
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v)
        } catch (_: Throwable) {
        }
    }

    /** 把目标 App 调到前台；prelaunch 时说明界面刚拉起过它，只需确认是否在前台 + 必要时再拉一次 */
    private suspend fun bringPkgToFront(pkg: String, prelaunch: Boolean): Boolean {
        // v1.36：目标 App 已在前台（含无无障碍节点的微信账单 WebView）时不再重复拉起任务
        if (pkg != packageName && isPkgForeground(pkg)) {
            addAction("${pkg.substringAfterLast('.')} 已在前台")
            return true
        }
        if (prelaunch) {
            if (pkg == packageName) {
                // 演练页和轻记主界面同包名：不能只看包名，要等「模拟演练页」这段横幅文字出现才算真的切到演练页
                val end = SystemClock.uptimeMillis() + 4500
                while (SystemClock.uptimeMillis() < end) {
                    if (!currentCoroutineContext().isActive) return false
                    val onMock = safeRoots(pkg).any { r -> collectTexts(r, limit = 60).any { it.contains("模拟演练页") } }
                    if (onMock) {
                        addAction("检测到演练页已在前台")
                        return true
                    }
                    delay(150)
                }
            } else if (waitForPackage(pkg, 4000)) {
                addAction("检测到底层目标 App 已在前台")
                return true
            }
            delay(500)
        }
        val ctx = this
        try {
            val intent = if (pkg == packageName) Intent().setClassName(pkg, MOCK_ACTIVITY)
            else packageManager.getLaunchIntentForPackage(pkg)
            if (intent == null) return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            showLaunchPulseOverlay()
            // 等浮层真正 attach 到 WindowManager，系统才把轻记当作「有可见窗口」放行后台启动
            delay(160)
            ctx.startActivity(intent)
                addAction("已启动 ${pkg.substringAfterLast('.')}")
        } catch (e: Throwable) {
            addAction("启动失败：${e.javaClass.simpleName}")
            hideLaunchPulseOverlay()
            return false
        }
        val ok = waitForPackage(pkg, 9000)
        hideLaunchPulseOverlay()
        return ok
    }

    /**
     * 判断是不是微信/支付宝的「首页」：底部 22% 区域里同时出现底部标签文字。
     * 若停在聊天页/子页面：只用系统返回键回退，最多 5 次；绝不点页面里的文字、头像、输入框。
     */
    private suspend fun ensureMainPage(t: ScanTarget): Boolean {
        val pkg = t.pkg
        for (attempt in 0..5) {
            if (!currentCoroutineContext().isActive) return false
            val roots = safeRoots(pkg)
            Log.d("LightLedgerFlow", "ensureMainPage ${t.label} attempt=$attempt roots=${roots.size} children=${roots.map { it.childCount }}")
            if (roots.any { isMainPage(it, t) }) return true
            if (attempt == 5) break
            val stage = if (t.isMock) "演练：检测到停在聊天页/子页面，按返回回到首页（第 ${attempt + 1} 次）…"
            else "检测到${t.label}不在首页（可能停在聊天页），按返回回到首页（第 ${attempt + 1} 次）…"
            _state.value = _state.value.copy(stage = stage)
            postScanNotification(stage)
            addAction("${t.label}不在首页 → 按系统返回键（第 ${attempt + 1} 次，只按返回不乱点）")
            performGlobalAction(GLOBAL_ACTION_BACK)
            awaitUiSettled(pkg, 320, 1600)
        }
        return safeRoots(pkg).any { isMainPage(it, t) }
    }

    private fun isMainPage(root: AccessibilityNodeInfo, t: ScanTarget): Boolean {
        val screenH = screenBounds().height()
        val bottomTexts = HashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val n = queue.removeFirst()
            visited++
            try {
                if (n.isVisibleToUser) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    if (r.centerY() >= screenH * 0.76f) {
                        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { bottomTexts.add(it) }
                        n.contentDescription?.toString()?.trim()?.let { d ->
                            d.split('，', ',').forEach { part -> part.trim().takeIf { it.isNotEmpty() }?.let { bottomTexts.add(it) } }
                        }
                    }
                }
                for (i in 0 until n.childCount) {
                    val c = try {
                        n.getChild(i)
                    } catch (_: Exception) {
                        null
                    }
                    if (c != null) queue.add(c)
                }
            } catch (_: Exception) {
            }
        }
        if (bottomTexts.isEmpty()) {
            Log.d("LightLedgerFlow", "isMainPage ${t.label}: no bottom texts (visited=$visited)")
            return false
        }
        val mustOk = t.mainTabMust.all { m -> bottomTexts.any { it == m || it.startsWith(m) } }
        val hintsOk = t.mainTabHints.count { h -> bottomTexts.any { it == h || it.startsWith(h) } } >= 2
        Log.d("LightLedgerFlow", "isMainPage ${t.label}: mustOk=$mustOk hintsOk=$hintsOk bottom=${bottomTexts.take(8)}")
        return mustOk && hintsOk
    }

    private fun sigOf(c: BillCandidate): String = "${c.name}|${c.size}|${c.lastModified}"

    private fun cleanupMockRecords(): Int {
        val app = applicationContext as? LightLedgerApp ?: return 0
        return try {
            app.repository.deleteBySource("mock")
        } catch (_: Exception) {
            0
        }
    }

        private fun resolveLaunchIntent(t: ScanTarget): Intent? {
        return try {
            if (t.isMock) Intent().setClassName(t.pkg, t.activity ?: return null)
            else packageManager.getLaunchIntentForPackage(t.pkg)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun waitForPackage(pkg: String, timeoutMs: Long): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (!currentCoroutineContext().isActive) return false
            if (safeRoots(pkg).isNotEmpty() || isPkgForeground(pkg)) return true
            delay(250)
        }
        return false
    }

    private suspend fun captureScreenBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val gap = 620L - (SystemClock.uptimeMillis() - lastScreenshotAt)
        if (gap > 0) delay(gap)
        lastScreenshotAt = SystemClock.uptimeMillis()
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    android.view.Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val bmp = try {
                                Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                            } catch (_: Throwable) {
                                null
                            } finally {
                                try { result.hardwareBuffer.close() } catch (_: Throwable) {}
                            }
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    // ---------------------------------------------------------------- 安全读取 / 点击（v1.15）

    /** 当前真实屏幕范围（含状态栏）；用 currentWindowMetrics，避免大字体 / 手势导航下 displayMetrics 偏差 */
    private fun screenBounds(): Rect {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = getSystemService(WindowManager::class.java)
                Rect(wm.currentWindowMetrics.bounds)
            } else {
                val dm = resources.displayMetrics
                Rect(0, 0, dm.widthPixels, dm.heightPixels)
            }
        } catch (_: Throwable) {
            val dm = resources.displayMetrics
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    /**
     * 取当前属于目标包名的所有可交互窗口根节点（按 Z 序，最上层在前）：
     * 账单页右上角「更多」弹出的底部菜单 / Dialog 是独立 window，只读 rootInActiveWindow 可能拿到后面的页面。
     */
    private fun safeRoots(pkg: String): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>(3)
        try {
            windows?.forEach { w ->
                if (out.size >= 4) return@forEach
                val r = try { w.root } catch (_: Throwable) { null }
                if (r != null && r.packageName == pkg) out.add(r)
            }
        } catch (_: Throwable) {
        }
        try {
            val active = rootInActiveWindow
            if (active != null && active.packageName == pkg) {
                // 避免与 windows 中已加入的根重复（不同对象包装同一窗口时最多多遍历一次，不影响安全）
                if (out.none { it.windowId == active.windowId && it == active }) out.add(active)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** 只有当前活动窗口的包名正是目标 App 时才返回根节点，其他任何界面一律不读 */
    private fun safeRoot(pkg: String): AccessibilityNodeInfo? = safeRoots(pkg).firstOrNull()

    private fun collectWindowTexts(roots: List<AccessibilityNodeInfo>, limit: Int = 160): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 600 && out.size < limit) {
                val n = queue.removeFirst()
                visited++
                try {
                    if (n.isVisibleToUser) {
                        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { if (seen.add(it)) out.add(it) }
                        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { if (seen.add(it)) out.add(it) }
                    }
                    for (i in 0 until n.childCount) {
                        val c = try { n.getChild(i) } catch (_: Exception) { null }
                        if (c != null) queue.add(c)
                    }
                } catch (_: Exception) {
                }
            }
        }
        return out
    }

    private fun treeHasEditable(roots: List<AccessibilityNodeInfo>): Boolean {
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 500) {
                val n = queue.removeFirst()
                visited++
                try {
                    val cls = n.className?.toString().orEmpty()
                    if (n.isVisibleToUser && (n.isEditable || n.isPassword || cls.contains("EditText", ignoreCase = true))) return true
                    for (i in 0 until n.childCount) {
                        val c = try { n.getChild(i) } catch (_: Exception) { null }
                        if (c != null) queue.add(c)
                    }
                } catch (_: Exception) {
                }
            }
        }
        return false
    }

    /** 等界面事件安静下来（或到上限），比固定 delay 更可靠 */
    private suspend fun awaitUiSettled(pkg: String, minQuietMs: Long = 300, maxWaitMs: Long = 1500) {
        val start = SystemClock.uptimeMillis()
        delay(100)
        while (SystemClock.uptimeMillis() - start < maxWaitMs) {
            if (!currentCoroutineContext().isActive) return
            if (SystemClock.uptimeMillis() - lastNavEventAt >= minQuietMs) return
            delay(80)
        }
    }

    /** 等目标页面的任一锚点文字出现（跨所有目标包名窗口） */
    private suspend fun waitForAnchors(pkg: String, anchors: List<String>, timeoutMs: Long = 3200): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (!currentCoroutineContext().isActive) return false
            val texts = collectWindowTexts(safeRoots(pkg))
            if (texts.any { t -> anchors.any { t.contains(it) } }) return true
            delay(140)
        }
        val texts = collectWindowTexts(safeRoots(pkg))
        return texts.any { t -> anchors.any { t.contains(it) } }
    }

    /**
     * 点击白名单文字并校验页面确实变化：
     *  - 先 ACTION_CLICK 最近的可点击祖先；返回 true 但锚点没出现 → 下一次改用手势坐标点击兜底；
     *  - 没有可点击祖先 → 直接手势点击；
     *  - 每次点击前都检查敏感页 / 输入框 / 容器敏感词，命中立即停手。
     */
    private suspend fun clickNavVerified(
        pkg: String,
        label: String,
        labels: List<String> = listOf(label),
        isTab: Boolean = false,
        isMore: Boolean = false,
        expectAnchors: List<String>? = null,
        waitMs: Long = 3200,
        attempts: Int = 16,
        allowScroll: Boolean = false,
        alipayStatement: Boolean = false,
        pageMustContain: List<String>? = null,
    ): Boolean {
        val labelOk = { l: String -> NavSafety.isAllowedLabel(l) || (alipayStatement && NavSafety.isAlipayStatementLabel(l)) }
        if (labels.isEmpty() || labels.any { !labelOk(it) }) {
            Log.d("LightLedgerFlow", "label not allowed: $label")
            return false
        }
        var scrolls = 0
        for (i in 0 until attempts) {
            if (!currentCoroutineContext().isActive || stopRequested) return false
            val roots = safeRoots(pkg)
            if (roots.isEmpty()) { delay(220); continue }
            val pageTexts = collectWindowTexts(roots)
            if (NavSafety.hasCredentialWords(pageTexts) || treeHasEditable(roots)) {
                navRefusedForSafety = true
                navSafetyReason = "检测到身份验证 / 邮箱 / 输入框页面"
                addAction("检测到身份验证 / 邮箱 / 输入框页面，已立即停止自动点击（没有输入、没有点任何按钮）")
                return false
            }
            if (pageMustContain != null && pageMustContain.none { a -> pageTexts.any { it.contains(a) } }) {
                delay(220)
                continue
            }
            val chosen = selectBestCandidate(roots, labels, isTab, isMore)
            if (chosen == null) {
                Log.d("LightLedgerFlow", "no candidate for $label (attempt $i, roots=${roots.size})")
                if (allowScroll && !isMore && scrolls < 2 && i > 0 && i % 5 == 4) {
                    if (tryScrollForward(pkg, roots)) {
                        scrolls++
                        addAction("当前页没看到「$label」，在导航页轻轻上滑一次继续找")
                        awaitUiSettled(pkg, 280, 1100)
                        continue
                    }
                }
                delay(220)
                continue
            }
            val node = chosen.first
            val clickable = chosen.second.first
            val depth = chosen.second.second
            val point = clickableTapPoint(node, clickable) ?: continue
            if (!clickSafetyOk(pkg, label, node, clickable, alipayStatement)) return false

            val didNodeClick = if (clickable != null && i % 2 == 0) {
                try { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
            } else false
            val viaGesture = if (!didNodeClick) tapAndWait(point.x, point.y) else false
            if (!didNodeClick && !viaGesture) {
                Log.d("LightLedgerFlow", "tap failed for $label (attempt $i, at ${point.x},${point.y})")
                delay(220)
                continue
            }
            val mode = if (didNodeClick) "节点点击" else "手势兜底"
            if (expectAnchors == null) {
                Log.d("LightLedgerFlow", "clicked $label via $mode (attempt $i)")
                delay(120)
                return true
            }
            awaitUiSettled(pkg, 260, 1300)
            if (waitForAnchors(pkg, expectAnchors, waitMs)) {
                Log.d("LightLedgerFlow", "clicked $label via $mode and verified anchors (attempt $i)")
                return true
            }
            Log.d("LightLedgerFlow", "clicked $label via $mode but anchors not seen (attempt $i)")
            delay(180)
        }
        return false
    }

    private fun selectBestCandidate(
        roots: List<AccessibilityNodeInfo>,
        labels: List<String>,
        isTab: Boolean,
        isMore: Boolean,
    ): Pair<AccessibilityNodeInfo, Pair<AccessibilityNodeInfo?, Int>>? {
        var best: AccessibilityNodeInfo? = null
        var bestClickable: AccessibilityNodeInfo? = null
        var bestDepth = 0
        var bestScore = Float.NEGATIVE_INFINITY
        roots.forEachIndexed { idx, root ->
            val nodes = findLabelNodes(root, labels)
            for (n in nodes) {
                var cur: AccessibilityNodeInfo? = n
                var d = 0
                var clickable: AccessibilityNodeInfo? = null
                while (cur != null && d <= 5) {
                    if (cur.isClickable && cur.isEnabled) { clickable = cur; break }
                    cur = try { cur.parent } catch (_: Throwable) { null }
                    d++
                }
                val score = candidateScore(n, clickable, d, isTab, isMore) + (roots.size - idx) * 5f
                if (score > bestScore) {
                    bestScore = score
                    best = n
                    bestClickable = clickable
                    bestDepth = d
                }
            }
        }
        val b = best ?: return null
        return b to (bestClickable to bestDepth)
    }

    private fun candidateScore(node: AccessibilityNodeInfo, clickable: AccessibilityNodeInfo?, depth: Int, isTab: Boolean, isMore: Boolean): Float {
        try {
            if (!node.isVisibleToUser || !node.isEnabled) return Float.NEGATIVE_INFINITY
            val sb = screenBounds()
            val nodeR = Rect()
            node.getBoundsInScreen(nodeR)
            if (nodeR.width() <= 0 || nodeR.height() <= 0) return Float.NEGATIVE_INFINITY
            val target = clickable ?: node
            val r = Rect()
            target.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) return Float.NEGATIVE_INFINITY
            if (isTab && r.centerY() < sb.top + sb.height() * 0.76f) return Float.NEGATIVE_INFINITY
            if (isMore) {
                if (r.centerX() < sb.left + sb.width() * 0.72f) return Float.NEGATIVE_INFINITY
                if (r.centerY() > sb.top + sb.height() * 0.16f) return Float.NEGATIVE_INFINITY
            }
            var score = 100f - depth * 2f
            if (clickable != null) score += 25f
            val area = r.width().toLong() * r.height().toLong()
            val screenArea = sb.width().toLong() * sb.height().toLong()
            if (screenArea > 0 && area > screenArea * 0.4) score -= 40f
            if (isMore && area > screenArea * 0.08) score -= 15f
            return score
        } catch (_: Throwable) {
            return Float.NEGATIVE_INFINITY
        }
    }

    /** 在一个窗口根节点里按文字找节点（完全匹配，或 contentDescription 首段匹配，如「我，标签」「更多，按钮」） */
    private fun findLabelNodes(root: AccessibilityNodeInfo, labels: List<String>): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 700) {
            val n = queue.removeFirst()
            visited++
            try {
                if (n.isVisibleToUser && n.isEnabled) {
                    val text = n.text?.toString()?.trim().orEmpty()
                    val desc = n.contentDescription?.toString()?.trim().orEmpty()
                    if (NavSafety.matchesLabel(text, desc, labels)) out.add(n)
                }
                for (i in 0 until n.childCount) {
                    val c = try { n.getChild(i) } catch (_: Exception) { null }
                    if (c != null) queue.add(c)
                }
            } catch (_: Exception) {
            }
        }
        return out
    }

    /** 节点（或其最近可点击祖先）的点击点：与所有祖先 bounds、屏幕 bounds 的交集中心；空交集返回 null */
    private fun clickableTapPoint(node: AccessibilityNodeInfo, clickable: AccessibilityNodeInfo?): PointF? {
        return try {
            val sb = screenBounds()
            var r = Rect(sb)
            var cur: AccessibilityNodeInfo? = clickable ?: node
            var depth = 0
            while (cur != null && depth <= 12) {
                val b = Rect()
                cur.getBoundsInScreen(b)
                if (b.width() <= 0 || b.height() <= 0) return null
                if (!r.intersect(b)) return null
                cur = try { cur.parent } catch (_: Throwable) { null }
                depth++
            }
            if (r.width() <= 0 || r.height() <= 0) null else PointF(r.exactCenterX(), r.exactCenterY())
        } catch (_: Throwable) {
            null
        }
    }

    private fun clickSafetyOk(pkg: String, label: String, node: AccessibilityNodeInfo, clickable: AccessibilityNodeInfo?, alipayStatement: Boolean = false): Boolean {
        val specialAlipay = alipayStatement && NavSafety.isAlipayStatementLabel(label)
        if (!NavSafety.isAllowedLabel(label) && !specialAlipay) return false
        if (!currentCoroutineContextSafe()) return false
        try {
            if (node.packageName != pkg) return false
            if (clickable != null && clickable.packageName != pkg) return false
            val cls = node.className?.toString().orEmpty()
            if (node.isEditable || node.isPassword || cls.contains("EditText", ignoreCase = true)) return false
            val container = clickable ?: (try { node.parent } catch (_: Throwable) { null }) ?: node
            val texts = collectTexts(container)
            if (NavSafety.hasForbiddenTexts(texts) && !specialAlipay) {
                navRefusedForSafety = true
                navSafetyReason = "「$label」附近出现敏感词"
                addAction("已拒绝点击「$label」：按钮附近出现敏感词，安全起见停下")
                Log.d("LightLedgerFlow", "refused click $label (sensitive words, texts=${texts.size})")
                return false
            }
        } catch (_: Throwable) {
            return false
        }
        return true
    }

    private fun currentCoroutineContextSafe(): Boolean = !stopRequested

    /** 只在导航页找不到目标时轻滑一次，让被大字体挤出屏幕的导航项露出来；不做账单列表扫描 */
    private suspend fun tryScrollForward(pkg: String, roots: List<AccessibilityNodeInfo>): Boolean {
        var scrollable: AccessibilityNodeInfo? = null
        outer@ for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 500) {
                val n = queue.removeFirst()
                visited++
                try {
                    if (n.isVisibleToUser && n.isScrollable && n.packageName == pkg) { scrollable = n; break@outer }
                    for (i in 0 until n.childCount) {
                        val c = try { n.getChild(i) } catch (_: Exception) { null }
                        if (c != null) queue.add(c)
                    }
                } catch (_: Exception) {
                }
            }
        }
        if (scrollable != null) {
            val ok = try { scrollable!!.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) } catch (_: Throwable) { false }
            if (ok) { delay(380); return true }
        }
        val sb = screenBounds()
        val x = sb.exactCenterX()
        val y1 = sb.top + sb.height() * 0.72f
        val y2 = sb.top + sb.height() * 0.38f
        return swipeVerticalAndWait(x, y1, y2, 320)
    }

    private fun collectTexts(root: AccessibilityNodeInfo, limit: Int = 24): List<String> {
        val out = ArrayList<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 200 && out.size < limit) {
            val n = queue.removeFirst()
            visited++
            try {
                n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
                n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
                for (i in 0 until n.childCount) {
                    val c = try {
                        n.getChild(i)
                    } catch (_: Exception) {
                        null
                    }
                    if (c != null) queue.add(c)
                }
            } catch (_: Exception) {
            }
        }
        return out
    }

    /** 手势轻点并等系统回调完成（60ms），比只看 dispatchGesture 返回值更可靠 */
    private suspend fun tapAndWait(x: Float, y: Float): Boolean {
        return try {
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 60)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val done = CompletableDeferred<Boolean>()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { done.complete(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { done.complete(false) }
            }, null)
            if (!dispatched) return false
            withTimeoutOrNull(1200L) { done.await() } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /** v1.49：长按（用于微信搜索框呼出「粘贴」菜单），不走按键注入 */
    private suspend fun longPressAndWait(x: Float, y: Float, durationMs: Long = 650L): Boolean {
        return try {
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val done = CompletableDeferred<Boolean>()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { done.complete(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { done.complete(false) }
            }, null)
            if (!dispatched) return false
            withTimeoutOrNull(1800L) { done.await() } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun swipeVerticalAndWait(x: Float, yFrom: Float, yTo: Float, durationMs: Long = 320): Boolean {
        return try {
            val path = Path().apply {
                moveTo(x, yFrom)
                lineTo(x, yTo)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val done = CompletableDeferred<Boolean>()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { done.complete(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { done.complete(false) }
            }, null)
            if (!dispatched) return false
            withTimeoutOrNull(1600L) { done.await() } ?: false
        } catch (_: Throwable) {
            false
        }
    }
}

private fun humanBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 KB"
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
}
