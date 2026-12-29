package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TxRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64

/** v1.45：8 位奶家人都有专属动画，并且每位都有互不相同的专属音效/音乐；与主奶蛙互斥播放 */
class V145MonthlyFamilyTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    // id -> 奶家人名 / 卡面音效名 / 气泡 / 文件名 / CSS keyframe 前缀
    private data class Fam(
        val id: String,
        val name: String,
        val title: String,
        val sfx: String,
        val file: String,
        val cap: String,
    )

    private val families = listOf(
        Fam("egg", "奶蛋", "碎壳波尔卡", "咔哒！", "fam_egg.mp3", "Egg"),
        Fam("mouse", "奶鼠", "偷吃小夜曲", "吱吱！", "fam_mouse.mp3", "Mouse"),
        Fam("bean", "奶豆", "蹦豆木琴", "啵嘤！", "fam_bean.mp3", "Bean"),
        Fam("dog", "奶狗", "汪汪摇铃曲", "汪汪！", "fam_dog.mp3", "Dog"),
        Fam("fen", "奶粉", "叉腰号角", "哼！", "fam_fen.mp3", "Fen"),
        Fam("chicken", "奶鸡", "咯咯哒圆舞曲", "咯咯哒！", "fam_chicken.mp3", "Chicken"),
        Fam("dounai", "豆奶", "豆奶气泡爵士", "咕嘟～", "fam_dounai.mp3", "Dounai"),
        Fam("xiaowa", "小奶蛙", "八音盒摇篮曲", "呱～", "fam_xiaowa.mp3", "Xiaowa"),
    )

    private fun assets(): Map<String, ByteArray> {
        val dir = File("src/main/assets/monthly_report")
        assertTrue("素材目录不存在：${dir.absolutePath}", dir.isDirectory)
        val map = dir.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readBytes() }
        for (name in MonthlyReportAssets.REQUIRED) {
            assertTrue("缺少素材 $name", map[name]?.isNotEmpty() == true)
        }
        return map
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun isMp3(bytes: ByteArray): Boolean {
        val isId3 = bytes.size >= 3 && String(bytes, 0, 3, Charsets.US_ASCII) == "ID3"
        val isMpegFrame = bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0
        return isId3 || isMpegFrame
    }

    private fun sampleHtml(): String {
        val records = listOf(
            TxRecord(
                id = 1L, type = com.zhaoyao.lightledger.data.TYPE_EXPENSE, amountCents = 2500, categoryId = 1L,
                merchant = "示例大学 · 一卡通", timeMillis = LocalDateTime.of(2026, 12, 1, 12, 0).atZone(zone).toInstant().toEpochMilli(),
            ),
            TxRecord(
                id = 2L, type = com.zhaoyao.lightledger.data.TYPE_EXPENSE, amountCents = 1500, categoryId = 1L,
                merchant = "瑞幸咖啡", timeMillis = LocalDateTime.of(2026, 12, 3, 9, 0).atZone(zone).toInstant().toEpochMilli(),
            ),
        )
        val d = MonthlyReportBuilder.build(
            "2026-12", records,
            listOf(Category(id = 1L, name = "餐饮", emoji = "🍜")),
            mapOf("2026-12" to 100000L),
            generatedAt = LocalDateTime.of(2026, 12, 31, 23, 0).atZone(zone).toInstant().toEpochMilli(),
            zone = zone,
        )
        return MonthlyReportHtml.render(d, assets())
    }

    @Test
    fun eightFamilyMp3sAreValidDistinctAndListedAsRequired() {
        val map = assets()
        val digests = HashSet<String>()
        for (fam in families) {
            assertTrue("REQUIRED 缺少 ${fam.file}", MonthlyReportAssets.REQUIRED.contains(fam.file))
            val bytes = map[fam.file] ?: error("缺少奶家人专属音效 ${fam.file}")
            assertTrue("${fam.file} 体积异常：${bytes.size}", bytes.size in 20_000..40_000)
            assertTrue("${fam.file} 不是有效 MP3", isMp3(bytes))
            assertTrue("${fam.file} 只生成文件头没有音频数据", bytes.size > 1_000)
            val digest = sha256(bytes)
            assertTrue("${fam.file} 与其他奶家人音效重复，必须一人一首", digests.add(digest))
        }
        assertEquals("8 位奶家人各一首专属音效", 8, digests.size)
        // 主奶蛙官网原声也必须保留且不能与这 8 首重复
        val laugh = map.getValue("laugh.mp3")
        assertTrue("主奶蛙官网原声与奶家人音效重复", digests.add(sha256(laugh)))
        assertTrue("laugh.mp3 不是有效 MP3", isMp3(laugh))
    }

    @Test
    fun familyCardsAllHaveIdleAndTapAnimationsAndOwnSound() {
        val html = sampleHtml()
        assertTrue(html.contains("<!-- ${MonthlyReportHtml.VERSION_MARKER} -->"))
        assertTrue(html.contains("monthly-report:1.45"))

        // 8 张奶家人卡全部可点击（role/tabindex），不是静态图片
        val cardTags = Regex("<div class=\"fam-card\" role=\"button\" tabindex=\"0\" data-fam=\"").findAll(html).count()
        assertEquals("应有 8 张可点击的奶家人卡片", 8, cardTags)
        val cardCount = Regex("class=\"fam-card\"").findAll(html).count()
        assertEquals(8, cardCount)
        val famAudioTags = Regex("<audio class=\"fam-audio\" preload=\"auto\" src=\"data:audio/mpeg;base64,[A-Za-z0-9+/=]+\"></audio>").findAll(html).count()
        assertEquals("每位奶家人必须各有 1 个内联音效 audio 标签", 8, famAudioTags)

        for (fam in families) {
            assertTrue("缺少 ${fam.name} 的 data-fam", html.contains("data-fam=\"${fam.id}\""))
            assertTrue("缺少 ${fam.name} 的专属气泡", html.contains("data-sfx=\"${fam.sfx}\""))
            assertTrue("缺少 ${fam.name} 的专属音效名", html.contains("♪ ${fam.title}"))
            assertTrue("缺少 ${fam.name} 的无障碍点击说明", html.contains("点一下${fam.name}，播放专属动画和专属音效：${fam.title}"))
            assertTrue("缺少 ${fam.name} 的待机动画", html.contains("@keyframes fam${fam.cap}Idle{"))
            assertTrue("缺少 ${fam.name} 的点击动画", html.contains("@keyframes fam${fam.cap}Play{"))
            assertTrue(
                "缺少 ${fam.name} 的待机动画绑定",
                html.contains(".fam-card[data-fam=\"${fam.id}\"] .fam-img{animation:fam${fam.cap}Idle"),
            )
            assertTrue(
                "缺少 ${fam.name} 的点击动画绑定",
                html.contains(".fam-card.is-playing[data-fam=\"${fam.id}\"] .fam-img{animation-name:fam${fam.cap}Play}"),
            )
            assertTrue("缺少 ${fam.name} 的名字", html.contains(fam.name))
        }

        // 8 个角色 + 主奶蛙都不应相同：CSS 里至少 16 个不同 keyframes（8 待机 + 8 点击 + 音符/徽章）
        val keyframes = Regex("@keyframes\\s+(fam[A-Za-z0-9]+)\\s*\\{").findAll(html).map { it.groupValues[1] }.toSet()
        assertTrue("奶家人动画 keyframes 数量不足：${keyframes.size}", keyframes.size >= 18)
        for (fam in families) {
            assertTrue(keyframes.contains("fam${fam.cap}Idle"))
            assertTrue(keyframes.contains("fam${fam.cap}Play"))
        }
        assertTrue(keyframes.contains("famNote"))
        assertTrue(keyframes.contains("famBadgePop"))

        // 卡面提示、音符、气泡、音效标签和播放态样式
        assertTrue(html.contains("点每位奶家人：专属动画 + 专属音效/音乐（8 位各不相同）"))
        assertTrue(html.contains("class=\"fam-notes\""))
        assertTrue(html.contains("class=\"fam-badge\""))
        assertTrue(html.contains("class=\"fam-bubble\""))
        assertTrue(html.contains("class=\"fam-snd\""))
        assertTrue(html.contains(".fam-card.is-playing .fam-img{"))
        assertTrue(html.contains(".fam-card.is-playing .fam-notes i{animation:famNote"))
        assertTrue(html.contains(".fam-card.is-playing .fam-bubble{opacity:1"))
        assertTrue(html.contains(".fam-card.is-playing .fam-snd{background:var(--butter)"))
    }

    @Test
    fun htmlEmbedsEachFamilyMp3ExactlyOnceAndMatchesAssets() {
        val map = assets()
        val html = sampleHtml()
        val uris = Regex("data:audio/mpeg;base64,[A-Za-z0-9+/=]+").findAll(html).map { it.value }.toList()
        assertEquals("主奶蛙原声 1 首 + 奶家人专属音效 8 首 = 9 份内联音频", 9, uris.size)
        assertEquals("9 份音频必须互不相同（各自只内联一次）", 9, uris.toSet().size)
        val decoded = uris.map { Base64.getDecoder().decode(it.substringAfter("base64,")) }.map { sha256(it) }.toSet()
        for (fam in families) {
            assertTrue("HTML 中缺少 ${fam.name} 的专属音效 ${fam.file}", decoded.contains(sha256(map.getValue(fam.file))))
        }
        assertTrue("HTML 中缺少主奶蛙官网原声", decoded.contains(sha256(map.getValue("laugh.mp3"))))
    }

    @Test
    fun jsPlaysOneFamilyAtATimeAndStopsOnFrogBackgroundAndReclick() {
        val html = sampleHtml()
        assertTrue(html.contains("var FAMILY_MS = 3000;"))
        assertTrue(html.contains("function stopFamily()"))
        assertTrue(html.contains("function playFamily(card)"))
        assertTrue(html.contains("var famCards = Array.prototype.slice.call(document.querySelectorAll('.fam-card'));"))
        assertTrue(html.contains("var famAudios = Array.prototype.slice.call(document.querySelectorAll('.fam-audio'));"))

        // 点奶家人：先停主奶蛙原声/视频，再停其他奶家人，重新触发同卡动画并播放自己的音效
        assertTrue(html.contains("if (playing) stopLaughing();"))
        assertTrue(html.contains("if (audio) { try { audio.pause(); audio.currentTime = 0; } catch (e) {} }"))
        assertTrue(html.contains("stopFamily();"))
        assertTrue(html.contains("card.classList.remove('is-playing');"))
        assertTrue(html.contains("void card.offsetWidth;"))
        assertTrue(html.contains("card.classList.add('is-playing');"))
        assertTrue(html.contains("var famAudio = card.querySelector('.fam-audio');"))
        assertTrue(html.contains("famAudio.currentTime = 0;"))
        assertTrue(html.contains("var p = famAudio.play();"))
        assertTrue(html.contains("famTimer = setTimeout(function () {"))
        assertTrue(html.contains("card.addEventListener('click', function () { playFamily(card); })"))
        assertTrue(html.contains("card.addEventListener('keydown', onFamilyKey)"))
        assertTrue(html.contains("e.keyCode === 13 || e.keyCode === 32"))

        // 互斥：点主奶蛙和 5 个形态按钮都会停掉奶家人；切后台视频、原声、奶家人音效全部停
        val stopCalls = Regex("stopFamily\\(\\);").findAll(html).count()
        assertTrue("stopFamily() 调用点不足：$stopCalls", stopCalls >= 4)
        assertTrue(html.contains("function onFrogClick() {\n    stopFamily();"))
        assertTrue(html.contains("if (document.hidden) {\n      if (playing) stopLaughing();\n      stopFamily();\n    }"))
        assertTrue(html.contains("for (var j = 0; j < famAudios.length; j++)"))
        assertTrue(html.contains("famAudios[j].pause(); famAudios[j].currentTime = 0;"))
    }

    @Test
    fun emptyMonthStillRendersAllEightInteractiveFamilyCards() {
        val d = MonthlyReportBuilder.build(
            "2026-12", emptyList(), emptyList(), emptyMap(),
            generatedAt = LocalDateTime.of(2026, 12, 31, 23, 0).atZone(zone).toInstant().toEpochMilli(),
            zone = zone,
        )
        val html = MonthlyReportHtml.render(d, assets())
        assertEquals(8, Regex("class=\"fam-card\"").findAll(html).count())
        for (fam in families) {
            assertTrue(html.contains("data-fam=\"${fam.id}\""))
            assertTrue(html.contains("♪ ${fam.title}"))
        }
        // 仍完全离线
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("<iframe"))
        assertFalse(html.contains("src=\"http"))
        assertFalse(html.contains("href=\"http"))
        assertTrue("月报 HTML 体积异常：${html.length}", html.length in 1_350_000..1_950_000)
    }
}
