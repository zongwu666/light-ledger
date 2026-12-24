package com.zhaoyao.lightledger

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.zhaoyao.lightledger.service.AutoBillAccessibilityService
import com.zhaoyao.lightledger.ui.theme.LightLedgerTheme
import kotlinx.coroutines.delay

/**
 * 内置演练页（v1.15）：模拟真实微信账单下载路径 ——
 * 初始故意停在「聊天界面」，轻记无障碍服务先用系统返回键回到首页（绝不点聊天内容），
 * 再依次点「我 → 服务 → 钱包 → 账单 → 右上角更多（无 clickable 语义，只能手势兜底）
 * → 底部菜单 Dialog 里的下载账单 → 用途页『用于个人对账』→ 时间选择页」，
 * 最后在时间页点「模拟下载账单文件」生成演练账单，轻记自动解析、试写入并清理。
 * 本页用到了：底部 Tab、跨窗口 Dialog 弹层、非 clickable 的自定义点击区、多级子页面，
 * 用来覆盖 v1.15 的多窗口 / 锚点校验 / 手势兜底逻辑；不联网、不含任何真实账户信息。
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

private fun mockBillCsv(): ByteArray {
    val csv = """
轻记演练账单（模拟微信支付，非真实数据）
微信昵称：[演练账号]
导出时间：[2026-12-24]
----------------------轻记演练账单明细------------------------
交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
2026-12-23 12:05:00,商户消费,美团外卖,黄焖鸡米饭,支出,28.50,零钱,支付成功,MOCK0001,M0001,/
2026-12-23 11:32:00,商户消费,蜜雪冰城,扫码付款-学校店,支出,8.00,零钱,支付成功,MOCK0002,M0002,/
2026-12-23 10:14:00,商户消费,滴滴出行,快车-订单已完成,支出,18.60,零钱,支付成功,MOCK0003,M0003,/
2026-12-22 15:20:00,商户消费,瑞幸咖啡,生椰拿铁,支出,15.90,零钱,支付成功,MOCK0004,M0004,/
2026-12-22 12:08:00,商户消费,淘宝,确认收货-日用百货,支出,79.00,零钱,支付成功,MOCK0005,M0005,/
2026-12-21 18:40:00,转账,张三,退款,收入,69.00,零钱,已存入零钱,MOCK0006,M0006,/
2026-12-21 09:00:00,零钱提现,工商银行,零钱提现,不计收支,100.00,零钱,提现成功,MOCK0007,M0007,/
2026-12-20 17:02:00,商户消费,永辉超市,扫码付款,支出,63.20,零钱,已全额退款,MOCK0008,M0008,/
""".trimIndent()
    return csv.toByteArray(Charsets.UTF_8)
}

@Composable
private fun MockBillApp() {
    val ctx = LocalContext.current
    // -1 初始聊天页；0 首页；1 我；2 服务；3 钱包；4 账单；5 下载账单(用途页)；6 选择账单时间 + 模拟下载
    var page by rememberSaveable { mutableIntStateOf(-1) }
    var menuOpen by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    val st by AutoBillAccessibilityService.state.collectAsState()

    // 服务把系统返回键发过来时：先关弹窗；聊天页 → 首页（真实场景里从聊天页安全脱困的关键）
    BackHandler(enabled = page != 0 || menuOpen) {
        if (menuOpen) menuOpen = false else page = 0
    }

    // 流程一结束（完成 / 停止 / 超时）自动关闭演练页，把用户交还给轻记
    LaunchedEffect(st.running, submitted) {
        if (!st.running && submitted) {
            delay(250)
            (ctx as? Activity)?.finish()
        }
    }

    Surface(Modifier.fillMaxSize(), color = Color(0xFFF3F3F3)) {
        Column(Modifier.fillMaxSize()) {
            Surface(color = Color(0xFFFFF3CD)) {
                Text(
                    "🧪 模拟演练页 · 不是真实微信 · 无任何真实账户信息\n" +
                        "轻记会从模拟聊天页先按返回回到首页，再按白名单逐页点完并停下；本页只用于验证多窗口弹层、页面锚点与手势兜底，全程不联网。",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    fontSize = 12.sp,
                    color = Color(0xFF7A5A00),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    -1 -> MockChatPage(onBack = { page = 0 })
                    0 -> MockWeChatHome(onMe = { page = 1 })
                    1 -> MockMePage(onService = { page = 2 })
                    2 -> MockServicePage(onWallet = { page = 3 })
                    3 -> MockWalletPage(onBill = { page = 4 })
                    4 -> MockBillHubPage(onMore = { menuOpen = true })
                    5 -> MockDownloadPurposePage(onPersonal = { page = 6 })
                    else -> MockDownloadPage(submitted = submitted, onMockDownload = {
                        submitted = true
                        AutoBillAccessibilityService.submitMockBill(mockBillCsv())
                    })
                }
            }
        }
    }

    // 独立 Dialog 弹层窗口：对应真实微信账单页右上角「···」弹出的底部菜单
    if (menuOpen) {
        Dialog(onDismissRequest = { menuOpen = false }) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Surface(shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp), color = Color(0xFFF7F7F7)) {
                    Column(Modifier.fillMaxWidth()) {
                        listOf(
                            "下载账单" to { menuOpen = false; page = 5 },
                            "客服中心" to { menuOpen = false },
                            "查找更多交易" to { menuOpen = false },
                            "取消" to { menuOpen = false },
                        ).forEachIndexed { idx, (label, action) ->
                            if (idx == 3) Spacer(Modifier.height(10.dp))
                            Text(
                                label,
                                modifier = Modifier.fillMaxWidth()
                                    .background(if (idx == 3) Color(0xFFEFEFEF) else Color.White)
                                    .clickable { action() }
                                    .padding(horizontal = 22.dp, vertical = 18.dp),
                                fontSize = 17.sp,
                                color = Color(0xFF1A1A1A),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 模拟微信聊天界面：故意没有任何底部标签栏（和服务判断「是否首页」的条件相反） */
@Composable
private fun MockChatPage(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xFFEDEDED))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFFF7F7F7)).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", modifier = Modifier.clickable { onBack() }.padding(end = 10.dp), fontSize = 26.sp, color = Color(0xFF1A1A1A))
            Text("老妈", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
            Surface(shape = RoundedCornerShape(8.dp), color = Color.White) {
                Text("晚上回来吃饭吗", modifier = Modifier.padding(10.dp), fontSize = 15.sp, color = Color(0xFF1A1A1A))
            }
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF95EC69)) {
                Text("我：好，我这边在忙", modifier = Modifier.padding(10.dp), fontSize = 15.sp, color = Color(0xFF1A1A1A))
            }
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(8.dp), color = Color.White) {
                Text("我：等下给你转账 200", modifier = Modifier.padding(10.dp), fontSize = 15.sp, color = Color(0xFF1A1A1A))
            }
            Spacer(Modifier.weight(1f))
            Text("—— 这里没有底部标签栏；轻记不会点任何聊天文字 / 头像 / 输入框，只会按返回回到首页 ——",
                modifier = Modifier.fillMaxWidth().padding(8.dp), fontSize = 12.sp, color = Color(0xFF888888))
            Surface(shape = RoundedCornerShape(8.dp), color = Color.White) {
                Text("输入框（轻记绝不输入）", modifier = Modifier.fillMaxWidth().padding(10.dp), fontSize = 14.sp, color = Color(0xFFAAAAAA))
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

/** 账单页：右上角「···」故意只用 pointerInput 手势、不提供 clickable 语义，用来验证无障碍 ACTION_CLICK 失败后的手势兜底 */
@Composable
private fun MockBillHubPage(onMore: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFFF3F3F3))) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("账单", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pointerInput(Unit) { detectTapGestures(onTap = { onMore() }) }
                        .semantics { contentDescription = "更多" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("···", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
                }
            }
            listOf("全部账单", "筛选", "常见问题", "统计").forEach { label ->
                Surface(color = Color.White) {
                    Text(label, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 17.dp), fontSize = 16.sp, color = Color(0xFF1A1A1A))
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFE5E5E5)))
            }
        }
    }
}

/** 用途页：对应微信「下载账单」里的「用作证明材料 / 用于个人对账 / 下载记录」 */
@Composable
private fun MockDownloadPurposePage(onPersonal: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xFFF3F3F3))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", fontSize = 26.sp, color = Color(0xFF1A1A1A), modifier = Modifier.padding(end = 10.dp))
            Text("下载账单", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
        }
        Text("请选择账单用途", modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp), fontSize = 13.sp, color = Color(0xFF888888))
        Surface(color = Color.White) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "用作证明材料",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 18.dp),
                    fontSize = 16.sp, color = Color(0xFF1A1A1A),
                )
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFE5E5E5)))
                Text(
                    "用于个人对账",
                    modifier = Modifier.fillMaxWidth().clickable { onPersonal() }.padding(horizontal = 18.dp, vertical = 18.dp),
                    fontSize = 16.sp, color = Color(0xFF1A1A1A), fontWeight = FontWeight.Medium,
                )
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFE5E5E5)))
                Text(
                    "下载记录",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 18.dp),
                    fontSize = 16.sp, color = Color(0xFF1A1A1A),
                )
            }
        }
        Text(
            "真实微信在这里点「用于个人对账」后会进入下一步：轻记点到「用于个人对账」就停手，后续全部由你自己完成。",
            modifier = Modifier.padding(18.dp), fontSize = 12.sp, color = Color(0xFF888888), lineHeight = 18.sp,
        )
    }
}

/** 时间选择页 + 演练用的模拟下载按钮（真实流程轻记在这里已经停手，只监听文件夹） */
@Composable
private fun MockDownloadPage(submitted: Boolean, onMockDownload: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xFFF3F3F3)).verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("选择账单时间（模拟）", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
        Spacer(Modifier.height(10.dp))
        listOf("近1月", "近3月", "自定义时间").forEach { label ->
            Surface(color = Color.White) {
                Text(label, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp), fontSize = 16.sp, color = Color(0xFF1A1A1A))
            }
            Spacer(Modifier.height(1.dp))
        }
        Spacer(Modifier.height(14.dp))
        Surface(shape = RoundedCornerShape(10.dp), color = Color.White) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(
                    "真实微信 / 支付宝走到这里后，轻记就不再自动操作了：\n" +
                        "·「用于个人对账」的账单需要你选时间范围、填写邮箱，并在微信/支付宝里完成身份验证；\n" +
                        "· 官方发到邮箱的是带密码的压缩包，密码在微信支付 / 支付宝通知里，需要你自己解压；\n" +
                        "· 这些验证、密码、邮箱、申请按钮轻记一律不碰、不输入、不读取。\n\n" +
                        "你把解压出来的 csv / xlsx 放进已授权的「轻记账单」文件夹，轻记就会自动发现、解析、自动分类并去重导入。\n\n" +
                        "演练时点下面的按钮，相当于「下载 + 解压完成」：轻记会自动解析这份演练账单并校验导入。",
                    fontSize = 13.sp, color = Color(0xFF444444), lineHeight = 20.sp,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onMockDownload,
            enabled = !submitted,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF07C160)),
        ) {
            Text(if (submitted) "已生成演练账单，等待轻记导入…" else "模拟下载账单文件（生成演练账单）", fontSize = 15.sp, color = Color.White)
        }
        Spacer(Modifier.height(8.dp))
        Text("仅生成演练数据，不会联网、不会写入你的真实账本（校验后自动清理）。", fontSize = 12.sp, color = Color(0xFF888888))
    }
}