package com.zhaoyao.lightledger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.widget.RemoteViews
import com.zhaoyao.lightledger.MainActivity
import com.zhaoyao.lightledger.R
import com.zhaoyao.lightledger.data.AppDb
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.util.centsToYuan
import java.time.LocalDate
import java.time.ZoneId

/** 桌面小组件：显示本月支出、今日支出与预算剩余，点击打开轻记 */
class LightLedgerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildViews(context)
        for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, views)
    }

    companion object {
        /** 数据变化后调用：刷新桌面上所有轻记小组件 */
        fun refreshAll(context: Context) {
            val app = context.applicationContext
            val mgr = AppWidgetManager.getInstance(app) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(app, LightLedgerWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(app)
            for (id in ids) mgr.updateAppWidget(id, views)
        }

        private fun queryLong(db: SQLiteDatabase, sql: String, args: Array<String>): Long =
            db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_lightledger)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val tomorrowStart = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val monthStart = today.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val nextMonthStart = today.withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val monthKey = "%04d-%02d".format(today.year, today.monthValue)

            val helper = AppDb(context.applicationContext)
            val db = helper.readableDatabase
            val type = arrayOf(TYPE_EXPENSE.toString())
            val todayExpense = queryLong(
                db,
                "SELECT IFNULL(SUM(amount_cents),0) FROM transactions WHERE type=? AND time_millis>=? AND time_millis<?",
                type + arrayOf(todayStart.toString(), tomorrowStart.toString()),
            )
            val monthExpense = queryLong(
                db,
                "SELECT IFNULL(SUM(amount_cents),0) FROM transactions WHERE type=? AND time_millis>=? AND time_millis<?",
                type + arrayOf(monthStart.toString(), nextMonthStart.toString()),
            )
            val budget = queryLong(db, "SELECT amount_cents FROM budgets WHERE month=?", arrayOf(monthKey))
            helper.close()

            views.setTextViewText(R.id.widget_title, "轻记 · ${today.monthValue}月支出")
            views.setTextViewText(R.id.widget_month, centsToYuan(monthExpense))
            val sub = if (budget > 0) {
                "今日支出 ${centsToYuan(todayExpense)} · 预算剩余 ${centsToYuan((budget - monthExpense).coerceAtLeast(0))}"
            } else {
                "今日支出 ${centsToYuan(todayExpense)} · 点我记一笔"
            }
            views.setTextViewText(R.id.widget_sub, sub)

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            return views
        }
    }
}