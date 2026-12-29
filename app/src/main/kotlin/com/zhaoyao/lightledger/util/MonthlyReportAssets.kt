package com.zhaoyao.lightledger.util

import android.content.Context

/**
 * v1.45：奶蛙月报所用的原版素材（全部打包在 APK assets/monthly_report/ 内，离线读取）。
 *
 * 来源：
 * - 主奶蛙待机立绘 `idle.webp`：milkyfrog.com 官网 720p 原片首帧抠出的 480×600 透明全身 3D 立绘（与 5 段动画同机位同比例）。
 * - 8 位奶家人透明立绘：milkyfrog.com 官网「奶氏家族」原始 512×512 RGBA WebP（No.01 小奶蛙、
 *   No.02 奶蛋、No.03 奶鼠、No.04 奶粉、No.05 奶狗、No.06 奶豆、No.08 豆奶、No.09 奶鸡），未重绘、未改画风。
 * - 720p 3D 狂笑原片：milkyfrog.com 官网交互演示视频 mf-stream（720×1122、24fps、H.264）。
 *   只做 4:5 裁切与 H.264 Baseline 重编码（720×900，去音轨，841KB），保留完整 5 段热门动作：
 *   仰头捧腹、弯腰捂肚、抱头大笑、后仰大笑、笑到躺地蹬腿；页面按时间段精确播放，并用正片叠底把白底融进奶油舞台。
 *   注意必须用 Baseline profile：实测 High profile 在部分 Android WebView 上会解码失败并导致整页白屏。
 * - 狂笑原声：同一段官网原声里截取的 4.3 秒（24kHz/48kbps 单声道 MP3）。
 * - v1.45 奶家人专属音效/音乐 `fam_*.mp3`：官网只有 8 位奶家人的静态原画、没有官方动画或官方音效，
 *   因此动画由官方原画在本地做角色化 CSS 动效，8 首 2.4~2.85 秒单声道 MP3 为轻记用 numpy 逐音符合成的原创小曲
 *   （碎壳波尔卡 / 偷吃小夜曲 / 蹦豆木琴 / 汪汪摇铃曲 / 叉腰号角 / 咯咯哒圆舞曲 / 豆奶气泡爵士 / 八音盒摇篮曲），
 *   不含第三方采样，与主奶蛙官网原声区分开。
 */
object MonthlyReportAssets {
    const val DIR = "monthly_report"

    val REQUIRED: List<String> = listOf(
        "idle.webp", "laugh_stream.mp4", "laugh.mp3",
        "egg.webp", "mouse.webp", "bean.webp", "dog.webp",
        "fen.webp", "chicken.webp", "dounai.webp", "xiaowa.webp",
        "fam_egg.mp3", "fam_mouse.mp3", "fam_bean.mp3", "fam_dog.mp3",
        "fam_fen.mp3", "fam_chicken.mp3", "fam_dounai.mp3", "fam_xiaowa.mp3",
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