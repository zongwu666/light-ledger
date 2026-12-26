package com.zhaoyao.lightledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.35：任意版本列表 releases.json 解析 */
class UpdateClientReleasesV135Test {

    @Test
    fun parsesWrappedReleasesSortedDescendingAndSkipsInvalid() {
        val json = """
            {"releases":[
              {"versionCode":34,"versionName":"1.33","date":"2026-12-26","title":"旧版","points":["a","b"],
               "apkUrl":"https://github.com/zongwu666/light-ledger/releases/download/v1.33/app.apk",
               "apkMirrorUrls":["https://mirror.example.com/app.apk","http://insecure.example.com/app.apk"],
               "apkSize":35000000,"sha256":"ABC123","htmlUrl":"https://github.com/zongwu666/light-ledger/releases/tag/v1.33"},
              {"versionCode":36,"versionName":"1.35","date":"2026-12-26","title":"新版","points":[],
               "apkUrl":"https://github.com/zongwu666/light-ledger/releases/download/v1.35/app.apk",
               "apkSize":36000000,"sha256":"def456"},
              {"versionCode":0,"versionName":"broken","apkUrl":"https://example.com/x.apk"},
              {"versionCode":20,"versionName":"1.20","apkUrl":"http://not-https.example.com/x.apk"}
            ]}
        """.trimIndent()
        val list = UpdateClient.parseReleases(json)
        assertEquals(2, list.size)
        assertEquals(36, list[0].versionCode)
        assertEquals("1.35", list[0].versionName)
        assertEquals(34, list[1].versionCode)
        assertEquals(listOf("https://mirror.example.com/app.apk"), list[1].apkMirrorUrls)
        assertEquals("abc123", list[1].sha256)
        assertEquals(35000000L, list[1].apkSize)
        assertEquals("旧版", list[1].title)
        assertEquals(listOf("a", "b"), list[1].points)
        assertEquals(UpdateClient.RELEASES_URL, list[0].htmlUrl)
    }

    @Test
    fun parsesBareArrayAndDeduplicatesVersionCode() {
        val json = """
            [
              {"versionCode":35,"versionName":"1.34","apkUrl":"https://example.com/a.apk","apkSize":1},
              {"versionCode":35,"versionName":"1.34-dup","apkUrl":"https://example.com/b.apk","apkSize":2},
              {"versionCode":18,"versionName":"1.18","title":"v1.18","apkUrl":"https://example.com/c.apk"}
            ]
        """.trimIndent()
        val list = UpdateClient.parseReleases(json)
        assertEquals(2, list.size)
        assertEquals(listOf(35, 18), list.map { it.versionCode })
        assertEquals("1.34", list[0].versionName)
        assertEquals("v1.18", list[1].title)
        assertTrue(list[1].points.isEmpty())
    }
}