package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 常驻「付款识别运行中」通知上的「暂停」按钮：只关掉付款识别开关，不动无障碍 / 系统任何设置，也不删除数据 */
class PayWatchActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return
        if (intent?.action == AutoBillAccessibilityService.ACTION_PAUSE_PAY_WATCH) {
            AutoBillAccessibilityService.setPayWatchEnabled(context, false)
            AutoBillAccessibilityService.refreshWatch(context)
        }
    }
}