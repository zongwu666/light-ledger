package com.zhaoyao.lightledger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateClientPickTest {
    private fun release(code: Int, name: String) = RemoteRelease(
        versionCode = code,
        versionName = name,
        date = "2026-12-25",
        title = "测试版本 $name",
        points = emptyList(),
        apkUrl = "https://example.com/app.apk",
        apkMirrorUrls = emptyList(),
        apkSize = 1L,
        sha256 = "",
        htmlUrl = "",
    )

    @Test
    fun keepsHigherVersionCodeWhenStaleMirrorReturnsFirst() {
        val stale = release(25, "1.24")
        val fresh = release(26, "1.25")
        assertEquals(stale, pickNewerRelease(null, stale))
        assertEquals(fresh, pickNewerRelease(stale, fresh))
        assertEquals(fresh, pickNewerRelease(fresh, stale))
        val sameCodeOther = release(26, "1.25-ab")
        org.junit.Assert.assertSame(fresh, pickNewerRelease(fresh, sameCodeOther))
    }

    @Test
    fun acceptsFirstReleaseWhenCurrentIsNull() {
        val only = release(1, "1.0")
        assertEquals(only, pickNewerRelease(null, only))
    }
}