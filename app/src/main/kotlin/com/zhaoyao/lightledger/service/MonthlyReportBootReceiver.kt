package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.zhaoyao.lightledger.util.MonthlyReportManager

/** v1.42：重启 / 覆盖安装后，如果用户开启过奶蛙月度总结，就重新排下一次 23:00 并补生成漏掉的月份 */
class MonthlyReportBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED -> {
                if (MonthlyReportManager.isEnabled(context)) {
                    MonthlyReportManager.scheduleAndCatchUpAsync(context)
                }
            }
        }
    }
}