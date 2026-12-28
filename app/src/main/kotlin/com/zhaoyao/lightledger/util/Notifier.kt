package com.zhaoyao.lightledger.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zhaoyao.lightledger.MainActivity
import com.zhaoyao.lightledger.R
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.service.AutoRecordActionReceiver
import com.zhaoyao.lightledger.service.PayPromptDismissReceiver
import org.json.JSONArray
import org.json.JSONObject

/** 付款通知里待确认的一笔：点「记一笔」后带进记账面板，用户点保存才真正入库 */
data class QuickAddPrefill(
    val amountCents: Long,
    val categoryId: Long,
    val note: String,
    val merchant: String,
    val timeMillis: Long,
    val source: String,
    val extId: String,
    val type: Int = TYPE_EXPENSE,
)

object Notifier {
    const val CHANNEL_ID = "budget_alerts"
    const val BILL_CHANNEL_ID = "bill_import"
    const val PAY_CHANNEL_ID = "pay_confirm"
    const val MONTHLY_CHANNEL_ID = "monthly_report"
    const val MONTHLY_NOTIFICATION_ID = 7501
    const val BILL_IMPORT_NOTIFICATION_ID = 7401
    const val PROMPT_NOTIFICATION_ID = 7101
    const val ACTION_DISMISS_PROMPT = "com.zhaoyao.lightledger.action.DISMISS_PAY_PROMPT"
    const val ACTION_UNDO_AUTO_RECORD = "com.zhaoyao.lightledger.action.UNDO_AUTO_RECORD"
    const val AUTO_RECORD_NOTIFICATION_BASE = 7300

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "预算提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "月度预算接近或超支时的提醒"
                }
            )
            mgr.createNotificationChannel(
                NotificationChannel(BILL_CHANNEL_ID, "账单自动导入", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "自动检测到下载目录里的微信 / 支付宝 / 购物订单账单并完成导入时提醒"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
            mgr.createNotificationChannel(
                NotificationChannel(PAY_CHANNEL_ID, "付款后自动记账", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "检测到付款成功后自动写入账本，并可在通知上直接撤销"
                    enableVibration(true)
                    // 锁屏只显示脱敏后的通用文案，不显示金额和商户
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
            mgr.createNotificationChannel(
                NotificationChannel(MONTHLY_CHANNEL_ID, "奶蛙月度总结", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "每月最后一天 23:00 自动生成本地奶蛙月度报告后提醒"
                    // 锁屏不显示金额与商户，只提示月报已生成
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }
    }

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** v1.22：自动检测到新账单并导入后的提醒，点击打开轻记；只展示摘要，不展示账单明细 */
    fun notifyBillImport(context: Context, title: String, text: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val pi = PendingIntent.getActivity(
            context, 7401, Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, BILL_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setTimeoutAfter(8 * 60 * 1000L)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(BILL_IMPORT_NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
        }
    }

    fun notifyBudget(context: Context, title: String, text: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val pi = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(context).notify((System.currentTimeMillis() % 100000).toInt(), n)
        } catch (_: SecurityException) {
        }
    }

    /**
     * 付款成功后弹出的「记一笔？」提醒：
     *  - 普通通知：高优先级横幅 + 「记一笔」「不记」两个按钮；
     *  - 澎湃 OS 超级岛 / 焦点通知：附带 miui.focus.param 岛参数与 miui.focus.actions / miui.focus.pics，
     *    在支持岛且已授予焦点通知权限的设备上以岛通知展示；不支持时系统自动按普通通知展示。
     */
    fun showPayConfirm(context: Context, prefill: QuickAddPrefill, merchantLabel: String, categoryName: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val amountText = centsToYuan(prefill.amountCents)
        val what = buildString {
            append(prefill.merchant.ifBlank { merchantLabel })
            if (prefill.note.isNotBlank() && prefill.note != prefill.merchant) append(" · ${prefill.note}")
        }.take(40)
        val title = "记一笔？$amountText"
        val text = "$what（$categoryName）"

        val addIntent = quickAddIntent(context, prefill)
        val addPi = PendingIntent.getActivity(
            context, 7101, addIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val skipIntent = Intent(context, PayPromptDismissReceiver::class.java).apply {
            action = ACTION_DISMISS_PROMPT
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        val skipPi = PendingIntent.getBroadcast(
            context, 7102, skipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val addAction = Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_input_add), "记一笔", addPi
        ).build()
        val skipAction = Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel), "不记", skipPi
        ).build()

        // 澎湃 OS 岛参数（客户端实现，官方 miui.focus.param 协议）：岛上只放脱敏文案，不放金额 / 商户
        val islandJson = buildIslandParam()
        val actionsBundle = Bundle().apply {
            putParcelable("miui.focus.action_record", addAction)
            putParcelable("miui.focus.action_skip", skipAction)
        }
        val picsBundle = Bundle().apply {
            putParcelable("miui.focus.pic_icon", Icon.createWithResource(context, R.mipmap.ic_launcher))
        }
        val extras = Bundle().apply {
            putBundle("miui.focus.actions", actionsBundle)
            putBundle("miui.focus.pics", picsBundle)
        }

        // 锁屏 / 未解锁时展示的脱敏公开版本：无金额、无商户、无操作按钮
        val publicVersion = NotificationCompat.Builder(context, PAY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle("轻记")
            .setContentText("检测到一笔付款，解锁后确认是否记账")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()

        val builder = NotificationCompat.Builder(context, PAY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("检测到一笔付款 $amountText（$merchantLabel）。\n要记到「$categoryName」里吗？"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setTimeoutAfter(10 * 60 * 1000L)
            .setAutoCancel(true)
            .setContentIntent(addPi)
            .addAction(android.R.drawable.ic_input_add, "记一笔", addPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "不记", skipPi)
            .addExtras(extras)

        val notification = builder.build()
        notification.extras.putString("miui.focus.param", islandJson)

        try {
            NotificationManagerCompat.from(context).notify(PROMPT_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    /** v1.18：付款完成已自动写入账本后的通知，带「撤销」按钮（只删轻记里的这笔记录） */
    fun showAutoRecorded(
        context: Context,
        recordId: Long,
        amountCents: Long,
        merchantLabel: String,
        categoryName: String,
        timeMillis: Long = System.currentTimeMillis(),
    ) {
        if (!canPost(context) || recordId <= 0) return
        ensureChannel(context)
        val amountText = centsToYuan(amountCents)
        val title = "已自动记账 $amountText"
        val text = "${merchantLabel.ifBlank { "一笔付款" }}（$categoryName）"
        val openPi = PendingIntent.getActivity(
            context, 7201,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val undoIntent = Intent(context, AutoRecordActionReceiver::class.java).apply {
            action = ACTION_UNDO_AUTO_RECORD
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(AutoRecordActionReceiver.EXTRA_RECORD_ID, recordId)
        }
        val undoPi = PendingIntent.getBroadcast(
            context, 7202 + (recordId % 100000).toInt(), undoIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val publicVersion = NotificationCompat.Builder(context, PAY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle("轻记")
            .setContentText("已自动记录一笔付款，解锁后可查看或撤销")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        val builder = NotificationCompat.Builder(context, PAY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("付款完成，已自动记入「$categoryName」：$amountText · ${merchantLabel.ifBlank { "一笔付款" }}。\n如果不想记这笔，可以点下面的「撤销」，只删除这条记录。"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setWhen(timeMillis)
            .setShowWhen(true)
            .setTimeoutAfter(15 * 60 * 1000L)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "撤销", undoPi)
        try {
            NotificationManagerCompat.from(context).notify(AUTO_RECORD_NOTIFICATION_BASE + (recordId % 100000).toInt(), builder.build())
        } catch (_: SecurityException) {
        }
    }

    fun cancelAutoRecorded(context: Context, recordId: Long) {
        try {
            NotificationManagerCompat.from(context).cancel(AUTO_RECORD_NOTIFICATION_BASE + (recordId % 100000).toInt())
        } catch (_: Exception) {
        }
    }

    /** 收起「记一笔？」提醒通知（悬浮卡上点了不记 / 记一笔，或打开 App 处理完后调用） */
    /** v1.42：奶蛙月度总结生成后的提醒；锁屏脱敏，不显示任何金额或商户，点击打开报告 */
    fun notifyMonthlyReportReady(context: Context, yearMonth: String, data: com.zhaoyao.lightledger.util.MonthlyReportData? = null) {
        if (!canPost(context)) return
        ensureChannel(context)
        val monthNum = yearMonth.substringAfter('-').toIntOrNull() ?: 0
        val pi = PendingIntent.getActivity(
            context, 7501,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_OPEN_MONTHLY_REPORT, yearMonth)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val publicVersion = NotificationCompat.Builder(context, MONTHLY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("轻记")
            .setContentText("奶蛙月度总结出炉啦，解锁后查看")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        val title = if (monthNum > 0) "奶蛙月度总结 · ${monthNum}月" else "奶蛙月度总结"
        val n = NotificationCompat.Builder(context, MONTHLY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText("点开看看本月奶蛙笑成啥样！")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("奶蛙月度总结已经生成在本地。点开看看本月奶蛙笑成啥样，还有奶蛋、奶鼠、奶豆、奶狗、奶粉、奶鸡、豆奶和小奶蛙一起出镜。")
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setTimeoutAfter(24 * 60 * 60 * 1000L)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(MONTHLY_NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
        }
    }

    fun cancelPayPrompt(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(PROMPT_NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }

    /** 每次安装随机生成的令牌：只有本 App 发出的 PendingIntent 才能带着它唤起预填记账面板，防止其他 App 伪造 */
    fun quickToken(context: Context): String {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val old = prefs.getString("quick_token", null)
        if (!old.isNullOrBlank()) return old
        val token = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("quick_token", token).apply()
        return token
    }

    fun quickAddIntent(context: Context, prefill: QuickAddPrefill): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_QUICK_ADD
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_TOKEN, quickToken(context))
            putExtra(MainActivity.EXTRA_AMOUNT_CENTS, prefill.amountCents)
            putExtra(MainActivity.EXTRA_CATEGORY_ID, prefill.categoryId)
            putExtra(MainActivity.EXTRA_NOTE, prefill.note)
            putExtra(MainActivity.EXTRA_MERCHANT, prefill.merchant)
            putExtra(MainActivity.EXTRA_TIME_MILLIS, prefill.timeMillis)
            putExtra(MainActivity.EXTRA_SOURCE, prefill.source)
            putExtra(MainActivity.EXTRA_EXT_ID, prefill.extId)
            putExtra(MainActivity.EXTRA_TYPE, prefill.type)
        }

    /** 组装小米超级岛（焦点通知）param_v2 JSON，字段遵循官方《开发指南》示例；只用脱敏文案，避免锁屏 / 息屏泄露金额 */
    private fun buildIslandParam(): String {
        val root = JSONObject()
        val v2 = JSONObject()
        v2.put("protocol", 1)
        v2.put("business", "record_reminder")
        v2.put("islandFirstFloat", true)
        v2.put("enableFloat", true)
        v2.put("updatable", false)
        v2.put("ticker", "有一笔付款待确认")
        v2.put("aodTitle", "有一笔付款待记账")

        val textInfo = JSONObject().apply {
            put("frontTitle", "检测到付款")
            put("title", "待确认")
            put("content", "点按打开轻记，选择是否记一笔")
            put("useHighLight", false)
        }
        val picInfo = JSONObject().apply {
            put("type", 1)
            put("pic", "miui.focus.pic_icon")
        }
        val bigArea = JSONObject().apply {
            put("imageTextInfoLeft", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject(picInfo.toString()))
                put("textInfo", textInfo)
            })
            put("picInfo", JSONObject(picInfo.toString()))
        }
        val smallArea = JSONObject().apply {
            put("picInfo", JSONObject(picInfo.toString()))
        }
        val island = JSONObject().apply {
            put("islandProperty", 2)
            put("islandTimeout", 300)
            put("bigIslandArea", bigArea)
            put("smallIslandArea", smallArea)
        }
        v2.put("param_island", island)
        v2.put("baseInfo", JSONObject().apply {
            put("title", "有一笔付款待记账")
            put("content", "点按打开轻记，选择是否记一笔")
            put("type", 2)
        })
        v2.put("hintInfo", JSONObject().apply {
            put("type", 1)
            put("title", "付款待确认")
        })
        v2.put("actions", JSONArray().apply {
            put(JSONObject().put("action", "miui.focus.action_record"))
            put(JSONObject().put("action", "miui.focus.action_skip"))
        })
        root.put("param_v2", v2)
        return root.toString()
    }
}