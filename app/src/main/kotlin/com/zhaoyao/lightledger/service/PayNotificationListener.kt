package com.zhaoyao.lightledger.service

import android.app.Notification
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.util.AutoCategory
import com.zhaoyao.lightledger.util.Notifier
import com.zhaoyao.lightledger.util.QuickAddPrefill
import com.zhaoyao.lightledger.util.parseYuanToCents

/**
 * 监听微信 / 支付宝 / 淘宝 / 京东 / 拼多多 / 美团 等 App 的「支付成功」类通知。
 * 不会偷偷记账：只弹出提醒（带「记一笔 / 不记」按钮），用户点「记一笔」并保存后才入库。
 * 原始通知内容只在内存里解析，不落盘、不打印日志、不联网（本 App 没有 INTERNET 权限）。
 */
class PayNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // 调试版允许用 adb 的「测试支付」通知走一遍完整流程，正式版不认
        val label = APP_LABELS[pkg] ?: if (debuggable && pkg == "com.android.shell") "测试支付" else return
        val isShopping = pkg in SHOPPING_APPS
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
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

        // 同一笔付款可能被支付 App 和购物 App 各推一次：60 秒内同金额只提醒一次
        val now = System.currentTimeMillis()
        val lastTime = prefs.getLong("last_notify_time", 0L)
        val lastAmount = prefs.getLong("last_notify_amount", -1L)
        if (now - lastTime < 60_000 && lastAmount == amount) return
        prefs.edit().putLong("last_notify_time", now).putLong("last_notify_amount", amount).apply()

        val repo = app.repository
        var catName = AutoCategory.categoryNameFor("$label $combined", TYPE_EXPENSE)
        if (catName == "其他") {
            catName = when {
                isShopping -> "购物"
                label == "美团" || label == "美团外卖" || label == "饿了么" -> "餐饮"
                else -> "其他"
            }
        }
        val cat = repo.categories.value.firstOrNull { it.type == TYPE_EXPENSE && it.name == catName }
            ?: repo.categories.value.firstOrNull { it.type == TYPE_EXPENSE }
        val categoryId = cat?.id ?: return
        val merchant = if (isShopping) {
            label
        } else if (title.isNotBlank() && !title.contains("微信") && !title.contains("支付宝")) {
            title
        } else {
            label
        }

        val prefill = QuickAddPrefill(
            amountCents = amount,
            categoryId = categoryId,
            note = combined.take(80),
            merchant = merchant,
            timeMillis = now,
            source = "notify",
            extId = "notify-${now / 1000}-$amount",
        )
        Notifier.showPayConfirm(applicationContext, prefill, label, catName)
    }

    private fun extractAmount(s: String): Long? {
        val m = Regex("(?:¥|￥|人民币)?\\s*(\\d+(?:\\.\\d{1,2})?)\\s*元").find(s)
            ?: Regex("(?:¥|￥)\\s*(\\d+(?:\\.\\d{1,2})?)").find(s)
            ?: return null
        return parseYuanToCents(m.groupValues[1])
    }

    companion object {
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