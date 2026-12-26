package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.zhaoyao.lightledger.util.UsbStayAwake

/** v1.35：插 / 拔 USB 数据线时自动切换屏幕常亮；不修改任何系统设置 */
class UsbStayAwakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_POWER_CONNECTED ||
            intent?.action == Intent.ACTION_POWER_DISCONNECTED
        ) {
            UsbStayAwake.refresh(context)
        }
    }
}