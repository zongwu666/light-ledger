package com.zhaoyao.lightledger.util

import android.content.Context

/**
 * v1.43：奶蛙月报所用的原版素材（全部打包在 APK assets/monthly_report/ 内，离线读取）。
 *
 * 来源：
 * - 奶蛙与奶家人透明立绘：milkyfrog.com 官网「奶氏家族」原始 512×512 RGBA WebP（No.00 奶蛙、No.01 小奶蛙、
 *   No.02 奶蛋、No.03 奶鼠、No.04 奶粉、No.05 奶狗、No.06 奶豆、No.08 豆奶、No.09 奶鸡），未重绘、未改画风。
 * - 捧腹大笑透明循环动图：naiwa.meme s032（180×180，25 帧，2.25s 循环，透明底单人奶蛙）。
 * - 狂笑原声：milkyfrog.com 官网交互演示视频 mf-stream 的原声，截取其中一段 4.3s 狂笑。
 */
object MonthlyReportAssets {
    const val DIR = "monthly_report"

    val REQUIRED: List<String> = listOf(
        "idle.webp", "laugh.gif", "laugh.mp3",
        "egg.webp", "mouse.webp", "bean.webp", "dog.webp",
        "fen.webp", "chicken.webp", "dounai.webp", "xiaowa.webp",
    )

    /** 从 APK assets 读取全部月报素材；缺任意一个都会直接抛错，避免又退回手绘占位图。 */
    fun load(context: Context): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>(REQUIRED.size)
        for (name in REQUIRED) {
            out[name] = context.assets.open("$DIR/$name").use { it.readBytes() }
        }
        return out
    }
}