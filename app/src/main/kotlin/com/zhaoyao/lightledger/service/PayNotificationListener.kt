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
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.RecordDedupe
import com.zhaoyao.lightledger.util.parseYuanToCents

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
        // 调试版允许用 adb 的「测试支付」通知走一遍完整流程，正式版不认
        val label = APP_LABELS[pkg] ?: if (debuggable && pkg == "com.android.shell") "测试支付" else return
        val isShopping = pkg in SHOPPING_APPS
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        // v1.24：总开关关闭后完全不读支付通知；自动入账关闭时不走通知直接入账
        if (!prefs.getBoolean("pay_watch_enabled", true)) return
        if (!prefs.getBoolean("auto_record", true)) return
        val app = applicationContext as? LightLedgerApp ?: return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            .ifBlank { extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty() }
        val combined = "$title $text".trim()
        if (combined.isBlank()) return

        val payWords = if (isShopping) SHOP_PAY_WORDS else PAY_WORDS
        if (payWords.none { combined.contains(it) }) return
        if (EXCLUDE_WORDS.any { combined.contains(it) }) return

        val amount = extractAmount(combined) ?: return

        // 商户名：购物 App 直接用平台名；微信 / 支付宝等若通知标题是商户名（不是「微信支付」「支付宝」）就用标题
        val merchant = if (isShopping) {
            label
        } else if (title.isNotBlank() && !title.contains("微信") && !title.contains("支付宝")) {
            title
        } else {
            label
        }

        // 同一笔付款可能被支付 App 和购物 App 各推一次：60 秒内同金额且商户匹配只记一次（v1.24：不同商户不再误合并）
        val now = System.currentTimeMillis()
        val lastTime = prefs.getLong("last_notify_time", 0L)
        val lastAmount = prefs.getLong("last_notify_amount", -1L)
        val lastMerchant = prefs.getString("last_notify_merchant", "").orEmpty()
        val sameBill = now - lastTime < 60_000 && lastAmount == amount &&
            (lastMerchant.isBlank() || merchant.isBlank() || RecordDedupe.merchantCompatible(lastMerchant, merchant))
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
                    note = combined.take(80),
                    merchant = merchant,
                    timeMillis = now,
                    source = "notify",
                    extId = "notify-${now / 1000}-$amount",
                )
                // 直接自动入账（同一笔付款 90 秒内只记一次），并在通知栏提供「撤销」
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

    private fun extractAmount(s: String): Long? {
        val m = Regex("(?:¥|￥|人民币)?\\s*(\\d+(?:\\.\\d{1,2})?)\\s*元").find(s)
            ?: Regex("(?:¥|￥)\\s*(\\d+(?:\\.\\d{1,2})?)").find(s)
            ?: return null
        return parseYuanToCents(m.groupValues[1])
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

        private val APP_LABELS = mapOf(
            "com.tencent.mm" to "微信支付",
            "com.eg.android.AlipayGphone" to "支付宝",
            "com.taobao.taobao" to "淘宝",
            "com.tmall.wireless" to "天猫",
            "com.jingdong.app.mall" to "京东",
            "com.xunmeng.pinduoduo" to "拼多多",
            "com.sankuai.meituan" to "美团",
            "com.sankuai.meituan.takeoutnew" to "美团外卖",
            "me.ele" to "饿了么",
            "com.ss.android.ugc.aweme" to "抖音",
            "com.taobao.idlefish" to "闲鱼",
        )
        private val SHOPPING_APPS = setOf(
            "com.taobao.taobao", "com.tmall.wireless", "com.jingdong.app.mall",
            "com.xunmeng.pinduoduo", "com.ss.android.ugc.aweme", "com.taobao.idlefish",
        )
        private val PAY_WORDS = listOf("已支付", "支付成功", "付款成功", "已付款", "成功付款", "付款金额", "支出", "消费")
        private val SHOP_PAY_WORDS = listOf("支付成功", "付款成功", "已付款", "已支付", "支付完成", "付款完成", "成功付款", "扣款成功")
        private val EXCLUDE_WORDS = listOf(
            "收款", "到账", "退款", "退货", "待付款", "未付款", "未支付", "待支付", "去支付", "请支付", "支付失败", "扣款失败",
        )
    }
}