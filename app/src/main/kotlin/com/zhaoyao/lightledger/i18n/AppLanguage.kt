package com.zhaoyao.lightledger.i18n

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class AppLanguage(val code: String, val nativeName: String, val badge: String) {
    ZH_CN("zh-CN", "简体中文", "简"),
    ZH_TW("zh-TW", "繁體中文", "繁"),
    EN("en", "English", "EN"),
    KO("ko", "한국어", "한"),
    JA("ja", "日本語", "あ"),
    RU("ru", "Русский", "RU"),
    FR("fr", "Français", "FR");

    companion object {
        fun fromCode(code: String?): AppLanguage = entries.firstOrNull { it.code == code } ?: ZH_CN
    }
}

object Lang {
    var current by mutableStateOf(AppLanguage.ZH_CN)
        private set

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        current = AppLanguage.fromCode(prefs.getString("app_language", "zh-CN"))
    }

    fun set(context: Context, lang: AppLanguage) {
        current = lang
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("app_language", lang.code).apply()
    }
}

/** 以简体中文原文为 key 的翻译入口；Compose 中读取 Lang.current，切换语言会自动重组 */
fun tr(zh: String): String = translate(zh, Lang.current)

fun translate(zh: String, lang: AppLanguage): String {
    if (lang == AppLanguage.ZH_CN) return zh
    if (lang == AppLanguage.ZH_TW) {
        ZH_TW_MAP[zh]?.let { return it }
        return toTraditional(zh)
    }
    val map = when (lang) {
        AppLanguage.EN -> EN_MAP
        AppLanguage.KO -> KO_MAP
        AppLanguage.JA -> JA_MAP
        AppLanguage.RU -> RU_MAP
        AppLanguage.FR -> FR_MAP
        else -> return zh
    }
    map[zh]?.let { return it }
    V142_MAP[lang]?.get(zh)?.let { return it }
    V140_MAP[lang]?.get(zh)?.let { return it }
    V138_MAP[lang]?.get(zh)?.let { return it }
    V132_MAP[lang]?.get(zh)?.let { return it }
    V122_MAP[lang]?.get(zh)?.let { return it }
    V118_MAP[lang]?.get(zh)?.let { return it }
    V117_MAP[lang]?.get(zh)?.let { return it }
    dynamic(zh, lang)?.let { return it }
    return zh
}

internal fun toTraditional(s: String): String {
    var out = s
    for ((a, b) in ZH_TW_PHRASES) out = out.replace(a, b)
    val sb = StringBuilder(out.length)
    for (ch in out) sb.append(ZH_TW_CHARS[ch] ?: ch)
    return sb.toString()
}

private val EN_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val RU_MONTHS = listOf("янв.", "февр.", "мар.", "апр.", "мая", "июн.", "июл.", "авг.", "сент.", "окт.", "нояб.", "дек.")
private val FR_MONTHS = listOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc.")

fun monthLabel(n: Int, lang: AppLanguage): String {
    val i = (n - 1).coerceIn(0, 11)
    return when (lang) {
        AppLanguage.ZH_CN, AppLanguage.ZH_TW -> "${n}月"
        AppLanguage.EN -> EN_MONTHS[i]
        AppLanguage.KO -> "${n}월"
        AppLanguage.JA -> "${n}月"
        AppLanguage.RU -> RU_MONTHS[i]
        AppLanguage.FR -> FR_MONTHS[i]
    }
}

private class DynRule(
    val id: String,
    pattern: String,
    val args: (MatchResult, AppLanguage) -> List<String>,
) {
    val regex = Regex(pattern)
}

private fun mv(m: MatchResult, i: Int): String = m.groupValues.getOrElse(i) { "" }

private fun monthArg(m: MatchResult, lang: AppLanguage, group: Int = 1): String =
    monthLabel(mv(m, group).toIntOrNull() ?: 1, lang)

private val DYN_RULES: List<DynRule> = listOf(
    // 月份相关（放在通用月名之前）
    DynRule("month_spent", """^(\d+)月支出""") { m, l -> listOf(monthArg(m, l)) },
    DynRule("month_budget_title", """^(\d+)月预算""") { m, l -> listOf(monthArg(m, l)) },
    DynRule("month_count", """^本月已记 (\d+) 笔""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("budget_over_notif", """^(\d+)月已支出 (¥.*)，超出预算 (¥.*)""") { m, l -> listOf(monthArg(m, l), mv(m, 2), mv(m, 3)) },
    DynRule("budget_used_notif", """^(\d+)月已支出 (¥.*)，预算 (¥.*) 已用完""") { m, l -> listOf(monthArg(m, l), mv(m, 2), mv(m, 3)) },
    DynRule("month_name", """^(\d+)月""") { m, l -> listOf(monthArg(m, l)) },
    // 首页 / 列表
    DynRule("deleted", """^已删除 · (.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("added", """^已记一笔 · (.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("streak_ok", """^已连续记账 (\d+) 天 · 今天也记好啦""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("streak_miss", """^已连续记账 (\d+) 天 · 今天记一笔就接上啦""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("spent_amt", """^支出 (¥.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("income_amt", """^收入 \+(¥.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("in_amt", """^收 \+(¥.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("budget_used", """^预算 (¥.*) · 已用 (\d+)%""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("over_by", """^超支 (¥.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("left_by", """^剩余 (¥.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("all_recent", """^全部记录 · 最近 (\d+) 笔""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("found_n", """^找到 (\d+) 笔""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("no_match", """^没有找到「(.*)」相关的记录""") { m, _ -> listOf(mv(m, 1)) },
    // 统计
    DynRule("week_delta", """^较上周 ([+-])(¥.+?)（(.+)）""") { m, _ -> listOf(mv(m, 1), mv(m, 2), mv(m, 3)) },
    DynRule("week_income_avg", """^本周收入 (¥.*) · 日均支出 (¥.*)""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("month_n_spent", """^本月 (\d+) 笔支出""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("month_income_balance", """^本月收入 (¥.*) · 结余 (¥.*)""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("active_days", """^(\d+) 天""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("max_one", """^最大一笔：(.*)""") { m, _ -> listOf(mv(m, 1)) },
    // 小票 / 轮盘 / 账单导入
    DynRule("today_n_spent", """^今天 (\d+) 笔 · 支出 (¥.*)""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("merchant_auto", """^🏪 商户：(.*)（自动识别，已存入记录）""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("delete_confirm", """^「(.*)」(¥.*)，删除后无法恢复""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("receipt_total", """^共 (\d+) 笔 · 合计支出""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("receipt_page", """^第 (\d+) / (\d+) 张""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("wheel_land", """^转到：(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("wheel_pick", """^就它了 ✓\s*(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("import_none", """^「(.*)」里没有可导入的收支记录（跳过 (\d+) 条），可能文件格式不匹配""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("import_ok", """^已从(.*)导入 (\d+) 笔（自动分类完成），跳过重复 (\d+) 笔""") { m, _ -> listOf(mv(m, 1), mv(m, 2), mv(m, 3)) },
    DynRule("import_fail", """^导入失败：(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("folder_line_empty", """^· (.*) → 没有可导入的记录（跳过 (\d+) 条）\n?""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("folder_line_ok", """^· (.*) → (.*)：新增 (\d+) 笔，重复 (\d+) 笔\n?""") { m, _ -> listOf(mv(m, 1), mv(m, 2), mv(m, 3), mv(m, 4)) },
    DynRule("folder_line_bad", """^· (.*) → 无法识别：(.*)\n?""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("folder_summary", """^扫描到 (\d+) 个账单文件：共新增 (\d+) 笔，跳过重复 (\d+) 笔\n\n([\s\S]*)""") { m, _ -> listOf(mv(m, 1), mv(m, 2), mv(m, 3), mv(m, 4)) },
    DynRule("folder_fail", """^扫描文件夹失败：(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("restore_done", """^恢复完成：新增 (\d+) 笔流水，跳过重复 (\d+) 笔""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    // 演练
    DynRule("last_pay", """^上次识别：(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("drill_cleared", """^已清理 (\d+) 笔演练记录（不会动你的真实账本）""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("drill_clean_btn", """^清理 (\d+) 笔演练记录""") { m, _ -> listOf(mv(m, 1)) },
    // 更新
    DynRule("upgrade_from", """^已从 (v.*) 升级到 (v.*)，来看看这次更新了什么：""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("remote_new", """^GitHub 上发布了新版本 (v.*)，更新内容如下：""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("latest_local", """^已是最新版本 (v.*)，来看看这次更新了什么：""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("current_whats_new", """^当前版本 (v.*)，本次更新的内容如下：""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("downloading", """^下载中 (\d+)%""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("download_install_size", """^⬇️ 下载并安装 (v.*)（(.*)）""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("download_install", """^⬇️ 下载并安装 (v.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("remote_found", """^🆕 发现新版本 (v.*)（当前 (v.*)）""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("is_latest", """^✅ 已是最新版本 (v.*)（versionCode (\d+)）""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("conn_fail", """^⚠️ 暂时连接不上 GitHub 更新源（(.*)），可稍后重试；也可以离线查看本次更新""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("current_ver", """^当前版本 (v.*)（versionCode (\d+)）""") { m, _ -> listOf(mv(m, 1), mv(m, 2)) },
    DynRule("check_install", """^⬇️ 查看更新并安装 (v.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("history_count", """^更新历史（(\d+) 个版本）""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("history_range", """^从 v1.0 到 (v.*) 的每一步""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("update_failed", """^更新失败：(.*)，请稍后重试""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("update_failed_plain", """^更新失败：(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("retry_fragment", """^\}，请稍后重试""") { m, _ -> emptyList() },
    DynRule("about_ver", """^v([\d.]+) · 记账数据只存在本机，无账号\n?""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("update_source", """^更新源：github\.com/(.*)""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("update_note", """^联网检测只访问 GitHub 更新源（(.*)），下载 APK 后先校验 SHA-256 再交给系统安装器；账本数据绝不上传，离线时自动降级为本地提示。""") { m, _ -> listOf(mv(m, 1)) },
    DynRule("backup_name", """^轻记备份-(.*)""") { m, _ -> listOf(mv(m, 1)) },
)

private fun dynamic(raw: String, lang: AppLanguage): String? {
    for (rule in DYN_RULES) {
        val m = rule.regex.matchEntire(raw) ?: continue
        val tpl = DYN_TPL[lang.code]?.get(rule.id) ?: DYN_TPL["en"]?.get(rule.id) ?: continue
        var out = tpl
        rule.args(m, lang).forEachIndexed { i, v -> out = out.replace("%${i + 1}", v) }
        return out
    }
    return null
}