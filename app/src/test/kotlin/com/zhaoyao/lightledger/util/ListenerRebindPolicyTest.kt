package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.32：小米 / 澎湃 OS 通知监听不自动 requestRebind、重连节流、通知时间可信度 */
class ListenerRebindPolicyTest {

    @Test
    fun detectsXiaomiFamilyFromManufacturerBrandOrDisplay() {
        assertTrue(ListenerRebindPolicy.isXiaomiFamily("Xiaomi", "Redmi", "HyperOS 4"))
        assertTrue(ListenerRebindPolicy.isXiaomiFamily("Xiaomi", "POCO", null))
        assertTrue(ListenerRebindPolicy.isXiaomiFamily("Xiaomi", "Xiaomi", "MIUI 14"))
        assertTrue(ListenerRebindPolicy.isXiaomiFamily(null, "Redmi", null))
        assertFalse(ListenerRebindPolicy.isXiaomiFamily("Google", "google", "Android 17"))
        assertFalse(ListenerRebindPolicy.isXiaomiFamily("HUAWEI", "HUAWEI", "HarmonyOS"))
        assertFalse(ListenerRebindPolicy.isXiaomiFamily(null, null, null))
    }

    @Test
    fun xiaomiNeverAutoRebinds() {
        assertFalse(
            ListenerRebindPolicy.shouldAutoRebind(
                connected = false, enabled = true,
                manufacturer = "Xiaomi", brand = "Redmi", display = "HyperOS 4",
                nowMs = 1_000_000L, lastAttemptMs = 0L,
            )
        )
    }

    @Test
    fun nonXiaomiAutoRebindIsThrottledAndSkipsConnectedOrDisabled() {
        val m = "Google"; val b = "google"
        assertFalse(ListenerRebindPolicy.shouldAutoRebind(true, true, m, b, null, 1_000_000L, 0L))
        assertFalse(ListenerRebindPolicy.shouldAutoRebind(false, false, m, b, null, 1_000_000L, 0L))
        assertTrue(ListenerRebindPolicy.shouldAutoRebind(false, true, m, b, null, 1_000_000L, 0L))
        assertFalse(ListenerRebindPolicy.shouldAutoRebind(false, true, m, b, null, 1_030_000L, 1_000_000L))
        assertTrue(ListenerRebindPolicy.shouldAutoRebind(false, true, m, b, null, 1_060_000L, 1_000_000L))
        // 时钟回拨时不因负数差被卡死
        assertTrue(ListenerRebindPolicy.shouldAutoRebind(false, true, m, b, null, 900_000L, 1_000_000L))
    }

    @Test
    fun eventTimeUsesRecentPostTimeAndFallsBackWhenStaleOrFuture() {
        val now = 10_000_000L
        assertEquals(now - 5_000L, ListenerRebindPolicy.eventTimeOrNow(now - 5_000L, now))
        assertEquals(now, ListenerRebindPolicy.eventTimeOrNow(now - 121_000L, now))
        assertEquals(now, ListenerRebindPolicy.eventTimeOrNow(now + 61_000L, now))
        assertEquals(now, ListenerRebindPolicy.eventTimeOrNow(0L, now))
    }

    @Test
    fun notificationRecordTimeNeverMovesOldNotificationToNow() {
        val now = 100_000_000_000L
        val yesterday = now - 20 * 3600_000L
        // v1.46：昨天的通知被系统重发时必须保留昨天时间，绝不能退回 now 记成今天
        assertEquals(yesterday, ListenerRebindPolicy.notificationRecordTime(yesterday, now))
        assertEquals(now - 5_000L, ListenerRebindPolicy.notificationRecordTime(now - 5_000L, now))
        // 超过 24 小时 / 未来异常通知直接丢弃
        assertNull(ListenerRebindPolicy.notificationRecordTime(now - 25 * 3600_000L, now))
        assertNull(ListenerRebindPolicy.notificationRecordTime(now + 61_000L, now))
        assertEquals(now, ListenerRebindPolicy.notificationRecordTime(0L, now))
    }

    @Test
    fun activeReconcileWindowIsTwoMinutes() {
        val now = 10_000_000L
        assertTrue(ListenerRebindPolicy.isUsableEventTime(now - 120_000L, now))
        assertFalse(ListenerRebindPolicy.isUsableEventTime(now - 120_001L, now))
        assertTrue(ListenerRebindPolicy.isUsableEventTime(now + 60_000L, now))
        assertFalse(ListenerRebindPolicy.isUsableEventTime(now + 60_001L, now))
    }
}