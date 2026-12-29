package com.zhaoyao.lightledger.util

/**
 * v1.35：无障碍补漏策略的纯逻辑部分。
 * - 自动补漏触发时机：打开轻记 / 通知监听恢复时，30 分钟内最多自动补一次；
 *   如果刚有「支付类通知没解析成功」的漏单提示，可 2 分钟后提前补一次。
 * - 微信支付页 OCR 重试时机：页面还在加载 / 文字很少 / 含有支付关键词但尚未解析成功时多试几次，
 *   普通聊天列表等有大量无关文字的页面不反复 OCR（隐私 + 省电）。
 */
object CatchupPolicy {
    const val AUTO_INTERVAL_MS = 30 * 60_000L
    const val HINT_INTERVAL_MS = 2 * 60_000L

    fun shouldAutoRun(
        now: Long,
        lastAutoAt: Long,
        hintAt: Long,
        intervalMs: Long = AUTO_INTERVAL_MS,
        manualStopAt: Long = 0L,
        autoEnabled: Boolean = true,
    ): Boolean {
        // v1.40：自动补漏开关默认关闭；只有用户主动打开开关后才允许任何自动触发（手动点「一键补漏」不受此限制）
        if (!autoEnabled) return false
        // v1.37：用户手动点过「一键停止补漏」后，30 分钟内不再自动重启补漏（手动再点补漏不受限制）
        if (manualStopAt > 0L) {
            if (now < manualStopAt) return true
            if (now - manualStopAt < intervalMs) return false
        }
        if (lastAutoAt <= 0L) return true
        // 用户手动改过系统时间导致 lastAutoAt 在未来：不要被卡死到「未来时间」才允许自动补漏
        if (now < lastAutoAt) return true
        val elapsed = now - lastAutoAt
        if (elapsed >= intervalMs) return true
        // 未解析支付通知的提示出现在上次自动补漏之后，并已过去 2 分钟：提前补一次
        return hintAt > lastAutoAt && now >= hintAt && (now - hintAt) >= HINT_INTERVAL_MS
    }

    /**
     * v1.47：用户手动点「一键补漏」时，微信和支付宝两个平台都要查。
     * 以前 requestCatchup 复用了通知监听的 pay_watch_wechat / pay_watch_alipay 开关，
     * 只要微信通知开关被关掉，补漏就会静默跳过微信只查支付宝；补漏是只读账单列表，不应受通知开关影响。
     */
    fun manualCatchupSources(
        requested: List<String>,
        wechatInstalled: Boolean,
        alipayInstalled: Boolean,
    ): List<String> {
        val wanted = if (requested.isEmpty()) listOf("wechat", "alipay") else requested
        val out = ArrayList<String>()
        for (raw in wanted) {
            val s = raw.trim().lowercase()
            if (s in out) continue
            val ok = when (s) {
                "wechat" -> wechatInstalled
                "alipay" -> alipayInstalled
                else -> false
            }
            if (ok) out.add(s)
        }
        return out
    }

    fun shouldRetryPayOcr(attempt: Int, container: Boolean, textCount: Int, sawPayHint: Boolean): Boolean {
        if (attempt >= 4) return false
        if (sawPayHint) return true
        if (textCount == 0) return container
        return container && textCount <= 4
    }

    /** 只看「支付/转账已经完成」的结果页关键词；聊天列表里的「微信支付」服务号不会命中，避免反复 OCR */
    fun looksPayRelated(texts: List<String>): Boolean {
        val hints = listOf(
            "支付成功", "付款成功", "交易成功", "支付完成", "已支付", "已转账", "转账成功", "转账完成",
            "对方已收款", "查看账单详情", "微信支付凭证", "支付凭证", "收款方", "转账给", "转账金额",
        )
        return texts.any { t -> hints.any { t.contains(it) } }
    }

    /**
     * v1.36：微信首页顶部标题；有未读消息时 OCR 会读成「微信(1)」「微信（3）」甚至「微信 1」，
     * 以前只认完全等于「微信」导致有未读时永远判断「没有回到首页」，补漏直接中止。
     */
    fun isWechatHomeTitle(raw: String): Boolean {
        val t = raw.replace(Regex("\\s+"), "").trim { !it.isLetterOrDigit() }
        if (t == "微信") return true
        return Regex("^微信[（(]?\\d{1,2}[)）]?$").matches(t)
    }
}