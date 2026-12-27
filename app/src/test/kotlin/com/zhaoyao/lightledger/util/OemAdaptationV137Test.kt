package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.37：主流安卓品牌识别 + 自启动 / 后台管理入口适配 */
class OemAdaptationV137Test {

    @Test
    fun xiaomiFamilyIsRecognized() {
        assertEquals(A11ySetup.OemFamily.XIAOMI, A11ySetup.oemFamily("Xiaomi", "Redmi"))
        assertEquals(A11ySetup.OemFamily.XIAOMI, A11ySetup.oemFamily("Xiaomi", "POCO"))
        assertEquals(A11ySetup.OemFamily.XIAOMI, A11ySetup.oemFamily("Xiaomi", "Xiaomi"))
    }

    @Test
    fun huaweiAndHonorAreRecognizedSeparately() {
        assertEquals(A11ySetup.OemFamily.HUAWEI, A11ySetup.oemFamily("HUAWEI", "HUAWEI"))
        assertEquals(A11ySetup.OemFamily.HONOR, A11ySetup.oemFamily("HONOR", "HONOR"))
        assertEquals(A11ySetup.OemFamily.HONOR, A11ySetup.oemFamily("HONOR", "HIHONOR"))
    }

    @Test
    fun oppoFamilyIsRecognized() {
        assertEquals(A11ySetup.OemFamily.OPPO, A11ySetup.oemFamily("OPPO", "OPPO"))
        assertEquals(A11ySetup.OemFamily.OPPO, A11ySetup.oemFamily("OnePlus", "OnePlus"))
        assertEquals(A11ySetup.OemFamily.OPPO, A11ySetup.oemFamily("realme", "realme"))
        assertEquals(A11ySetup.OemFamily.OPPO, A11ySetup.oemFamily("OPLUS", "OPPO"))
    }

    @Test
    fun vivoFamilyIsRecognized() {
        assertEquals(A11ySetup.OemFamily.VIVO, A11ySetup.oemFamily("vivo", "vivo"))
        assertEquals(A11ySetup.OemFamily.VIVO, A11ySetup.oemFamily("vivo", "iQOO"))
    }

    @Test
    fun samsungAndUnknownAreRecognized() {
        assertEquals(A11ySetup.OemFamily.SAMSUNG, A11ySetup.oemFamily("samsung", "samsung"))
        assertEquals(A11ySetup.OemFamily.OTHER, A11ySetup.oemFamily("Google", "google"))
        assertEquals(A11ySetup.OemFamily.OTHER, A11ySetup.oemFamily(null, null))
    }

    @Test
    fun displayNameAndManualPathHintCoverEveryFamily() {
        val names = A11ySetup.OemFamily.entries.map { A11ySetup.oemDisplayName(it) }
        assertTrue(names.all { it.isNotBlank() })
        assertEquals(names.size, names.toSet().size)

        A11ySetup.OemFamily.entries.forEach { family ->
            val hint = A11ySetup.oemStartupPathHint(family)
            assertTrue("empty hint for $family", hint.isNotBlank())
            assertTrue("hint should mention 设置 for $family", hint.contains("设置"))
        }
        assertTrue(A11ySetup.oemStartupPathHint(A11ySetup.OemFamily.XIAOMI).contains("自启动"))
        assertTrue(A11ySetup.oemStartupPathHint(A11ySetup.OemFamily.HUAWEI).contains("应用启动管理"))
        assertTrue(A11ySetup.oemStartupPathHint(A11ySetup.OemFamily.HONOR).contains("应用启动管理"))
        assertTrue(A11ySetup.oemStartupPathHint(A11ySetup.OemFamily.OPPO).contains("后台运行"))
        assertTrue(A11ySetup.oemStartupPathHint(A11ySetup.OemFamily.VIVO).contains("自启动"))
        assertTrue(A11ySetup.oemStartupPathHint(A11ySetup.OemFamily.SAMSUNG).contains("不受限制"))
    }
}