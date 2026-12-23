package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 扫描进行中通知上的「停止扫描」按钮（只停扫描，不改任何设置） */
class AutoBillStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == AutoBillAccessibilityService.ACTION_STOP_SCAN) {
            AutoBillAccessibilityService.requestStop()
        }
    }
}