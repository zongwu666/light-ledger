package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64

/** v1.44：月报改用官网 720p 3D 原片（5 段热门狂笑形态）+ 原版透明立绘 + 原声，彻底移除 180px 低清 GIF */
class V144Monthly3DTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun assets(): Map<String, ByteArray> {
        val dir = File("src/main/assets/monthly_report")
        assertTrue("素材目录不存在：${dir.absolutePath}", dir.isDirectory)
        val map = dir.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readBytes() }
        for (name in MonthlyReportAssets.REQUIRED) {
            assertTrue("缺少素材 $name", map[name]?.isNotEmpty() == true)
        }
        return map
    }

    private fun sampleHtml(): String {
        val d = MonthlyReportBuilder.build(
            "2026-12",
            emptyList(),
            listOf(Category(id = 1L, name = "餐饮", emoji = "🍜")),
            emptyMap(),
            generatedAt = LocalDateTime.of(2026, 12, 31, 23, 0).atZone(zone).toInstant().toEpochMilli(),
            zone = zone,
        )
        return MonthlyReportHtml.render(d, assets())
    }

    @Test
    fun bundledAssetsUse720p3dVideoAndNoLowResGif() {
        val map = assets()
        assertEquals(MonthlyReportAssets.REQUIRED.size, map.size)
        assertFalse("低清 GIF 必须从 APK 素材里删除", map.containsKey("laugh.gif"))
        assertFalse(File("src/main/assets/monthly_report/laugh.gif").exists())

        // 9 张原版透明立绘：全部是 RIFF/WEBP，且保持 512 级别清晰度
        for (name in listOf(
            "idle.webp", "egg.webp", "mouse.webp", "bean.webp",
            "dog.webp", "fen.webp", "chicken.webp", "dounai.webp", "xiaowa.webp",
        )) {
            val b = map.getValue(name)
            assertTrue("$name 不是 WEBP", String(b, 0, 4, Charsets.US_ASCII) == "RIFF")
            assertTrue("$name 不是 WEBP", String(b, 8, 4, Charsets.US_ASCII) == "WEBP")
        }

        // 720p 3D 原片：MP4 容器 + H.264 **Baseline** 视频 + 4:5 裁切重编码（约 841KB，无音轨）
        // 必须用 Baseline：High profile 在部分 Android WebView/模拟器上会解码失败导致整页白屏
        val mp4 = map.getValue("laugh_stream.mp4")
        assertTrue("MP4 体积异常：${mp4.size}", mp4.size in 600_000..900_000)
        assertTrue("不是 MP4 容器", String(mp4, 4, 4, Charsets.US_ASCII) == "ftyp")
        val raw = String(mp4, Charsets.ISO_8859_1)
        assertTrue("缺少 H.264 视频轨 avc1", raw.contains("avc1"))
        assertTrue("缺少 avcC 配置盒", raw.contains("avcC"))
        assertTrue("缺少 mdat 媒体数据盒", raw.contains("mdat"))
        val avcC = raw.indexOf("avcC")
        val profileIdc = mp4[avcC + 5].toInt() and 0xFF
        assertEquals("H.264 必须是 Baseline profile(66) 才能兼容 WebView", 66, profileIdc)

        // 官网原声：4.3s mp3，24k/48kbps 单声道约 20~40KB
        val mp3 = map.getValue("laugh.mp3")
        assertTrue("MP3 太小，可能被截空", mp3.size in 15_000..60_000)
        val isId3 = String(mp3, 0, 3, Charsets.US_ASCII) == "ID3"
        val isMpegFrame = (mp3[0].toInt() and 0xFF) == 0xFF && (mp3[1].toInt() and 0xE0) == 0xE0
        assertTrue("不是有效 MP3", isId3 || isMpegFrame)
    }

    @Test
    fun htmlEmbedsFive3dActionsAndVideoOnce() {
        val html = sampleHtml()
        assertTrue(html.contains("<!-- ${MonthlyReportHtml.VERSION_MARKER} -->"))
        assertTrue(html.contains("monthly-report:1.45"))
        assertFalse("不能再出现任何手绘 SVG", html.contains("<svg"))
        assertFalse("v1.43 的低清 GIF 不能再出现", html.contains("data:image/gif;base64,"))
        assertFalse("旧 GIF 交互必须清理", html.contains("frogLaugh") || html.contains("playOriginalGif"))
        assertFalse("旧手绘动画类不能残留", html.contains("frog-all") || html.contains("stage-giggle"))

        // 1 张静止奶蛙 + 8 个奶家人 = 9 份不同的内联 WEBP
        val webpUris = Regex("data:image/webp;base64,[A-Za-z0-9+/=]+").findAll(html).map { it.value }.toSet()
        assertEquals("应有 9 张互不相同的原版透明立绘", 9, webpUris.size)
        for (uri in webpUris) {
            val bytes = Base64.getDecoder().decode(uri.substringAfter("base64,"))
            assertTrue(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF")
            assertTrue(String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP")
            assertTrue("透明立绘不应超过 100KB", bytes.size < 100_000)
        }

        // 720p 3D 原片：只内联一次，页面通过 video + 时间段切换 5 种热门形态
        val mp4Uris = Regex("data:video/mp4;base64,[A-Za-z0-9+/=]+").findAll(html).map { it.value }.toList()
        assertEquals("3D 原片只内联一次（靠改 currentTime 播 5 段，不能重复塞 5 份）", 1, mp4Uris.size)
        val mp4Bytes = Base64.getDecoder().decode(mp4Uris[0].substringAfter("base64,"))
        assertTrue(String(mp4Bytes, 4, 4, Charsets.US_ASCII) == "ftyp")
        assertTrue(mp4Bytes.size in 600_000..900_000)
        assertTrue(html.contains("id=\"frogVideo\""))
        assertTrue(html.contains("muted playsinline webkit-playsinline preload=\"auto\""))
        assertTrue("白底视频必须用正片叠底融入奶油舞台", html.contains("mix-blend-mode:multiply"))
        assertTrue(html.contains("id=\"frogScreen\""))

        // 5 个热门形态按钮 + 动作时间轴
        for (label in listOf("仰头捧腹", "弯腰狂笑", "抱头大笑", "后仰大笑", "躺地蹬腿")) {
            assertTrue("缺少热门形态 $label", html.contains(label))
        }
        for (i in 0..4) {
            assertTrue("缺少第 $i 个形态按钮", html.contains("data-act=\"$i\""))
        }
        assertTrue(html.contains("var ACTIONS = ["))
        assertTrue(html.contains("start: 1.50, end: 3.62, loop: true"))
        assertTrue(html.contains("start: 3.55, end: 5.25, loop: true"))
        assertTrue(html.contains("start: 6.30, end: 8.62, loop: true"))
        assertTrue(html.contains("start: 10.30, end: 12.15, loop: true"))
        assertTrue(html.contains("start: 13.20, end: 17.42, loop: false"))
        assertTrue(html.contains("video.currentTime = act.start"))
        assertTrue(html.contains("requestAnimationFrame(guard)"))
        assertTrue(html.contains("loadedmetadata"))
        assertTrue(html.contains("visibilitychange"))

        // 原版狂笑声音 + v1.45 的 8 首奶家人专属音效/音乐：共 9 份互不相同的 MP3，各自只内联一次
        val audioUris = Regex("data:audio/mpeg;base64,[A-Za-z0-9+/=]+").findAll(html).map { it.value }.toSet()
        val audioCount = Regex("data:audio/mpeg;base64,[A-Za-z0-9+/=]+").findAll(html).count()
        assertEquals(9, audioCount)
        assertEquals(9, audioUris.size)
        assertTrue(html.contains("id=\"laughAudio\""))
        assertTrue(html.contains("audio.currentTime = 0"))
        assertTrue(html.contains("audio.play()"))
        assertTrue(html.contains("LAUGH_MS = 4400"))

        // 单文件离线且尺寸可控（v1.45 增加 8 首内联奶家人专属音效，约 1.7MB）
        assertTrue("月报 HTML 体积异常：${html.length}", html.length in 1_350_000..1_950_000)
        assertFalse(html.contains("src=\"http"))
        assertFalse(html.contains("href=\"http"))
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("<iframe"))
    }

    @Test
    fun missingAnyOriginalAssetFailsLoudly() {
        val d = MonthlyReportBuilder.build(
            "2026-12", emptyList(), emptyList(), emptyMap(),
            generatedAt = System.currentTimeMillis(), zone = zone,
        )
        try {
            MonthlyReportHtml.render(d, emptyMap())
            fail("缺少素材时必须直接抛错，不能悄悄退回占位图")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("缺少月报原版素材"))
        }
    }
}