package com.zhaoyao.lightledger

import android.app.Activity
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService
import com.zhaoyao.lightledger.ui.theme.LightLedgerTheme
import kotlinx.coroutines.delay

/**
 * 内置演练页：一个仿微信账单流程的「假」界面（我 → 服务 → 钱包 → 账单），
 * 仅用于让用户/测试在不打开真实微信、支付宝的情况下，亲眼看「自动扫描」到底会点哪些文字、怎么翻页。
 * 它不联网、不含任何真实账户信息，扫描结果写入后会被立即清理（source = "mock"）。
 */
class MockBillActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LightLedgerTheme(darkTheme = false, dynamicColor = false) {
                MockBillApp()
            }
        }
    }
}

private data class MockBillRow(val title: String, val note: String, val amount: String, val time: String)

private val MOCK_ROWS = listOf(
    MockBillRow("美团外卖", "美团外卖-黄焖鸡米饭", "-¥28.50", "12:05"),
    MockBillRow("蜜雪冰城", "扫码付款-学校店", "-¥8.00", "11:32"),
    MockBillRow("滴滴出行", "快车-订单已完成", "-¥18.60", "10:14"),
    MockBillRow("工资", "代发工资-12月", "+¥5,000.00", "09:00"),
    MockBillRow("瑞幸咖啡", "生椰拿铁", "-¥15.90", "昨天 15:20"),
    MockBillRow("淘宝", "确认收货-日用百货", "-¥79.00", "昨天 12:08"),
    MockBillRow("中国移动", "话费充值", "-¥50.00", "12月21日 20:15"),
    MockBillRow("京东", "退货退款-已全额退款", "+¥69.00", "12月21日 18:40"),
    MockBillRow("永辉超市", "扫码付款", "-¥63.20", "12月21日 17:02"),
    MockBillRow("西安地铁", "乘车码", "-¥4.00", "12月20日 08:12"),
    MockBillRow("生活缴费", "电费", "-¥128.00", "12月19日 21:30"),
    MockBillRow("闲鱼", "卖出闲置", "+¥120.00", "12月19日 14:11"),
    MockBillRow("拼多多", "待付款订单", "-¥199.00", "12月18日 22:00"),
    MockBillRow("肯德基", "餐厅", "-¥42.00", "12月18日 12:20"),
    MockBillRow("麦当劳", "早餐", "-¥23.50", "12月18日 07:45"),
    MockBillRow("哈啰单车", "骑行", "-¥1.50", "12月17日 18:05"),
    MockBillRow("星巴克", "拿铁", "-¥33.00", "12月17日 15:40"),
    MockBillRow("兰州拉面", "午餐", "-¥16.00", "12月17日 12:10"),
    MockBillRow("中国联通", "流量包", "-¥30.00", "12月16日 21:22"),
    MockBillRow("当当", "图书", "-¥58.80", "12月16日 19:05"),
    MockBillRow("电影票", "万达影城", "-¥45.00", "12月15日 20:30"),
    MockBillRow("水果店", "生鲜水果", "-¥27.60", "12月15日 17:48"),
    MockBillRow("滴滴出行", "快车-订单已完成", "-¥22.30", "12月15日 08:40"),
    MockBillRow("美团外卖", "美团外卖-麻辣烫", "-¥31.00", "12月14日 12:35"),
    MockBillRow("工资", "代发工资-11月", "+¥4,800.00", "12月10日 09:00"),
    MockBillRow("房租", "12月房租", "-¥900.00", "12月05日 10:00"),
)

@Composable
private fun MockBillApp() {
    val ctx = LocalContext.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    val st by AutoBillAccessibilityService.state.collectAsState()

    // 扫描一结束（完成 / 停止 / 超时）自动关闭演练页，把用户交还给轻记
    LaunchedEffect(st.running) {
        if (!st.running) {
            delay(250)
            (ctx as? Activity)?.finish()
        }
    }

    Surface(Modifier.fillMaxSize(), color = Color(0xFFF3F3F3)) {
        Column(Modifier.fillMaxSize()) {
            // 顶部醒目提示：这是演练页
            Surface(color = Color(0xFFFFF3CD)) {
                Text(
                    "🧪 模拟演练页 · 不是真实微信 · 无任何真实账户信息\n" +
                        "观察它只点「我 → 服务 → 钱包 → 账单」和上下滑动，不会点支付 / 设置类按钮",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    fontSize = 12.sp,
                    color = Color(0xFF7A5A00),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    0 -> MockWeChatHome(onMe = { page = 1 })
                    1 -> MockMePage(onService = { page = 2 })
                    2 -> MockServicePage(onWallet = { page = 3 })
                    3 -> MockWalletPage(onBill = { page = 4 })
                    else -> MockBillPage()
                }
            }
        }
    }
}

@Composable
private fun MockWeChatHome(onMe: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth()) {
            Text("微信（模拟）", modifier = Modifier.padding(16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
            listOf(
                Triple("老妈", "晚上回来吃饭吗", "18:02"),
                Triple("信工244班群", "班长：明天实验课带报告", "17:40"),
                Triple("室友", "帮我带杯奶茶", "16:15"),
            ).forEach { (name, msg, time) ->
                Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(end = 12.dp)) {
                        Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF07C160)) {
                            Text(name.take(1), modifier = Modifier.padding(10.dp), color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(name, fontSize = 16.sp, color = Color(0xFF1A1A1A))
                        Text(msg, fontSize = 13.sp, color = Color(0xFF888888))
                    }
                    Text(time, fontSize = 11.sp, color = Color(0xFFAAAAAA))
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFE5E5E5)))
            }
        }
        // 底部四个 Tab：只有「我」可点击（和服务里写的白名单一致）
        Row(Modifier.fillMaxWidth().background(Color(0xFFF7F7F7)).padding(vertical = 14.dp)) {
            listOf("微信", "通讯录", "发现", "我").forEach { tab ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (tab == "我") {
                        Text(tab, modifier = Modifier.clickable { onMe() }.padding(6.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
                    } else {
                        Text(tab, modifier = Modifier.padding(6.dp), fontSize = 16.sp, color = Color(0xFF666666))
                    }
                }
            }
        }
    }
}

@Composable
private fun MockPage(title: String, rows: List<Pair<String, (() -> Unit)?>>) {
    Column(Modifier.fillMaxSize().background(Color(0xFFF3F3F3))) {
        Text(title, modifier = Modifier.padding(16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
        rows.forEach { (label, onClick) ->
            Surface(color = Color.White) {
                if (onClick != null) {
                    Text(
                        label,
                        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 18.dp, vertical = 17.dp),
                        fontSize = 16.sp, color = Color(0xFF1A1A1A),
                    )
                } else {
                    Text(label, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 17.dp), fontSize = 16.sp, color = Color(0xFF1A1A1A))
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFE5E5E5)))
        }
    }
}

@Composable
private fun MockMePage(onService: () -> Unit) {
    MockPage(
        title = "我",
        rows = listOf(
            "服务" to onService,
            "收藏" to null,
            "朋友圈" to null,
            "卡包" to null,
            "设置" to null,
        ),
    )
}

@Composable
private fun MockServicePage(onWallet: () -> Unit) {
    MockPage(
        title = "服务",
        rows = listOf(
            "收付款" to null,
            "钱包" to onWallet,
            "信用卡还款" to null,
            "手机充值" to null,
            "理财通" to null,
        ),
    )
}

@Composable
private fun MockWalletPage(onBill: () -> Unit) {
    MockPage(
        title = "钱包",
        rows = listOf(
            "零钱" to null,
            "零钱通" to null,
            "银行卡" to null,
            "账单" to onBill,
            "支付设置" to null,
        ),
    )
}

@Composable
private fun MockBillPage() {
    Column(Modifier.fillMaxSize().background(Color(0xFFF3F3F3))) {
        Text("账单", modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
        // 顶部汇总行（含两个金额）：解析器应识别为汇总行并跳过
        Surface(color = Color.White) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("支出", fontSize = 14.sp, color = Color(0xFF666666))
                Text("¥480.70", modifier = Modifier.padding(start = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
                Spacer(Modifier.weight(1f))
                Text("收入", fontSize = 14.sp, color = Color(0xFF666666))
                Text("¥5,120.00", modifier = Modifier.padding(start = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
            }
        }
        Row(Modifier.fillMaxWidth().background(Color(0xFFF7F7F7)).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("全部账单", fontSize = 13.sp, color = Color(0xFF07C160), fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("筛选", fontSize = 13.sp, color = Color(0xFF666666))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
            items(MOCK_ROWS) { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, fontSize = 16.sp, color = Color(0xFF1A1A1A), fontWeight = FontWeight.Medium)
                        Text(r.note, modifier = Modifier.padding(top = 3.dp), fontSize = 12.sp, color = Color(0xFF999999))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(r.amount, fontSize = 16.sp, color = Color(0xFF1A1A1A), fontWeight = FontWeight.Medium)
                        Text(r.time, modifier = Modifier.padding(top = 3.dp), fontSize = 12.sp, color = Color(0xFF999999))
                    }
                }
                Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(Color(0xFFEEEEEE)))
            }
        }
    }
}