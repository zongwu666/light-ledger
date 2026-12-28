package com.zhaoyao.lightledger.util

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.service.MonthlyReportReceiver
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v1.42：奶蛙月度总结开关与每月最后一天 23:00 的本地定时生成。
 * 默认关闭；只有用户在「我的 → 奶蛙月度总结」亲手打开开关后才会排程，不联网、不上传。
 */
object MonthlyReportManager {
    private const val PREFS_NAME = "monthly_report_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ARMED_MONTH = "armed_month"
    private const val KEY_LAST_GENERATED = "last_generated_month"
    private const val REQUEST_CODE = 8201
    private const val TAG = "MonthlyReport"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun armedMonth(context: Context): String = prefs(context).getString(KEY_ARMED_MONTH, "") ?: ""

    fun lastGeneratedMonth(context: Context): String = prefs(context).getString(KEY_LAST_GENERATED, "") ?: ""

    /** 开关入口：开启时记录从本月开始生效并排下一次；关闭时立刻取消已排的定时任务（已生成的文件保留） */
    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean, nowMillis: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        val p = prefs(app)
        if (enabled) {
            val now = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
            p.edit()
                .putBoolean(KEY_ENABLED, true)
                .putString(KEY_ARMED_MONTH, MonthlyReportSchedule.yearMonthOf(now))
                .apply()
            scheduleNext(app, nowMillis)
        } else {
            p.edit().putBoolean(KEY_ENABLED, false).apply()
            cancel(app)
        }
    }

    private fun pendingIntent(context: Context, yearMonth: String?, flags: Int): PendingIntent? {
        val intent = Intent(context.applicationContext, MonthlyReportReceiver::class.java).apply {
            action = MonthlyReportReceiver.ACTION_GENERATE
            if (yearMonth != null) putExtra(MonthlyReportReceiver.EXTRA_YEAR_MONTH, yearMonth)
        }
        return PendingIntent.getBroadcast(context.applicationContext, REQUEST_CODE, intent, flags)
    }

    fun cancel(context: Context) {
        try {
            val app = context.applicationContext
            val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = pendingIntent(app, null, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
            am.cancel(pi)
            pi.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel failed: ${t.javaClass.simpleName}")
        }
    }

    /** 按当前时间排下一次月底 23:00（已开启才排；未开启时确保不留残留闹钟） */
    fun scheduleNext(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        if (!isEnabled(app)) {
            cancel(app)
            return
        }
        try {
            val now = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
            val trigger = MonthlyReportSchedule.nextTrigger(now)
            val targetYm = MonthlyReportSchedule.yearMonthOf(trigger)
            val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = pendingIntent(
                app, targetYm,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ) ?: return
            // 用 setAndAllowWhileIdle：不需要「精确闹钟」特殊权限，低电耗/Doze 下也能在 23 点前后触发；
            // 就算系统延迟或手机关机，下次打开轻记时 catch-up 也会把漏掉的月报补出来。
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger.toInstant().toEpochMilli(), pi)
        } catch (t: Throwable) {
            Log.w(TAG, "scheduleNext failed: ${t.javaClass.simpleName}")
        }
    }

    fun nextTriggerLabel(nowMillis: Long = System.currentTimeMillis()): String =
        MonthlyReportSchedule.nextTriggerLabel(nowMillis)

    /**
     * 立即生成某个月的报告并保存到本地；返回生成的数据（失败返回 null）。
     * 必须后台线程调用。
     */
    fun generateAndStore(
        context: Context,
        yearMonth: String,
        generatedAt: Long = System.currentTimeMillis(),
        notify: Boolean = true,
    ): MonthlyReportData? {
        val app = context.applicationContext
        val repo = (app as? LightLedgerApp)?.repository ?: return null
        val data = repo.generateMonthlyReport(yearMonth, generatedAt)
        prefs(app).edit().putString(KEY_LAST_GENERATED, yearMonth).apply()
        if (notify) {
            runCatching { Notifier.notifyMonthlyReportReady(app, yearMonth, data) }
        }
        return data
    }

    private val catchingUp = AtomicBoolean(false)

    /**
     * 每次打开/回到前台时调用（非阻塞）：
     * 1) 重新排下一次定时（防止系统清理闹钟）；
     * 2) 若上个「已到期月份」还没生成（例如月底 23 点手机没电/关机/被系统杀了），自动补生成一份。
     * 只在用户手动开启过的情况下才动作；开启当月之前的月份不会补。
     */
    fun scheduleAndCatchUpAsync(context: Context) {
        val app = context.applicationContext
        if (!isEnabled(app)) return
        if (!catchingUp.compareAndSet(false, true)) return
        Thread({
            try {
                val nowMillis = System.currentTimeMillis()
                val now = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
                scheduleNext(app, nowMillis)
                val armed = armedMonth(app)
                val lastDue = MonthlyReportSchedule.lastDueMonth(now)
                val lastGen = lastGeneratedMonth(app)
                if (MonthlyReportSchedule.shouldCatchUp(lastDue, armed, lastGen)) {
                    generateAndStore(app, lastDue, nowMillis, notify = true)
                }
                scheduleNext(app, nowMillis)
            } catch (t: Throwable) {
                Log.w(TAG, "catch-up failed: ${t.javaClass.simpleName}")
            } finally {
                catchingUp.set(false)
            }
        }, "monthly-report-catchup").start()
    }

    /** 旧版没有该功能时无需迁移；保留给后续版本重置测试用 */
    fun resetForTest(context: Context) {
        prefs(context).edit().clear().apply()
        cancel(context)
    }
}