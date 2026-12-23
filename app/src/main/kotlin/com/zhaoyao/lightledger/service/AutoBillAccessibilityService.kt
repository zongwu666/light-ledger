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
import android.os.Build
import android.os.Handler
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
import com.zhaoyao.lightledger.util.AutoCategory
import com.zhaoyao.lightledger.util.BillScreenParser
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.ParsedBill
import com.zhaoyao.lightledger.util.PayPageParser
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.centsToYuan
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
 * 无障碍自动扫描账单（只读导航）。
 *
 * 硬性安全边界（代码层面强制，不靠自觉）：
 *  1. 只允许点击 5 个导航文字：「我」「我的」「服务」「钱包」「账单」，白名单之外一律不点；
 *  2. 点击前检查可点击容器的文字，只要出现 支付/转账/确认/开通/设置/收款/付款码 等敏感词就直接拒绝；
 *  3. 不往任何输入框输入文字，不执行全局返回/主页等会改变用户 App 状态的操作，不修改系统或第三方 App 设置；
 *  4. 只读取当前前台包名 == 目标 App（微信 / 支付宝 / 本机演练页）的窗口内容，其他 App 一律不读；
 *  5. 只做上下滑动翻页，最多 16 屏、总时长最多 2 分半，通知栏和界面都有「停止扫描」。
 * 扫描结果只在本机写入轻记账本（沿用 extId + 时间去重），不联网（本 App 没有 INTERNET 权限）。
 */
class AutoBillAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanJob: Job? = null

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

    private data class ScanTarget(
        val pkg: String,
        val activity: String?,
        val label: String,
        val source: String,
        val navLabels: List<String>,
        val isMock: Boolean = false,
    )

    private data class ScanResult(val found: Int, val imported: Int, val skipped: Int)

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
            pendingScanAt = 0L
            beginScan(mock, pre)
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
        if (state.value.running) stopScan("无障碍服务被系统中断，已停止扫描")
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
                    running = false, stage = "", message = "无障碍服务已关闭，扫描已停止（没有做任何多余操作）",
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

        /** 前台第一个要打开的 App：优先微信，其次支付宝；都没装返回 null */
        fun firstTargetPackage(context: Context): String? {
            for (pkg in listOf(WECHAT_TARGET.pkg, ALIPAY_TARGET.pkg)) {
                try {
                    if (context.packageManager.getLaunchIntentForPackage(pkg) != null) return pkg
                } catch (_: Throwable) {
                }
            }
            return null
        }

        /**
         * 用户在界面点了「开始」：
         * - 无障碍没开 → 返回 false（由界面弹「如何开启」引导）
         * - 服务已连接 → 立即开始，返回 true
         * - 服务已开但系统还没绑定 → 排队等待 onServiceConnected 自动开始（最多等 12 秒并给出可见提示），返回 true
         */
        fun requestScan(context: Context, mock: Boolean = false, prelaunchPkg: String? = null): Boolean {
            if (!isServiceEnabled(context)) return false
            val svc = instance
            if (svc != null) {
                pendingScanAt = 0L
                svc.beginScan(mock, prelaunchPkg)
                return true
            }
            pendingScanMock = mock
            pendingScanPrelaunch = prelaunchPkg
            pendingScanAt = SystemClock.uptimeMillis()
            // 让界面立刻有反馈，而不是点了没动静
            _state.value = AutoScanState(running = true, stage = "等待系统连接无障碍服务…", isMock = mock)
            pendingScope.launch {
                delay(12_000L)
                if (pendingScanAt != 0L && instance == null) {
                    pendingScanAt = 0L
                    _state.value = AutoScanState(
                        running = false,
                        message = "扫描没有开始：无障碍开关是开的，但系统一直没把服务连上。请到系统设置 → 更多设置 → 无障碍 → 无障碍功能，把「轻记 · 自动扫描账单」关掉再重新打开，然后回来重试。若开关是灰色的，请先到 应用信息 → 右上角 ⋮ → 允许受限设置。",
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

        fun requestStop(reason: String = "已手动停止扫描（没有做任何多余操作）") {
            pendingScanAt = 0L
            val svc = instance
            if (svc != null) {
                svc.stopScan(reason)
            } else if (_state.value.running) {
                _state.value = _state.value.copy(running = false, stage = "", message = reason, finishedAt = System.currentTimeMillis())
            }
        }

        private val ALLOWED_NAV_LABELS = setOf("我", "我的", "服务", "钱包", "账单")

        /** 只要待点击的容器里出现这些词，就拒绝点击（付款、确认、设置、授权、输入类） */
        private val FORBIDDEN_WORDS = listOf(
            "支付", "付款", "转账", "收款", "红包", "提现", "充值", "购买", "下单", "确认", "提交",
            "开通", "授权", "免密", "签约", "还款", "借钱", "借呗", "花呗", "理财", "基金", "保险",
            "设置", "管理", "退出", "登录", "注册", "注销", "删除", "解绑", "挂失", "领取", "立即",
            "同意", "允许", "开启", "关闭", "取消", "发送", "分享", "扫一扫", "二维码", "条形码",
            "银行卡", "绑卡", "身份验证", "验证码", "密码", "自动扣款", "扣款", "续费", "升级",
            "兑换", "核销", "评价", "投诉",
        )

        private val WECHAT_TARGET = ScanTarget(
            pkg = "com.tencent.mm",
            activity = null,
            label = "微信",
            source = "wechat",
            navLabels = listOf("我", "服务", "钱包", "账单"),
        )

        private val ALIPAY_TARGET = ScanTarget(
            pkg = "com.eg.android.AlipayGphone",
            activity = null,
            label = "支付宝",
            source = "alipay",
            navLabels = listOf("我的", "账单"),
        )

        private val MOCK_TARGET = ScanTarget(
            pkg = MOCK_PACKAGE,
            activity = MOCK_ACTIVITY,
            label = "内置演练（模拟微信账单）",
            source = "mock",
            navLabels = listOf("我", "服务", "钱包", "账单"),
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
                NotificationChannel(SCAN_CHANNEL_ID, "自动扫描账单进度", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "只在自动扫描账单时显示，可随时点「停止扫描」"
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
            .setContentTitle("轻记正在读取账单（只读）")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(open)
            .addAction(0, "停止扫描", stop)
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

    // ---------------------------------------------------------------- 主流程

    private fun beginScan(mock: Boolean, prelaunchPkg: String? = null) {
        if (scanJob?.isActive == true) return
        _state.value = AutoScanState(running = true, stage = "准备开始…", isMock = mock)
        postScanNotification("准备开始…")
        scanJob = serviceScope.launch {
            try {
                val msg = withTimeoutOrNull(150_000L) { runScanFlow(mock, prelaunchPkg) }
                    ?: "扫描超时（最多 2 分半），已自动停止，没有做任何多余操作"
                completeScan(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                completeScan("扫描中断：${t.message ?: "未知错误"}，已停止（没有做任何多余操作）")
            }
        }
    }

    private fun stopScan(reason: String) {
        val active = scanJob?.isActive == true
        scanJob?.cancel()
        scanJob = null
        if (active || _state.value.running) completeScan(reason)
    }

    private fun completeScan(message: String) {
        val cur = _state.value
        _state.value = cur.copy(
            running = false,
            stage = "",
            message = message,
            imported = cur.imported,
            skipped = cur.skipped,
            finishedAt = System.currentTimeMillis(),
        )
        // 持久化最近一次结果，方便回到「我的」页或重启 App 后仍能看到失败原因
        try {
            getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                .putString("last_scan_message", message)
                .putLong("last_scan_at", System.currentTimeMillis())
                .commit()
        } catch (_: Throwable) {
        }
        cancelScanNotification()
        bringAppToFront()
    }

    private fun bringAppToFront() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            )
        } catch (_: Exception) {
        }
    }

    private suspend fun runScanFlow(mock: Boolean, prelaunchPkg: String? = null): String {
        val targets = if (mock) listOf(MOCK_TARGET) else listOf(WECHAT_TARGET, ALIPAY_TARGET)
        val notes = ArrayList<String>()
        var totalFound = 0
        var totalImported = 0
        var totalSkipped = 0
        var mockCleaned = 0
        var prelaunch = prelaunchPkg

        for (t in targets) {
            if (!currentCoroutineContext().isActive) break
            val launch = resolveLaunchIntent(t)
            if (launch == null) {
                notes.add(if (t.isMock) "找不到内置演练页" else "没有检测到${t.label}，已跳过")
                continue
            }
            // 第一个目标 App 由轻记界面在前台时直接打开（绕过澎湃「后台弹出界面」拦截）；
            // 如果已经在最前台就不重复拉一次。
            val alreadyFront = safeRoot(t.pkg) != null
            if (t.pkg == prelaunch && alreadyFront) {
                addAction("已由轻记前台打开${t.label}")
            } else if (alreadyFront) {
                addAction("${t.label}已在最前台")
            } else {
                setStage("正在打开${t.label}…")
                try {
                    startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    notes.add("无法打开${t.label}（${e.message ?: "被系统拦截"}），已跳过")
                    continue
                }
            }
            prelaunch = null
            if (!waitForPackage(t.pkg, 9000L)) {
                notes.add(
                    if (t.isMock) "等待${t.label}界面超时，已跳过（没有做任何点击）"
                    else "等待${t.label}界面超时（可能被系统的「后台弹出界面 / 保护隐私」拦截），没有做任何点击。可以回到轻记手动打开${t.label}再点扫描，或在系统设置里允许轻记「后台弹出界面」"
                )
                continue
            }
            delay(700)

            // 1) 白名单导航：只点「我 / 我的 → 服务 → 钱包 → 账单」这些导航文字
            var navOk = true
            for ((idx, label) in t.navLabels.withIndex()) {
                setStage("${t.label} · 正在找「$label」…")
                val clicked = clickNavLabel(t.pkg, label, isTab = idx == 0)
                if (!clicked) {
                    navOk = false
                    notes.add("在${t.label}没找到「$label」入口（可能未登录或页面版本不同），已停下，没有乱点")
                    break
                }
                addAction("点击「$label」")
                setStage("${t.label} · 已进入「$label」")
                delay(1100)
            }
            if (!navOk) continue

            // 2) 只读当前屏幕 + 下滑翻页
            setStage("${t.label} · 正在读取账单…")
            val res = scanBillList(t)
            totalFound += res.found
            totalImported += res.imported
            totalSkipped += res.skipped

            if (t.isMock) {
                val cleaned = cleanupMockRecords()
                mockCleaned += cleaned
                addAction("${t.label}：识别 ${res.found} 条，试写入 ${res.imported} 笔（去重 ${res.skipped} 笔），校验后已清理 $cleaned 笔")
            } else {
                addAction("${t.label}：识别 ${res.found} 条，新增 ${res.imported} 笔，跳过重复 ${res.skipped} 笔")
            }
            _state.value = _state.value.copy(
                imported = _state.value.imported + res.imported,
                skipped = _state.value.skipped + res.skipped,
            )
        }

        val sb = StringBuilder()
        if (mock) {
            sb.append("演练完成：在模拟账单页识别 $totalFound 条，试写入 $totalImported 笔（去重 $totalSkipped 笔），校验后已清理 $mockCleaned 笔，不会写入你的真实账本。")
            if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
            sb.append("\n它真的只点了「我 / 服务 / 钱包 / 账单」和上下滑动——下方操作记录可逐条核对。")
        } else if (totalFound == 0) {
            sb.append("这次没有读到新账单。")
            if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
            sb.append("\n可能原因：微信/支付宝未登录、页面版本不同、或系统限制了无障碍读取。可以点「🧪 先演练」确认功能正常，或继续用下方「账单文件导入（备用）」。")
        } else {
            sb.append("自动扫描完成：共识别 $totalFound 条，新增 $totalImported 笔，跳过重复 $totalSkipped 笔（已自动分类）。")
            if (notes.isNotEmpty()) sb.append("\n· ").append(notes.joinToString("\n· "))
            sb.append("\n回到「明细」就能看到新记的账。")
        }
        return sb.toString()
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

    private suspend fun clickNavLabel(pkg: String, label: String, isTab: Boolean): Boolean {
        if (!isAllowedNavLabel(label)) return false
        for (i in 0 until 14) {
            if (!currentCoroutineContext().isActive) return false
            val root = safeRoot(pkg)
            if (root != null) {
                val candidates = findLabelNodes(root, label)
                val chosen = if (isTab) pickTabCandidate(candidates) else candidates.firstOrNull()
                if (chosen != null && safeClick(chosen, label, pkg)) return true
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

    /** 底部 Tab（我 / 我的）优先选屏幕下方的那个，避免误点聊天列表里恰好叫「我」的会话 */
    private fun pickTabCandidate(candidates: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        if (candidates.isEmpty()) return null
        val screenH = resources.displayMetrics.heightPixels
        val withBounds = candidates.map { node ->
            val r = Rect()
            try {
                node.getBoundsInScreen(r)
            } catch (_: Exception) {
            }
            node to r
        }
        return withBounds.maxByOrNull { (_, r) -> if (r.centerY() >= screenH * 0.70f) r.centerY() else -1 }
            ?.first ?: candidates.first()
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

    // ---------------------------------------------------------------- 账单读取 + 翻页

    private suspend fun scanBillList(t: ScanTarget): ScanResult {
        val zone = ZoneId.systemDefault()
        val collected = LinkedHashMap<String, ParsedBill>()

        // 等账单行出现（最多约 5 秒）
        var waits = 0
        while (waits < 10) {
            if (!currentCoroutineContext().isActive) break
            val root = safeRoot(t.pkg)
            if (root != null) {
                val rows = collectVisibleRows(root)
                val parsed = BillScreenParser.parseRows(rows, System.currentTimeMillis(), zone, t.source)
                for (b in parsed) collected.putIfAbsent(b.extId, b)
                if (collected.isNotEmpty()) break
            }
            waits++
            delay(500)
        }

        // 逐屏下滑读取，最多 16 屏
        val maxScrolls = 16
        var scrolls = 0
        val seenSignatures = HashSet<String>()
        while (scrolls < maxScrolls) {
            if (!currentCoroutineContext().isActive) break
            val root = safeRoot(t.pkg) ?: break
            val rows = collectVisibleRows(root)
            val sig = rows.joinToString("|") { it.joinToString(" ") }.hashCode().toString()
            val parsed = BillScreenParser.parseRows(rows, System.currentTimeMillis(), zone, t.source)
            for (b in parsed) collected.putIfAbsent(b.extId, b)
            setStage("${t.label} · 已识别 ${collected.size} 条，继续往下翻…")

            // 滑动前后画面一模一样 → 到底了（或滑不动）
            if (scrolls > 0 && sig in seenSignatures) break
            seenSignatures.add(sig)
            if (scrolls >= maxScrolls - 1) break
            if (!scrollForward(root)) break
            addAction("下滑账单列表（第 ${scrolls + 1} 次）")
            scrolls++
            delay(950)
        }

        if (collected.isEmpty()) return ScanResult(0, 0, 0)

        val app = applicationContext as? LightLedgerApp ?: return ScanResult(collected.size, 0, 0)
        val repo = app.repository
        val cats = repo.categories.value
        val records = collected.values.map { b ->
            var catName = AutoCategory.categoryNameFor("${b.title} ${b.note}", b.type)
            if (catName == "其他" && b.title.contains("微信")) catName = "人情"
            val cat = cats.firstOrNull { it.type == b.type && it.name == catName }
                ?: cats.firstOrNull { it.type == b.type && it.name == "其他" }
                ?: cats.firstOrNull { it.type == b.type }
            TxRecord(
                type = b.type,
                amountCents = b.amountCents,
                categoryId = cat?.id ?: 0L,
                note = b.note,
                merchant = b.title,
                timeMillis = b.timeMillis,
                source = t.source,
                extId = b.extId,
            )
        }
        return try {
            val (inserted, skipped) = repo.addRecordsBulk(records)
            ScanResult(collected.size, inserted, skipped)
        } catch (e: Exception) {
            addAction("写入账本失败：${e.message ?: "数据库错误"}")
            ScanResult(collected.size, 0, collected.size)
        }
    }

    /** 演练用：把刚才试写入的 mock 记录清掉，保证不污染真实账本 */
    private fun cleanupMockRecords(): Int {
        val app = applicationContext as? LightLedgerApp ?: return 0
        return try {
            app.repository.deleteBySource("mock")
        } catch (_: Exception) {
            0
        }
    }

    /**
     * 把屏幕上看到的文字按「行」聚合：收集所有带文字的最末级节点及其屏幕坐标，
     * 纵向中心相近（同一行）的归成一行，行内按 x 从小到大排列。
     */
    private fun collectVisibleRows(root: AccessibilityNodeInfo): List<List<String>> {
        data class Item(val text: String, val top: Int, val bottom: Int, val left: Int)

        val items = ArrayList<Item>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val n = queue.removeFirst()
            visited++
            try {
                if (!n.isVisibleToUser) continue
                val txt = n.text?.toString()?.trim().orEmpty()
                var hasTextChild = false
                for (i in 0 until n.childCount) {
                    val c = try {
                        n.getChild(i)
                    } catch (_: Exception) {
                        null
                    }
                    if (c != null) {
                        queue.add(c)
                        if (!c.text.isNullOrBlank()) hasTextChild = true
                    }
                }
                if (txt.isNotEmpty() && !hasTextChild) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    if (r.width() > 0 && r.height() > 0) {
                        val clean = txt.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
                        if (clean.isNotEmpty()) items.add(Item(clean, r.top, r.bottom, r.left))
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (items.isEmpty()) return emptyList()

        val sorted = items.sortedBy { it.top }
        val rows = ArrayList<MutableList<Item>>()
        for (item in sorted) {
            val itemH = (item.bottom - item.top).coerceAtLeast(1)
            var placed = false
            // 和最近的 2 行比较：纵向区间重叠、或上下只隔一点点（同一行里标题/备注/时间的高度差）→ 归为同一行
            for (ri in rows.indices.reversed()) {
                val row = rows[ri]
                val rTop = row.minOf { it.top }
                val rBottom = row.maxOf { it.bottom }
                val rSpan = (rBottom - rTop).coerceAtLeast(1)
                val gap = maxOf(item.top - rBottom, rTop - item.bottom) // ≤0 表示纵向区间有重叠
                if (gap <= 0.25f * maxOf(itemH, rSpan)) {
                    row.add(item)
                    placed = true
                    break
                }
                if (rows.size - 1 - ri >= 2) break
            }
            if (!placed) rows.add(mutableListOf(item))
        }
        return rows.map { row -> row.sortedBy { it.left }.map { it.text } }
    }

    /** 在屏幕里找最像「账单列表」的可滚动容器执行向下滚一屏；找不到就退回纯滑动手势（只滑不点） */
    private fun scrollForward(root: AccessibilityNodeInfo): Boolean {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val scrollables = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 700) {
            val n = queue.removeFirst()
            visited++
            try {
                if (n.isScrollable && n.isVisibleToUser) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    if (r.width() > screenW * 0.65f && r.height() > screenH * 0.22f) scrollables.add(n)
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
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        for (s in scrollables) {
            val r = Rect()
            try {
                s.getBoundsInScreen(r)
            } catch (_: Exception) {
                continue
            }
            val area = r.width().toLong() * r.height().toLong()
            if (area > bestArea) {
                bestArea = area
                best = s
            }
        }
        if (best != null) {
            val ok = try {
                best.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            } catch (_: Exception) {
                false
            }
            if (ok) return true
        }
        return swipeUp(screenW.toFloat(), screenH.toFloat())
    }

    private fun swipeUp(w: Float, h: Float): Boolean {
        return try {
            val path = Path().apply {
                moveTo(w * 0.5f, h * 0.74f)
                lineTo(w * 0.5f, h * 0.30f)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, 340)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Throwable) {
            false
        }
    }

}
