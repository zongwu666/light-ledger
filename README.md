<p align="center">
  <img src="design/app_icon_adaptive_master_1024.png" width="128" alt="LightLedger icon" />
</p>

<h1 align="center">轻记 LightLedger</h1>

<p align="center">
  <b>隐私优先 · 本地记账 · 离线可用 · 7 种语言</b><br/>
  A privacy-first, local-first personal finance app for Android, built with Kotlin &amp; Jetpack Compose.
</p>

---

## 中文简介

**轻记（LightLedger）** 是一款面向 Android 8+（arm64）的本地记账应用，**不限定红米 K70E 一款机型**，其他 Android 8 及以上 arm64 手机同样可以安装使用；只是目前开发阶段只在 **Redmi K70E（澎湃 OS 4）** 上做了实测，其它机型/系统未逐一验证，可能有个别效果差异。不注册账号、不把账本上传云端，数据只保存在你自己的手机里，离线也能完整记账。

### 主要功能

- **快速记账**：极光流光首页、金额滚动、保存撒花 + 金币反馈、自定义分类 / 模板 / 预算
- **3D 立体统计**：3D 等距柱状图（可拖动旋转视角）、3D 立体环形图（点扇区外弹）、3D 金币堆、3D 钱币可视化，支持一键切回 2D
- **日历与每日小票**：月历热力着色、热敏打印小票动效、小票时光机
- **一键导入账单**：导入微信 / 支付宝 / 拼多多 / 淘宝 / 京东 / 天猫的账单或订单导出（csv / xlsx / zip）
- **一键下载并导入账单（v1.16）**：修复微信新版屏蔽无障碍节点后跳转失败的问题——微信页面改用**本机离线 OCR**（ML Kit 中文离线识别，图片只在内存处理、不保存不上传）识别文字，按白名单逐页导航：微信「我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账 → 自定义时间」；支付宝仍走「我的 → 账单 → 右上角更多 → 开具交易流水证明 → 用于个人对账」。到达时间页后**自动把结束日期设为当天、开始日期设为去年今天（正好一年）**并点「确定」，每次都按当天日期重新计算、可反复使用；停在「下一步」之前，不点邮箱 / 身份验证 / 密码 / 验证码 / 付款 / 转账，不修改任何系统设置。若停在聊天页只按系统返回键回首页；后续身份验证与解压由你自己完成，把拿到的 csv / xlsx / zip 放进已授权文件夹，轻记自动发现新文件、解析分类去重并导入。APK 仅保留 arm64-v8a，体积约 34 MB（此前约 62 MB）
- **导出与备份 / 跨手机共用账本（v1.17）**：我的 → 导出与备份，把全部流水、分类、模板、预算打包成一个 JSON，可保存到文件或直接分享给另一台手机；另一台手机用轻记打开或点「从备份恢复」即可合并：流水去重、分类按名称对齐、模板不重复、预算按月覆盖，恢复前本机自动留快照。支持可选密码加密（PBKDF2-SHA256 12 万次 + AES-256-GCM，至少 4 位）
- **简洁版「我的」页（v1.17）**：主页只保留 本月预算 / 导出与备份 / 账单自动导入 / 常用设置 / 检测更新 / 关于 六个紧凑区域；外观与语言、付款后自动识别、隐私与安全、导入设置与安全规则（文件夹授权 / 单文件导入 / 演练 / 诊断）全部收进二级弹窗
- **下载期间自动发现并导入（v1.17）**：下载账单时同时监听手机「下载 / 文档」目录（需在系统设置手动开启自动识别）与已授权文件夹，只按文件名匹配账单关键词的 csv / xlsx / zip（≤15MB）；文件写稳后自动解析、分类去重入库，并复制到「下载 / 轻记账单」或授权文件夹，不用手动挪文件；每次下载都可重复使用
- **修复导入微信账单后卡死闪退（v1.17）**：旧版逐字段调用 Android Keystore 加密且在主线程加载（实测 2370 笔触发 ANR）；改为信封加密（内存 DEK 批量 AES-GCM，Keystore 只包裹一次），旧数据首次启动后台分批自动迁移并显示进度，之后启动、导入、导出均为毫秒级
- **v1.45 奶家人全员会动也会唱：8 位奶家人专属点击动画 + 8 首专属音效/音乐（本月新功能）**：
  - **8 位奶家人全都有动画**：奶蛋、奶鼠、奶豆、奶狗、奶粉、奶鸡、豆奶、小奶蛙不再只是静态图鉴；平时有各自不同的待机微动作，点一下播放该角色专属的 2.8 秒角色动画（奶蛋碎壳摇摆、奶鼠左右窜动、奶豆弹跳、奶狗转圈圈、奶粉叉腰顿挫、奶鸡扑翅啄米、豆奶悠闲摇摆、小奶蛙软萌蹦跳），并冒出音符和「咔哒！/吱吱！/啵嘤！/汪汪！/哼！/咯咯哒！/咕嘟～/呱～」气泡
  - **一人一首专属音效/音乐**：碎壳波尔卡、偷吃小夜曲、蹦豆木琴、汪汪摇铃曲、叉腰号角、咯咯哒圆舞曲、豆奶气泡爵士、八音盒摇篮曲——8 首 2.4~2.85 秒本地原创合成 MP3，音色/调式/节奏各不相同，全部内联进离线月报（不联网、不含第三方采样），与主奶蛙官网原声互不重复
  - **同时只响一首**：点任意奶家人会自动停掉主奶蛙和其他奶家人的动画与声音；点主奶蛙或 5 个狂笑形态按钮、切到后台时也会立刻停掉奶家人；卡片支持键盘 Enter/空格和读屏标签
  - **原版视觉不变与验证**：8 位奶家人继续使用 milkyfrog.com 官网「奶氏家族」原版 512×512 透明立绘，没有重绘或手绘 SVG；主奶蛙官网 720p 3D 原片 5 段狂笑形态与官网原声完整保留；新增 `V145MonthlyFamilyTest`，全量单元测试、Edge Chromium 与 Android 模拟器真实 WebView 实测
- **v1.44 奶蛙月报画质大升级：官网 720p 3D 原片 + 5 种热门狂笑形态（本月新功能）**：
  - **180p 低清 GIF 彻底删掉**：不再打包、不再内联旧 180×180 捧腹大笑 GIF；改用 milkyfrog.com 官网 720×900（720p、4:5、24fps、H.264 Baseline）3D 演示原片重编码，白色背景用正片叠底融进奶油小舞台，角色立体质感与边缘清晰度明显提升；整段 17.5 秒原片只内联一次
  - **5 种热门狂笑形态随便换**：从官网原片精确裁出「仰头捧腹」「弯腰狂笑」「抱头大笑」「后仰大笑」「笑到躺地蹬腿」5 段动作；点奶蛙会轮换播放，下方 5 个形态按钮也可直接点选。循环段在官网 4.4 秒狂笑原声内无缝接续，躺地段播完定格最后一帧收尾再回静止立绘；每次点击同步播原声；连点 5 下仍有「一奶同心！奶家人集合！」奶豆彩蛋
  - **全身待机立绘无缝衔接**：`idle.webp` 换成官网原片首帧抠出的 480×600 透明全身 3D 立绘，与 5 段动画同机位同比例，不再出现“半身像一点击突然长出腿”
  - **旧月报自动升级与 WebView 兼容**：v1.42 手绘 SVG / v1.43 低清 GIF 旧月报打开时自动按 v1.44 重新生成；视频特意用 H.264 Baseline profile（实测 High profile 在 Android WebView 会解码失败导致整页白屏），模拟器真实 WebView 已验证正常渲染与点击播放；切到后台自动停视频和声音
  - **验证**：新增 `V144Monthly3DTest` 专项单测（11 个官网素材、无 GIF/SVG 残留、H.264 Baseline profile、5 段精确时间轴、视频/音频只内联一次），全量 241 项单测通过，并在 Edge Chromium 与 Android 模拟器 WebView 双端实测
- **v1.41 彻底移除打开 App 自动补漏 + 全账本一次性商户名体检（重要）**：
  - **打开 App 绝不自动补漏**：v1.40 只改了默认值，老版本可能已把 `catchup_auto_enabled` 存成 `true`，升级后打开轻记仍会自己跳去微信/支付宝。v1.41 升级首启 / 无障碍重连时一次性把旧开关重置为 `false`，清空排队中的自动补漏与停止标记；`requestCatchup(automatic=true)` 直接拒绝，打开轻记 / 回前台 / 通知监听恢复 / 支付通知都不会启动补漏；设置页移除自动开关，只保留手动「🔎 一键补漏最近账单」和「⏹ 一键停止补漏」
  - **商户名清洗增强**：剥掉「商户全称：」「收款方：」「支付方式：」等字段标签，截掉串尾的支付方式 / 商品说明；结构化备注里明确写了商户字段时优先它，不再被更长的商品说明抢走；「转账-转给张三」「转账给张三」「收到李四转账」提取对方姓名；纯噪声字段（`支付方式：零钱`、`备注：`）不再当商户
  - **全账本一次性商户名体检**：升级首启自动扫描全部历史流水（`merchant_repair_v141_done`，失败下轮重试）——清洗带字段标签的旧商户；把被「商户消费 / 一卡通 / 转账 / 餐饮美食 / 微信支付」等顶替的旧记录从备注救回真实商户；屏幕补漏来源的旧记录若与权威商户一字之差自动规范；仅在分类看起来是自动猜的时候重算分类，不覆盖手动改过的分类
  - **验证**：新增 `V141MerchantRepairTest` 12 项专项单测，全量 230 项单元测试通过
- **v1.40 一键补漏只在打开开关后启动 + 补漏时核对商户名（重要）**：
  - **不再自己启动**：「我的 → 账单自动导入 → 自动补漏最近账单」开关默认关闭；升级后默认不会在打开轻记、通知监听恢复或收到支付通知时自动跳去微信 / 支付宝补漏。只有你亲手打开这个开关后才会按 30 分钟节流自动补漏；关闭开关时，已排队的自动补漏会取消、正在跑的自动补漏立即停止（手动点的一键补漏不受影响）；关闭时只有手动点「🔎 一键补漏最近账单（只读账单列表）」才会启动
  - **补漏时核对商户名**：标题是「商户消费 / 一卡通 / 转账 / 零钱 / 餐饮美食」等交易类型、支付方式或分类标签时，改从备注里挑真正的店名；清洗乱码、图标字体字符、零宽字符与首尾空白；标题本身是真实店名就保留，不会把「早餐套餐」这类商品说明或分类标签错当商户
  - **按账本纠正错字**：以账本里正式导入账单 / 支付页 / 通知 / 手动记录中的商户名为权威参照，屏幕读数只差一个字（如「瑞幸咖非」→「瑞幸咖啡」、「示例大芋」→「示例大学」）时自动纠正；旧屏幕补漏记录不作为权威，避免把一次 OCR 错字扩散到新账单
  - **顺手修正旧流水**：补漏判重命中账本已有记录时，旧记录的商户名若是空白、平台泛称、「商户消费 / 一卡通 / 转账」、分类标签或乱码，会改成这次核对后的真实商户名；旧屏幕补漏记录里的商户名是一字 OCR 错字时也会按权威商户纠正（即使这次屏幕读数更长、更乱认不出来）；旧分类若是自动猜的（或旧版一卡通误分的「交通」）会按新商户重算，你手动改过的其他分类不动；反过来正式账单里的正确商户名也不会被屏幕错字覆盖
  - **补漏结果更清楚**：完成提示、操作日志与「最近一次补漏结果」都会显示「核对商户名 N 笔、修正 M 笔」
  - **验证**：新增 `V140CatchupMerchantTest` 13 项专项单测，全量 218 项单元测试通过
- **v1.39 修复账单商家文字乱码与分类错误（重要）**：
  - **导入乱码修复**：不再「UTF-8 严格解码失败就整份按 GB18030 读」——以前自动识别读到下载未完成的半截文件时，整份账单的中文商户会变成「绀轰緥澶у」这类乱码，分类也跟着全错；现在在 UTF-8 / GB18030 / Big5 / UTF-16（含无 BOM）之间按「表头关键词 + 合法字符」打分择优，截断文件只影响最后一个字。另支持 Tab / 竖线分隔的 CSV，xlsx 不再把拼音注音（`rPh`）拼进商户名；每个导入的单元格都会先还原常见乱码（UTF-8→GBK / Latin-1 错配）并去掉图标与控制字符
  - **商家文字清洗**：OCR 与无障碍读到的账单文字统一去掉图标字体的私人区字符（U+E000–U+F8FF）、控制符、零宽字符与替换符；抽取商家名时优先选真正的店名，跳过「商户消费 / 扫二维码付款 / 一卡通 / 零钱 / 余额宝 / 交易类型 / 月份标题」等噪声；付款成功页、账单详情页、支付通知（NotificationListener）都接入同一套清洗与乱码还原
  - **分类修复**：「一卡通」不再被当成交通关键词——含「学校 / 校园 / 大学 / 学院 / 食堂」的一卡通、校园卡消费一律归「餐饮」；真正的「市政一卡通 / 长安通 / 交通联合 / 公交卡」仍归「交通」。新版支付宝账单的「交易分类」列（交通出行 / 文化休闲 / 充值缴费 / 账单分类等）作为分类兜底，没有店名关键词也不会全掉进「其他」
  - **旧账自动修复**：升级后首次启动自动跑一次一次性修复（`text_repair_v139_done`）——还原已入库的乱码商户、清掉图标等脏字符、按修复后的商户重算自动分类（不覆盖手动改过的分类），把被误分到「交通」的一卡通学校账单改回「餐饮」，同时清理模板备注与「商户→分类」记忆里的脏键
  - **自动识别加固**：扫描「下载 / 文档」时，刚写入不到 1.5 秒的文件先等写完再导入，避免读到不完整文件导致商户乱码或解析失败
  - **验证**：新增 `V139FixesTest` 15 项专项单测，全量 205 项单测通过；模拟器在 v1.38 中导入乱码商户 / 一卡通学校账单（旧分类为 其他 / 交通），覆盖安装 v1.39 后 3 条旧账全部自动还原为「瑞幸咖啡」「示例大学」「一卡通」（餐饮）；再导入 GBK 编码 + Tab 分隔的支付宝账单，肯德基→餐饮、长安通→交通、星辰服务部（交易分类=文化休闲）→娱乐，界面文字与分类全部正确
- **v1.38 导出兼容钱迹 / 随手记 / 鲨鱼记账 / 通用模板（重要）**：
  - **导出给其他记账软件**：「我的 → 导出与备份」新增「导出给其他记账软件」，可选 4 种市面上主流记账 App 能直接导入的格式——**通用模板（推荐）**（一羽官方 13 列模板，一木记账通用识别，Excel / WPS 可打开）、**钱迹**（官方模板 V10 13 列，钱迹 App 选「模板导入」）、**鲨鱼记账**（5 列 CSV，UTF-16 LE，日期 `yyyy年M月d日`，鲨鱼记账直接导入）、**随手记**（网页版「随手记 web 版」Excel 模板，含 支出 / 收入 / 转账 三个工作表）
  - **字段对齐官方模板**：表头、列顺序、日期格式、收支类型、金额（元、两位小数）、账户（通用模板 / 随手记填「现金」，钱迹留空）、备注（自动合并商家 + 备注，一羽限 80 字）均按各家官方模板与文档生成；CSV 带 BOM（UTF-8 / UTF-16 LE）、RFC 4180 转义，备注以 = + - @ 开头时自动防表格公式执行；不导出预算和模板
  - **保存与分享**：选中格式后可直接「保存到文件」（默认下载目录，文件名形如 `轻记-钱迹-20261227-1546.csv`）或「分享文件」给其他记账 App；轻记自己的 JSON 完整备份（可选密码加密、跨手机合并去重）保持不变，两套导出互不影响
  - **各家互导**：一木记账可直接识别通用模板、钱迹、鲨鱼记账格式；一羽记账支持官方模板导入；钱迹本身也支持导入鲨鱼记账 / 随手记导出的账单
  - **验证**：新增 7 项导出格式单元测试（官方表头逐列比对、CSV 转义、UTF-16 LE BOM、xlsx 结构与 XML 转义、支出 / 收入 / 转账三个工作表、空账本导出、文件名与 MIME）；模拟器实测保存四种文件并拉回校验，openpyxl 成功打开随手记 Excel，中文 / 英文弹窗文案均核对
- **v1.37 一键停止补漏 + 权限逐项按钮 + 主流品牌适配 + 禁止未来月份 + 隐私清理（重要）**：
  - **一键停止补漏**：正在补漏 / 扫描时，页面顶部出现进度横幅和「⏹ 一键停止补漏」按钮，「我的 → 账单自动导入」补漏区也常驻该按钮；点一下立刻中断补漏并清空排队任务，不再做任何滑动或点击；手动停止后 30 分钟内不会再自动补漏，需要时仍可手动点「一键补漏最近账单」
  - **软件所需权限**：「我的」页新增「软件所需权限」卡片，每个权限单独一个按钮——通知权限、无障碍服务、通知使用权、电池优化白名单、所有文件访问权限（下载目录自动识别）、允许安装未知应用、自启动 / 后台运行；需要哪个按哪个直达对应系统页面，返回轻记自动刷新开启状态，不申请无关权限
  - **主流安卓品牌自启动适配**：自动适配小米 / 红米 / 澎湃 OS、华为 / 鸿蒙、荣耀 MagicOS、OPPO / 一加 / realme ColorOS、vivo / iQOO OriginOS、三星 One UI 等；找不到对应系统页时退回应用信息页，并显示该品牌手动设置路径
  - **操作逻辑修复（不能进入未来月份）**：主界面、日历都最多只能翻到当前月，未来月份不能滑到、不能点到；月份选择器里未来月份显示「未到」并置灰、当前年禁用下一年、月份箭头到当前月自动禁用；日历今天之后的日期不能选；「记一笔 / 编辑账单」日期选择器禁止选未来日期，旧状态残留的未来日期自动回到今天
  - **隐私清理**：示例数据和测试中的具体学校、班级、好友姓名全部替换为泛化示例；Git 提交历史中的个人邮箱改为 GitHub 隐私邮箱；历史遗留的旧安装包文件已从代码历史和发布包中清理（代码只保留应用包名以便覆盖更新不丢数据）
  - 说明：鸿蒙 NEXT / iOS 版本需要 DevEco Studio（华为签名）与 macOS + Xcode（Apple 签名）环境，本机 Windows 无法构建和签名安装包，本次未随发布；Android 版继续按覆盖更新保留全部数据
- **v1.36 补漏链路真机跑通 + 更新后无障碍自动恢复（重要）**：
  - **真一键开启无障碍**：v1.35 的按钮只是跳系统设置页，并没有真正打开服务。v1.36 新增 `WRITE_SECURE_SETTINGS` 权限（需电脑 ADB 授权一次：`adb shell pm grant com.zhaoyao.lightledger android.permission.WRITE_SECURE_SETTINGS`），授权后点「⚡ 一键开启无障碍模式」会直接打开轻记自己的无障碍服务（只追加轻记一项，不改其他无障碍服务）；覆盖更新或重启后会自动把被澎湃系统关掉的服务重新加回启用列表，不再出现「更新后无障碍悄悄失效、补漏和付款识别都没反应」
  - **微信补漏改走安全路径**：从微信首页「微信支付」官方会话 → 底部「我的账单」→「账单明细」读取列表，不再点「我 → 服务 → 钱包」，全程不触发支付密码 / 指纹验证，不点任何账单详情或支付按钮；自动处理微信下拉成「最近的小程序」、账单 WebView 无障碍节点为空（用窗口切换事件记录的前台包名兜底）、OCR 把「我的账单 支付服务」合成一行、截图过密返回空等问题
  - **补漏更完整**：手动补漏最多翻 8 页（约 3~5 天），自动补漏仍只读 1 页；微信账单 WebView 底部可读到 0.955H，避免最下面一行日期被切掉
  - **修复支付宝补漏「无法打开 App」**：澎湃系统会拦截后台无障碍服务拉起另一个 App（系统日志 `Abort background activity starts`）；现在拉起前短暂挂一个 4×4 透明无障碍浮层（不需额外权限），满足系统「应用有可见窗口」的后台启动豁免，微信补完自动切到支付宝账单继续补
  - **修复同分钟两笔同金额被误删**：12-24 21:48 微信红包 +12.00 与 21:49 转账 +12.00 因同平台 / 同金额 / 2 分钟内被旧规则判重，后一笔一直补不上；现在该规则只用于「屏幕补漏记录 vs 同平台正式账单」，两条不同商户的屏幕补漏记录都会保留
  - **真机实测与隐私**：12-24 至 12-27 漏账共 10 笔全部补回（含 12-27 当天 -12.00、12-25/26 的 7 笔、12-24 两笔 +12.00），重跑补漏 0 新增、账本 3080 条无重复；发布包不再输出含商户 / 金额的 OCR 诊断日志；覆盖安装保留全部已有数据
- **v1.35 无障碍自动补漏 + 任意版本选择更新 + 一键开启无障碍 + 付款识别修复 + USB 连接常亮**：
  - **无障碍自动补漏最近账单**：打开轻记或通知监听恢复时每 30 分钟最多自动读取一次微信 / 支付宝当前账单列表，把屏幕上真实出现、账本里没有的最近几笔补进账本；刚有一条支付类通知没解析成功时约 2 分钟后提前补一次；「我的 → 账单自动导入」也可手动「一键补漏最近账单」（自动读 1 页、手动最多读 3 页）。只读当前屏幕账单列表文字，不点详情、不支付、不转账；按金额 + 时间 / 单号自动去重，已有同一笔会跳过
  - **任意版本一键选择更新（升级 / 降级 / 重装）**：「我的 → 检测更新」新增版本选择器，从多源 `releases.json` + `update.json` 列出 GitHub 全部已发布版本；新版 / 同版直接覆盖安装并保留全部数据（安装前自动备份到「下载/轻记备份」）；降级旧版会先自动备份当前账本，并校验 APK 包名 / 版本 / 签名后另存安装包，再引导「卸载当前版本 → 安装旧版 → 从备份恢复」；低于 v1.17 的旧版没有内置恢复功能会明确提示
  - **一键开启无障碍**：新增「⚡ 一键开启无障碍模式」，优先直达轻记自己的无障碍服务详情页；系统受限时退回辅助功能页并高亮「轻记 · 下载并导入账单」，附操作提示（澎湃 OS 在页面底部「已下载的应用」里）。另加通知使用权 / 电池白名单 / 自启动快捷入口与状态标签
  - **付款识别修复（付款 / 转账后老没反应）**：支付成功页离线 OCR 在页面加载中、文字很少或容器窗口变化时最多重试 5 次，合并被拆成两行的「支付 + 成功」等关键词，补充「已支付 / 交易成功 / 支付完成」；支付识别防并发重复处理，抑制标记只在真正入账后写入；通知监听重连时补处理最近通知并触发提前补漏
  - **USB 连接时屏幕常亮**：新增「USB 连接时屏幕常亮」开关（默认开）；只在连接 USB 供电时持有屏幕唤醒锁，拔掉数据线立即释放并恢复系统原本的息屏时间，不修改任何系统设置
  - **更新后被系统关闭无障碍的提醒**：部分小米 / 澎湃系统在覆盖更新后会自动关闭第三方无障碍；若用户之前开过，更新后首次启动会弹窗提醒并「一键开启」，避免付款识别一直没反应
  - 覆盖安装保留全部已有账单、分类、模板、预算和设置；171 项单元测试全部通过
- **v1.34 更新检查缓存修复**：
  - 刚推送新版本时 GitHub Raw 的 CDN 节点可能仍返回上一版 `update.json`，旧逻辑只要 Raw 先返回就立即采用，导致「检测更新」短暂误报「已是最新版本」
  - 直连 Raw 的请求加时间戳穿透缓存（加速代理仍不带参数）；多源并发时不再提前结束，等待最多 1.8 秒取最高 versionCode
- **v1.33 继续调研补齐通知漏记**：
  - **「你已向XX转账」**：真实微信 / 支付宝转账成功通知常写成「你已向张三转账100.00元」「已向对方转账66元」，旧关键词匹配不到这种句式会被忽略；现在能正确抽出收款人、金额并归入「人情」，对方是泛称也会记为「XX 转账」
  - **付款写法补充**：新增「成功支付」「支付完成」「付款完成」等真实通知写法；仍排除「张三向你转账」「你收到一笔转账」等入账通知，不会把别人转给你的钱记成支出
  - 新增 4 项单元测试（总数 160 项全部通过）
- **v1.32 联网调研深度修复**：
  - **通知监听防小米解绑**：MIUI / HyperOS / 红米 / POCO 上不再自动 `requestRebind`（调研确认可能解绑后回不来）；其他机型最多每 60 秒节流重试；监听重新连上时补处理最近 2 分钟通知栏里仍存在的支付通知
  - **真实连接状态**：我的 → 付款后自动识别显示监听服务是否真的已连接；权限开着但未连接时给出提示与「打开通知使用权设置（关掉再打开一次）」按钮，并提示小米系开启自启动 / 省电无限制
  - **通知去重与时间**：跳过群组汇总通知（`FLAG_GROUP_SUMMARY`）防重复 / 串金额；同一通知按包名 + id + tag + postTime 去重；记账时间优先用系统 postTime
  - **真实文案与金额**：支持支付宝「你有一笔2.50元的支出」、微信「微信·现在 已支付¥12.00」、自动扣款「已扣款 / 扣款成功」、转账「转给 / 转账至」；金额在「支出」前后均能识别，1 元话费券 / 3 元奖励不会被当成实付
  - **商户记忆不再被污染**：微信支付 / 支付宝等泛称不记忆；自动记账、批量导入不写商户记忆，只有手动记账 / 改分类才记；美团 / 饿了么混合平台按本次商品说明分类
  - **账单兼容**：负号金额按绝对值和收支方向入账；支付宝旧版收/支为空时用「资金状态」补方向（余额宝收益等不漏）；支持 `="1,234.56"` 公式包裹、引号、货币代码、全角空格与溢出保护
  - **稳定性**：更新下载进度回调切回主线程更新界面；单元测试 137 → 156 项全部通过；覆盖安装保留全部已有数据，更新前仍自动备份账本
- **v1.31 多轮回归测试修复**：
  - **支付通知漏记 / 金额取错**：含「收款方 / 收款方已到账」的付款通知不再被误排除；泛化标题（交易提醒 / 支付成功）改从正文提取收款方；支持「成功向某某转账」；同时出现立减 / 红包与实付金额时记实付金额，0 元不入账
  - **自动记账误删 / 重复**：2 分钟内自动记账与正式账单只在商户兼容（空 / 相同 / 泛化平台名）时合并，不同店不再误删；同店同价不同商品、无单号不被吞；分平台开关生效；通知取最长正文
  - **账单导入兼容**：支付宝旧版导出（交易创建时间 / 付款时间、无交易时间列）可导入，无付款时间回退创建时间；转账行按交易类型归「人情」；拼多多「订单成交时间」等订单表头可识别并跳过拼单中 / 待分享 / 等待买家付款 / 作废；CSV 支持引号内逗号、换行与转义；损坏 xlsx 明确报错
  - **分类与归档**：美团 / 饿了么平台名结合商品说明（打车 / 快车 / 单车 → 交通）；学校 / 食堂优先餐饮；自动移动账单同名不同内容自动加时间戳不覆盖旧账单
  - **识别服务**：开关切换立即刷新无障碍监听并重绑通知监听；无障碍账单页解析支持纯日期与跨年归属；单元测试 93 → 137 项全部通过
  - 覆盖安装保留全部已有数据；更新前仍自动备份账本
- **v1.30 修复转账 / 付款漏记**：
  - **转账成功页 / 详情页**：解析器新增「转账成功 / 已转账 / 转账完成 / 对方已收款」等状态词，支持「转账给某某 / 向某某转账」「转账时间 / 转账金额 / 转账对象」；付款方转账一律记支出，收款人作为商户、备注「转账」自动归到「人情」；「对方已收款」不再被误判成收入
  - **微信 8.0.81+ 空无障碍树**：支付 / 转账成功页可能落在 `LauncherUI` 或空类名容器里，旧逻辑直接返回连 OCR 都不跑；现在主容器不读无障碍文字，只在窗口切换时用本机离线 OCR 看一眼屏幕，识别不到已完成的付款 / 转账就丢弃（图片只在内存处理、不保存不上传）
  - **支付通知**：新增「转账成功 / 已转账 / 转账完成」等触发词并提取转账对象；排除「张三向你转账 / 转账给你 / 请收款 / 待确认收款」等转入或未完成提醒
  - **兜底与重连**：常驻通知新增「识别当前页」按钮，自动识别没赶上时停在结果页点一下即可本机 OCR 补记；无障碍事件会节流请求通知监听重新绑定，减少后台被清理后收不到通知
  - 覆盖安装保留全部已有数据；更新前仍自动备份账本
- **v1.29 去重性能加固**：启动自动清理与大批量导入先按「同金额 + 同收支 + 2 分钟时间窗」过滤，再进入模糊匹配；交易单号正则预编译，多年账单不再拖慢启动。去重口径与 v1.28 完全一致
- **v1.28 重复账单根治**：
  - 修复合并账单 / 重复导入产生的微信、支付宝同交易单号 `xxx` 与 `xxx#2` 漏判：按「平台 + 基础单号 + 金额 + 收支」判为同一笔，只保留原始单号行
  - 去重清理改为每次启动自动执行，不再被 v1.23 / v1.24 的一次性完成标记挡住；导入、自动检测、合并、备份恢复共用同一套去重规则
  - 淘宝 / 京东 / 拼多多同订单多商品行继续保留；不同真实单号的同秒同额消费、手动记账不会被误删
  - 修复首页滑动切月时内容透出到月份栏下方的裁剪问题
- **v1.27 更新检查加入国内加速源**：
  - 修复刚发版后查不到更新：jsDelivr `@main` 缓存旧 `update.json` 时（实测 gcore 仍返回 v1.22），国内访问 GitHub Raw 又可能超时；新增 `ghfast.top` / `gh-proxy.com` / `ghproxy.net` 三个加速代理直取 Raw 的 `update.json`，发布后几秒即可读到最新版本号
  - 保留并发取最高 versionCode 的策略，旧缓存不会盖过新版本；GitHub Raw 无缓存，拿到即采用
  - 覆盖安装保留全部已有数据；更新前仍自动备份账本
- **v1.26 小组件直达记一笔 + 更新源防旧缓存 + 付款金额解析与状态显示修复**：
  - **桌面小组件**：点击小组件直接弹出「记一笔」面板；跨天 / 跨月 / 修改时间或时区后自动刷新今日与本月支出，切换语言后同步刷新
  - **更新检查**：并发请求 Raw 与镜像时取 versionCode 最高的结果，CDN 旧缓存不再盖过真正的新版本；GitHub Raw 无缓存，拿到即采用
  - **付款通知金额解析**：支持千分位（如 `¥1,234.50`、`1,234.50元`）并优先取已支付金额；撤销自动记账的抑制时间从 5 分钟缩短到 2 分钟，避免同店同价下一笔被漏记
  - **识别状态显示**：只开通知使用权时正确显示「自动入账中（通知）」，不再误报「等待连接」或「无障碍未开启」；只开无障碍时显示「自动入账中（无障碍）」
  - 覆盖安装保留全部已有数据；更新前仍自动备份账本
- **v1.25 隐私模式补齐 + 后台账单兜底/备份导出加固**：
  - **隐藏金额补齐**：开启首页「隐藏金额」后，统计页的较上周变化、本周收入/日均支出、本月收入/结余、分类排行金额、商户 Top 3、2D 柱状图数值，以及每日小票弹窗里的单笔金额、支出合计、收入合计全部统一显示为 ¥••••，不再漏出具体金额
  - **后台自动检测账单修复**：JobScheduler 15 分钟兜底任务在冷启动短进程里旧版只扫描一次就结束，而新文件需要约 900ms 后的第二次确认才会真正导入；现在兜底任务会等待约 1.6 秒再扫第二次，进程被回收后后台也能完整识别并合并账单
  - **导出备份加固**：文件选择器没有返回可写输出流时旧逻辑会误报导出成功，现在明确校验输出流并按 UTF-8 写入，失败提示「导出失败：无法写入文件」
  - 覆盖安装保留全部已有数据；更新前仍自动备份账本
- **v1.24 全面体检修复（去重安全 / 自动检测 / 合并 / 自动记账 / 更新下载）**：
  - **同秒不同单号的真实消费不再误删**：修复两条都有真实交易单号、但单号不同的消费若恰好同一秒、同金额、同收支会被当重复删掉一条的问题（例如一次买多份同价商品）；升级后按新规则再补清一次历史重复（新增 `dedupe_v124_done` 标记）
  - **自动检测账单**：修复文件移入授权文件夹或「下载/轻记账单」后因路径变化被重新当作新账单检测一遍的问题（签名改为文件名+大小+修改时间）；目录扫描、FileObserver 注册、ContentObserver 注销全部移出主线程并加锁，避免打开 App / 回前台卡顿；跨线程注册安全
  - **账单合并**：自动检测只合并授权文件夹时，会把「下载/轻记账单/轻记合并账单.csv」的历史合并记录一并带入新合并文件，避免旧合并账单被清理后历史行消失；读取同名已有文件改为限长，防止大文件占满内存；「自动导入并合并」改用布尔状态标记已处理文件，切换其他语言后不再失效
  - **付款自动记账**：修复关闭「付款后自动识别」总开关后通知监听仍读取支付通知的问题；同一金额 2 分钟内不同商户的真实消费不再被误跳过（支付页 / 通知 / 账本三处判重都考虑商户名，导入时自动记账与正式账单仍按 2 分钟对齐）；支付页防重复渲染抑制从 10 分钟缩短到 45 秒（点「不记」的页面仍单独抑制 10 分钟），同店同价连续买两次时第二笔不再被误当成旧页面跳过
  - **更新与备份**：修复 6 线程分段下载先 `setLength` 再被 `FileOutputStream` 截断、以及分段读取越界的隐患，慢网并行等待放宽到 240 秒；缓存 APK 的 SHA-256 校验移到后台线程；分享/打开收到的备份读取上限统一 20MB 并在后台识别，支持分享多文件时取第一个；恢复备份会校验金额 / 收支类型 / 时间并跳过损坏条目；小部件月份键固定 Locale.US
  - 覆盖安装保留全部已有数据；更新前仍自动备份账本
- **v1.23 修复分年度导入账单重复 + 自动清理旧重复**：
  - **根因**：付款时无障碍 / 通知监听已自动记一笔（交易单号是 `auto-pay-…` / `notify-…`、时间与账单差几秒），之后导入年度账单时旧逻辑只认「交易单号完全相同」或「毫秒时间完全相同」，两边都对不上 → 同一笔成对重复
  - **导入统一去重**：自动记账与账单金额、收支相同且时间差 ≤ 2 分钟即判为同一笔（不依赖商户名是否一致）；真实交易单号按平台规范化匹配，兼容 Excel 包裹符、空白与 `#2` 后缀，分年度重叠导入 / 合并账单回读也能识别；双方都有真实且不同的单号时不会误合并（同一分钟两笔真实消费保留）
  - **自动清理旧重复**：v1.23 首次启动自动扫描已有流水，优先保留带真实交易单号的账单原记录、删掉自动记账 / 重复导入的副本；手动记的流水不删；清理失败下次启动自动重试
  - **合并账单同步加固**：自动合并账单与账本共用同一套去重规则；付款自动记账防重窗口统一为 2 分钟；覆盖安装保留全部旧数据
- **v1.22 自动检测账单修复 + 后台兜底 + 合并/解析加固**：
  - **常驻自动检测**：轻记运行期间持续监听「下载 / 文档」及子目录（FileObserver + MediaStore 下载索引 + 每 4 秒兜底轮询），你自己从邮箱 / 浏览器 / 微信下载的账单写稳后自动识别、导入并移动到所选账单文件夹；不再只在「下载并导入账单」流程里临时等 15 分钟；首次升级只把 14 天前的旧文件当基线，去掉修改时间门槛，解压保留旧时间戳也能识别
  - **后台兜底**：JobScheduler 约每 15 分钟扫描一次，即使轻记进程被系统清理，也会在系统允许时拉起进程识别新账单；「我的 → 账单自动导入」新增「后台稳定运行设置」4 步引导（自启动 / 省电无限制 / 最近任务锁定 / 无障碍保活）和一键打开本应用信息，轻记不会自己修改任何系统设置
  - **权限 / 合并修复**：授权账单文件夹同时持久申请读写权限，只读时红色提示重新授权；子文件夹里的账单会移动到所选文件夹根目录；自动检测触发的合并只合并目标文件夹；合并成功后清理旧的「下载/轻记账单/轻记合并账单.csv」；同名同大小但内容不同不再误删
  - **解析与稳定性**：压缩包多表格选记录最多的一张；加密压缩包 / 旧版 .xls 明确提示；支持 UTF-16 BOM CSV；限制解压总内存 40MB、文件选择/分享读取 15MB；兼容 clipData 分享；左滑删除拖动更跟手；更新检查新增 fastly / gcore jsDelivr 节点与缓存穿透
  - 沿用同一包名 / 签名 / 数据库结构，覆盖安装保留全部账单、分类、模板、预算和设置；更新前仍自动备份到「下载/轻记备份」
- **v1.21 删除手势方向修正**：
  - 明细列表改为**手指向左滑**，卡片向左移开、右侧露出红色「删除」按钮；不会直接删，必须再点按钮才删除（可撤销）；向右滑只收起按钮
  - 保留 v1.20 的更新弹窗可滚动 + 底部按钮固定、无障碍未开启红色提示，覆盖安装不丢账单
- **v1.20 更新弹窗与识别提示修复**：
  - **更新按钮永远点得到**：新版本提示弹窗限制最大高度，顶部插图略压高度，中间更新说明区域可上下滑动；底部「下载并安装 / 开始使用」与「稍后再说」固定在滚动区外，不会再被长文案顶出屏幕
  - **无障碍未开启时明确报红**：付款识别状态会直接提示「🔴 无障碍服务未开启：通知使用权开着也读不到支付成功页」，并引导到下方「打开无障碍设置」开启「轻记 · 下载并导入账单」，不再把只有通知使用权误显示成等待无障碍连接
  - 完整保留 v1.19 的截图恢复、左滑露出的删除按钮、撤销去重、微信付款识别与更新前自动备份
- **v1.19 体验与安全修复**：
  - **恢复正常截图 / 录屏**：移除 `FLAG_SECURE` 等截屏限制，最近任务恢复显示预览；隐私弹窗中的开关改为只控制防悬浮窗遮挡 / 防点按劫持，不再拦截截图
  - **左滑露出右侧删除按钮**：首页明细往右滑只露出左侧红色「删除」按钮，不会直接删；必须再点按钮才删除（删除后仍可撤销），点明细其他位置只收起按钮
  - **修复连续撤销产生重复账单**：删除落库后才显示撤销提示；恢复沿用原记录 id 并幂等去重，连续点多次只恢复一条；新增后的撤销只绑定本次写入的记录；自动记账通知撤销采用原子删除 + 撤销墓碑，重复触发不会把同一笔写回
  - **修复微信付款后不自动记账**：修复支付成功页持续内容变化导致解析计时器被不断重置、识别永不执行的问题；补充事件文字与离线 OCR 兜底（仅支付 / 钱包 / WebView / 小程序页面，不读聊天列表，图片不落盘不上传），新版微信只有「查看账单详情」按钮的成功页也能识别
  - **覆盖更新保留数据**：沿用同一包名、签名与数据库版本，未修改表结构；直接覆盖安装即可保留全部已有账单、分类、模板、预算和设置，请勿先卸载旧版
- **v1.18 账单体验增强**：
  - **首页年月快跳**：点顶部「2026年12月 ▾」打开月份选择器，可上一年 / 下一年；带底色与笔数的月份有账单，点一下即可跳到好几年前，左右滑动切月保留
  - **支付宝账单下载修复**：优先用官方「开具交易流水证明」入口直达用途页，自动点「用于个人对账 → 申请 → 全部交易 → 自定义」，结束=当天、开始=去年今天（正好一年，每次按当天重算）；到「交易流水范围」后停下，邮箱 / 身份验证 / 下一步由你自己完成
  - **付款后真正自动记账**：开启「付款完成后自动入账」后，支付成功页 / 支付通知 / 账单详情直接写入账本（同一笔 90 秒内只记一次，通知栏可撤销），不再只弹确认卡
  - **自动检测到账单直接移入所选文件夹**：导入后把原账单移动到已授权账单文件夹（未授权则移到「下载/轻记账单」），原位置不留重复文件；「自动导入并合并账单」会把下载目录与所选文件夹里重复日期的多份账单按交易单号 / 时间+金额去重合成一份「轻记合并账单.csv」，优先写入所选文件夹，写稳后再删除旧文件
  - **五平台账单 + 店名智能分类**：支持微信 / 支付宝支付账单与拼多多 / 淘宝 / 京东订单导出（电脑端导出 xlsx / csv 后发到手机即可自动识别或手动选择）；分类先看店名 / 商户名判断卖的是什么，再看商品说明；含「学校 / 校园 / 大学 / 学院 / 食堂」等消费统一归「餐饮」，升级时对仍为「其他」的旧支出自动重分类一次
  - **桌面小组件**：新增 4×2 渐变卡片，显示今日支出、预算剩余与「点我记一笔」快捷入口，跟随应用语言切换
- **7 种语言切换**：简体中文 / 繁體中文 / English / 한국어 / 日本語 / Русский / Français，我的 → 语言里一点即切、立即生效；界面文案、分类与模板名、日期星期、更新弹窗与更新历史全部本地化；语言选择只存本机 SharedPreferences，不联网、不上传任何数据
- **更新下载提速**：检测更新并发请求全部更新源取最先响应者；下载前并发测速 GitHub 直连 / jsDelivr / 加速镜像，支持分段时 6 线程并行下载（实测约 5 倍），失败或过慢自动切源
- **检测更新**：启动时自动检查 GitHub 最新版本，发现新版自动弹窗；支持应用内下载 APK 并校验 SHA-256 后交给系统安装器；安装新版后首次打开自动弹出更新说明
- **无障碍开启引导**：侧载安装遇 Android 13+「受限设置」拦截或无障碍开关灰色时，我的页会弹出 5 步开启引导；可在应用信息 → ⋮ → 允许受限设置；开关已开但服务未连接时自动排队等待并给出提示；失败时一键复制诊断信息（不含账本内容）。调用无障碍前会由轻记在前台打开微信 / 支付宝，避开澎湃后台弹出限制
- **隐私与安全**：默认不联网（仅更新时访问本仓库更新源）；无账号、无第三方 SDK；禁云备份；防悬浮窗遮挡 / 防点按劫持（不限制正常截图录屏）；敏感字段用 Android Keystore AES-256-GCM 加密；无应用锁，打开即用

### 下载与更新

- 最新版本：见 [Releases](../../releases/latest)
- 更新源（`update.json`）：[`update.json`](update.json)
- 全部版本列表（`releases.json`）：[`releases.json`](releases.json)
- v1.40 APK：[GitHub Release v1.40](https://github.com/zongwu666/light-ledger/releases/tag/v1.40)（历史版本：[v1.39](https://github.com/zongwu666/light-ledger/releases/tag/v1.39) · [v1.38](https://github.com/zongwu666/light-ledger/releases/tag/v1.38) · [v1.37](https://github.com/zongwu666/light-ledger/releases/tag/v1.37) · [v1.36](https://github.com/zongwu666/light-ledger/releases/tag/v1.36) · [v1.35](https://github.com/zongwu666/light-ledger/releases/tag/v1.35) · [v1.34](https://github.com/zongwu666/light-ledger/releases/tag/v1.34) · [v1.33](https://github.com/zongwu666/light-ledger/releases/tag/v1.33)）

> 自动更新只访问本仓库的 `update.json` 与 Release 资源：不携带账号、设备标识或账本内容；APK 下载完成后先校验 SHA-256，再由系统安装器确认安装。

### 安装（以红米 K70E 为例）

1. 把 `轻记-v1.40-调试版.apk` 传到手机（微信文件传输助手 / 数据线都行），在文件管理里点开安装；或连电脑开 USB 调试后 `adb install -r 轻记-v1.40-调试版.apk`。
2. 已装过旧版本（同一签名）可直接覆盖安装，账本数据不丢。
3. 想让「⚡ 一键开启无障碍模式」直接生效、并在覆盖更新后自动恢复无障碍：连电脑执行一次 `adb shell pm grant com.zhaoyao.lightledger android.permission.WRITE_SECURE_SETTINGS`（只需一次，后续覆盖更新会保留；不授权也能用，只是仍跳系统辅助功能页手动开启）。
3. 首次打开会请求通知权限（预算提醒、付款提醒）；遇到「未知来源」提示选「继续安装」。
4. 想让应用显示其他语言：**我的 → 外观与语言**，选择后立即生效，下次启动自动记住。

### 权限说明

| 权限 | 用途 | 是否必需 |
| --- | --- | --- |
| `INTERNET` | 仅访问 GitHub 更新源检查更新、下载 APK | 仅更新时使用 |
| `REQUEST_INSTALL_PACKAGES` | 调起系统安装器安装新版 APK | 仅更新时使用 |
| `POST_NOTIFICATIONS` | 付款后记账提醒通知 | 可选 |
| `WAKE_LOCK` | 仅在连接 USB 时让屏幕保持常亮，拔线立即释放；不修改系统息屏设置 | 可选（默认开启） |
| `HIDE_OVERLAY_WINDOWS` | 防悬浮窗遮挡 / 防点按劫持 | 可选（默认开启） |
| 无障碍服务 | 导航到微信 / 支付宝账单下载页（仅白名单位置；不会输入密码 / 验证码 / 支付） | 完全可选 |
| `MANAGE_EXTERNAL_STORAGE`（所有文件访问权限） | 下载账单时只扫描「下载 / 文档」里文件名匹配账单关键词的 csv / xlsx / zip，并复制到「轻记账单」；不读相册 / 聊天记录 / 其他应用私有目录，可随时收回 | 仅自动识别下载账单时需要 |
| 通知使用权 | 识别付款成功通知，弹「记一笔 / 不记」 | 完全可选 |

### 从源码构建

```bash
# 需要 JDK 17、Android SDK Platform 37（compileSdk 37）
./gradlew assembleDebug
```

调试包使用仓库外的固定调试签名（`keystore/` 不入库），替换签名后即可自行构建安装。

---

## English

**LightLedger** is a privacy-first, local-first personal finance app for Android 8+ (arm64). It is **not limited to the Redmi K70E** — any Android 8+ arm64 phone can install it; however, it has so far only been tested on a **Redmi K70E (HyperOS 4)**, so other models/ROMs have not been individually verified and minor visual differences are possible. No account, no cloud sync — your ledger stays on your device and works fully offline.

### Highlights

- **Fast entry**: aurora home header, animated amounts, confetti + coins on save, custom categories / templates / budgets
- **3D statistics**: isometric 3D bar charts (drag to rotate), 3D donut chart with pop-out slices, 3D coin stack and 3D money visualisation — switch back to 2D with one tap
- **Calendar & daily receipt**: heat-mapped month view, thermal receipt printing animation, receipt time machine
- **One-tap bill import**: import bills / order exports from WeChat / Alipay / Pinduoduo / Taobao / JD / Tmall (`csv` / `xlsx` / `zip`)
- **One-tap bill download & import (v1.16)**: fixes navigation failing after newer WeChat versions started blocking accessibility node trees — WeChat pages are now read with **on-device offline OCR** (ML Kit Chinese, screenshots processed in memory only, never saved or uploaded), and navigation follows whitelisted labels page by page: Me → Services → Wallet → Bills → top-right More → Download Bills → For personal reconciliation → Custom time. Alipay keeps the Me → Bills → top-right More → Issue transaction statement → For personal reconciliation path. On the date page it **automatically sets end = today and start = the same day last year (exactly one year)** and taps Confirm, recalculating from today on every run so it can be used repeatedly; it stops before Next and never taps email / identity verification / password / verification code / payment / transfer, nor changes any system setting. If it lands on a chat screen it only presses system Back to reach the home tab. Identity verification and unzipping are done by you; drop the downloaded csv / xlsx / zip into the authorised folder and LightLedger auto-detects, parses, categorises, dedupes and imports them. The APK ships arm64-v8a only and is about 34 MB (previously about 62 MB)
- **Export & backup / share one ledger across phones (v1.17)**: Me → Export & backup packs every record, category, template and budget into one JSON you can save to a file or share straight to another phone. On the other phone, open it with LightLedger or tap Restore from backup to merge: duplicate records are skipped, categories matched by name, templates deduplicated and budgets overwritten by month, with a local snapshot saved before restoring. Optional password encryption (PBKDF2-SHA256 120k iterations + AES-256-GCM, min 4 chars)
- **Cleaner Me page (v1.17)**: the main page keeps only six compact sections — Monthly budget, Export & backup, Bill auto import, Common settings, Update check and About. Appearance & language, auto-detect after payment, privacy & security, and import settings & safety rules (folder authorisation / single-file import / dry run / diagnostics) move into secondary dialogs
- **Auto-discover & import while downloading (v1.17)**: while downloading bills, LightLedger watches the phone's Download / Documents folders (needs the user to enable all-files access in system settings) and the authorised folder. It only matches csv / xlsx / zip (≤15MB) whose filename contains bill keywords, waits for the write to settle, then parses, categorises, dedupes and imports — and copies a file into Download/轻记账单 or the authorised folder. No manual moving; works on every future download
- **Fixed freeze and crashes after importing WeChat bills (v1.17)**: the old version called Android Keystore per field and loaded everything on the main thread (2,370 records triggered an ANR). It now uses envelope encryption (in-memory DEK with batched AES-GCM; Keystore only wraps the key once); legacy data migrates in the background in batches on first launch with a progress dialog, after which startup, import and export all take milliseconds
- **v1.45 every Milky family member now moves and sings: signature tap animations + eight unique sounds (new this month)**:
  - **All eight family cards animate**: 奶蛋 (egg), 奶鼠 (mouse), 奶豆 (bean), 奶狗 (dog), 奶粉 (milk powder), 奶鸡 (chicken), 豆奶 (soy milk) and 小奶蛙 (little frog) each have their own idle motion and a 2.8-second signature tap animation — egg shell wobble, mouse scurry, bean bounce, dog spin, stern supervisor bob, chicken flap-and-peck, soy-milk sway and little-frog hop — with floating notes and a character bubble（咔哒！/吱吱！/啵嘤！/汪汪！/哼！/咯咯哒！/咕嘟～/呱～）
  - **One bespoke sound or tune per character**: 碎壳波尔卡, 偷吃小夜曲, 蹦豆木琴, 汪汪摇铃曲, 叉腰号角, 咯咯哒圆舞曲, 豆奶气泡爵士 and 八音盒摇篮曲 — eight 2.4–2.85s local synthesized MP3 clips with distinct timbre, key, rhythm and signature effects, embedded inline in the offline report (no network, no third-party samples) and distinct from the official frog laugh
  - **Only one voice at a time**: tapping a family member stops the main frog and any other family member; tapping the frog or any of the five laugh-pose buttons, or sending the app to background, also stops family animations and sounds; cards support keyboard Enter/Space and screen-reader labels
  - **Original visuals preserved & verified**: all eight characters still use the official milkyfrog.com 512×512 transparent artwork (no redraws, no hand-drawn SVG); the official 720p 3D frog clip, five poses and official laugh audio remain intact; new `V145MonthlyFamilyTest`, full unit tests, Edge Chromium and Android emulator WebView verified
- **v1.44 frog monthly report upgrade: official 720p 3D clip + five viral laugh poses**:
  - **Low-res 180×180 GIF removed**: replaced by the official milkyfrog.com 720×900 (4:5, 24fps, H.264 Baseline) 3D demo clip, re-encoded and inlined once; `mix-blend-mode: multiply` blends the white background into the cream stage for crisp 3D edges
  - **Five viral poses**: head-back belly laugh, bent-over belly laugh, hands-on-head laugh, leaning-back laugh and laughing-on-the-floor leg kick. Tap the frog to cycle or use the five pose buttons; looping segments continue seamlessly within the 4.4s official laugh audio, the floor segment freezes on its last frame before returning to the idle pose; tapping five times still triggers the frog-family egg
  - **Seamless full-body idle art**: `idle.webp` is now a 480×600 transparent full-body 3D frame cut from the official clip (same camera and scale as the animations)
  - **Auto-upgrade & WebView compatibility**: old SVG (v1.42) and low-res GIF (v1.43) reports regenerate automatically; H.264 Baseline profile is required because High profile failed to decode and blanked the whole page in Android WebView (verified on an emulator WebView); video and audio stop when the app goes to background
  - **Verified**: new `V144Monthly3DTest` (11 official assets, no GIF/SVG, H.264 Baseline, 5 timing ranges, single video/audio inline), all 241 unit tests pass, checked in Edge Chromium and Android emulator WebView
- **v1.40 catch-up starts only after you enable it + merchant-name verification during catch-up**:
  - **No more surprise auto-start**: the Me → Bill auto import → auto catch-up switch is now **off by default**. After upgrading, opening LightLedger, the notification listener reconnecting or an unparsed payment notification no longer jumps to WeChat / Alipay automatically. Only after you turn the switch on does catch-up run automatically (throttled to once per 30 minutes); turning the switch off cancels a queued automatic catch-up and stops a running automatic one immediately (a manually started catch-up is unaffected); while off, it starts only when you tap “🔎 One-tap catch-up (reads bill list only)”
  - **Merchant check while catching up**: when the title is a transaction type, payment method or category label such as 商户消费 / 一卡通 / 转账 / 零钱 / 餐饮美食, the real store name is picked from the note instead; mojibake, icon-font characters, zero-width characters and extra whitespace are cleaned; a real store name in the title is kept, so product descriptions such as 早餐套餐 or category labels are not mistaken for merchants
  - **Correction against the ledger**: formal imported bills / payment pages / notifications / manual records in the ledger serve as authoritative merchant names; a screen reading that differs by one character (e.g. 瑞幸咖非 → 瑞幸咖啡, 示例大芋 → 示例大学) is corrected automatically. Old screen-catch-up records are not treated as authoritative, so one OCR typo never spreads to new records
  - **Fixes existing records on the way**: when catch-up matches a record already in the ledger, an empty, generic-platform, 商户消费 / 一卡通 / 转账, category-label or mojibake merchant is replaced by the verified store name; a one-character OCR typo on an old screen-catch-up record is corrected against the authoritative merchant (even when this screen reading is longer or too garbled to match); an auto-guessed category (or 交通 mis-assigned to old campus-card records) is recalculated from the new merchant, while manual choices of other categories are left alone. Conversely, a good merchant on a formal bill is never overwritten by a wrong screen reading
  - **Clearer result**: the finish message, action log and “last catch-up result” now show “checked N merchants, corrected M”
  - **Verified**: 13 new unit tests in `V140CatchupMerchantTest`, 218 unit tests passing in total
- **v1.39 fix garbled merchant names and wrong categories**:
  - **Import encoding**: no longer falls back to GB18030 for the whole file when strict UTF-8 fails — a half-downloaded file used to turn every Chinese merchant into mojibake such as `绀轰緥澶у`; the importer now scores UTF-8 / GB18030 / Big5 / UTF-16 (with or without BOM) by header keywords and valid characters, so a truncated file only loses its last character. Adds Tab / pipe separated CSV support and ignores phonetic `rPh` runs in xlsx shared strings. Every imported cell is repaired (UTF-8 decoded as GBK / Latin-1) and stripped of icon / control characters
  - **Merchant text cleanup**: OCR and accessibility text drop icon-font private-use characters (U+E000–U+F8FF), control / zero-width / replacement characters; merchant extraction prefers the real store name and skips noise such as 商户消费 / 扫二维码付款 / 一卡通 / 零钱 / 余额宝 / transaction types / month headers. Payment success pages, bill detail pages and payment notifications all use the same cleanup
  - **Category fixes**: 一卡通 is no longer treated as a transport keyword — campus card / 一卡通 spending with a school keyword (学校 / 校园 / 大学 / 学院 / 食堂) always goes to 餐饮, while real transit cards (市政一卡通 / 长安通 / 交通联合) stay 交通. Alipay's 交易分类 column (交通出行 / 文化休闲 / 充值缴费 / 转账红包 …) is now used as a fallback category
  - **One-time history repair**: on first launch after upgrading, a one-off migration repairs mojibake merchants, strips dirty characters, recalculates auto categories from the repaired text (manual choices are kept), fixes 一卡通 + school records that were filed under 交通, and cleans bad keys in template notes and the merchant→category memory
  - **Auto-discovery hardening**: files written less than 1.5 seconds ago wait until finished before import, avoiding parses of incomplete files
  - **Verified**: 15 new unit tests (205 total passing); on the emulator, garbled / campus-card records imported with v1.38 (categories 其他 / 交通) were automatically repaired to 瑞幸咖啡 / 示例大学 / 一卡通 (餐饮) after installing v1.39 over it; a GBK-encoded, Tab-separated Alipay bill then imported with 肯德基→餐饮, 长安通→交通 and 星辰服务部 (交易分类=文化休闲)→娱乐
- **v1.38 export in Qianji / Suishouji / Shark Bookkeeping / generic formats**:
  - **Export for other apps**: Me → Export & backup now includes “Export for other apps” with four formats mainstream bookkeeping apps import directly — **Generic template (recommended)** (Yiyu's official 13-column template, auto-detected by Yimu and openable in Excel / WPS), **Qianji** (official V10 13-column template, use “Template import” in Qianji), **Shark Bookkeeping** (5-column UTF-16 LE CSV with dates like `2021年8月29日`), **Suishouji** (Suishouji web Excel template with Expense / Income / Transfer sheets)
  - **Aligned with official templates**: headers, column order, date formats, income / expense labels, amounts (yuan with two decimals), account (现金 for generic / Suishouji, blank for Qianji) and notes (merchant + note merged; 80-character limit for Yiyu) follow each vendor's official template or docs; CSV files carry a BOM (UTF-8 / UTF-16 LE), use RFC 4180 escaping and guard notes starting with = + - @ against spreadsheet formulas. Budgets and templates are not exported
  - **Save or share**: after picking a format, save to a file (Downloads by default, e.g. `轻记-钱迹-20261227-1546.csv`) or share it to the other app. LightLedger's own full JSON backup (optional password encryption, cross-phone merge and dedupe) is unchanged, and the two export paths do not interfere
  - **Tested**: 7 new unit tests compare headers column by column, CSV escaping, UTF-16 LE BOM, xlsx structure / XML escaping / three sheets, empty ledger export, file names and MIME; emulator exports of all four files were pulled back and verified, openpyxl opened the Suishouji workbook successfully, and the Chinese / English dialogs were checked
- **v1.37 one-tap stop catch-up + per-permission buttons + mainstream OEM auto-start + no future months + privacy cleanup**:
  - **One-tap stop catch-up**: while catch-up / scanning runs, a progress banner with a “⏹ Stop catch-up” button appears at the top, and Me → Bill auto import keeps a permanent stop button; tapping it immediately aborts catch-up and clears queued work, with no further swipes or taps. After a manual stop, automatic catch-up is suppressed for 30 minutes while manual catch-up still works.
  - **Permission buttons**: a new “Permissions needed” card on Me has one button per permission — notifications, accessibility service, notification access, battery optimisation whitelist, all-files access (download-folder auto detection), install unknown apps, and auto-start / background running. Tap only what you need to jump to the matching system page; LightLedger refreshes the status on return and requests no unrelated permission.
  - **Mainstream OEM auto-start support**: auto-start / background settings now cover Xiaomi / Redmi / HyperOS, Huawei / HarmonyOS, HONOR MagicOS, OPPO / OnePlus / realme ColorOS, vivo / iQOO OriginOS, Samsung One UI and more; when a vendor page is unavailable it falls back to app details and shows that brand’s manual path.
  - **No future months**: Home and Calendar can only go up to the current month — future months cannot be swiped or selected (the month picker marks future months “Not yet” and disables next year for the current year; arrows disable at the current month); future dates are unselectable in Calendar and the Add / Edit date picker, and stale future dates fall back to today.
  - **Privacy cleanup**: concrete school / class / friend names in sample data and tests were replaced with generic examples; the personal Git author e-mail was switched to GitHub’s noreply address; legacy APK files were removed from code history and release assets (the app package name is kept so in-place updates keep all data).
  - Note: HarmonyOS NEXT / iOS builds require DevEco Studio (Huawei signing) and macOS + Xcode (Apple signing); this Windows machine cannot build or sign them, so they are not part of this release. Android updates keep all existing data.
- **v1.35 accessibility catch-up + any-version updater + one-tap accessibility + payment-recognition fixes + USB stay-awake**:
  - **Accessibility catch-up for missing recent bills**: when LightLedger opens or the notification listener reconnects, it reads the current WeChat / Alipay bill list at most once every 30 minutes and inserts recent visible rows that are missing from the ledger. If a payment-like notification failed to parse, it runs again about 2 minutes later. Me → Bill auto import also has a manual “One-tap catch-up” button (auto reads 1 page, manual up to 3 pages). It only reads on-screen bill-list text, never opens bill details, never pays or transfers, and dedupes by amount + time / transaction ID
  - **Any-version update / downgrade / reinstall**: Me → Check for updates now includes a version picker backed by multi-source `releases.json` + `update.json`, listing every published GitHub release. Upgrading or reinstalling the same version overwrites in place and keeps all data (a backup is saved to Download/轻记备份 first). Downgrading first backs up the ledger, verifies the APK package / version / signature and keeps a copy, then guides “uninstall current → install older → restore backup”; releases older than v1.17 lack built-in restore and are clearly flagged
  - **One-tap accessibility access**: new “⚡ One-tap enable accessibility” button goes straight to LightLedger’s own accessibility detail page when allowed; otherwise it opens the accessibility page, highlights “轻记 · 下载并导入账单” and shows instructions (on HyperOS it is under “已下载的应用” at the bottom). Adds shortcuts/status chips for notification access, battery optimisation and autostart
  - **Payment recognition fixes**: on-device OCR on payment-success pages retries up to 5 times while the page loads or has little text, merges keywords split across two lines (“支付 + 成功”), and adds “已支付 / 交易成功 / 支付完成”. Recognition is serialised to avoid duplicate processing, and the suppression mark is only written after a record is really saved. Notification-listener reconnects reconcile recent notifications and trigger an early catch-up
  - **Screen stays on while USB-connected**: new “Keep screen on while USB-connected” switch (on by default). It only holds a screen wake lock while USB power is connected and releases it immediately when unplugged so the system screen timeout applies again; no system setting is modified
  - **Reminder when an update turns accessibility off**: some Xiaomi / HyperOS builds disable third-party accessibility services after an app update. If it was enabled before, the first launch after an update shows a dialog with one-tap re-enable, so payment recognition does not silently stop working
  - Installing over an older build keeps all records, categories, templates, budgets and settings; all 171 unit tests pass
- **v1.34 update-check cache fix**:
  - Right after publishing, the GitHub Raw CDN edge could still return the previous `update.json`; the old code trusted the first Raw response and briefly reported “already latest”. Direct Raw now sends a timestamp cache-buster (proxies stay clean) and the parallel check waits up to 1.8 s for a higher versionCode instead of returning early
- **v1.33 notification wording fixes**:
  - **“你已向XX转账”**: real WeChat / Alipay transfer notices such as “你已向张三转账100.00元” or “已向对方转账66元” were missed by the old keyword list; they now extract recipient and amount and map to 人情, with generic recipients recorded as “XX 转账”
  - **More payment wording**: supports 成功支付 / 支付完成 / 付款完成; incoming notices such as 张三向你转账 / 你收到一笔转账 stay excluded
  - 4 new unit tests (160 total, all pass)
- **v1.32 research-driven fixes**:
  - **Notification listener vs. Xiaomi**: no automatic `requestRebind` on MIUI / HyperOS / Redmi / POCO (research shows it can leave the listener unbound); other devices retry at most once every 60 s; active payment notifications from the last 2 minutes are reconciled after reconnect
  - **Real connection state**: Pay-after-recognize shows whether the listener service is actually connected; when permission is on but disconnected it offers “Open Notification access settings (toggle LightLedger off & on)” with HyperOS autostart / no-battery-limit guidance
  - **Notification dedupe & time**: skips group-summary notifications (`FLAG_GROUP_SUMMARY`), dedupes by package + id + tag + postTime, and records using system postTime when valid
  - **Real wording & amounts**: Alipay “你有一笔2.50元的支出…”, WeChat “微信·现在 已支付¥12.00”, auto-deduct “已扣款 / 扣款成功”, transfers “转给 / 转账至”; amounts before or after “支出”, ignoring coupon/reward amounts
  - **Merchant memory no longer polluted**: generic labels such as 微信支付 / 支付宝 are not remembered; auto-recorded and bulk-imported categories don’t write memory (manual add/edit only); ambiguous platforms (美团 / 饿了么) follow each purchase’s description
  - **Bill compatibility**: negative amounts imported with abs value + direction; old Alipay rows with blank 收/支 fall back to 资金状态 (余额宝收益 etc.); supports `="1,234.56"` wrappers, quotes, currency codes, NBSP and overflow guard
  - **Stability**: update download progress updates Compose state on the main thread; unit tests grew from 137 to 156 and all pass; in-place install keeps all data and auto-backup before update
- **v1.31 regression-test fixes**:
  - **Pay notifications**: payment notices containing 收款方 / 收款方已到账 are no longer dropped; generic titles (交易提醒 / 支付成功) fall back to the payee in the body; supports 成功向某某转账; picks the paid amount when red packets / discounts are also shown, and rejects 0-yuan alerts
  - **Auto-record merging**: an auto-recorded payment and a bill row within 2 minutes merge only when merchants are compatible (blank, same, or a generic platform label), so different shops 42 s apart are no longer deleted; same-shop/same-price different goods and blank transaction IDs are kept; per-platform switches and longest notification body are honoured
  - **Bill import compatibility**: legacy Alipay exports with 交易创建时间 / 付款时间 (no 交易时间 column) import correctly and fall back to creation time; transfer rows map to 人情 by trade type; PDD 订单成交时间 and other order headers are recognised while pending / group-buy / awaiting-share / closed orders are skipped; quoted commas, newlines and escapes in CSV are parsed; corrupt xlsx reports a clear error
  - **Categories & archiving**: Meituan / Ele.me platform labels use the item detail (打车 / 快车 / 单车 → 交通); school / canteen rules still map to 餐饮; auto-moved bills with the same name but different content get a timestamp instead of overwriting the old file
  - **Recognition service**: toggling auto-detect now refreshes the accessibility watch and rebinds the notification listener immediately; screen bill parsing supports date-only labels and year rollover; unit tests grew from 93 to 137 and all pass
  - Overwrite installs keep all existing data; the ledger is still backed up automatically before updates
- **v1.30 transfer / payment auto-record fixes**:
  - **Transfer success & detail pages**: the parser now recognises 转账成功 / 已转账 / 转账完成 / 对方已收款, `转账给某某` / `向某某转账`, 转账时间 / 转账金额 / 转账对象; outgoing transfers are always expenses with the recipient as merchant and note 转账 (category 人情); 对方已收款 is no longer misread as income
  - **WeChat 8.0.81+ blank accessibility trees**: payment / transfer result pages may live in the generic `LauncherUI` or an empty class; the old code returned early and never ran OCR. Main containers now read no accessibility text at all and only take an on-device offline OCR look on window changes; anything that is not a completed payment / transfer is discarded (image stays in memory, never saved or uploaded)
  - **Pay notifications**: adds transfer trigger words and extracts the recipient; excludes incoming or unfinished alerts such as 向你转账 / 转账给你 / 请收款 / 待确认收款
  - **Fallback & rebind**: the ongoing notification adds a 「识别当前页」 action to run on-device OCR on the current WeChat / Alipay result page; accessibility events periodically request a notification-listener rebind if the system unbound it in the background
  - Overwrite installs keep all existing data; the ledger is still backed up automatically before updates
- **v1.29 dedupe performance hardening**: startup cleanup and large imports now pre-filter by amount + type + 2-minute time window before fuzzy matching, and the `#n` transaction-ID regex is precompiled, so multi-year histories no longer slow down launch. Same dedupe rules as v1.28
- **v1.28 duplicate-bill root-cause fixes**:
  - Fixes leaked duplicates from merged/re-imported WeChat & Alipay bills where the second copy of the same transaction ID got a `#2` suffix (`xxx` vs `xxx#2`): payment bills are now deduped by platform + base transaction ID + amount + type, keeping the clean unnumbered row
  - Duplicate cleanup now runs automatically on every app start instead of only once under the old v1.23/v1.24 done flags; import, auto-detect, merge and backup restore share the same dedupe rules
  - Taobao/JD/PDD multi-item rows in the same order remain intact; genuinely different transaction IDs with the same amount/second and manual entries are never auto-deleted
  - Fixed list content peeking under the month bar while swiping between months on Home
- **v1.27 China-friendly update manifest sources**:
  - Fixes not seeing a fresh release: jsDelivr's `@main` cache can keep serving an old `update.json` (gcore still returned v1.22 in testing) while GitHub Raw may time out in China. Added `ghfast.top`, `gh-proxy.com` and `ghproxy.net` proxies that read the Raw `update.json` directly, so the new version is visible within seconds of publishing
  - Keeps the concurrent "highest versionCode wins" strategy so a stale cache cannot hide a newer release; GitHub Raw is uncached and used immediately when available
  - Installing over an older version keeps all existing data; a pre-update backup is still saved automatically
- **v1.26 widget quick-add + updater stale-cache guard + payment amount parser/status fixes**:
  - **Home-screen widget**: tapping the widget now opens the Add transaction sheet directly; today/month spending and labels refresh after day/month/clock/timezone changes and after switching language
  - **Update check**: concurrent Raw/mirror requests now keep the highest versionCode instead of the first response, so a CDN node caching an old `update.json` can no longer hide a newer release; GitHub Raw (uncached) is used immediately when available
  - **Payment notification amount parser**: supports thousands separators (`¥1,234.50`, `1,234.50元`) and prefers the paid amount over discount text; undo suppression window for auto-records shortened from 5 to 2 minutes so a second identical purchase isn't swallowed
  - **Status display**: with only notification access enabled the Me page now shows “自动入账中（通知）” instead of “等待连接” / “无障碍未开启”; with only accessibility it shows “自动入账中（无障碍）”
  - Installing over an older version keeps all existing data; a pre-update backup is still saved automatically
- **v1.25 privacy-mode completion + background bill fallback/export hardening**:
  - **Hidden-amount mode completed**: with Hide amounts on the home screen enabled, stats deltas, weekly income/daily average, monthly income/balance, category ranking amounts, top merchants, 2D bar labels, and every amount in the daily receipt dialog (rows, expense total, income total) now all show ¥••••
  - **Background bill auto-detection fixed**: the 15-minute JobScheduler fallback used to scan once in a cold, short-lived process; new files only import on a second confirmation scan ~900 ms later, so nothing was imported if the process died. The fallback now waits ~1.6 s and scans a second time, so bills still import and merge in the background
  - **Backup export hardening**: when the document picker returns no writable output stream the old code falsely reported success; it now checks the stream and writes UTF-8 bytes, reporting “导出失败：无法写入文件” on failure
  - Installing over an older version keeps all existing data; a pre-update backup is still saved automatically
- **v1.24 full audit fixes (dedupe safety / auto-detection / merge / auto-record / updater)**:
  - **Distinct real transactions in the same second are no longer deleted**: two bills with different real transaction IDs were previously treated as duplicates when they shared the exact same second, amount and type (e.g. two identical items bought together). Different real IDs are now always kept; existing duplicates are cleaned once more with the new rules (`dedupe_v124_done`)
  - **Bill auto-detection**: a bill moved into the authorised folder or Download/轻记账单 no longer gets re-detected as a new file because its path changed (signature is now name + size + lastModified); directory scanning, FileObserver setup and ContentObserver cleanup run off the main thread and under a lock, avoiding startup/resume jank and races
  - **Bill consolidation**: when auto-detection merges only the authorised folder, historical rows from Download/轻记账单/轻记合并账单.csv are now carried into the new merged CSV before the old one is removed; reads of existing same-name files are bounded; the manual Import & merge action uses a boolean success flag instead of a translated-message prefix, so it works in every language
  - **Auto-record after payment**: the notification listener now honours the master “Recognise after payment” switch; genuine payments of the same amount at different merchants within two minutes are no longer skipped (page / notification / ledger dedupe now compare merchant names, while auto-record vs. official bill still aligns within two minutes); same-page re-render suppression is cut from 10 minutes to 45 seconds (a page dismissed with “Don't record” stays suppressed for 10 minutes separately), so buying the same item twice at the same shop is no longer ignored
  - **Updater & backup**: fixed the parallel downloader truncating the pre-sized file via `FileOutputStream` and clamped Range reads to each segment (parallel wait raised to 240 s for slow networks); cached APK SHA-256 verification moved off the main thread; shared/opened backups now use the same 20 MB limit and are classified on a background thread, with ACTION_SEND_MULTIPLE taking the first file; backup restore validates amount / type / timestamp and skips corrupt rows; widget month key uses Locale.US
  - Installing over an older version keeps all existing data; a pre-update backup is still saved automatically
- **v1.23 fixed duplicates after importing yearly bills + automatic cleanup of existing duplicates**:
  - **Root cause**: when paying, accessibility / notification auto-record already writes a row (its ext ID is `auto-pay-…` / `notify-…`, with a timestamp a few seconds off). Importing the yearly WeChat / Alipay bill later wrote the same payment again: the old dedupe only accepted an identical transaction ID or an exact millisecond timestamp, so neither matched
  - **Unified import dedupe**: an auto-recorded payment and a bill row with the same amount and income/expense type within 2 minutes count as the same transaction; real transaction IDs are normalized per platform (tolerating Excel wrappers, whitespace and merged-CSV `#2` suffixes), so overlapping yearly exports and merged-bill round trips also dedupe. Two rows with two different real transaction IDs are never fuzzy-merged
  - **Existing duplicates cleaned automatically**: on first launch after upgrading to v1.23, LightLedger scans existing records and removes extra auto-record / re-import copies while keeping the original bill row with its real transaction ID; manually entered records are never deleted; failures retry on next launch
  - **Merged bills hardened**: bill consolidation and the ledger now share the same dedupe rules; the auto-record guard window is unified to 2 minutes; upgrading over an older version keeps all data
- **v1.22 bill auto-detection fix + background fallback + merge/parser hardening**:
  - **Always-on detection**: while LightLedger is running it keeps watching Download / Documents and their subfolders (FileObserver + MediaStore downloads index + a light 4-second fallback poll). Bills you download yourself from email, a browser or WeChat are imported automatically once the file settles and moved into your chosen bill folder — no longer only during the 15-minute “Download & import bills” flow. On first launch after upgrading, only files older than 14 days are treated as baseline, and the old modified-time gate is removed so unzipped bills that keep an old timestamp are still detected
  - **Background fallback**: a JobScheduler job scans roughly every 15 minutes, so even if the system clears LightLedger’s process it can be woken to detect new bills; Me → Bill auto import adds a “Background reliability settings” 4-step guide (autostart / no battery restrictions / lock in Recents / keep accessibility on) and a shortcut to this app’s info page. LightLedger never changes system settings itself
  - **Permission / merge fixes**: the bill folder is persisted with both read and write grants, and a red notice asks you to re-authorize when it is read-only; bills in subfolders are moved to the chosen folder’s root; auto-detection merges only the target folder; the old Download/轻记账单/轻记合并账单.csv is cleaned up after a successful merge into the authorised folder; files with the same name and size but different content are no longer deleted by mistake
  - **Parser & stability**: archives with multiple sheets pick the sheet with the most records; encrypted zips and legacy .xls give a clear message; UTF-16 BOM CSV is supported; unzip memory is capped at 40 MB and file-picker/share reads at 15 MB; clipData shares are handled; the swipe-to-delete drag is smoother; update checks add fastly / gcore jsDelivr nodes with cache-busting
  - Same package name, signing key and database schema — installing over an older build keeps every record, category, template, budget and setting; a backup is still saved automatically to Download/轻记备份 before updating
- **v1.21 swipe direction fix**:
  - Home entries now **swipe left** to shift the card left and reveal the red Delete button on the right; nothing is deleted until you tap it (undo still available), and swiping right just closes it
  - Keeps v1.20's scrollable update dialog with pinned bottom buttons, red warning when accessibility is off, and data-safe in-place updates
- **v1.20 update dialog & status fix**:
  - **Update button always reachable**: the new-version dialog now caps its height, trims the header illustration, and makes the middle changelog area scrollable; the bottom “Download & install / Get started” and “Later” actions are pinned outside the scroll area so long release notes can never push them off screen
  - **Clear red warning when accessibility is off**: the payment-recognition status now explicitly says the accessibility service is off and direct you to “Open accessibility settings” below to enable “LightLedger · Download & import bills”, instead of wrongly showing “waiting for accessibility connection” when only notification access is on
  - Keeps every v1.19 fix: screenshots restored, two-step swipe-right Delete, idempotent Undo, WeChat payment detection and automatic pre-update backup
- **v1.19 fixes & hardening**:
  - **Screenshots and screen recording restored**: removed `FLAG_SECURE` and related capture blocks; recents previews work again. The privacy switch now only controls overlay blocking / tap-jacking protection and never blocks screenshots
  - **Swipe left to reveal Delete**: swiping a home-screen row right only reveals the red Delete button on the left; nothing is deleted until you tap that button (undo still available), and tapping elsewhere just closes it
  - **Fixed duplicate bills after repeated Undo**: deletion now finishes before the undo bar appears; restoring reuses the original record id with idempotent insert so repeated taps restore only one row; add-undo is bound to the exact id just written; notification undo deletes atomically and records an undo tombstone so payment pages or notifications cannot re-add the same payment immediately
  - **Fixed WeChat payments not being auto-recorded**: continuous content changes on WeChat’s payment-success screen used to reset the parse timer forever; parsing is now throttled instead of debounced, with event-text and on-device offline OCR fallbacks (only payment / wallet / WebView / mini-program pages, never chat lists; images stay in memory). Newer WeChat success pages that only show a “View bill details” button are recognised too
  - **Update without losing data**: keeps the same package name, signing key and database version with no schema changes; installing directly over the previous version preserves all records, categories, templates, budgets and settings — do not uninstall first
- **v1.18 bill experience upgrades**:
  - **Quick year-month jump**: tap the header “Dec 2026 ▾” to open a month picker with previous / next year; months with a tinted background and entry count contain records, so one tap jumps years back. Swipe left/right still switches months
  - **Alipay download fixed**: opens the official “Issue transaction statement” entry directly, then taps For personal reconciliation → Apply → All transactions → Custom; end = today, start = the same day last year (exactly one year, recalculated each run), stopping at Transaction range so you confirm dates, tap Next and enter email yourself
  - **Real auto-record after payment**: with “Auto-record after payment completes” on, payment-success pages, payment notifications and bill details write straight into the ledger (same payment once within 90 s, undo in the notification) instead of only showing a confirmation card
  - **Detected bills move straight into the chosen folder**: after import the original bill is moved into the authorised bill folder (or Download/轻记账单 if none), leaving no duplicate in the original location. “Import & merge bills” combines duplicate-date bills from Downloads and the chosen folder into one 轻记合并账单.csv deduped by transaction ID or time + amount, writing it into the chosen folder first and deleting old files only after the write succeeds
  - **Five platforms + shop-name-first smart categories**: supports WeChat / Alipay payment bills and Pinduoduo / Taobao / JD order exports (export xlsx / csv on a computer, send to the phone for auto-detection or manual pick). Categories check the shop / merchant name before the goods description; any payment containing school / campus / university / college / canteen is classified as Dining. On upgrade, expenses still in “Other” are re-categorised once
  - **Home-screen widget**: a 4×2 gradient card showing today’s spending, remaining budget and a Tap to add shortcut, following the app language
- **7 languages**: Simplified Chinese, Traditional Chinese, English, 한국어, 日本語, Русский, Français — switch in Me → Language and it applies instantly; UI strings, category & template names, dates/weekdays, update dialogs and changelog are all localised. The choice is stored only in local SharedPreferences; no network, no upload
- **Update checker**: checks GitHub on launch and pops up when a new version is available; downloads the APK in-app, verifies SHA-256, then hands it to the system installer. After installing a new version, the changelog pops up on first launch
- **Privacy & security**: offline by default (network is used only for update checks); no account, no third-party SDK, no cloud backup; overlay blocking and tap-jacking protection (screenshots and screen recording are allowed); sensitive fields encrypted with Android Keystore AES-256-GCM; no app lock

### Download & Updates

- Latest build: [Releases](../../releases/latest)
- Update manifest: [`update.json`](update.json)
- All releases manifest: [`releases.json`](releases.json)
- v1.40 APK: [GitHub Release v1.40](https://github.com/zongwu666/light-ledger/releases/tag/v1.40) (older: [v1.39](https://github.com/zongwu666/light-ledger/releases/tag/v1.39) · [v1.38](https://github.com/zongwu666/light-ledger/releases/tag/v1.38) · [v1.37](https://github.com/zongwu666/light-ledger/releases/tag/v1.37) · [v1.36](https://github.com/zongwu666/light-ledger/releases/tag/v1.36) · [v1.35](https://github.com/zongwu666/light-ledger/releases/tag/v1.35) · [v1.34](https://github.com/zongwu666/light-ledger/releases/tag/v1.34) · [v1.33](https://github.com/zongwu666/light-ledger/releases/tag/v1.33))

> The updater only contacts this repository's `update.json` and Release assets. It never sends account, device identifiers or ledger data, and verifies the downloaded APK's SHA-256 before invoking the system installer.

### Install (using Redmi K70E as an example)

1. Copy `轻记-v1.40-调试版.apk` to the phone and open it in Files, or run `adb install -r 轻记-v1.40-调试版.apk` with USB debugging enabled.
2. Upgrading over an older build with the same signature keeps all ledger data.
3. For the one-tap accessibility toggle and automatic restore after updates, run once: `adb shell pm grant com.zhaoyao.lightledger android.permission.WRITE_SECURE_SETTINGS` (optional; without it the button still opens the system accessibility page).
3. To change the display language: **Me → Appearance & language**, tap a language and it applies immediately; the choice persists across restarts.

### Build

```bash
# Requires JDK 17 and Android SDK Platform 37 (compileSdk 37)
./gradlew assembleDebug
```

The debug build is signed with a local fixed debug keystore (`keystore/` is not committed); use your own signing key for your build.