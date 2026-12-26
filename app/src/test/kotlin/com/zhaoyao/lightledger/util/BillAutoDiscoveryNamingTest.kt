package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** v1.31：自动移动账单到目标文件夹时，同名但内容不同的文件绝不覆盖旧账单 */
class BillAutoDiscoveryNamingTest {

    @Test
    fun noCollision_keepsOriginalName() {
        assertEquals("微信支付账单.csv", BillAutoDiscovery.uniqueNameFor("微信支付账单.csv", emptySet(), 1000L))
    }

    @Test
    fun sameNameTaken_addsTimestampAndKeepsExtension() {
        val taken = setOf("微信支付账单.csv")
        assertEquals("微信支付账单_1000.csv", BillAutoDiscovery.uniqueNameFor("微信支付账单.csv", taken, 1000L))
    }

    @Test
    fun timestampAlsoTaken_incrementsSuffixUntilFree() {
        val taken = setOf("微信支付账单.csv", "微信支付账单_1000.csv", "微信支付账单_1000_2.csv")
        assertEquals("微信支付账单_1000_3.csv", BillAutoDiscovery.uniqueNameFor("微信支付账单.csv", taken, 1000L))
        assertEquals("账单_1000", BillAutoDiscovery.uniqueNameFor("账单", setOf("账单"), 1000L))
    }
}