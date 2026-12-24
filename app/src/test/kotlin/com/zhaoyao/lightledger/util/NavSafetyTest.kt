package com.zhaoyao.lightledger.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.15 无障碍导航安全规则单测：白名单、敏感词、页面锚点匹配 */
class NavSafetyTest {

    @Test
    fun whitelistLabelsAreAllowedAndConflictFree() {
        val labels = listOf(
            "我", "我的", "服务", "钱包", "账单", "常见问题", "下载账单", "账单下载",
            "交易流水证明", "开具交易流水证明", "用于个人对账", "更多",
        )
        labels.forEach { label ->
            assertTrue("应允许: $label", NavSafety.isAllowedLabel(label))
            assertFalse("白名单 label 不应命中禁用词: $label", NavSafety.isForbiddenText(label))
        }
        assertFalse(NavSafety.isAllowedLabel("申请"))
        assertFalse(NavSafety.isAllowedLabel("下一步"))
        assertFalse(NavSafety.isAllowedLabel("确认支付"))
        assertFalse(NavSafety.isAllowedLabel("转账"))
    }

    @Test
    fun forbiddenTextsCoverPaymentAndCredentialButtons() {
        listOf(
            "立即支付", "确认转账", "提交申请", "下一步", "输入邮箱", "身份验证", "获取验证码",
            "设置", "开通免密支付", "自动扣款", "解压密码", "确定",
        ).forEach { text ->
            assertTrue("应拦截: $text", NavSafety.isForbiddenText(text))
        }
        assertFalse(NavSafety.isForbiddenText("用于个人对账"))
        assertFalse(NavSafety.isForbiddenText("下载账单"))
    }

    @Test
    fun credentialPageDetectionStopsImmediately() {
        assertTrue(NavSafety.hasCredentialWords(listOf("身份验证", "请输入支付密码")))
        assertTrue(NavSafety.hasCredentialWords(listOf("填写邮箱")))
        assertTrue(NavSafety.hasCredentialWords(listOf("短信验证码已发送")))
        assertFalse(NavSafety.hasCredentialWords(listOf("选择账单时间", "近1月", "近3月", "用于个人对账")))
        assertFalse(NavSafety.hasCredentialWords(listOf("下载账单", "用于个人对账", "用作证明材料")))
    }

    @Test
    fun matchesLabelHandlesExactAndMoreDescriptions() {
        assertTrue(NavSafety.matchesLabel("我", "", listOf("我")))
        assertTrue(NavSafety.matchesLabel("更多", "", NavSafety.MORE_LABELS))
        assertTrue(NavSafety.matchesLabel("", "更多，按钮", NavSafety.MORE_LABELS))
        assertTrue(NavSafety.matchesLabel("", "更多操作", NavSafety.MORE_LABELS))
        assertTrue(NavSafety.matchesLabel("用于个人对账", "", listOf("用于个人对账")))
        // 前缀兜底只对「更多」生效，且不能误匹配正文里的“查找更多交易”
        assertFalse(NavSafety.matchesLabel("查找更多交易", "", NavSafety.MORE_LABELS))
        assertFalse(NavSafety.matchesLabel("服务中心", "", listOf("服务")))
        assertFalse(NavSafety.matchesLabel("全部账单", "", listOf("账单")))
    }
}