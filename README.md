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

**轻记（LightLedger）** 是一款面向 Android 8+ 的本地记账应用，**不限定红米 K70E 一款机型**，其他 Android 8 及以上手机同样可以安装使用；只是目前开发阶段只在 **Redmi K70E（澎湃 OS 4）** 上做了实测，其它机型/系统未逐一验证，可能有个别效果差异。不注册账号、不把账本上传云端，数据只保存在你自己的手机里，离线也能完整记账。

### 主要功能

- **快速记账**：极光流光首页、金额滚动、保存撒花 + 金币反馈、自定义分类 / 模板 / 预算
- **3D 立体统计**：3D 等距柱状图（可拖动旋转视角）、3D 立体环形图（点扇区外弹）、3D 金币堆、3D 钱币可视化，支持一键切回 2D
- **日历与每日小票**：月历热力着色、热敏打印小票动效、小票时光机
- **一键导入账单**：导入微信 / 支付宝 / 京东 / 淘宝等导出的账单文件（csv / xlsx / zip）
- **一键下载并导入账单（v1.15）**：无障碍按真实微信 / 支付宝路径逐页导航——微信「我 → 服务 → 钱包 → 账单 → 右上角更多 → 下载账单 → 用于个人对账」，支付宝「我的 → 账单 → 右上角更多 → 开具交易流水证明 → 用于个人对账」；支持独立弹层窗口（底部菜单 / 对话框）、每步校验页面锚点、点不动时自动手势兜底；页面出现身份验证 / 邮箱 / 密码 / 输入框立即停手，支付宝只选中用途卡片、绝不点「申请」。若停在聊天页只按系统返回键回首页；后续邮箱、身份验证、解压由你自己完成，把拿到的 csv / xlsx / zip 放进已授权文件夹，轻记自动发现新文件、解析分类去重并导入。内置演练页同步覆盖独立弹窗、只能手势点的「更多」按钮和用途 / 时间页
- **7 种语言切换**：简体中文 / 繁體中文 / English / 한국어 / 日本語 / Русский / Français，我的 → 语言里一点即切、立即生效；界面文案、分类与模板名、日期星期、更新弹窗与更新历史全部本地化；语言选择只存本机 SharedPreferences，不联网、不上传任何数据
- **更新下载提速**：检测更新并发请求全部更新源取最先响应者；下载前并发测速 GitHub 直连 / jsDelivr / 加速镜像，支持分段时 6 线程并行下载（实测约 5 倍），失败或过慢自动切源
- **检测更新**：启动时自动检查 GitHub 最新版本，发现新版自动弹窗；支持应用内下载 APK 并校验 SHA-256 后交给系统安装器；安装新版后首次打开自动弹出更新说明
- **无障碍开启引导**：侧载安装遇 Android 13+「受限设置」拦截或无障碍开关灰色时，我的页会弹出 5 步开启引导；可在应用信息 → ⋮ → 允许受限设置；开关已开但服务未连接时自动排队等待并给出提示；失败时一键复制诊断信息（不含账本内容）。调用无障碍前会由轻记在前台打开微信 / 支付宝，避开澎湃后台弹出限制
- **隐私与安全**：默认不联网（仅更新时访问本仓库更新源）；无账号、无第三方 SDK；禁云备份；防截屏 / 防录屏 / 防悬浮窗遮挡；敏感字段用 Android Keystore AES-256-GCM 加密；无应用锁，打开即用

### 下载与更新

- 最新版本：见 [Releases](../../releases/latest)
- 更新源（`update.json`）：[`update.json`](update.json)
- v1.15 APK：[`releases/light-ledger-v1.15.apk`](releases/light-ledger-v1.15.apk)

> 自动更新只访问本仓库的 `update.json` 与 Release 资源：不携带账号、设备标识或账本内容；APK 下载完成后先校验 SHA-256，再由系统安装器确认安装。

### 安装（以红米 K70E 为例）

1. 把 `轻记-v1.15-调试版.apk` 传到手机（微信文件传输助手 / 数据线都行），在文件管理里点开安装；或连电脑开 USB 调试后 `adb install -r 轻记-v1.15-调试版.apk`。
2. 已装过旧版本（同一签名）可直接覆盖安装，账本数据不丢。
3. 首次打开会请求通知权限（预算提醒、付款提醒）；遇到「未知来源」提示选「继续安装」。
4. 想让应用显示其他语言：**我的 → 语言**，选择后立即生效，下次启动自动记住。

### 权限说明

| 权限 | 用途 | 是否必需 |
| --- | --- | --- |
| `INTERNET` | 仅访问 GitHub 更新源检查更新、下载 APK | 仅更新时使用 |
| `REQUEST_INSTALL_PACKAGES` | 调起系统安装器安装新版 APK | 仅更新时使用 |
| `POST_NOTIFICATIONS` | 付款后记账提醒通知 | 可选 |
| `HIDE_OVERLAY_WINDOWS` | 防悬浮窗遮挡 / 防点按劫持 | 可选（默认开启） |
| 无障碍服务 | 导航到微信 / 支付宝账单下载页（仅白名单位置；不会输入密码 / 验证码 / 支付） | 完全可选 |
| 通知使用权 | 识别付款成功通知，弹「记一笔 / 不记」 | 完全可选 |

### 从源码构建

```bash
# 需要 JDK 17、Android SDK Platform 37（compileSdk 37）
./gradlew assembleDebug
```

调试包使用仓库外的固定调试签名（`keystore/` 不入库），替换签名后即可自行构建安装。

---

## English

**LightLedger** is a privacy-first, local-first personal finance app for Android 8+. It is **not limited to the Redmi K70E** — any Android 8+ phone can install it; however, it has so far only been tested on a **Redmi K70E (HyperOS 4)**, so other models/ROMs have not been individually verified and minor visual differences are possible. No account, no cloud sync — your ledger stays on your device and works fully offline.

### Highlights

- **Fast entry**: aurora home header, animated amounts, confetti + coins on save, custom categories / templates / budgets
- **3D statistics**: isometric 3D bar charts (drag to rotate), 3D donut chart with pop-out slices, 3D coin stack and 3D money visualisation — switch back to 2D with one tap
- **Calendar & daily receipt**: heat-mapped month view, thermal receipt printing animation, receipt time machine
- **One-tap bill import**: import bills exported from WeChat / Alipay / JD / Taobao (`csv` / `xlsx` / `zip`)
- **One-tap bill download & import (v1.15)**: Accessibility follows the real WeChat / Alipay paths page by page — WeChat: Me → Services → Wallet → Bills → top-right More → Download Bills → For personal reconciliation; Alipay: Me → Bills → top-right More → Issue transaction statement → For personal reconciliation. It reads separate dialog/popup windows, verifies page anchors at every step and falls back to a gesture tap only when a node click does not work; it stops immediately on identity verification / email / password / input fields, and on Alipay it only selects the purpose card and never taps Apply. If it lands on a chat screen it only presses system Back to reach the home tab. Official bill emails, identity verification and unzip passwords are completed by you; drop the downloaded csv / xlsx / zip into the authorised folder and LightLedger auto-detects new files, parses, categorises, dedupes and imports them. The built-in drill also covers the separate dialog menu, a gesture-only More button, and the purpose / date pages
- **7 languages**: Simplified Chinese, Traditional Chinese, English, 한국어, 日本語, Русский, Français — switch in Me → Language and it applies instantly; UI strings, category & template names, dates/weekdays, update dialogs and changelog are all localised. The choice is stored only in local SharedPreferences; no network, no upload
- **Update checker**: checks GitHub on launch and pops up when a new version is available; downloads the APK in-app, verifies SHA-256, then hands it to the system installer. After installing a new version, the changelog pops up on first launch
- **Privacy & security**: offline by default (network is used only for update checks); no account, no third-party SDK, no cloud backup; FLAG_SECURE screenshot / screen-recording protection and overlay blocking; sensitive fields encrypted with Android Keystore AES-256-GCM; no app lock

### Download & Updates

- Latest build: [Releases](../../releases/latest)
- Update manifest: [`update.json`](update.json)
- v1.15 APK: [`releases/light-ledger-v1.15.apk`](releases/light-ledger-v1.15.apk)

> The updater only contacts this repository's `update.json` and Release assets. It never sends account, device identifiers or ledger data, and verifies the downloaded APK's SHA-256 before invoking the system installer.

### Install (using Redmi K70E as an example)

1. Copy `轻记-v1.15-调试版.apk` to the phone and open it in Files, or run `adb install -r 轻记-v1.15-调试版.apk` with USB debugging enabled.
2. Upgrading over an older build with the same signature keeps all ledger data.
3. To change the display language: **Me → Language**, tap a language and it applies immediately; the choice persists across restarts.

### Build

```bash
# Requires JDK 17 and Android SDK Platform 37 (compileSdk 37)
./gradlew assembleDebug
```

The debug build is signed with a local fixed debug keystore (`keystore/` is not committed); use your own signing key for your build.