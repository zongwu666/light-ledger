package com.zhaoyao.lightledger.util

/**
 * v1.32：通知监听重连策略（纯逻辑，方便单测）。
 *
 * 调研发现：在小米 / 红米 / POCO（MIUI / HyperOS）上，应用主动调用
 * [android.service.notification.NotificationListenerService.requestRebind] 有可能把监听服务
 * 解绑后不再自动绑回，表现为「通知使用权开关还开着，但轻记再也收不到支付通知」。
 * 因此：
 *  - 小米系机型不做自动 requestRebind，改为在界面提示用户到系统设置把「通知使用权」关掉再打开一次；
 *  - 其他机型最多每 60 秒自动请求重绑一次，避免无障碍事件 / 回前台反复触发。
 */
object ListenerRebindPolicy {
    const val DEFAULT_COOLDOWN_MS = 60_000L
    /** 监听服务短暂断开后重新连上时，最多补处理最近 2 分钟内仍挂在通知栏里的支付通知 */
    const val ACTIVE_RECONCILE_WINDOW_MS = 120_000L

    private val XIAOMI_TOKENS = listOf("xiaomi", "redmi", "poco", "miui", "hyperos")

    fun isXiaomiFamily(manufacturer: String?, brand: String?, display: String? = null): Boolean {
        val hay = listOf(manufacturer, brand, display)
            .filterNotNull()
            .joinToString(" ")
            .lowercase()
        return XIAOMI_TOKENS.any { hay.contains(it) }
    }

    fun shouldAutoRebind(
        connected: Boolean,
        enabled: Boolean,
        manufacturer: String?,
        brand: String?,
        display: String? = null,
        nowMs: Long,
        lastAttemptMs: Long,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    ): Boolean {
        if (connected || !enabled) return false
        if (isXiaomiFamily(manufacturer, brand, display)) return false
        if (lastAttemptMs > 0L && nowMs >= lastAttemptMs && nowMs - lastAttemptMs < cooldownMs) return false
        return true
    }

    /** 通知的 postTime 是否可信（用于记账时间 / 断线补偿）：不能太旧，也不能明显来自未来 */
    fun isUsableEventTime(postTimeMs: Long, nowMs: Long, windowMs: Long = ACTIVE_RECONCILE_WINDOW_MS): Boolean =
        postTimeMs > 0L && postTimeMs >= nowMs - windowMs && postTimeMs <= nowMs + 60_000L

    /** 最多接受 24 小时内的延迟支付通知；超过就必须丢弃，不能按今天入账 */
    const val NOTIFICATION_RECORD_MAX_AGE_MS = 24 * 60 * 60 * 1000L

    /**
     * v1.46：通知自动记账专用时间——
     *  - 不能再用「旧通知的 postTime 超过 2 分钟就退回当前时间」的规则：系统重发 / 监听重连补送
     *    昨天的支付宝通知时会被改成今天的时间，导致「今天复制了昨天的账单」；
     *  - 24 小时内的延迟通知一律保留真实 postTime（这样去重能对上昨天的原账单）；
     *  - 超过 24 小时或来自未来的异常通知直接返回 null，丢弃不记。
     */
    fun notificationRecordTime(postTimeMs: Long, nowMs: Long): Long? = when {
        postTimeMs <= 0L -> nowMs
        postTimeMs > nowMs + 60_000L -> null
        nowMs - postTimeMs > NOTIFICATION_RECORD_MAX_AGE_MS -> null
        else -> postTimeMs
    }

    @Deprecated("通知记账改用 notificationRecordTime，避免旧通知被按当前时间重复记账")
    fun eventTimeOrNow(postTimeMs: Long, nowMs: Long): Long =
        if (isUsableEventTime(postTimeMs, nowMs)) postTimeMs else nowMs
}