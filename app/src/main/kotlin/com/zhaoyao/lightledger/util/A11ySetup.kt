package com.zhaoyao.lightledger.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService

/**
 * v1.35：把用户引导到「轻记自己的」系统开关页。
 * Android 安全限制决定了任何 App 都不能替用户静默打开无障碍 / 通知使用权，
 * 这里做到最少点击：直接打开轻记这个无障碍服务的详情页，用户只需拨一下开关。
 * 绝不修改其他 App 或系统设置。
 */
object A11ySetup {

    private const val ACTION_ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    private const val EXTRA_COMPONENT = "android.intent.extra.COMPONENT_NAME"

    /** 一键跳到「轻记 · 下载并导入账单」无障碍详情页；失败退回系统无障碍列表 */
    fun openAccessibilityDetails(context: Context): Boolean {
        val comp = ComponentName(context.packageName, AutoBillAccessibilityService::class.java.name)
        val attempts = listOf(
            Intent(ACTION_ACCESSIBILITY_DETAILS).apply {
                putExtra(EXTRA_COMPONENT, comp)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(ACTION_ACCESSIBILITY_DETAILS).apply {
                putExtra(EXTRA_COMPONENT, comp.flattenToString())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(ACTION_ACCESSIBILITY_DETAILS).apply {
                putExtra(EXTRA_COMPONENT, comp.flattenToShortString())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                putExtra(":settings:fragment_args_key", comp.flattenToString())
                putExtra(":settings:show_fragment_args", comp.flattenToString())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        for (intent in attempts) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
            }
        }
        return false
    }

    /** 通知使用权设置页（仅用于通知监听异常时的备用入口） */
    fun openNotificationListenerSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (_: Throwable) {
            false
        }
    }

    /** 本机弹窗申请忽略电池优化（HyperOS 上如不支持则跳电池优化列表） */
    @Suppress("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context): Boolean {
        if (isIgnoringBatteryOptimizations(context)) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(direct)
            return true
        } catch (_: Throwable) {
        }
        return try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Throwable) {
            openAppDetails(context)
        }
    }

    /** 应用信息页（含自启动 / 省电策略入口） */
    fun openAppDetails(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 小米 / 红米自启动管理页（打不开就退回应用信息） */
    fun openAutoStartSettings(context: Context): Boolean {
        val candidates = listOf(
            Intent().apply {
                component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                )
                putExtra("package_name", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent("miui.intent.action.OP_AUTO_START").apply {
                putExtra("package_name", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
            }
        }
        return openAppDetails(context)
    }

    /** 打开系统下载管理（降级重装时方便找到已下载的旧版 APK） */
    fun openDownloads(context: Context): Boolean {
        val tries = listOf(
            Intent("android.intent.action.VIEW_DOWNLOADS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:com.android.providers.downloads")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        for (intent in tries) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
            }
        }
        return false
    }

    /** 拉起系统卸载确认页（只针对轻记自己；用户确认才会卸载） */
    fun uninstallSelf(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            openAppDetails(context)
        }
    }
}