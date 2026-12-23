<p align="center">
  <img src="design/app_icon_adaptive_master_1024.png" width="128" alt="LightLedger icon" />
</p>

<h1 align="center">轻记 LightLedger</h1>

<p align="center">
  <b>隐私优先 · 本地记账 · 离线可用</b><br/>
  A privacy-first, local-first personal finance app for Android, built with Kotlin & Jetpack Compose.
</p>

---

## 中文简介

**轻记（LightLedger）** 是一款面向 Android（适配 Redmi K70E / 澎湃 OS 4，Android 8+）的本地记账应用：不注册账号、不把账本上传云端，数据只保存在你自己的手机里，离线也能完整记账。

### 主要功能

- **快速记账**：极光流光首页、金额滚动、保存撒花 + 金币反馈、自定义分类 / 模板 / 预算
- **3D 立体统计**：3D 等距柱状图（可拖动旋转视角）、3D 立体环形图（点扇区外弹）、3D 金币堆、3D 钱币可视化，支持一键切回 2D
- **日历与每日小票**：月历热力着色、热敏打印小票动效、小票时光机
- **一键导入账单**：导入微信 / 支付宝 / 京东 / 淘宝等导出的账单文件（csv / xlsx / zip）
- **自动记账（可选）**：支持通知监听识别付款结果 + 无障碍只读扫描微信 / 支付宝账单（仅点击白名单位置，内置模拟演练页）
- **检测更新**：启动时自动检查 GitHub 最新版本，发现新版自动弹窗；支持应用内下载 APK 并校验 SHA-256 后交给系统安装器；安装新版后首次打开自动弹出更新说明
- **隐私与安全**：默认不联网（仅更新时访问本仓库更新源）；无账号、无第三方 SDK；禁云备份；防截屏 / 防录屏 / 防悬浮窗遮挡；敏感字段用 Android Keystore AES-256-GCM 加密；无应用锁，打开即用

### 下载与更新

- 最新版本：见 [Releases](../../releases/latest)
- 更新源（`update.json`）：[`update.json`](update.json)
- v1.10 APK：[`releases/light-ledger-v1.10.apk`](releases/light-ledger-v1.10.apk)

> 自动更新只访问本仓库的 `update.json` 与 Release 资源：不携带账号、设备标识或账本内容；APK 下载完成后先校验 SHA-256，再由系统安装器确认安装。

### 权限说明

| 权限 | 用途 | 是否必需 |
| --- | --- | --- |
| `INTERNET` | 仅访问 GitHub 更新源检查更新、下载 APK | 仅更新时使用 |
| `REQUEST_INSTALL_PACKAGES` | 调起系统安装器安装新版 APK | 仅更新时使用 |
| `POST_NOTIFICATIONS` | 付款后记账提醒通知 | 可选 |
| `HIDE_OVERLAY_WINDOWS` | 防悬浮窗遮挡 / 防点按劫持 | 可选（默认开启） |
| 无障碍服务 | 只读扫描账单（仅微信 / 支付宝白名单位置） | 完全可选 |
| 通知使用权 | 识别付款成功通知，弹「记一笔 / 不记」 | 完全可选 |

### 从源码构建

```bash
# 需要 JDK 17、Android SDK Platform 37（compileSdk 37）
./gradlew assembleDebug
```

调试包使用仓库外的固定调试签名（`keystore/` 不入库），替换签名后即可自行构建安装。

---

## English

**LightLedger** is a privacy-first, local-first personal finance app for Android (tested on Redmi K70E / HyperOS 4, Android 8+). No account, no cloud sync — your ledger stays on your device and works fully offline.

### Highlights

- **Fast entry**: aurora home header, animated amounts, confetti + coins on save, custom categories / templates / budgets
- **3D statistics**: isometric 3D bar charts (drag to rotate), 3D donut chart with pop-out slices, 3D coin stack and 3D money visualisation — switch back to 2D with one tap
- **Calendar & daily receipt**: heat-mapped month view, thermal receipt printing animation, receipt time machine
- **One-tap bill import**: import bills exported from WeChat / Alipay / JD / Taobao (`csv` / `xlsx` / `zip`)
- **Optional auto bookkeeping**: notification listener for payment results and a read-only AccessibilityService that scans WeChat / Alipay bills (whitelisted taps only, with a built-in mock page for practice)
- **Update checker**: checks GitHub on launch and pops up when a new version is available; downloads the APK in-app, verifies SHA-256, then hands it to the system installer. After installing a new version, the changelog pops up on first launch
- **Privacy & security**: offline by default (network is used only for update checks); no account, no third-party SDK, no cloud backup; FLAG_SECURE screenshot / screen-recording protection and overlay blocking; sensitive fields encrypted with Android Keystore AES-256-GCM; no app lock

### Download & Updates

- Latest build: [Releases](../../releases/latest)
- Update manifest: [`update.json`](update.json)
- v1.10 APK: [`releases/light-ledger-v1.10.apk`](releases/light-ledger-v1.10.apk)

> The updater only contacts this repository's `update.json` and Release assets. It never sends account, device identifiers or ledger data, and verifies the downloaded APK's SHA-256 before invoking the system installer.

### Build

```bash
# Requires JDK 17 and Android SDK Platform 37 (compileSdk 37)
./gradlew assembleDebug
```

The debug build is signed with a local fixed debug keystore (`keystore/` is not committed); use your own signing key for your build.