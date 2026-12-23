package com.zhaoyao.lightledger

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zhaoyao.lightledger.ui.theme.LightLedgerTheme

/**
 * 内置演练页（模拟支付宝「支付成功」页）：
 * 一个假的蓝色成功页，只用于让用户 / 测试在不碰真实支付宝、不产生任何真实扣款的情况下，
 * 亲眼看到「付款后自动识别 → 底部悬浮确认卡 → 点记一笔 → 记账面板预填」的完整流程。
 * 不联网、不含任何真实账户信息；由此产生的记录 source = "mockpay"，可在我的页一键清理。
 */
class MockPayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LightLedgerTheme(darkTheme = false, dynamicColor = false) {
                MockPayPage()
            }
        }
    }
}

private data class MockPayCase(val amount: String, val merchant: String)

private val MOCK_PAY_CASES = listOf(
    MockPayCase("36.80", "瑞幸咖啡（西安小寨店）"),
    MockPayCase("12.50", "美团外卖"),
    MockPayCase("128.00", "京东商城"),
)

@Composable
private fun MockPayPage() {
    val ctx = LocalContext.current
    var idx by rememberSaveable { mutableIntStateOf(0) }
    val c = MOCK_PAY_CASES[idx % MOCK_PAY_CASES.size]
    val bg = Brush.verticalGradient(listOf(Color(0xFF1677FF), Color(0xFF3E93FF), Color(0xFFF5F6F8)))
    Box(Modifier.fillMaxSize().background(bg)) {
        Column(Modifier.fillMaxSize()) {
            // 顶部醒目演练标记（会被解析器当成噪声忽略）
            Surface(color = Color(0x33FFFFFF)) {
                Text(
                    "🧪 轻记演练页 · 不会产生真实扣款 · 非真实支付宝",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    fontSize = 12.sp,
                    color = Color.White,
                )
            }
            Column(
                Modifier.fillMaxWidth().padding(top = 44.dp, start = 24.dp, end = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✓", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1677FF))
                }
                Spacer(Modifier.height(14.dp))
                Text("支付成功", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(10.dp))
                Text("¥${c.amount}", fontSize = 42.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(c.merchant, fontSize = 16.sp, color = Color.White.copy(alpha = 0.95f))
                Spacer(Modifier.height(30.dp))
            }
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = RoundedCornerShape(16.dp),
                color = Color.White,
                shadowElevation = 2.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                    MockInfoRow("收款方", c.merchant)
                    MockDivider()
                    MockInfoRow("付款方式", "余额宝")
                    MockDivider()
                    MockInfoRow("交易状态", "支付成功")
                    MockDivider()
                    MockInfoRow("交易时间", "刚刚")
                    MockDivider()
                    MockInfoRow("支付凭证", "演练模拟·非真实交易")
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                ) {
                    Text(
                        "换个金额 / 商户",
                        modifier = Modifier.clickable { idx = (idx + 1) % MOCK_PAY_CASES.size }.padding(vertical = 13.dp),
                        textAlign = TextAlign.Center,
                        fontSize = 15.sp,
                        color = Color(0xFF1677FF),
                        fontWeight = FontWeight.Medium,
                    )
                }
                Surface(
                    Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0xFF1677FF),
                ) {
                    Text(
                        "完成",
                        modifier = Modifier.clickable { (ctx as? ComponentActivity)?.finish() }.padding(vertical = 13.dp),
                        textAlign = TextAlign.Center,
                        fontSize = 15.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                "这是轻记自带的假页面：点「换个金额 / 商户」可切换 3 组演练数据；轻记只读本页文字并弹底部确认卡，不点任何按钮。",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                fontSize = 11.sp,
                color = Color(0xFF787878),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun MockInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = Color(0xFF888888))
        Spacer(Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = Color(0xFF222222), fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun MockDivider() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFEEEEEE)))
}