package com.zhaoyao.lightledger.util

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService

/**
 * v1.35：把用户引导到「轻记自己的」系统开关页。
 * v1.36：如果用户已通过电脑 ADB 授予 WRITE_SECURE_SETTINGS，则「一键开启无障碍模式」可以直接打开轻记自己的无障碍服务；
 * 未授权时仍然只引导到系统辅助功能页（绝不修改其他 App 或无关系统设置）。
 */
object A11ySetup {

    private const val ACTION_ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    private const val EXTRA_COMPONENT = "android.intent.extra.COMPONENT_NAME"

    /** 当前是否拥有 ADB 授予的 WRITE_SECURE_SETTINGS（可真正一键开启轻记自己的无障碍服务） */
    fun canEnableDirectly(context: Context): Boolean {
        return try {
            context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * v1.36：直接打开轻记自己的无障碍服务。
     * 只在已获得 WRITE_SECURE_SETTINGS 时生效；保留现有其他无障碍服务，只追加轻记这一项。
     */
    fun enableAccessibilityDirectly(context: Context): Boolean {
        if (AutoBillAccessibilityService.isServiceEnabled(context)) return true
        if (!canEnableDirectly(context)) return false
        return try {
            val comp = ComponentName(context.packageName, AutoBillAccessibilityService::class.java.name)
            val full = comp.flattenToString()
            val short = comp.flattenToShortString()
            val resolver = context.contentResolver
            val cur = Settings.Secure.getString(
                resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val parts = cur.split(':').filter { it.isNotBlank() }.toMutableList()
            val exists = parts.any { it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true) }
            if (!exists) parts.add(full)
            Settings.Secure.putString(
                resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, parts.joinToString(":")
            )
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            AutoBillAccessibilityService.isServiceEnabled(context)
        } catch (_: Throwable) {
            false
        }
    }

    /** 之前开过无障碍、且已获授权时，进程启动 / 通知监听恢复后自动帮用户重新打开（更新后系统常会悄悄关掉） */
    fun autoRestoreIfAllowed(context: Context): Boolean {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("a11y_ever_on", false)) return false
        if (AutoBillAccessibilityService.isServiceEnabled(context)) return false
        return enableAccessibilityDirectly(context)
    }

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

    /** v1.37：主流安卓品牌识别（用于显示对应品牌的自启动 / 后台管理入口） */
    enum class OemFamily { XIAOMI, HUAWEI, HONOR, OPPO, VIVO, SAMSUNG, OTHER }

    fun oemFamily(
        manufacturer: String? = Build.MANUFACTURER,
        brand: String? = Build.BRAND,
    ): OemFamily {
        val hay = listOf(manufacturer, brand).filterNotNull().joinToString(" ").lowercase()
        return when {
            hay.isBlank() -> OemFamily.OTHER
            listOf("xiaomi", "redmi", "poco").any { hay.contains(it) } -> OemFamily.XIAOMI
            hay.contains("honor") || hay.contains("hihonor") -> OemFamily.HONOR
            hay.contains("huawei") -> OemFamily.HUAWEI
            listOf("oppo", "oneplus", "realme", "oplus").any { hay.contains(it) } -> OemFamily.OPPO
            listOf("vivo", "iqoo").any { hay.contains(it) } -> OemFamily.VIVO
            hay.contains("samsung") -> OemFamily.SAMSUNG
            else -> OemFamily.OTHER
        }
    }

    fun oemDisplayName(family: OemFamily = oemFamily()): String = when (family) {
        OemFamily.XIAOMI -> "小米 / 红米 / 澎湃 OS"
        OemFamily.HUAWEI -> "华为 / 鸿蒙"
        OemFamily.HONOR -> "荣耀 MagicOS"
        OemFamily.OPPO -> "OPPO / 一加 / realme（ColorOS）"
        OemFamily.VIVO -> "vivo / iQOO（OriginOS）"
        OemFamily.SAMSUNG -> "三星 One UI"
        OemFamily.OTHER -> "其他安卓机型"
    }

    /** 各品牌「自启动 / 后台运行」设置手动路径提示（打不开系统页时兜底显示） */
    fun oemStartupPathHint(family: OemFamily = oemFamily()): String = when (family) {
        OemFamily.XIAOMI -> "设置 → 应用设置 → 应用管理 → 轻记 → 自启动；省电策略选「无限制」"
        OemFamily.HUAWEI, OemFamily.HONOR -> "设置 → 应用和服务 → 应用启动管理 → 轻记 → 关闭自动管理，打开允许自启动 / 关联启动 / 后台活动"
        OemFamily.OPPO -> "设置 → 应用 → 应用管理 → 轻记 → 电池 / 耗电管理 → 允许后台运行 / 允许自启动"
        OemFamily.VIVO -> "设置 → 应用与权限 → 权限管理 → 自启动 → 轻记允许；i管家 → 电池 → 后台高耗电 → 允许"
        OemFamily.SAMSUNG -> "设置 → 应用程序 → 轻记 → 电池 → 不受限制"
        OemFamily.OTHER -> "设置 → 应用管理 → 轻记 → 电池 / 自启动 → 允许后台运行"
    }

    /**
     * v1.37：各主流品牌的自启动 / 后台运行管理页。
     * 依次尝试该品牌已知的系统设置入口（只跳转本应用的系统设置页，不改任何开关）；全部打不开时退回轻记应用信息页。
     */
    fun openAutoStartSettings(context: Context): Boolean {
        val pkg = context.packageName
        fun comp(p: String, c: String) = Intent().apply {
            component = ComponentName(p, c)
            putExtra("package_name", pkg)
            putExtra("pkg", pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val candidates = ArrayList<Intent>()
        when (oemFamily()) {
            OemFamily.XIAOMI -> {
                candidates += comp("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                candidates += Intent("miui.intent.action.OP_AUTO_START").apply {
                    putExtra("package_name", pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                candidates += comp("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            }
            OemFamily.HUAWEI, OemFamily.HONOR -> {
                candidates += comp("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
                candidates += comp("com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity")
                candidates += comp("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
                candidates += comp("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity")
                candidates += comp("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")
            }
            OemFamily.OPPO -> {
                candidates += comp("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")
                candidates += comp("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")
                candidates += comp("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity")
                candidates += comp("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")
                candidates += comp("com.coloros.safecenter", "com.coloros.safecenter.permission.settings.AppPermissionTabActivity")
                candidates += comp("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity")
            }
            OemFamily.VIVO -> {
                candidates += comp("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity")
                candidates += comp("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartupManager")
                candidates += comp("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartupManagerActivity")
                candidates += comp("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
                candidates += comp("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity")
            }
            OemFamily.SAMSUNG -> {
                candidates += comp("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
                candidates += comp("com.samsung.android.sm_cn", "com.samsung.android.sm.ui.battery.BatteryActivity")
                candidates += comp("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")
            }
            OemFamily.OTHER -> Unit
        }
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