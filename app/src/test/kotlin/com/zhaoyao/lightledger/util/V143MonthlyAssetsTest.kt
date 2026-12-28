package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64
import javax.imageio.ImageIO

/** v1.43：月报改用原版透明奶蛙/奶家人图片 + 原版捧腹大笑 GIF + 官网狂笑原声的回归测试 */
class V143MonthlyAssetsTest {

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
    fun bundledAssetsAreOriginalTransparentFiles() {
        val map = assets()
        assertEquals(MonthlyReportAssets.REQUIRED.size, map.size)

        // 9 张透明立绘：全部是 RIFF/WEBP
        for (name in listOf(
            "idle.webp", "egg.webp", "mouse.webp", "bean.webp",
            "dog.webp", "fen.webp", "chicken.webp", "dounai.webp", "xiaowa.webp",
        )) {
            val b = map.getValue(name)
            assertTrue("$name 不是 WEBP", String(b, 0, 4, Charsets.US_ASCII) == "RIFF")
            assertTrue("$name 不是 WEBP", String(b, 8, 4, Charsets.US_ASCII) == "WEBP")
        }

        // 捧腹大笑 GIF：180×180、25 帧循环、四角透明，且带 Netscape 循环块
        val gifBytes = map.getValue("laugh.gif")
        assertTrue(String(gifBytes, 0, 6, Charsets.US_ASCII).startsWith("GIF8"))
        val rawGif = String(gifBytes, Charsets.ISO_8859_1)
        assertTrue("GIF 应无限循环", rawGif.contains("NETSCAPE2.0"))
        val reader = ImageIO.getImageReadersByFormatName("gif").next()
        ImageIO.createImageInputStream(ByteArrayInputStream(gifBytes)).use { iis ->
            reader.input = iis
            assertEquals(180, reader.getWidth(0))
            assertEquals(180, reader.getHeight(0))
            assertEquals(25, reader.getNumImages(true))
        }
        reader.dispose()
        val decoded = ImageIO.read(ByteArrayInputStream(gifBytes))
        assertEquals(0, (decoded.getRGB(0, 0) ushr 24) and 0xFF)

        // 官网原声：4.3s mp3，24k/48kbps 单声道约 20~40KB
        val mp3 = map.getValue("laugh.mp3")
        assertTrue("MP3 太小，可能被截空", mp3.size in 15_000..60_000)
        val isId3 = String(mp3, 0, 3, Charsets.US_ASCII) == "ID3"
        val isMpegFrame = (mp3[0].toInt() and 0xFF) == 0xFF && (mp3[1].toInt() and 0xE0) == 0xE0
        assertTrue("不是有效 MP3", isId3 || isMpegFrame)
    }

    @Test
    fun htmlEmbedsOriginalImagesGifAndAudioOnceAndNeverHandDrawnSvg() {
        val html = sampleHtml()
        assertTrue(html.contains("<!-- ${MonthlyReportHtml.VERSION_MARKER} -->"))
        assertFalse("不能再出现任何手绘 SVG", html.contains("<svg"))
        assertFalse("不能残留旧手绘动画类", html.contains("frog-all") || html.contains("stage-giggle"))

        // 1 张静止奶蛙 + 8 个奶家人 = 9 份不同的内联 WEBP
        val webpUris = Regex("data:image/webp;base64,[A-Za-z0-9+/=]+").findAll(html).map { it.value }.toSet()
        assertEquals("应有 9 张互不相同的原版透明立绘", 9, webpUris.size)
        for (uri in webpUris) {
            val bytes = Base64.getDecoder().decode(uri.substringAfter("base64,"))
            assertTrue(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF")
            assertTrue(String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP")
            assertTrue("透明立绘不应超过 100KB", bytes.size < 100_000)
        }

        // 原版捧腹大笑 GIF：只内联一次（JS 通过 cloneNode + 复用 src 重播，不重复 base64）
        val gifCount = Regex("data:image/gif;base64,[A-Za-z0-9+/=]+").findAll(html).count()
        assertEquals(1, gifCount)
        assertTrue(html.contains("id=\"frogLaugh\""))
        assertTrue(html.contains("playOriginalGif()"))
        assertTrue(html.contains("cloneNode(false)"))

        // 原版狂笑声音：只内联一次，点击同步 play，且 4.4s 后收起 GIF
        val audioCount = Regex("data:audio/mpeg;base64,[A-Za-z0-9+/=]+").findAll(html).count()
        assertEquals(1, audioCount)
        assertTrue(html.contains("id=\"laughAudio\""))
        assertTrue(html.contains("audio.currentTime = 0"))
        assertTrue(html.contains("audio.play()"))
        assertTrue(html.contains("LAUGH_MS = 4400"))

        // 单文件离线且尺寸可控（WebView loadData 约 0.5MB）
        assertTrue("月报 HTML 体积异常：${html.length}", html.length in 350_000..1_000_000)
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