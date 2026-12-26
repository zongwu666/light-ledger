package com.zhaoyao.lightledger.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.util.AutoRecorder
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.PayNoticeParser
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.RecordDedupe

/**
 * 监听微信 / 支付宝 / 淘宝 / 京东 / 拼多多 / 美团 等 App 的「支付成功」类通知。
 * v1.18：在检测到付款完成通知后直接自动写入账本（可在通知栏点「撤销」）。
 * 原始通知内容只在内存里解析，不落盘、不打印日志；本 App 没有上传账本的网络行为。
 */
class PayNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // 先只按包名过滤，无关 App 的通知内容完全不读
        PayNoticeParser.labelFor(pkg, debuggable) ?: return
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        // v1.24：总开关关闭后完全不读支付通知；自动入账关闭时不走通知直接入账
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        // v1.31：尊重「支付宝 / 微信」分平台开关，关掉某个平台后不再从通知自动入账
        PayNoticeParser.watchPrefKey(pkg)?.let { key ->
            if (!prefs.getBoolean(key, true)) return
        }
        if (!prefs.getBoolean("auto_record", true)) return
        val app = applicationContext as? LightLedgerApp ?: return

        val extras = sbn.notification?.extras ?: return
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
        val parsed = PayNoticeParser.parse(pkg, title, text, debuggable) ?: return
        val amount = parsed.amountCents
        val merchant = parsed.merchant
        val label = parsed.label
        val combined = parsed.combined

        // 同一笔付款可能被支付 App 和购物 App 各推一次：60 秒内同金额且商户匹配只记一次（v1.24：不同商户不再误合并）
        val now = System.currentTimeMillis()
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
                    timeMillis = now,
                    source = "notify",
                    extId = "notify-${now / 1000}-$amount-${combined.hashCode().toUInt()}",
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
                        timeMillis = now,
                    )
                }
            } catch (_: Throwable) {
            }
        }, "ll-notify-record").start()
    }

    companion object {
        @Volatile
        var connected: Boolean = false
            private set

        /**
         * 覆盖安装 / 系统清理后台后，通知使用权开关虽然还开着，系统有时不会马上重新绑定监听服务。
         * 回到轻记时请求系统重新绑定一次（只涉及轻记自己的通知监听，不改任何系统开关）。
         */
        fun requestRebindIfNeeded(context: Context) {
            if (connected) return
            try {
                val enabled = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
                if (enabled) {
                    requestRebind(ComponentName(context.applicationContext, PayNotificationListener::class.java))
                }
            } catch (_: Throwable) {
            }
        }

        /** 通知监听使用权是否已开启（系统开关） */
        fun isListenerEnabled(context: Context): Boolean = try {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        } catch (_: Throwable) {
            false
        }

        }
}