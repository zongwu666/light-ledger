package com.zhaoyao.lightledger.util

/**
 * v1.15 无障碍导航的安全规则（纯函数，便于单元测试）。
 *
 * 所有「能不能点 / 是不是敏感页 / 文字是否匹配」的判断都集中在这里：
 *  - 只允许导航白名单里的文字（含「更多」菜单和「用于个人对账」）；
 *  - 待点击容器里出现付款/确认/申请/邮箱/密码等词直接拒绝；
 *  - 页面出现身份验证 / 支付密码 / 验证码 / 邮箱输入等词立即停手。
 * 不包含任何系统设置、支付、输入文字相关的操作。
 */
object NavSafety {

    /** 右上角「更多」菜单按钮可能出现的文字（微信是「···」，支付宝常见「更多」） */
    val MORE_LABELS = listOf("更多", "更多功能", "更多选项", "菜单", "···", "…", "...")

    /** 允许点击的导航文字白名单 */
    val ALLOWED_NAV_LABELS: Set<String> = setOf(
        "我", "我的", "服务", "钱包", "账单",
        // v1.36：微信补漏走「微信支付」会话 → 我的账单 → 账单明细（不经过钱包支付密码验证）
        "我的账单", "账单明细",
        "常见问题", "下载账单", "账单下载", "交易流水证明", "开具交易流水证明",
        "用于个人对账",
    ) + MORE_LABELS

    /**
     * 待点击容器内出现这些词就拒绝点击（付款、确认、输入、密码、申请提交类）。
     * 注意：白名单 label 本身不能包含其中任何词（单元测试会校验）。
     */
    val FORBIDDEN_WORDS: List<String> = listOf(
        "支付", "付款", "转账", "收款", "红包", "提现", "充值", "购买", "下单", "确认", "提交",
        "开通", "授权", "免密", "签约", "还款", "借钱", "借呗", "花呗", "理财", "基金", "保险",
        "设置", "管理", "退出", "登录", "注册", "注销", "删除", "解绑", "挂失", "领取", "立即",
        "同意", "允许", "开启", "关闭", "取消", "发送", "分享", "扫一扫", "二维码", "条形码",
        "银行卡", "绑卡", "身份验证", "验证码", "验证", "密码", "自动扣款", "扣款", "续费", "升级",
        "兑换", "核销", "评价", "投诉", "下一步", "提交申请", "解压密码",
        "申请", "确定", "邮箱", "电子邮箱", "刷脸", "人脸", "解压码", "填写", "输入",
    )

    /** 页面上只要出现这些词，就说明已经到身份验证 / 邮箱 / 密码步骤：立即停止一切自动点击 */
    val CREDENTIAL_WORDS: List<String> = listOf(
        "身份验证", "支付密码", "请输入密码", "密码", "验证码", "短信验证", "输入邮箱", "填写邮箱",
        "电子邮箱", "邮箱地址", "解压密码", "解压码", "刷脸", "人脸识别", "人脸验证",
    )

    /**
     * v1.18：支付宝「开具交易流水证明 → 用于个人对账」自己的后续按钮。
     * 只在支付宝该流程里、且页面满足前置条件（非密码/邮箱/输入框页）时才允许，不影响其他页面。
     * 「申请」只提交免费的流水证明申请；「下一步」只从时间范围页进入填邮箱页，轻记到邮箱输入页即停手。
     */
    val ALIPAY_STATEMENT_LABELS: Set<String> = setOf(
        "申请", "下一步", "自定义", "全部交易", "确定", "取消",
        "开始日期", "结束日期", "开始时间", "结束时间", "近一年", "最近一年",
    )

    fun isAlipayStatementLabel(label: String): Boolean = label in ALIPAY_STATEMENT_LABELS

    fun isAllowedLabel(label: String): Boolean =
        label in ALLOWED_NAV_LABELS && FORBIDDEN_WORDS.none { label.contains(it) }

    fun isForbiddenText(text: String): Boolean =
        text.isNotBlank() && FORBIDDEN_WORDS.any { text.contains(it) }

    fun hasForbiddenTexts(texts: Collection<String>): Boolean = texts.any { isForbiddenText(it) }

    fun hasCredentialWords(texts: Collection<String>): Boolean =
        texts.any { t -> t.isNotBlank() && CREDENTIAL_WORDS.any { t.contains(it) } }

    /** 节点文字 / contentDescription（首段，如「更多，按钮」）是否匹配任一目标 label（完全匹配） */
    fun matchesLabel(exactText: String, desc: String, labels: Collection<String>): Boolean {
        val t = exactText.trim()
        val d = desc.trim()
        val dHead = d.split('，', ',').firstOrNull()?.trim().orEmpty()
        if (labels.any { it == t || it == d || it == dHead }) return true
        // 微信 / 支付宝右上角按钮的描述常见「更多操作」「更多选项，按钮」等，只在找「更多」菜单时允许前缀匹配
        if (labels.any { it == "更多" } && (t.startsWith("更多") || dHead.startsWith("更多"))) return true
        return false
    }
}