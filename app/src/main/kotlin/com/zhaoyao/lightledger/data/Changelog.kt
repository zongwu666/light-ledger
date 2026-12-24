package com.zhaoyao.lightledger.data

/** 一个版本的更新说明（versionCode 必须与 app/build.gradle.kts 保持一致） */
data class ChangelogEntry(
    val versionCode: Int,
    val versionName: String,
    val date: String,
    val title: String,
    val points: List<String>,
)

/**
 * 轻记内置更新日志。
 *
 * 以后每次给轻记加功能时的固定动作：
 *   1. 把 app/build.gradle.kts 的 versionCode +1、versionName 改成新版本号；
 *   2. 在下面 entries 的最前面追加一条新的 ChangelogEntry（versionCode 与 build.gradle 同步）；
 *   3. 装上新 APK 后首次打开，AppRoot 会比较 seen_version_code 与当前 versionCode，
 *      自动弹出「新版本更新提示」；「我的 → 检测更新」里也能随时查看本次更新与完整历史。
 */
object Changelog {
    val entries: List<ChangelogEntry> = listOf(
        ChangelogEntry(
            versionCode = 17,
            versionName = "1.16",
            date = "2026-12-24",
            title = "微信 OCR 视觉导航 + 自动选近一年账单时间",
            points = listOf(
                "修复微信 8.0.81 屏蔽无障碍节点导致跳转失败：改用本机离线 OCR 识别页面文字，完成 我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账 白名单导航",
                "自动进入「自定义时间」并把结束日期设为当天、开始日期设为去年今天（正好一年）；每次运行都按当天日期重新计算，可反复使用",
                "OCR 与截图全部在手机本地完成（ML Kit 离线中文识别），图片只在内存处理，不保存、不上传，不读聊天内容",
                "安全边界不变：停手在「下一步」之前，不点邮箱 / 身份验证 / 密码 / 验证码 / 付款 / 转账，不修改系统设置；只点日期弹窗和「用于个人对账」等白名单文字",
                "APK 只保留 arm64-v8a 架构，安装包从约 62 MB 降到约 34 MB，更新下载更快",
            ),
        ),
        ChangelogEntry(
            versionCode = 16,
            versionName = "1.15",
            date = "2026-12-24",
            title = "无障碍真实账单下载路径（多窗口 + 锚点校验 + 手势兜底）",
            points = listOf(
                "按真实微信 / 支付宝页面升级导航：微信「我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账」，支付宝「我的 → 账单 → 右上角更多 → 开具交易流水证明 → 用于个人对账」",
                "支持独立弹层窗口（底部菜单 / 对话框）：同时读取微信、支付宝、轻记的多个窗口，菜单弹出也能正确识别，不再只盯当前窗口",
                "每一步都等界面稳定并校验页面唯一锚点，确认真的跳转成功才继续；光点不动时自动改用系统手势点击兜底",
                "安全再收紧：只点白名单文字，点击前检查不是输入框、附近没有敏感词；出现身份验证 / 邮箱 / 支付密码 / 验证码立即停手；支付宝只选中「用于个人对账」用途卡片，绝不点「申请」",
                "演练页同步升级：新增独立弹层菜单、只能手势点的「更多」按钮、用途页与时间页，和真机路径完全一致；点不动就停下并提示，不会乱点其他文字",
            ),
        ),
        ChangelogEntry(
            versionCode = 15,
            versionName = "1.14",
            date = "2026-12-24",
            title = "无障碍下载并导入账单（不再卡微信聊天页）",
            points = listOf(
                "删除旧版「逐屏读取账单」，替换为「无障碍下载并导入账单」：不再读聊天内容、不再上下滑动扫描",
                "修复卡在微信聊天界面：启动后先判断是否在首页，若在聊天页只按系统返回键回首页（最多 5 次），绝不点聊天文字/头像/输入框",
                "到首页后只点白名单导航「我/我的 → 服务 → 钱包 → 账单 → 常见问题 → 下载账单」，到达下载页就停下",
                "新增账单文件夹授权状态显示；把下载/解压出的账单文件放进授权文件夹后自动发现新文件 → 解析 → 自动分类去重导入（15 分钟无文件自动结束，随时可停）",
                "安全边界再收紧：底部标签只接受屏幕最下方候选；不输入文字、不点支付/转账/密码/验证码/设置，不碰邮箱与身份验证；演练页升级为从聊天页回首页全流程验证",
            ),
        ),
        ChangelogEntry(
            versionCode = 14,
            versionName = "1.13",
            date = "2026-12-23",
            title = "更新下载提速（多源测速 + 6 线程分段）",
            points = listOf(
                "检测更新改为同时请求所有更新源，谁先返回用谁，不再被慢源卡住",
                "下载前自动并发测速 GitHub 直连 / jsDelivr / 加速镜像，只从最快的源下载",
                "支持分段时自动 6 线程并行下载，实测比单连接快约 5 倍；过慢自动切源",
                "新增多个加速镜像并在安装前照旧校验大小与 SHA-256，不改任何隐私边界",
            ),
        ),
        ChangelogEntry(
            versionCode = 13,
            versionName = "1.12",
            date = "2026-12-23",
            title = "无障碍自动扫描修复（澎湃真机）",
            points = listOf(
                "修复开启无障碍后点「开始自动扫描」没反应：改由轻记在前台直接打开微信 / 支付宝，避开澎湃后台弹出限制",
                "新增「受限设置」开启引导：侧载安装被 Android 13+ 拦住时，一步一步教你在应用信息里允许受限设置",
                "无障碍开关已开但系统还没连上时自动排队等待，12 秒内没连上会给出明确提示，不再悄悄失败",
                "扫描结果和操作记录保存在本机，失败时可在我的页点「复制诊断信息」发给我排查",
            ),
        ),
        ChangelogEntry(
            versionCode = 12,
            versionName = "1.11",
            date = "2026-12-23",
            title = "七种语言切换",
            points = listOf(
                "新增语言设置：简体中文 / 繁體中文 / English / 한국어 / 日本語 / Русский / Français，切换立即生效",
                "界面文案、分类/模板名、日期星期、更新弹窗与更新历史全部 7 语言适配",
                "语言选择只保存在本机，切换不联网、不上传任何数据",
                "启动时自动恢复上次选择的语言；中文简体保持原样",
            ),
        ),
        ChangelogEntry(
            versionCode = 11,
            versionName = "1.10",
            date = "2026-12-23",
            title = "检测更新 · GitHub 自动更新",
            points = listOf(
                "新增「检测更新」：我的 → 检测更新，实时查询 GitHub 上最新版本",
                "每次启动自动检查 GitHub：发现新版本自动弹窗展示更新内容，可一键下载并校验 SHA-256",
                "每次安装新版 APK 后，首次打开自动弹出更新提示，这次加了什么一目了然",
                "内置完整更新历史：从 v1.0 到 v1.10 每次加了什么都能回看",
                "仅更新时联网访问 GitHub 更新源与下载 APK，不上传任何账本数据；离线时自动降级为本地提示",
            ),
        ),
        ChangelogEntry(
            versionCode = 10,
            versionName = "1.9",
            date = "2026-12-23",
            title = "3D 立体统计 · 3D 钱币",
            points = listOf(
                "统计页右上角一键切换「🧊 3D 立体 / 🧊 2D 平面」，默认 3D",
                "3D 等距立体柱状图：底座网格、落地投影、错峰弹起，按住左右拖动可旋转视角",
                "3D 立体环形图：侧壁厚度 + 落地阴影，点扇区外弹抬高，中心显示分类金额与占比",
                "周报 / 月报主卡新增 3D 金币堆：错落叠放、缓慢浮动、星光闪烁",
                "记一笔的钱币可视化升级为 3D 立体纸币叠 + 立体硬币",
            ),
        ),
        ChangelogEntry(
            versionCode = 9,
            versionName = "1.8",
            date = "2026-12-23",
            title = "全新应用图标 · 移除应用锁",
            points = listOf(
                "新图标：极光渐变上的磨砂玻璃小票 + 金色 ¥ 硬币，适配圆形 / 圆角 / 主题单色图标",
                "按你的要求去掉应用锁 / PIN 锁屏，打开即用",
                "升级后自动清理旧版留下的 PIN 摘要与锁定状态",
                "防截屏、防悬浮窗遮挡、本地字段加密等隐私保护全部保留",
            ),
        ),
        ChangelogEntry(
            versionCode = 8,
            versionName = "1.7",
            date = "2026-12-23",
            title = "付款后自动识别 · 隐私与安全中心",
            points = listOf(
                "微信 / 支付宝付款完成后自动识别金额与商户，底部弹出确认卡，点保存才入库",
                "新增内置付款演练页与商户 → 分类记忆",
                "隐私与安全中心：防截屏 / 防录屏、防悬浮窗遮挡、禁云备份、Keystore AES-256-GCM 字段加密",
            ),
        ),
        ChangelogEntry(
            versionCode = 7,
            versionName = "1.6",
            date = "2026-12-23",
            title = "无障碍自动扫描账单",
            points = listOf(
                "开启无障碍后自动打开微信 / 支付宝账单页，上下滑动只读收集账单",
                "只点击 5 个白名单位置，敏感词硬拦截，不改任何设置、不碰支付",
                "新增内置模拟账单演练页，演练记录校验后自动清理、不污染真实账本",
            ),
        ),
        ChangelogEntry(
            versionCode = 6,
            versionName = "1.5",
            date = "2026-12-23",
            title = "交互大升级",
            points = listOf(
                "首页左右滑切月、搜索、左滑删除 + 撤销、👁 隐私遮罩",
                "🧾 每日小票：出纸口 + 热敏打印动效 + 小票时光机",
                "记一笔钱币可视化、长按 ⌫ 清空、分类轮盘惯性拨动",
                "统计可点环形图、本月洞察、日历左右滑切月、柔光按压、温柔连记",
            ),
        ),
        ChangelogEntry(
            versionCode = 5,
            versionName = "1.4",
            date = "2026-12-23",
            title = "全行动效升级",
            points = listOf(
                "首页极光流光主卡、预算条流光与呼吸光点、明细错峰入场",
                "金额弹跳、按键回弹、保存撒花 + 金币 + 撤销",
                "分类轮盘咔哒摆动与触感节拍、统计柱状图错峰生长、日历热力着色",
            ),
        ),
        ChangelogEntry(
            versionCode = 4,
            versionName = "1.3",
            date = "2026-12-23",
            title = "分类转盘与动效",
            points = listOf(
                "记一笔新增「🎡 转盘帮我选」分类轮盘",
                "首页金额滚动、预算条动画、环形图旋转生长、页签切换动效",
            ),
        ),
        ChangelogEntry(
            versionCode = 3,
            versionName = "1.2",
            date = "2026-12-23",
            title = "付款提醒 · 澎湃岛适配",
            points = listOf(
                "监听微信 / 支付宝 / 淘宝 / 京东 / 美团等付款成功通知，弹「记一笔 / 不记」提醒",
                "适配澎湃 OS 超级岛通知参数，锁屏只显示脱敏文案",
                "新增一次性令牌防伪造、隐藏最近任务预览、无 INTERNET 权限",
            ),
        ),
        ChangelogEntry(
            versionCode = 2,
            versionName = "1.1",
            date = "2026-12-23",
            title = "一键导入账单",
            points = listOf(
                "一键导入微信 / 支付宝 / 京东 / 淘宝等导出的账单文件（csv / xlsx / zip）",
                "按交易单号 / 订单号去重，自动分类，支持分享导入与文件夹批量导入",
            ),
        ),
        ChangelogEntry(
            versionCode = 1,
            versionName = "1.0",
            date = "2026-12-23",
            title = "轻记诞生",
            points = listOf(
                "本地记账：明细、记一笔、统计周报 / 月报、日历、预算、分类与模板管理",
                "数据只存在本机，无账号、无云端",
            ),
        ),
    )

    /** 当前内置的最新版本（entries 按 versionCode 从高到低排列） */
    val latest: ChangelogEntry get() = entries.first()

    fun forCode(code: Int): ChangelogEntry? = entries.firstOrNull { it.versionCode == code }

    /** 当前安装版本对应的更新说明；如果未来忘记写日志，就回退到不高于该版本的最新一条 */
    fun currentFor(installedCode: Int): ChangelogEntry? =
        entries.firstOrNull { it.versionCode <= installedCode } ?: entries.lastOrNull()
}