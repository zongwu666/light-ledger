package com.zhaoyao.lightledger.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.util.AutoRecorder
import com.zhaoyao.lightledger.util.ListenerRebindPolicy
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.PayNoticeParser
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.RecordDedupe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 监听微信 / 支付宝 / 淘宝 / 京东 / 拼多多 / 美团 等 App 的「支付成功」类通知。
 * v1.18：在检测到付款完成通知后直接自动写入账本（可在通知栏点「撤销」）。
 * v1.32：跳过群组汇总通知（避免同一笔被聚合通知再记一次）、监听重连后补处理断线期间的通知、
 *        小米 / 澎湃 OS 不再自动 requestRebind（避免把监听解绑后回不来），并暴露真实连接状态给界面。
 * 原始通知内容只在内存里解析，不落盘、不打印日志；本 App 没有上传账本的网络行为。
 */
class PayNotificationListener : NotificationListenerService() {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        markConnected(true)
        // v1.32：系统重新绑定监听（例如刚开权限 / 清理后台后恢复）时，补处理最近 2 分钟内仍挂在通知栏里的支付通知
        runCatching { reconcileActiveNotifications() }
        // v1.35：监听恢复说明后台可能刚断过，通知无障碍服务在空闲时自动补漏一次最近账单
        runCatching { AutoBillAccessibilityService.notifyListenerRestored(applicationContext) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        markConnected(false)
        // 文档建议断开后请求重绑；但 MIUI / HyperOS 上 requestRebind 反而可能让监听彻底失联，
        // 因此只在非小米系机型上延迟重试一次，并由 ListenerRebindPolicy 统一节流。
        val app = applicationContext
        mainHandler.postDelayed({
            if (!connected) runCatching { requestRebindIfNeeded(app) }
        }, 2_500L)
    }

    override fun onDestroy() {
        markConnected(false)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        // 能收到回调就说明监听服务当前是连着的（避免个别系统漏发 onListenerConnected 导致状态一直显示未连接）
        if (!connected) markConnected(true)
        handleNotification(sbn)
    }

    private fun reconcileActiveNotifications() {
        val now = System.currentTimeMillis()
        val active = try {
            getActiveNotifications()
        } catch (_: Throwable) {
            null
        } ?: return
        for (sbn in active) {
            if (sbn == null) continue
            val postTime = sbn.postTime
            if (!ListenerRebindPolicy.isUsableEventTime(postTime, now)) continue
            handleNotification(sbn)
        }
    }

    private fun handleNotification(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // 先只按包名过滤，无关 App 的通知内容完全不读
        PayNoticeParser.labelFor(pkg, debuggable) ?: return
        val notif = sbn.notification ?: return
        // v1.32：跳过 Android 群组汇总通知（FLAG_GROUP_SUMMARY）。部分系统会把多笔支付聚合成一条汇总，
        // 若把汇总当独立支付解析，可能金额取错或产生重复记账；真实逐笔通知会单独回调。
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        // v1.24：总开关关闭后完全不读支付通知；自动入账关闭时不走通知直接入账
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        // v1.31：尊重「支付宝 / 微信」分平台开关，关掉某个平台后不再从通知自动入账
        PayNoticeParser.watchPrefKey(pkg)?.let { key ->
            if (!prefs.getBoolean(key, true)) return
        }
        if (!prefs.getBoolean("auto_record", true)) return
        val app = applicationContext as? LightLedgerApp ?: return

        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        // v1.31：正文可能只放在 BIG_TEXT 或 TEXT_LINES 里，取信息最完整的一份，避免漏掉「收款方 / 转账对象」
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            ?.joinToString(" ")
            .orEmpty()
        val text = listOf(
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            textLines,
        ).map { it.trim() }.filter { it.isNotEmpty() }.maxByOrNull { it.length }.orEmpty()

        // v1.30：纯逻辑解析器同时支持「付款成功」与「转账成功」通知，并排除别人转给你的通知
        val parsed = PayNoticeParser.parse(pkg, title, text, debuggable)
        if (parsed == null) {
            // v1.35：支付类通知没解析成功（新文案 / 金额被截断等）时记下漏单提示，
            // 让无障碍补漏稍后去最近账单列表把这一笔补回来
            val hintText = "$title $text"
            if (looksLikeUnparsedPayNotice(hintText)) {
                prefs.edit()
                    .putLong(KEY_CATCHUP_HINT_AT, System.currentTimeMillis())
                    .putString(KEY_CATCHUP_HINT_REASON, "检测到一条未自动解析的支付类通知，将自动补漏最近账单")
                    .apply()
            }
            return
        }

        // v1.32：同一条通知可能因为更新 / 重连补偿被多次回调，按「包名 + 通知 id + tag + postTime」去重
        val seenKey = "${sbn.packageName}|${sbn.id}|${sbn.tag.orEmpty()}|${sbn.postTime}"
        if (!rememberSeenKey(prefs, seenKey)) return

        val amount = parsed.amountCents
        val merchant = parsed.merchant
        val label = parsed.label
        val combined = parsed.combined

        val now = System.currentTimeMillis()
        // v1.32：通知可能延迟送达 / 断线后补处理，优先使用系统记录的发布时间；
        // v1.46：旧通知（例如昨天重发的支付宝通知）绝不能再退回「当前时间」记成今天，
        // 24 小时内保留真实 postTime 供去重匹配，超过 24 小时直接忽略。
        val eventTime = ListenerRebindPolicy.notificationRecordTime(sbn.postTime, now) ?: return

        // 同一笔付款可能被支付 App 和购物 App 各推一次：60 秒内同金额且商户匹配只记一次（v1.24：不同商户不再误合并）
        val lastTime = prefs.getLong("last_notify_time", 0L)
        val lastAmount = prefs.getLong("last_notify_amount", -1L)
        val lastMerchant = prefs.getString("last_notify_merchant", "").orEmpty()
        val sameBill = now - lastTime < 60_000 && lastAmount == amount &&
            (lastMerchant.isBlank() || merchant.isBlank() ||
                RecordDedupe.isGenericMerchant(lastMerchant) || RecordDedupe.isGenericMerchant(merchant) ||
                RecordDedupe.merchantCompatible(lastMerchant, merchant))
        if (sameBill) return
        prefs.edit()
            .putLong("last_notify_time", now)
            .putLong("last_notify_amount", amount)
            .putString("last_notify_merchant", merchant)
            .apply()

        // 数据库初始化和分类读取放到后台线程，避免通知回调阻塞主线程
        Thread({
            try {
                val repo = app.repository
                repo.awaitReady()
                val cat = repo.categoryForAuto(merchant, combined, TYPE_EXPENSE) ?: return@Thread
                val prefill = QuickAddPrefill(
                    amountCents = amount,
                    categoryId = cat.id,
                    note = if (parsed.isTransfer && merchant.isNotBlank()) "转账·$merchant" else combined.take(80),
                    merchant = merchant,
                    timeMillis = eventTime,
                    // v1.51：通知来源带上平台（notify-wechat / notify-alipay），
                    // 和之后屏幕补漏 / 正式账单按平台族精确判重（旧记录仍是 notify，靠泛化商户名兼容）
                    source = when (pkg) {
                        "com.tencent.mm" -> "notify-wechat"
                        "com.eg.android.AlipayGphone" -> "notify-alipay"
                        else -> "notify"
                    },
                    extId = "notify-${eventTime / 1000}-$amount-${combined.hashCode().toUInt()}",
                )
                // 直接自动入账（同一笔付款 2 分钟内只记一次），并在通知栏提供「撤销」
                val outcome = AutoRecorder.recordIfNew(repo, prefill, label, cat.name, applicationContext)
                if (outcome.recorded) {
                    Notifier.showAutoRecorded(
                        context = applicationContext,
                        recordId = outcome.recordId,
                        amountCents = amount,
                        merchantLabel = merchant,
                        categoryName = outcome.categoryName,
                        timeMillis = eventTime,
                    )
                }
            } catch (_: Throwable) {
            }
        }, "ll-notify-record").start()
    }

    private fun looksLikeUnparsedPayNotice(text: String): Boolean {
        // v1.51：账单汇总 / 昨日报表 / 还款提醒不是漏记的付款，不要因此触发「自动补漏」提示
        if (PayNoticeParser.isStatementOrSummaryNotice(text)) return false
        val hints = listOf(
            "支付成功", "付款成功", "交易成功", "已支付", "扣款", "你有一笔", "支出", "消费了", "转账",
            "付款", "收款到账", "支出提醒", "交易提醒",
        )
        return hints.any { text.contains(it) }
    }

    /** 记录已处理的 sbn 标识（最多保留最近 80 条）；返回 true 表示第一次见 */
    private fun rememberSeenKey(prefs: SharedPreferences, key: String): Boolean {
        val prev = prefs.getStringSet(KEY_SEEN, emptySet()) ?: emptySet()
        if (key in prev) return false
        val next = ArrayList<String>(prev.size + 1).apply { addAll(prev); add(key) }
        val trimmed = if (next.size > 80) next.subList(next.size - 80, next.size).toHashSet() else next.toHashSet()
        prefs.edit().putStringSet(KEY_SEEN, trimmed).apply()
        return true
    }

    private fun markConnected(value: Boolean) {
        connected = value
        _connectedFlow.value = value
    }

    companion object {
        private const val KEY_SEEN = "notify_seen_keys_v132"
        private const val KEY_REBIND_LAST = "listener_rebind_last_at"
        const val KEY_CATCHUP_HINT_AT = "catchup_hint_at"
        const val KEY_CATCHUP_HINT_REASON = "catchup_hint_reason"

        @Volatile
        var connected: Boolean = false
            private set

        private val _connectedFlow = MutableStateFlow(false)
        /** Compose 可订阅的真实连接状态（「通知使用权已开」不等于服务已连上） */
        val connectedFlow: StateFlow<Boolean> = _connectedFlow.asStateFlow()

        fun isXiaomiDevice(): Boolean = ListenerRebindPolicy.isXiaomiFamily(
            Build.MANUFACTURER, Build.BRAND, Build.DISPLAY
        )

        /**
         * 覆盖安装 / 系统清理后台后，通知使用权开关虽然还开着，系统有时不会马上重新绑定监听服务。
         * v1.32：非小米机型最多 60 秒自动请求重绑一次；小米 / 红米 / 澎湃 OS 上绝不自动 requestRebind，
         * 因为 MIUI / HyperOS 可能解绑后不再绑回，改由界面提示用户到系统设置把通知使用权关掉再开一次。
         */
        fun requestRebindIfNeeded(context: Context) {
            if (connected) return
            try {
                val app = context.applicationContext
                if (!isListenerEnabled(app)) return
                val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val last = prefs.getLong(KEY_REBIND_LAST, 0L)
                if (!ListenerRebindPolicy.shouldAutoRebind(
                        connected = connected,
                        enabled = true,
                        manufacturer = Build.MANUFACTURER,
                        brand = Build.BRAND,
                        display = Build.DISPLAY,
                        nowMs = now,
                        lastAttemptMs = last,
                    )
                ) return
                prefs.edit().putLong(KEY_REBIND_LAST, now).apply()
                requestRebind(ComponentName(app, PayNotificationListener::class.java))
            } catch (_: Throwable) {
            }
        }

        /** v1.35：不理会厂商策略，立即向系统请求重绑轻记自己的通知监听（仅用户点「重新连接」或调试排查时调用） */
        fun requestRebindNow(context: Context): Boolean {
            if (connected) return true
            val app = context.applicationContext
            if (!isListenerEnabled(app)) return false
            return try {
                val cn = ComponentName(app, PayNotificationListener::class.java)
                requestRebind(cn)
                app.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .edit().putLong(KEY_REBIND_LAST, System.currentTimeMillis()).apply()
                true
            } catch (_: Throwable) {
                false
            }
        }

        /** 通知监听使用权是否已开启（系统开关）；兼容部分厂商 getEnabledListenerPackages 漏报，直接读系统设置兜底 */
        fun isListenerEnabled(context: Context): Boolean {
            val pkg = context.packageName
            try {
                if (NotificationManagerCompat.getEnabledListenerPackages(context).contains(pkg)) return true
            } catch (_: Throwable) {
            }
            return try {
                val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                flat.split(':').any { raw ->
                    val s = raw.trim()
                    if (s.isEmpty()) false else {
                        val cn = ComponentName.unflattenFromString(s)
                        if (cn != null) cn.packageName == pkg else s.contains(pkg)
                    }
                }
            } catch (_: Throwable) {
                false
            }
        }
    }
}