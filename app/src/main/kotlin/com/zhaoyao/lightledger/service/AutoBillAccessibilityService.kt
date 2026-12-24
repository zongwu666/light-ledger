package com.zhaoyao.lightledger.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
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
import com.zhaoyao.lightledger.util.BillCandidate
import com.zhaoyao.lightledger.util.BillImporter
import com.zhaoyao.lightledger.util.BillScanner
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.ParsedBill
import com.zhaoyao.lightledger.util.PayPageParser
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.centsToYuan
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId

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
    private var running = false
    private var stopRequested = false
    private var autoCancelled = false
    private val actions = ArrayList<String>()

    // ---- v1.7 付款后自动识别（只读文字 + 底部确认卡） ----
    private val parseHandler = Handler(Looper.getMainLooper())
    private val uiHandler = Handler(Looper.getMainLooper())
    private var pendingParse: Runnable? = null
    private var overlayView: View? = null
    private var overlayHideRunnable: Runnable? = null
    private var lastShownPrefill: QuickAddPrefill? = null
    @Volatile
    private var inMockPay = false
    private var wechatBlankCount = 0
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    @Volatile
    private var flowStartWall: Long = 0L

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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ensureScanChannel()
        ensurePayChannel()
        val enabled = getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("pay_watch_enabled", true)
        _payState.value = _payState.value.copy(enabled = enabled, listening = enabled)
        if (enabled) syncPayWatchNotification() else cancelPayWatchNotification()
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
        }
    }

    /**
     * v1.7：只读当前窗口文字，识别「支付成功页 / 账单详情页」→ 底部悬浮确认卡（+ 通知）→ 用户点「记一笔」并保存才入库。
     * 本回调不执行任何点击 / 输入 / 返回 / 主页操作；自动扫描进行中或已暂停时直接忽略所有事件。
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        if (_state.value.running) return
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        val pkg = ev.packageName?.toString() ?: return
        val cls = ev.className?.toString().orEmpty()
        when (pkg) {
            "com.tencent.mm" -> {
                if (!prefs.getBoolean("pay_watch_wechat", true)) return
                // 聊天 / 朋友圈 / 通讯录等页面：连文字都不读，直接返回（隐私最小化）
                if (WECHAT_CHAT_CLASSES.any { cls.contains(it) }) return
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
        pendingParse?.let { parseHandler.removeCallbacks(it) }
        pendingParse = null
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
        const val PAY_WATCH_CHANNEL_ID = "pay_watch"
        const val PAY_WATCH_NOTIFICATION_ID = 7202

        /** 微信聊天 / 朋友圈 / 通讯录等页面类名：命中就连文字都不读（隐私最小化） */
        private val WECHAT_CHAT_CLASSES = listOf(
            "LauncherUI", "ChattingUI", "SnsTimeLineUI", "ContactList", "Conversation", "Finder",
            "ContactInfoUI", "ChatroomContactUI",
        )

        @Volatile
        private var instance: AutoBillAccessibilityService? = null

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
        private var mockBillBytes: ByteArray? = null
        private const val WATCH_TIMEOUT_MS = 15 * 60_000L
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

        private fun cancelScanNotificationCompat(context: Context) {
            try {
                NotificationManagerCompat.from(context).cancel(SCAN_NOTIFICATION_ID)
            } catch (_: Throwable) {
            }
        }

        fun requestStop(reason: String = "已手动停止（没有做任何多余操作）") {
            pendingScanAt = 0L
            val svc = instance
            if (svc != null) {
                svc.stopScan(reason)
            } else if (_state.value.running) {
                _state.value = _state.value.copy(running = false, stage = "", message = reason, finishedAt = System.currentTimeMillis())
            }
        }

        private val ALLOWED_NAV_LABELS = setOf(
            "我", "我的", "服务", "钱包", "账单",
            "常见问题", "下载账单", "账单下载", "交易流水证明", "开具交易流水证明",
        )

        /** 只要待点击的容器里出现这些词，就拒绝点击（付款、确认、授权、输入、密码类） */
        private val FORBIDDEN_WORDS = listOf(
            "支付", "付款", "转账", "收款", "红包", "提现", "充值", "购买", "下单", "确认", "提交",
            "开通", "授权", "免密", "签约", "还款", "借钱", "借呗", "花呗", "理财", "基金", "保险",
            "设置", "管理", "退出", "登录", "注册", "注销", "删除", "解绑", "挂失", "领取", "立即",
            "同意", "允许", "开启", "关闭", "取消", "发送", "分享", "扫一扫", "二维码", "条形码",
            "银行卡", "绑卡", "身份验证", "验证码", "密码", "自动扣款", "扣款", "续费", "升级",
            "兑换", "核销", "评价", "投诉", "下一步", "提交申请", "解压密码",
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
            .setContentTitle("轻记 · 下载并导入账单")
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
        val n = NotificationCompat.Builder(this, PAY_WATCH_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("轻记 · 付款识别运行中（只读）")
            .setContentText("付完款后只读成功页并弹确认卡，不点按钮、不改设置；点此打开或暂停")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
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
        pendingParse?.let { parseHandler.removeCallbacks(it) }
        // 窗口切换先等 180ms 让页面首帧出来；内容变化等 450ms 等金额 / 状态文字渲染完整
        val delayMs = if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 180L else 450L
        val r = Runnable { captureAndParse(pkg, retried = false) }
        pendingParse = r
        parseHandler.postDelayed(r, delayMs)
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

        val texts = collectTextsMulti(pkg)
        if (texts.isEmpty()) {
            if (isWechat) {
                // 微信 8.0.81+ 对第三方无障碍做了限制，账单 WebView 可能稳定返回空树：只统计并提示，不做任何绕过
                wechatBlankCount++
                if (wechatBlankCount >= 3 && !_payState.value.wechatBlank) {
                    _payState.value = _payState.value.copy(wechatBlank = true)
                }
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

        val now = System.currentTimeMillis()
        val allowDetail = prefs.getBoolean("pay_watch_detail", true)
        val parsed = PayPageParser.parse(texts, sourceKey, now, allowDetail = allowDetail)
        if (parsed == null) {
            if (!retried && texts.size <= 4 && !isWechat) {
                parseHandler.postDelayed({ captureAndParse(pkg, retried = true) }, 650L)
            }
            return
        }

        val app = applicationContext as? LightLedgerApp ?: return
        val repo = app.repository

        if (parsed.kind == PayPageParser.KIND_DETAIL) {
            // 详情页只补录 24 小时内的新账单；更早的旧账单直接忽略，不打扰
            if (now - parsed.timeMillis > 24 * 3600_000L || parsed.timeMillis > now + 5 * 60_000L) return
            if (repo.recentSimilar(parsed.amountCents, parsed.type, parsed.timeMillis, 120_000L)) {
                _payState.value = _payState.value.copy(
                    lastHeadline = headlineOf(parsed, sourceLabel, repo.categoryForAuto(parsed.merchant, parsed.note, parsed.type)?.name ?: "其他"),
                    lastAction = "账单详情在账本里已有同金额记录，静默跳过",
                    lastAt = now,
                )
                return
            }
        }

        // 同一页面 10 分钟内不重复提醒；120 秒内同金额同类型不重复弹卡（防止成功页 → 详情页渐变触发两次）
        val lastSig = prefs.getString("watch_last_sig", "").orEmpty()
        val lastAt = prefs.getLong("watch_last_at", 0L)
        if (lastSig == parsed.signature && now - lastAt < 600_000L) return
        val recentAmt = prefs.getLong("watch_recent_amount", -1L)
        val recentType = prefs.getInt("watch_recent_type", -1)
        val recentAt = prefs.getLong("watch_recent_at", 0L)
        if (recentAmt == parsed.amountCents && recentType == parsed.type && now - recentAt < 120_000L) return

        val duplicatePossible = repo.recentSimilar(parsed.amountCents, parsed.type, parsed.timeMillis, 120_000L)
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
        prefs.edit()
            .putString("watch_last_sig", parsed.signature)
            .putLong("watch_last_at", now)
            .putLong("watch_recent_amount", parsed.amountCents)
            .putInt("watch_recent_type", parsed.type)
            .putLong("watch_recent_at", now)
            .apply()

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
        // 延长同页面抑制时间：10 分钟内不再为这页弹卡
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putLong("watch_last_at", now).apply()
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
        _state.value = AutoScanState(running = true, stage = "正在安全启动…", isMock = mock)
        postScanNotification(if (mock) "轻记演练：正在从模拟聊天页回到首页…" else "轻记正在打开微信/支付宝并回到首页…")
        scanJob = serviceScope.launch {
            var message: String
            var fatal = false
            try {
                withTimeoutOrNull(if (mock) 3 * 60_000L else WATCH_TIMEOUT_MS + 60_000L) {
                    runScanFlow(mock, prelaunchPkg, source)
                }?.let { message = it } ?: run {
                    message = "已到 15 分钟等待上限，自动结束（没有再做任何点击）。如果之后下载好了账单文件，可以到下方点「导入账单文件（备用）」。"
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
        stopRequested = true
        scanJob?.cancel()
        running = false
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
        val cats: List<Category> = repo.categories.value
        actions.clear()
        addAction("开始「下载并导入账单」（替代旧的逐屏读取，不再扫描聊天/账单页面）")

        // 先记录已授权文件夹里现有的账单文件，稍后只处理授权之后“新出现/新修改”的文件
        val treeUri = prefs.getString("bill_tree_uri", null)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val baseline = if (mock) emptySet() else treeUri?.let { u ->
            runCatching { BillScanner.listCandidates(this, u).map { sigOf(it) }.toSet() }.getOrDefault(emptySet())
        } ?: emptySet()

        val target: ScanTarget = when {
            mock -> MOCK_TARGET
            targetSource == "wechat" -> WECHAT_TARGET
            targetSource == "alipay" -> ALIPAY_TARGET
            targetPackageFor(this, null) == ALIPAY_TARGET.pkg -> ALIPAY_TARGET
            else -> WECHAT_TARGET
        }
        val pkg = prelaunchPkg ?: target.pkg
        val notes = ArrayList<String>()
        val stageWatch = if (mock) "演练：请点模拟页里的「模拟下载账单文件」" else "等待新账单文件… 请在当前页面完成下载/身份验证；解压后把 csv / xlsx / zip 放进已授权文件夹"
        val targetStage = if (mock) "演练：模拟聊天页回首页 → 我 → 服务 → 钱包 → 账单 → 下载账单" else "正在打开${target.label}并回到首页（停在聊天页会先按返回）…"
        _state.value = _state.value.copy(stage = targetStage)
        postScanNotification(targetStage)

        // mock 时还没打开页面前，先把演练包调到前台
        if (!bringPkgToFront(pkg, prelaunchPkg != null)) {
            notes.add("无法启动${target.label}（被系统拦截或未安装）")
        } else {
            delay(1200)
            if (ensureMainPage(target)) {
                addAction("已在${target.label}首页（检测到底部标签栏）")
            } else {
                notes.add("${target.label}没有回到首页：轻记已尝试只按返回键（最多 5 次），页面仍不在首页。为避免误点聊天内容，已安全中止；请先手动回到${target.label}首页（底部有「微信/通讯录/发现/我」的页面）再重试。")
                return notes.joinToString("\n· ")
            }

            // 逐个点击白名单导航文字
            target.navLabels.forEachIndexed { idx, label ->
                if (stopRequested) return "已手动停止"
                val isTab = idx == 0 // 微信「我」/ 支付宝「我的」是底部标签，只接受底部候选
                val stage = if (mock) "演练：正在点「$label」…" else "正在点「$label」…"
                _state.value = _state.value.copy(stage = stage)
                postScanNotification(stage)
                // 首次进入标签页后等待页面加载
                if (!clickNavLabel(pkg, label, isTab)) {
                    notes.add("在${target.label}里没找到可点击的「$label」（页面版本可能不同），已停在当前页；后续可手动点到账单下载页，等待新账单文件仍然有效")
                    addAction("没找到「$label」，停止继续导航（不乱点其他文字）")
                    return finishNavigation(target, mock, treeUri, baseline, cats, repo, notes)
                }
                addAction("点击「$label」")
                delay(if (idx == 0) 1150 else 850)
            }
            // 可选：常见问题 → 下载账单
            var last = target.navLabels.last()
            for (opt in target.optionalLabels) {
                if (stopRequested) return "已手动停止"
                val stage = if (mock) "演练：正在尝试进入「$opt」…" else "正在尝试进入「$opt」…"
                _state.value = _state.value.copy(stage = stage)
                postScanNotification(stage)
                if (clickNavLabel(pkg, opt, false, attempts = 8)) {
                    addAction("点击「$opt」")
                    last = opt
                    delay(950)
                } else {
                    notes.add("没找到「$opt」，已停在「${target.navLabels.last()}」页；可以自己继续点到下载账单页，等待新账单文件仍然有效")
                    break
                }
            }
            addAction("已到${target.label}「$last」页，停止自动点击，交给用户完成下载")
        }

        return finishNavigation(target, mock, treeUri, baseline, cats, repo, notes, landed = true)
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
        val seed = StringBuilder()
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
                    val parsed = runCatching { BillImporter.parse("轻记演练账单.csv", b, cats) }.getOrElse { e ->
                        Log.d("LightLedgerFlow", "mock parse error: ${e.message}")
                        return "演练账单解析失败：${e.message ?: e.javaClass.simpleName}。没有写入任何数据。"
                    }
                    Log.d("LightLedgerFlow", "mock parsed records=${parsed.records.size} skipped=${parsed.skipped} source=${parsed.source}")
                    if (parsed.records.isEmpty()) {
                        return "演练账单里没有识别到记录（跳过 ${parsed.skipped} 条）。"
                    }
                    val (ins, sk) = repo.addRecordsBulk(parsed.records)
                    val cleaned = cleanupMockRecords()
                    _state.value = _state.value.copy(imported = ins, skipped = sk)
                    notes.add("演练导入：识别 ${parsed.records.size} 笔，试写入新增 $ins 笔，重复跳过 $sk 笔；校验后清理演练记录 $cleaned 笔")
                    val sb = StringBuilder("演练完成：已从模拟聊天页自动按返回回到首页，点「我 → 服务 → 钱包 → 账单 → 常见问题 → 下载账单」到达演练下载页，自动解析演练账单：可导入 ${parsed.records.size} 笔（跳过 ${parsed.skipped} 条），试写入新增 $ins 笔、重复跳过 $sk 笔，校验后已清理 $cleaned 笔演练记录，不会写入你的真实账本。")
                    if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
                    sb.append("\n下方操作记录可逐条核对：只有返回键和白名单导航，没有任何支付/密码/设置操作。")
                    return sb.toString()
                }
                delay(300)
            }
            return "演练等超时（60 秒内没点「模拟下载账单文件」），没有写入任何数据。"
        }

        // ---- 真实流程：监听已授权文件夹里的新账单文件 ----
        if (treeUri == null) {
            return "还没有授权账单文件夹：请回到轻记「我的 → 账单」授权一个文件夹（建议在「下载」里新建「轻记账单」），再重试。\n当前已安全停在${target.label}页，没有做其他操作。"
        }
        val started = SystemClock.uptimeMillis()
        var lastStageAt = 0L
        var pendingSig: String? = null
        var pendingFile: BillCandidate? = null
        val zone = ZoneId.systemDefault()
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        _state.value = _state.value.copy(stage = if (landed) "等待新账单文件… 请完成下载/身份验证；解压后放进已授权文件夹" else "等待新账单文件…")
        while (SystemClock.uptimeMillis() - started < WATCH_TIMEOUT_MS) {
            if (stopRequested) return "已手动停止（没有做任何多余操作）"
            val now = SystemClock.uptimeMillis()
            if (now - lastStageAt > 4000) {
                lastStageAt = now
                val remain = ((WATCH_TIMEOUT_MS - (now - started)) / 60000L).coerceAtLeast(0)
                val s = "等待新账单文件…（剩余约 $remain 分钟）请在${target.label}完成下载/身份验证；解压后的 csv/xlsx/zip 放进已授权文件夹即可自动导入"
                _state.value = _state.value.copy(stage = s)
                postScanNotification(s)
            }
            val candidates = runCatching { BillScanner.listCandidates(this, treeUri) }.getOrDefault(emptyList())
            val fresh = candidates.filter { c -> sigOf(c) !in baseline && c.lastModified >= flowStartWall - 180_000L }
            if (fresh.isEmpty()) {
                pendingSig = null
                pendingFile = null
                delay(1800)
                continue
            }
            val cand = fresh.maxByOrNull { it.lastModified } ?: continue
            val sig = sigOf(cand)
            if (pendingSig != sig) {
                // 第一次看到它：等 1.6 秒确认文件写完了（大小/时间不再变）再读
                pendingSig = sig
                pendingFile = cand
                delay(1600)
                continue
            }
            // 稳定了 → 读取并解析
            _state.value = _state.value.copy(stage = "发现新文件「${cand.name}」，正在解析并导入…")
            postScanNotification("发现新文件「${cand.name}」，正在解析并导入…")
            val bytes = BillScanner.readBytes(this, cand.docUri)
            if (bytes == null || bytes.isEmpty()) {
                notes.add("新文件「${cand.name}」暂时读不到内容，稍后重试或请重新放一次文件")
                delay(1500)
                pendingSig = null
                continue
            }
            val parsed = try {
                BillImporter.parse(cand.name, bytes, cats)
            } catch (e: Exception) {
                val msg = "发现账单文件「${cand.name}」但无法导入：${e.message ?: e.javaClass.simpleName}。如果是带密码的压缩包，请先解压出 csv/xlsx 再放进来；旧版 xls 请在 Excel/WPS 里另存为 xlsx。"
                addAction("文件「${cand.name}」解析失败，已安全跳过")
                return msg
            }
            if (parsed.records.isEmpty()) {
                return "发现账单文件「${cand.name}」但没有识别到收支记录（跳过 ${parsed.skipped} 条）。若文件经过修改或不是微信/支付宝/京东账单导出文件，请用下方「导入账单文件（备用）」查看支持的格式。"
            }
            val (ins, sk) = repo.addRecordsBulk(parsed.records)
            _state.value = _state.value.copy(imported = ins, skipped = sk)
            val source = parsed.label
            val sb = StringBuilder("已自动导入：从「${cand.name}」（$source）可导入 ${parsed.records.size} 笔（跳过 ${parsed.skipped} 条），新增 $ins 笔，重复跳过 $sk 笔，已自动分类去重。")
            if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
            sb.append("\n回到「明细」就能看到新记的账。")
            return sb.toString()
        }
        return "本次等待已到 15 分钟上限，自动结束（没有再做任何点击）。如果之后下载好了账单文件，可以到下方点「导入账单文件（备用）」。"
    }

    /** 把目标 App 调到前台；prelaunch 时说明界面刚拉起过它，只需确认是否在前台 + 必要时再拉一次 */
    private suspend fun bringPkgToFront(pkg: String, prelaunch: Boolean): Boolean {
        if (prelaunch) {
            if (waitForPackage(pkg, 4000)) {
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
            ctx.startActivity(intent)
                addAction("已启动 ${pkg.substringAfterLast('.')}")
        } catch (e: Throwable) {
            addAction("启动失败：${e.javaClass.simpleName}")
            return false
        }
        return waitForPackage(pkg, 9000)
    }

    /**
     * 判断是不是微信/支付宝的「首页」：底部 22% 区域里同时出现底部标签文字。
     * 若停在聊天页/子页面：只用系统返回键回退，最多 5 次；绝不点页面里的文字、头像、输入框。
     */
    private suspend fun ensureMainPage(t: ScanTarget): Boolean {
        val pkg = t.pkg
        for (attempt in 0..5) {
            if (!currentCoroutineContext().isActive) return false
            val root = safeRoot(pkg)
            if (root != null && isMainPage(root, t)) return true
            if (attempt == 5) break
            val stage = if (t.isMock) "演练：检测到停在聊天页/子页面，按返回回到首页（第 ${attempt + 1} 次）…"
            else "检测到${t.label}不在首页（可能停在聊天页），按返回回到首页（第 ${attempt + 1} 次）…"
            _state.value = _state.value.copy(stage = stage)
            postScanNotification(stage)
            addAction("${t.label}不在首页 → 按系统返回键（第 ${attempt + 1} 次，只按返回不乱点）")
            performGlobalAction(GLOBAL_ACTION_BACK)
            delay(900)
        }
        return safeRoot(pkg)?.let { isMainPage(it, t) } ?: false
    }

    private fun isMainPage(root: AccessibilityNodeInfo, t: ScanTarget): Boolean {
        val screenH = resources.displayMetrics.heightPixels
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
                    if (r.centerY() >= screenH * 0.78f) {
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
        if (bottomTexts.isEmpty()) return false
        val mustOk = t.mainTabMust.all { m -> bottomTexts.any { it == m || it.startsWith(m) } }
        val hintsOk = t.mainTabHints.count { h -> bottomTexts.any { it == h || it.startsWith(h) } } >= 2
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
            if (safeRoot(pkg) != null) return true
            delay(250)
        }
        return false
    }

    // ---------------------------------------------------------------- 安全读取 / 点击

    /** 只有当前活动窗口的包名正是目标 App 时才返回根节点，其他任何界面一律不读 */
    private fun safeRoot(pkg: String): AccessibilityNodeInfo? {
        return try {
            val r = rootInActiveWindow ?: return null
            if (r.packageName == pkg) r else null
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun clickNavLabel(pkg: String, label: String, isTab: Boolean, attempts: Int = 14): Boolean {
        if (!isAllowedNavLabel(label)) { Log.d("LightLedgerFlow", "label not allowed: $label"); return false }
        for (i in 0 until attempts) {
            if (!currentCoroutineContext().isActive) return false
            val root = safeRoot(pkg)
            if (root != null) {
                val candidates = findLabelNodes(root, label)
                val chosen = if (isTab) pickTabCandidate(candidates) else candidates.firstOrNull()
                if (chosen != null && safeClick(chosen, label, pkg)) {
                    Log.d("LightLedgerFlow", "clicked $label (attempt $i)")
                    return true
                }
                if (i == attempts - 1) Log.d("LightLedgerFlow", "failed label=$label candidates=${candidates.size} chosen=${chosen != null}")
            }
            delay(350)
        }
        return false
    }

    /** 在一个页面里按文字找节点（只认完全匹配，或 contentDescription 首段匹配，如「我，标签」） */
    private fun findLabelNodes(root: AccessibilityNodeInfo, label: String): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val n = queue.removeFirst()
            visited++
            try {
                if (n.isVisibleToUser && n.isEnabled) {
                    val text = n.text?.toString()?.trim().orEmpty()
                    val desc = n.contentDescription?.toString()?.trim().orEmpty()
                    val descHead = desc.split('，', ',').firstOrNull()?.trim().orEmpty()
                    if (text == label || desc == label || descHead == label) out.add(n)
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
        return out
    }

    /** 底部 Tab（我 / 我的）只接受屏幕最下方 24% 区域内的候选；找不到就返回 null，绝不退回点页面中间的「我」 */
    private fun pickTabCandidate(candidates: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        if (candidates.isEmpty()) return null
        val screenH = resources.displayMetrics.heightPixels
        val withBounds = candidates.mapNotNull { node ->
            val r = Rect()
            try {
                node.getBoundsInScreen(r)
            } catch (_: Exception) {
            }
            if (r.centerY() >= screenH * 0.76f && r.width() > 0 && r.height() > 0) node to r else null
        }
        return withBounds.maxByOrNull { (_, r) -> r.centerY() }?.first
    }

    private fun isAllowedNavLabel(label: String): Boolean =
        label in ALLOWED_NAV_LABELS && FORBIDDEN_WORDS.none { label.contains(it) }

    /**
     * 点击一个白名单导航文字。先找它最近的可点击祖先做 ACTION_CLICK；
     * 点击前把该可点击容器里的所有文字再检查一遍，只要出现支付/转账/确认/开通/设置等词就直接拒绝。
     */
    private fun safeClick(node: AccessibilityNodeInfo, label: String, pkg: String): Boolean {
        if (!isAllowedNavLabel(label)) return false
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        var clickable: AccessibilityNodeInfo? = null
        while (cur != null && depth <= 4) {
            if (cur.isClickable && cur.isEnabled) {
                clickable = cur
                break
            }
            cur = try {
                cur.parent
            } catch (_: Exception) {
                null
            }
            depth++
        }
        if (clickable != null) {
            if (clickable.packageName != pkg) return false
            val texts = collectTexts(clickable)
            if (texts.any { t -> FORBIDDEN_WORDS.any { t.contains(it) } }) {
                Log.d("LightLedgerFlow", "refused click $label texts=$texts")
                addAction("已拒绝点击「$label」：按钮附近出现敏感词，安全起见停下")
                return false
            }
            val ok = try {
                clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } catch (_: Exception) {
                false
            }
            if (ok) return true
        }
        // 文字本身不可点击（如普通 TextView）：只对这一个白名单文字的中心做一次轻点
        val r = Rect()
        try {
            node.getBoundsInScreen(r)
        } catch (_: Exception) {
            return false
        }
        if (r.width() <= 0 || r.height() <= 0) return false
        return tap(r.exactCenterX(), r.exactCenterY())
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

    private fun tap(x: Float, y: Float): Boolean {
        return try {
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 60)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Throwable) {
            false
        }
    }
}
