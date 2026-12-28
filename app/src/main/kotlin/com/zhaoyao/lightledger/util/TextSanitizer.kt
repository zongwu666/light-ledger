package com.zhaoyao.lightledger.util

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * v1.39：统一清洗 OCR / 无障碍 / 账单导入里读到的文字，并修复常见乱码。
 *
 * 线上真实踩到的坑：
 *  - 微信 / 支付宝账单页的图标字体、自定义 View 会把私人区字符（U+E000–U+F8FF）、控制字符、
 *    零宽字符混进无障碍 text / OCR 文本里，直接当商户名就会显示成「乱码方块」；
 *  - 部分 CSV 被当成 UTF-8 读取失败后整份按 GB18030 解码，会得到「绀轰緥澶у」这种
 *    UTF-8→GBK 错配乱码，或者「é™•è¥¿…」这种 UTF-8→Latin-1 乱码，已有账本需要还原。
 *
 * 这里全部是纯 Kotlin，方便单测；不依赖 Android。
 */
object TextSanitizer {

    private val SPACES = Regex("\\s+")
    private val GB18030: Charset = Charset.forName("GB18030")
    private val ISO_8859_1: Charset = Charset.forName("ISO-8859-1")

    private val COMMON_WORDS = listOf(
        "大学", "学院", "学校", "食堂", "餐厅", "饭店", "餐饮", "超市", "商店", "便利店", "公司", "科技",
        "咖啡", "奶茶", "水果", "药店", "医院", "书店", "酒店", "宾馆", "快递", "驿站", "外卖", "美团",
        "支付宝", "微信", "转账", "红包", "支付", "购物", "服饰", "数码", "生活", "服务", "商贸", "经营部",
        "center", "store", "shop", "cafe", "coffee", "mart", "market",
    )

    /**
     * 去掉不可见 / 图标字符并规范空白：
     *  - 删除零宽字符、BOM、私人区图标字符（U+E000–U+F8FF）、替换符 U+FFFD；
     *  - 控制字符变空格；
     *  - 全角减号 / 加号 / 人民币符号统一成半角。
     */
    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val c = ch.code
            when {
                ch == '\uFEFF' || ch == '\u00AD' -> {}
                c in 0x200B..0x200F || c in 0x202A..0x202E || c in 0x2060..0x206F -> {}
                c in 0xE000..0xF8FF -> {}
                ch == '\uFFFD' -> {}
                c < 0x20 || c in 0x7F..0x9F -> sb.append(' ')
                ch == '\u00A0' || ch == '\u3000' -> sb.append(' ')
                ch == '\uFF0D' || ch == '\u2212' -> sb.append('-')
                ch == '\uFF0B' -> sb.append('+')
                ch == '\uFFE5' -> sb.append('¥')
                else -> sb.append(ch)
            }
        }
        return SPACES.replace(sb.toString(), " ").trim()
    }

    /** 是否还剩下有意义的文字（至少 1 个汉字，或至少 2 个字母 / 数字） */
    fun hasMeaningfulText(s: String): Boolean {
        var cjk = 0
        var alnum = 0
        for (ch in s) {
            val c = ch.code
            if (c in 0x4E00..0x9FFF) {
                cjk++
            } else if (ch.isLetterOrDigit()) {
                alnum++
            }
        }
        return cjk >= 1 || alnum >= 2
    }

    /** 是否包含常见的乱码 / 图标污染特征 */
    fun looksSuspicious(s: String): Boolean {
        if (s.isEmpty()) return false
        for (ch in s) {
            val c = ch.code
            when {
                c in 0xE000..0xF8FF || c == 0xFFFD -> return true
                c < 0x20 && ch != '\n' && ch != '\r' && ch != '\t' -> return true
                c in 0x7F..0x9F -> return true
                c in 0x80..0x24F || c in 0x400..0x52F -> return true
                c in 0x3040..0x30FF -> return true
            }
            // 连续异常信号：普通商户名里不会大量出现拉丁扩展 / 假名 / 控制符
        }
        // 含「锟斤拷」这类经典不可逆替换串也视为污染
        return s.contains("锟斤拷") || s.contains("烫烫烫") || s.contains("屯屯屯")
    }

    /**
     * 尝试修复「UTF-8 字节被当成 GB18030 / Latin-1 解码」产生的乱码：
     *  - 绀轰緥澶у  → 示例大学
     *  - ç¤ºä¾‹å¤§å­¦ → 示例大学
     * 只有还原后明显更像正常文字时才采用，避免误伤正常中文。
     */
    fun repairMojibake(raw: String): String {
        if (raw.isBlank()) return raw
        var best = raw
        var bestScore = quality(raw)
        // 最多迭代两层，覆盖二次错解码
        var current = raw
        repeat(2) { round ->
            val candidates = ArrayList<String>(2)
            reencodeDecode(current, GB18030, Charsets.UTF_8)?.let { candidates.add(it) }
            if (current.all { it.code <= 0xFF }) {
                reencodeDecode(current, ISO_8859_1, Charsets.UTF_8)?.let { candidates.add(it) }
            }
            val next = candidates
                .filter { it.isNotBlank() && it != current && it != raw && !looksSuspicious(it) }
                .maxByOrNull { quality(it) }
                ?: return best
            val score = quality(next)
            // 第一层：UTF-8→GBK 乱码的汉字数通常比原文多（3 字节变 2 个汉字），按字数打分会吃亏，
            // 所以只要「能无损回编码成 GBK 且再按严格 UTF-8 解出来」成立（这本身就是极小概率事件），
            // 且还原后文字没有明显变差（最多允许 4 分误差），就认为第一次还原是对的；
            // 第二层（二次错解码）必须分数真的更高才继续。
            val improveEnough = if (round == 0) score + 4 >= bestScore else score > bestScore
            if (!improveEnough) return best
            best = next
            bestScore = score
            current = next
        }
        return best
    }

    /** 先还原乱码再清理图标 / 控制字符；用于修复历史账本与导入字段 */
    fun cleanField(raw: String): String {
        val repaired = repairMojibake(raw)
        return sanitize(repaired)
    }

    private fun reencodeDecode(s: String, from: Charset, to: Charset): String? {
        return try {
            val bytes = s.toByteArray(from)
            // 必须能无损回编码，避免把本来正常的文字强行编成 '?'
            if (!String(bytes, from).equals(s, ignoreCase = false)) return null
            val dec = to.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val out = dec.decode(ByteBuffer.wrap(bytes)).toString()
            if (out.isEmpty() || out == s) null else out
        } catch (_: Throwable) {
            null
        }
    }

    /** 文字「像正常账单中文」的程度：常用汉字加分，拉丁扩展 / 假名 / 图标 / 替换符扣分 */
    fun quality(s: String): Int {
        var score = 0
        for (ch in s) {
            val c = ch.code
            score += when {
                c in 0x4E00..0x9FFF -> 2
                c in 0x3400..0x4DBF || c in 0xF900..0xFAFF -> 0
                c in '0'.code..'9'.code || c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code -> 1
                ch == '¥' || ch == '￥' -> 1
                c in 0x20..0x7E -> 0
                c in 0x3000..0x303F || c in 0xFF01..0xFF5E -> 1
                c in 0xE000..0xF8FF || c == 0xFFFD -> -12
                c < 0x20 || c in 0x7F..0x9F -> -12
                c in 0x80..0x24F || c in 0x400..0x52F -> -4
                c in 0x3040..0x30FF || c in 0xAC00..0xD7AF -> -4
                else -> 0
            }
        }
        val lower = s.lowercase()
        for (w in COMMON_WORDS) {
            if (lower.contains(w)) score += 3
        }
        return score
    }
}