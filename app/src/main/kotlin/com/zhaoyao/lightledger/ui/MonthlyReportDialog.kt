package com.zhaoyao.lightledger.ui

import android.content.Intent
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.zhaoyao.lightledger.i18n.tr
import com.zhaoyao.lightledger.util.MonthlyReportStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v1.44：全屏奶蛙月报查看器。报告本身是完全离线的单文件 HTML（原版透明立绘 + 720p 3D 狂笑原片 5 段形态 + 原声），
 * 用 WebView 承载：点奶蛙或形态按钮播放对应 3D 片段与原声，连点 5 下有奶豆彩蛋。
 * 禁用文件/内容访问与网络加载，只渲染我们生成的 HTML 字符串。
 */
@Composable
fun MonthlyReportDialog(
    yearMonth: String,
    html: String,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = remember(yearMonth) {
        val parts = yearMonth.split("-")
        if (parts.size == 2) "${parts[0]}年${parts[1].toIntOrNull() ?: parts[1]}月" else yearMonth
    }
    var webView by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { webView?.destroy() }
            webView = null
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "🐸 " + tr("奶蛙月度总结") + " · $label",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            tr("本地生成 · 不联网"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        scope.launch {
                            val msg = withContext(Dispatchers.IO) {
                                runCatching {
                                    val loc = MonthlyReportStore.exportToDownloads(context, yearMonth, html)
                                    tr("已导出到：%s").replace("%s", loc)
                                }.getOrElse {
                                    tr("导出失败：%s").replace("%s", it.message ?: "无法写入文件")
                                }
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    }) { Text(tr("导出")) }
                    TextButton(onClick = {
                        runCatching {
                            val f = MonthlyReportStore.cacheForShare(context, yearMonth, html)
                            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/html"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, tr("分享奶蛙月报")))
                        }.onFailure {
                            Toast.makeText(context, tr("分享失败：%s").replace("%s", it.message ?: "无法分享"), Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(tr("分享")) }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = tr("关闭"))
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(Color.TRANSPARENT)
                            settings.javaScriptEnabled = true
                            // v1.44：允许点击后直接播放内联的原版狂笑声与 720p 3D 视频（页面为本地可信离线 HTML）
                            runCatching { settings.mediaPlaybackRequiresUserGesture = false }
                            settings.domStorageEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            runCatching { settings.blockNetworkLoads = true }
                            settings.builtInZoomControls = false
                            settings.displayZoomControls = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                                @Deprecated("Deprecated in Java")
                                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = true
                            }
                            tag = html.hashCode()
                            loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                            webView = this
                        }
                    },
                    update = { wv ->
                        val newTag = html.hashCode()
                        if (wv.tag != newTag) {
                            wv.tag = newTag
                            wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                        }
                    },
                )
            }
        }
    }
}