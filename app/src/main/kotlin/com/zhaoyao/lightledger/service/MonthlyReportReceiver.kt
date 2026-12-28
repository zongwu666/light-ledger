package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.zhaoyao.lightledger.util.MonthlyReportManager
import com.zhaoyao.lightledger.util.MonthlyReportSchedule
import java.time.Instant
import java.time.ZoneId

/** v1.42：月底 23:00 的本地闹钟到点后生成奶蛙月度总结并通知；全程离线，只读本地账本 */
class MonthlyReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_GENERATE) return
        val app = context.applicationContext
        if (!MonthlyReportManager.isEnabled(app)) return
        val pendingResult = goAsync()
        val nowMillis = System.currentTimeMillis()
        val fallbackMonth = MonthlyReportSchedule.lastDueMonth(
            Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
        )
        val requested = intent.getStringExtra(EXTRA_YEAR_MONTH)
        val yearMonth = requested?.takeIf { it.matches(Regex("\\d{4}-\\d{2}")) } ?: fallbackMonth
        Thread({
            try {
                MonthlyReportManager.generateAndStore(app, yearMonth, nowMillis, notify = true)
                MonthlyReportManager.scheduleNext(app, nowMillis)
            } catch (t: Throwable) {
                Log.w("MonthlyReport", "generate failed: ${t.javaClass.simpleName}")
            } finally {
                runCatching { pendingResult.finish() }
            }
        }, "monthly-report-receiver").start()
    }

    companion object {
        const val ACTION_GENERATE = "com.zhaoyao.lightledger.action.GENERATE_MONTHLY_REPORT"
        const val EXTRA_YEAR_MONTH = "year_month"
    }
}