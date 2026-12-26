package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 常驻「付款/转账识别运行中」通知上的「识别当前页 / 暂停」按钮：只动轻记自己的识别逻辑或开关，不改系统设置、不删数据 */
class PayWatchActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return
        when (intent?.action) {
            AutoBillAccessibilityService.ACTION_PAUSE_PAY_WATCH -> {
                AutoBillAccessibilityService.setPayWatchEnabled(context, false)
                AutoBillAccessibilityService.refreshWatch(context)
            }
            AutoBillAccessibilityService.ACTION_CAPTURE_PAY_NOW -> {
                AutoBillAccessibilityService.captureCurrentPageNow(context)
            }
        }
    }
}