package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import android.content.Context
import com.zhaoyao.lightledger.LightLedgerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zhaoyao.lightledger.data.Changelog
import com.zhaoyao.lightledger.data.ChangelogEntry
import com.zhaoyao.lightledger.data.RemoteRelease
import com.zhaoyao.lightledger.data.UpdateClient
import com.zhaoyao.lightledger.util.A11ySetup
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 读取当前安装的 versionCode 与 versionName（未开启 BuildConfig，统一走 PackageManager） */
fun installedAppVersion(context: Context): Pair<Int, String> {
    return try {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) {
            pi.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode
        }
        code to (pi.versionName ?: "?")
    } catch (_: Throwable) {
        0 to "?"
    }
}

private sealed interface InstallState {
    data object Idle : InstallState
    data class Downloading(val progress: Float) : InstallState
    data object Installing : InstallState
    data class Message(val text: String, val error: Boolean = false) : InstallState
}

private fun isInstallBusy(state: InstallState): Boolean =
    state is InstallState.Downloading || state is InstallState.Installing

/**
 * 更新提示弹窗：
 * - autoMode=true：启动时自动弹出的「新版本更新提示」（离线 / 刚装完新版）
 * - autoMode=false：在「我的 → 检测更新」里手动查看本次更新 / 发现新版本
 * - 当 remote 的 versionCode 大于本机时，提供「下载并安装」（GitHub 更新源 + 多镜像 + SHA-256 校验）
 */
@Composable
fun UpdatePromptDialog(
    entry: ChangelogEntry,
    previousVersionName: String? = null,
    autoMode: Boolean = true,
    remote: RemoteRelease? = null,
    installedCode: Int = 0,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit = onDismiss,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canDownload = remote != null && remote.versionCode > installedCode
    var installState by remember(entry.versionCode, remote?.versionCode) { mutableStateOf<InstallState>(InstallState.Idle) }

    val enter = remember(entry.versionCode) { Animatable(0f) }
    LaunchedEffect(entry.versionCode) {
        enter.snapTo(0f)
        enter.animateTo(1f, spring(dampingRatio = 0.66f, stiffness = Spring.StiffnessLow))
    }
    val inf = rememberInfiniteTransition(label = "upd_header")
    val shine by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "upd_shine",
    )

    fun startInstall() {
        val r = remote ?: return
        if (isInstallBusy(installState)) return
        scope.launch {
            try {
                // v1.19：安装前自动备份当前账本，万一更新异常也能从「下载/轻记备份」恢复
                val backupHint = try {
                    val json = withContext(Dispatchers.IO) {
                        (context.applicationContext as? LightLedgerApp)?.repository?.exportPreUpdateBackup()
                    }
                    val path = if (json != null) UpdateClient.savePreUpdateBackup(context, json) else null
                    if (path != null) "\n" + tr("已自动备份当前账本：%s").format(path) else ""
                } catch (_: Throwable) {
                    ""
                }
                val cached = withContext(Dispatchers.IO) { UpdateClient.cachedValidApk(context, r) }
                if (cached != null) {
                    installState = InstallState.Installing
                    val ok = UpdateClient.installApk(context, cached)
                    installState = if (ok) {
                        InstallState.Message(tr("已调起系统安装器，请按系统提示完成安装") + backupHint)
                    } else {
                        InstallState.Message(tr("请允许「安装未知应用」后返回，再点一次「下载并安装」"), error = true)
                    }
                    return@launch
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                    UpdateClient.installApk(context, UpdateClient.apkFileFor(context, r))
                    installState = InstallState.Message(tr("已打开「安装未知应用」设置，请允许后返回，再点一次「下载并安装」"), error = true)
                    return@launch
                }
                installState = InstallState.Downloading(0f)
                val file = UpdateClient.downloadApk(context, r) { p ->
                    // v1.32：下载进度回调来自后台线程，切回主线程再写 Compose 状态，避免并发重组异常 / 进度丢失
                    scope.launch(Dispatchers.Main.immediate) {
                        if (installState is InstallState.Downloading) installState = InstallState.Downloading(p)
                    }
                }
                installState = InstallState.Installing
                val ok = UpdateClient.installApk(context, file)
                installState = if (ok) {
                    InstallState.Message(tr("下载完成并通过 SHA-256 校验，已调起系统安装器") + backupHint)
                } else {
                    InstallState.Message(tr("请允许「安装未知应用」后返回，再点一次「下载并安装」"), error = true)
                }
            } catch (t: Throwable) {
                installState = InstallState.Message(tr("更新失败：${t.message ?: tr("网络不可用")}，请稍后重试"), error = true)
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isInstallBusy(installState)) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .heightIn(max = maxHeight)
                    .graphicsLayer {
                        val v = enter.value
                        alpha = v.coerceIn(0f, 1f)
                        scaleX = 0.88f + 0.12f * v
                        scaleY = 0.88f + 0.12f * v
                        translationY = (1f - v) * 46.dp.toPx()
                    },
                shape = RoundedCornerShape(28.dp),
                color = scheme.surface,
                shadowElevation = 14.dp,
                tonalElevation = 1.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // 顶部极光渐变头图（v1.20 略压高度，把空间让给正文和始终可见的更新按钮）
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(136.dp)
                            .background(
                                Brush.linearGradient(
                                    listOf(scheme.primary, scheme.tertiary, scheme.secondary)
                                )
                            )
                    ) {
                        Canvas(Modifier.matchParentSize()) {
                            val w = size.width
                            val h = size.height
                            // 装饰圆环
                            drawCircle(Color.White.copy(alpha = 0.11f), radius = h * 0.62f, center = Offset(w * 0.92f, h * 0.10f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
                            drawCircle(Color.White.copy(alpha = 0.08f), radius = h * 0.42f, center = Offset(w * 0.92f, h * 0.10f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
                            drawCircle(Color.White.copy(alpha = 0.10f), radius = h * 0.30f, center = Offset(w * 0.06f, h * 0.96f))
                            // 流动高光带
                            rotate(18f, pivot = Offset(w / 2f, h / 2f)) {
                                val bandX = -w * 0.35f + shine * w * 1.5f
                                drawRect(
                                    color = Color.White.copy(alpha = 0.13f),
                                    topLeft = Offset(bandX, -h * 0.3f),
                                    size = Size(w * 0.15f, h * 1.8f),
                                )
                            }
                        }
                        Column(
                            Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                        ) {
                            Surface(
                                color = Color.White.copy(alpha = 0.20f),
                                shape = RoundedCornerShape(50),
                            ) {
                                Text(
                                    text = when {
                                        autoMode -> tr("✨ 新版本更新提示")
                                        canDownload -> tr("⬆️ 发现新版本")
                                        else -> tr("📋 本次更新内容")
                                    },
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    "v${entry.versionName}",
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                )
                                if (entry.date.isNotEmpty()) {
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        entry.date,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier.padding(bottom = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    // v1.20：正文区域可滚动，但底部安装按钮固定在滚动区外，永远不会被长更新说明顶出屏幕
                    Column(
                        Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(top = 14.dp, bottom = 10.dp),
                    ) {
                        Text(tr(entry.title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                previousVersionName != null && previousVersionName != entry.versionName ->
                                    tr("已从 v$previousVersionName 升级到 v${entry.versionName}，来看看这次更新了什么：")
                                canDownload -> tr("GitHub 上发布了新版本 v${entry.versionName}，更新内容如下：")
                                autoMode -> tr("已是最新版本 v${entry.versionName}，来看看这次更新了什么：")
                                else -> tr("当前版本 v${entry.versionName}，本次更新的内容如下：")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))

                        val points = entry.points.ifEmpty { listOf(tr("细节优化与问题修复。")) }
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            points.forEachIndexed { idx, text -> UpdatePointRow(index = idx, text = tr(text)) }
                        }

                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (canDownload) {
                                tr("🌐 仅从本仓库更新源 / 加速镜像下载 APK，并校验 SHA-256 后才交给系统安装器；不上传任何账本数据")
                            } else {
                                tr("🔒 更新日志内置在本机，离线也能查看")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }

                    // 固定底栏：更新按钮和「稍后再说」始终可见、可点
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        if (canDownload) {
                            val state = installState
                            if (state is InstallState.Downloading) {
                                LinearProgressIndicator(
                                    progress = { state.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            if (state is InstallState.Message) {
                                Text(
                                    state.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (state.error) scheme.error else scheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            Button(
                                onClick = { startInstall() },
                                enabled = !isInstallBusy(state),
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) {
                                when (state) {
                                    is InstallState.Downloading -> {
                                        CircularProgressIndicator(
                                            Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = scheme.onPrimary,
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(tr("下载中 ${(state.progress * 100).toInt()}%"))
                                    }
                                    is InstallState.Installing -> {
                                        CircularProgressIndicator(
                                            Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = scheme.onPrimary,
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(tr("正在调起系统安装器…"))
                                    }
                                    else -> {
                                        val sizeText = UpdateClient.formatSize(remote?.apkSize ?: 0L)
                                        Text(if (sizeText.isEmpty()) tr("⬇️ 下载并安装 v${entry.versionName}") else tr("⬇️ 下载并安装 v${entry.versionName}（$sizeText）"))
                                    }
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                tr("覆盖安装，不会清除已有账单、分类和设置；请直接安装，不要先卸载旧版。"),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = onDismiss,
                                enabled = !isInstallBusy(state),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(tr("稍后再说")) }
                        } else {
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = onConfirm,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) { Text(if (autoMode) tr("开始使用") else tr("知道了")) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdatePointRow(index: Int, text: String) {
    val anim = remember(index) { Animatable(0f) }
    LaunchedEffect(index) {
        delay(160L + index * 65L)
        anim.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
    }
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.graphicsLayer {
            alpha = anim.value.coerceIn(0f, 1f)
            translationX = (1f - anim.value) * 18.dp.toPx()
        },
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(20.dp)
                .background(scheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "${index + 1}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = scheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(9.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 「我的 → 检测更新」卡片：联网查 GitHub 最新版本 + 本地更新说明 / 更新历史入口 */
@Composable
fun UpdateCheckCard() {
    val context = LocalContext.current
    val (code, name) = remember { installedAppVersion(context) }
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme

    var checking by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var resultError by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf<RemoteRelease?>(null) }
    var showCurrent by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showRemote by remember { mutableStateOf(false) }
    var showVersionPicker by remember { mutableStateOf(false) }

    fun check() {
        if (checking) return
        checking = true
        resultText = null
        resultError = false
        remote = null
        scope.launch {
            val res = UpdateClient.fetchLatest()
            checking = false
            res.onSuccess { r ->
                remote = r
                if (r.versionCode > code) {
                    resultText = tr("🆕 发现新版本 v${r.versionName}（当前 v$name）")
                    resultError = false
                } else {
                    resultText = tr("✅ 已是最新版本 v$name（versionCode $code）")
                    resultError = false
                }
            }.onFailure { t ->
                resultError = true
                resultText = tr("⚠️ 暂时连接不上 GitHub 更新源（${t.message ?: tr("网络不可用")}），可稍后重试；也可以离线查看本次更新")
            }
        }
    }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("检测更新"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(tr("当前版本 v$name（versionCode $code）"), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(3.dp))
                Text(
                    tr("联网检测只访问本仓库更新源 / 加速镜像（${UpdateClient.REPO_OWNER}/${UpdateClient.REPO_NAME}），下载 APK 后先校验 SHA-256 再交给系统安装器；账本数据绝不上传，离线时自动降级为本地提示。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = { check() }, enabled = !checking) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("检测中"))
                } else {
                    Text(tr("🔍 检查更新"))
                }
            }
        }
        if (checking) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        resultText?.let { msg ->
            Spacer(Modifier.height(9.dp))
            Text(
                msg,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (resultError) scheme.error else scheme.primary,
            )
        }
        val r = remote
        if (r != null && r.versionCode > code) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { showRemote = true }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("⬇️ 查看更新并安装 v${r.versionName}"))
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showCurrent = true }) { Text(tr("查看本次更新")) }
            TextButton(onClick = { showHistory = true }) { Text(tr("更新历史（${Changelog.entries.size} 个版本）")) }
        }
        TextButton(onClick = { showVersionPicker = true }, modifier = Modifier.fillMaxWidth()) {
            Text(tr("📦 选择任意版本更新（升级 / 降级 / 重装）"))
        }
    }

    if (showCurrent) {
        UpdatePromptDialog(
            entry = Changelog.currentFor(code) ?: Changelog.latest,
            autoMode = false,
            onDismiss = { showCurrent = false },
        )
    }
    if (showHistory) {
        UpdateHistoryDialog(
            entries = Changelog.entries,
            installedCode = code,
            onDismiss = { showHistory = false },
        )
    }
    if (showRemote) {
        val r = remote
        if (r != null) {
            UpdatePromptDialog(
                entry = r.toEntry(),
                autoMode = false,
                remote = r,
                installedCode = code,
                onDismiss = { showRemote = false },
            )
        }
    }
    if (showVersionPicker) {
        VersionPickerDialog(
            installedCode = code,
            installedName = name,
            onDismiss = { showVersionPicker = false },
        )
    }
}

/** 更新历史弹窗：列出内置的所有版本更新说明 */
@Composable
fun UpdateHistoryDialog(
    entries: List<ChangelogEntry>,
    installedCode: Int,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
                shape = RoundedCornerShape(26.dp),
                color = scheme.surface,
                shadowElevation = 12.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("更新历史"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                tr("从 v1.0 到 v${Changelog.latest.versionName} 的每一步"),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onDismiss) { Text(tr("关闭")) }
                    }
                    Spacer(Modifier.height(4.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 600.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        entries.forEachIndexed { idx, e ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        color = scheme.primaryContainer,
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            "v${e.versionName}",
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = scheme.onPrimaryContainer,
                                        )
                                    }
                                    if (e.versionCode == installedCode) {
                                        Spacer(Modifier.width(6.dp))
                                        Surface(
                                            color = scheme.tertiaryContainer,
                                            shape = RoundedCornerShape(50),
                                        ) {
                                            Text(
                                                tr("当前版本"),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onTertiaryContainer,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(e.date, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(tr(e.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                e.points.forEach { p ->
                                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                                        Text("· ", style = MaterialTheme.typography.bodySmall, color = scheme.primary, fontWeight = FontWeight.Bold)
                                        Text(tr(p), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                            if (idx != entries.lastIndex) {
                                HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.55f))
                            }
                        }
                    }
                }
            }
        }
    }
}
/** v1.35：任意版本选择器——列出 GitHub 上全部已发布版本，可升级 / 重装 / 降级 */
@Composable
fun VersionPickerDialog(
    installedCode: Int,
    installedName: String,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var releases by remember { mutableStateOf<List<RemoteRelease>>(emptyList()) }
    var selected by remember { mutableStateOf<RemoteRelease?>(null) }

    fun load() {
        if (loading && releases.isNotEmpty()) return
        loading = true
        error = null
        scope.launch {
            UpdateClient.fetchReleases()
                .onSuccess { list ->
                    releases = list
                    loading = false
                }
                .onFailure { t ->
                    loading = false
                    error = t.message ?: tr("网络不可用")
                }
        }
    }

    LaunchedEffect(Unit) { load() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp),
                shape = RoundedCornerShape(26.dp),
                color = scheme.surface,
                shadowElevation = 12.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("选择版本更新"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                tr("当前 v$installedName（versionCode $installedCode）· 可选升级 / 重装 / 降级"),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onDismiss) { Text(tr("关闭")) }
                    }
                    Spacer(Modifier.height(8.dp))
                    when {
                        loading && releases.isEmpty() -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(tr("正在读取全部版本列表…"), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        releases.isEmpty() -> {
                            Text(
                                tr("暂时读取不到版本列表：") + (error ?: tr("网络不可用")),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.error,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { load() }, modifier = Modifier.fillMaxWidth()) { Text(tr("重试")) }
                        }
                        else -> {
                            Text(
                                tr("下面列出 GitHub 上全部已发布版本。新版可直接覆盖安装并保留全部数据；旧版需要先自动备份 → 卸载当前版本 → 安装旧版 → 从备份恢复（系统限制，无法直接降级）。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 520.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                releases.forEachIndexed { idx, r ->
                                    val isCurrent = r.versionCode == installedCode
                                    val isNewer = r.versionCode > installedCode
                                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Surface(color = scheme.primaryContainer, shape = RoundedCornerShape(50)) {
                                                Text(
                                                    "v${r.versionName}",
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = scheme.onPrimaryContainer,
                                                )
                                            }
                                            if (isCurrent) {
                                                Spacer(Modifier.width(6.dp))
                                                Surface(color = scheme.tertiaryContainer, shape = RoundedCornerShape(50)) {
                                                    Text(
                                                        tr("当前版本"),
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = scheme.onTertiaryContainer,
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(r.date.ifBlank { "—" }, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                            Spacer(Modifier.weight(1f))
                                            if (r.apkSize > 0) {
                                                Text(UpdateClient.formatSize(r.apkSize), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(tr(r.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.height(6.dp))
                                        Button(
                                            onClick = { selected = r },
                                            enabled = r.apkUrl.isNotBlank(),
                                            modifier = Modifier.fillMaxWidth().height(42.dp),
                                        ) {
                                            Text(
                                                when {
                                                    isCurrent -> tr("重新安装 v${r.versionName}")
                                                    isNewer -> tr("升级到 v${r.versionName}")
                                                    else -> tr("选择 v${r.versionName}（旧版降级）")
                                                }
                                            )
                                        }
                                    }
                                    if (idx != releases.lastIndex) {
                                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.55f))
                                    }
                                }
                            }
                            if (loading) {
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(tr("正在刷新完整列表…"), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val sel = selected
    if (sel != null) {
        VersionInstallDialog(
            release = sel,
            installedCode = installedCode,
            installedName = installedName,
            onBack = { selected = null },
            onDismiss = onDismiss,
        )
    }
}

/** v1.35：单个版本的安装 / 旧版降级引导弹窗 */
@Composable
private fun VersionInstallDialog(
    release: RemoteRelease,
    installedCode: Int,
    installedName: String,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDowngrade = release.versionCode < installedCode
    var busy by remember(release.versionCode) { mutableStateOf(false) }
    var progress by remember(release.versionCode) { mutableStateOf<Float?>(null) }
    var message by remember(release.versionCode) { mutableStateOf<String?>(null) }
    var isError by remember(release.versionCode) { mutableStateOf(false) }
    var backupPath by remember(release.versionCode) { mutableStateOf<String?>(null) }
    var apkPublicPath by remember(release.versionCode) { mutableStateOf<String?>(null) }
    var downgradeReady by remember(release.versionCode) { mutableStateOf(false) }

    fun startUpgradeOrReinstall() {
        if (busy) return
        busy = true
        progress = null
        message = null
        isError = false
        scope.launch {
            var backupHint = ""
            try {
                // 安装前自动备份当前账本到公共下载目录
                val backupPathSaved = try {
                    val json = withContext(Dispatchers.IO) {
                        (context.applicationContext as? LightLedgerApp)?.repository?.exportPreUpdateBackup()
                    }
                    if (json != null) UpdateClient.savePreUpdateBackup(context, json) else null
                } catch (_: Throwable) {
                    null
                }
                if (!backupPathSaved.isNullOrBlank()) {
                    backupHint = "\n" + tr("已自动备份当前账本：%s").format(backupPathSaved)
                }
                val cached = withContext(Dispatchers.IO) { UpdateClient.cachedValidApk(context, release) }
                if (cached != null) {
                    val ok = UpdateClient.installApk(context, cached)
                    message = if (ok) {
                        tr("已调起系统安装器，请按系统提示完成覆盖安装") + backupHint
                    } else {
                        tr("请允许「安装未知应用」后返回，再点一次安装")
                    }
                    isError = !ok
                    return@launch
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                    UpdateClient.installApk(context, UpdateClient.apkFileFor(context, release))
                    message = tr("已打开「安装未知应用」设置，请允许后返回，再点一次安装")
                    isError = true
                    return@launch
                }
                progress = 0f
                val file = UpdateClient.downloadApk(context, release) { p ->
                    scope.launch(Dispatchers.Main.immediate) {
                        if (busy) progress = p
                    }
                }
                progress = null
                withContext(Dispatchers.IO) {
                    UpdateClient.copyApkToPublicDownloads(context, file, release.versionName)
                }
                val ok = UpdateClient.installApk(context, file)
                message = if (ok) {
                    tr("下载完成并通过校验，已调起系统安装器") + backupHint
                } else {
                    tr("请允许「安装未知应用」后返回，再点一次安装")
                }
                isError = !ok
            } catch (t: Throwable) {
                progress = null
                isError = true
                message = tr("更新失败：${t.message ?: tr("网络不可用")}，请稍后重试")
            } finally {
                busy = false
            }
        }
    }

    fun prepareDowngrade() {
        if (busy) return
        busy = true
        progress = null
        message = null
        isError = false
        scope.launch {
            try {
                // 第一步：备份当前账本到公共下载目录（没有备份绝不继续）
                val json = withContext(Dispatchers.IO) {
                    (context.applicationContext as? LightLedgerApp)?.repository?.exportPreUpdateBackup()
                } ?: throw IllegalStateException(tr("无法导出当前账本备份"))
                val savedBackup = UpdateClient.savePreUpdateBackup(context, json)
                    ?: throw IllegalStateException(tr("无法把备份写入下载目录"))
                backupPath = savedBackup
                // 第二步：下载并校验旧版 APK，再另存到公共下载目录（卸载后仍能找到）
                val cached = withContext(Dispatchers.IO) { UpdateClient.cachedValidApk(context, release) }
                val file = cached ?: run {
                    progress = 0f
                    val downloaded = UpdateClient.downloadApk(context, release) { p ->
                        scope.launch(Dispatchers.Main.immediate) {
                            if (busy) progress = p
                        }
                    }
                    progress = null
                    downloaded
                }
                val verifyErr = withContext(Dispatchers.IO) {
                    UpdateClient.verifyApkForInstall(context, file, release.versionCode)
                }
                if (verifyErr != null) throw IllegalStateException(verifyErr)
                val pub = UpdateClient.copyApkToPublicDownloads(context, file, release.versionName)
                    ?: throw IllegalStateException(tr("无法把旧版安装包另存到下载目录"))
                apkPublicPath = pub
                downgradeReady = true
                message = tr("备份和旧版安装包都已准备好。接下来按顺序：① 点「卸载当前版本」并在系统弹窗确认；② 卸载后点「打开下载目录」安装旧版；③ 装好旧版后打开轻记，到「我的 → 导出与备份 → 从备份恢复」选择刚保存的备份文件。")
                isError = false
            } catch (t: Throwable) {
                progress = null
                isError = true
                message = tr("准备旧版失败：${t.message ?: tr("网络不可用")}（尚未卸载当前版本，数据不受影响）")
            } finally {
                busy = false
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
                shape = RoundedCornerShape(26.dp),
                color = scheme.surface,
                shadowElevation = 12.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "v${release.versionName} · " + when {
                                    release.versionCode > installedCode -> tr("升级")
                                    release.versionCode == installedCode -> tr("重新安装")
                                    else -> tr("旧版降级")
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                release.date.ifBlank { "—" } + (if (release.apkSize > 0) " · " + UpdateClient.formatSize(release.apkSize) else ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onBack, enabled = !busy) { Text(tr("返回")) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    ) {
                        Text(tr(release.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                release.versionCode > installedCode -> tr("当前 v$installedName → 升级到 v${release.versionName}。覆盖安装不会清除已有账单、分类和设置。")
                                release.versionCode == installedCode -> tr("重新下载并安装当前版本 v$installedName，覆盖安装不会清除已有数据。")
                                else -> tr("当前 v$installedName → 降级到 v${release.versionName}。Android 不允许直接降级覆盖，必须「备份 → 卸载 → 安装旧版 → 从备份恢复」。轻记会先自动备份当前账本并把旧版安装包保存到「下载/轻记更新」。")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        if (isDowngrade && release.versionCode < 17) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                tr("⚠️ 这个旧版本早于 v1.17，还没有内置「从备份恢复」功能：卸载后旧版无法在 App 内恢复账本（备份 JSON 仍在「下载/轻记备份」里，可先升级回新版再恢复）。强烈建议只降到 v1.17 及以上。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.error,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (release.points.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            release.points.forEach { p ->
                                Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                                    Text("· ", style = MaterialTheme.typography.bodySmall, color = scheme.primary, fontWeight = FontWeight.Bold)
                                    Text(tr(p), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                        if (downgradeReady) {
                            Spacer(Modifier.height(8.dp))
                            Surface(color = scheme.primaryContainer.copy(alpha = 0.55f), shape = RoundedCornerShape(12.dp)) {
                                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(tr("已保存到本机："), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    backupPath?.let { Text("· " + tr("账本备份：%s").format(it), style = MaterialTheme.typography.bodySmall) }
                                    apkPublicPath?.let { Text("· " + tr("旧版安装包：%s").format(it), style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    }
                    if (progress != null) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr("下载中 ${((progress ?: 0f) * 100).toInt()}%"),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    message?.let { msg ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) scheme.error else scheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (isDowngrade) {
                        if (!downgradeReady) {
                            Button(
                                onClick = { prepareDowngrade() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                                    Spacer(Modifier.width(8.dp))
                                    Text(tr("正在备份并下载旧版…"))
                                } else {
                                    Text(tr("① 自动备份并下载 v${release.versionName} 安装包"))
                                }
                            }
                        } else {
                            Button(
                                onClick = { A11ySetup.uninstallSelf(context) },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = scheme.error,
                                    contentColor = scheme.onError,
                                ),
                            ) { Text(tr("② 卸载当前版本（确认已看到上方备份路径）")) }
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { A11ySetup.openDownloads(context) },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(tr("③ 打开下载目录安装 v${release.versionName}")) }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                tr("安装完旧版后首次打开轻记：我的 → 导出与备份 → 从备份恢复，选择上面「账本备份」文件即可恢复全部流水。"),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Button(
                            onClick = { startUpgradeOrReinstall() },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                        ) {
                            when {
                                busy -> {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (progress != null) tr("下载中 ${((progress ?: 0f) * 100).toInt()}%") else tr("正在准备…"))
                                }
                                release.versionCode > installedCode -> Text(tr("⬇️ 下载并安装 v${release.versionName}"))
                                else -> Text(tr("⬇️ 重新安装 v${release.versionName}"))
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            tr("安装前自动备份账本；覆盖安装不会清除已有账单、分类和设置。"),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(tr("关闭"))
                    }
                }
            }
        }
    }
}
