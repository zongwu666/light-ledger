package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.zhaoyao.lightledger.util.Notifier

/** 通知上点「不记」：只收起提醒通知，不写任何记录 */
class PayPromptDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Notifier.ACTION_DISMISS_PROMPT) {
            try {
                NotificationManagerCompat.from(context).cancel(Notifier.PROMPT_NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }
    }
}