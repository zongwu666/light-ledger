package com.zhaoyao.lightledger.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.48：微信补漏 OCR 标题 / 底部 Tab 合并行识别，避免微信支付会话被漏掉而跳过微信 */
class V148WechatCatchupTest {

    @Test
    fun wechatPayChatTitleMatchesExactAndOcrMergedTimeOrBadge() {
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付 09:12"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付昨天 21:37"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付昨天21:37"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付3"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付(2)"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付星期三"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付12/29"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付11月2日"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付凭证"))
        assertTrue(CatchupPolicy.isWechatPayChatTitle("微信支付微信支付凭证"))
    }

    @Test
    fun wechatPayChatTitleRejectsMessagePreviewsAndOtherPages() {
        assertFalse(CatchupPolicy.isWechatPayChatTitle("微信支付收款到账100元"))
        assertFalse(CatchupPolicy.isWechatPayChatTitle("微信支付凭证已生成，点击查看"))
        assertFalse(CatchupPolicy.isWechatPayChatTitle("张三"))
        assertFalse(CatchupPolicy.isWechatPayChatTitle("转账给微信支付"))
        assertFalse(CatchupPolicy.isWechatPayChatTitle("微信支付账单明细"))
        assertFalse(CatchupPolicy.isWechatPayChatTitle("全部账单"))
    }

    @Test
    fun wechatBottomTabMergedLineStillRecognizedAsHome() {
        assertTrue(CatchupPolicy.isWechatBottomBarText("微信 通讯录 发现 我"))
        assertTrue(CatchupPolicy.isWechatBottomBarText("微信通讯录发现我"))
        assertTrue(CatchupPolicy.isWechatBottomBarText("微信(3) 通讯录 发现 我"))
        assertFalse(CatchupPolicy.isWechatBottomBarText("我的账单"))
        assertFalse(CatchupPolicy.isWechatBottomBarText("微信支付"))
        assertFalse(CatchupPolicy.isWechatBottomBarText("发现"))
    }

    @Test
    fun homeTitleWithUnreadBadgeStillRecognized() {
        assertTrue(CatchupPolicy.isWechatHomeTitle("微信"))
        assertTrue(CatchupPolicy.isWechatHomeTitle("微信(1)"))
        assertTrue(CatchupPolicy.isWechatHomeTitle("微信 3"))
        assertFalse(CatchupPolicy.isWechatHomeTitle("微信支付"))
    }
}
