package com.zhaoyao.lightledger.util

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log

/**
 * v1.35：连接电脑 USB 时让屏幕保持常亮，拔掉数据线后立即释放唤醒锁，恢复系统原本的息屏时间。
 *
 * - 只在「USB 供电（插着数据线连着电脑）」且开关开启时持有 FULL_WAKE_LOCK；
 * - 不修改系统「自动锁屏 / 开发者选项」等任何设置，拔线由 ACTION_POWER_DISCONNECTED 立即释放；
 * - 进程被杀时系统也会自动回收唤醒锁，不会出现拔线后永久亮屏。
 */
object UsbStayAwake {
    private const val KEY_ENABLED = "usb_stay_awake"
    private const val TAG = "LightLedgerUsbStayAwake"
    private const val LOCK_TAG = "LightLedger:usbStayAwake"

    @Volatile
    private var lock: PowerManager.WakeLock? = null

    fun isEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled).apply()
        refresh(app)
    }

    /** 根据「开关 + 当前是否 USB 供电」获取 / 释放屏幕常亮锁 */
    @Synchronized
    fun refresh(context: Context) {
        val app = context.applicationContext
        try {
            val shouldHold = isEnabled(app) && isUsbPowered(app)
            if (shouldHold) acquire(app) else release()
        } catch (t: Throwable) {
            Log.w(TAG, "refresh failed: ${t.message}")
        }
    }

    private fun isUsbPowered(context: Context): Boolean {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            plugged == BatteryManager.BATTERY_PLUGGED_USB
        } catch (_: Throwable) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun acquire(context: Context) {
        if (lock?.isHeld == true) return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val wl = pm.newWakeLock(PowerManager.FULL_WAKE_LOCK, LOCK_TAG)
        wl.setReferenceCounted(false)
        wl.acquire()
        lock = wl
        Log.d(TAG, "acquired USB stay-awake wake lock")
    }

    private fun release() {
        val wl = lock ?: return
        lock = null
        try {
            if (wl.isHeld) wl.release()
            Log.d(TAG, "released USB stay-awake wake lock")
        } catch (_: Throwable) {
        }
    }
}