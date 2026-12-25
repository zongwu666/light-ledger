package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.formatTime
import com.zhaoyao.lightledger.util.toLocalDate
import com.zhaoyao.lightledger.util.weekdayCn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Random
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** 一天的小票数据 */
data class ReceiptDay(
    val date: LocalDate,
    val records: List<TxRecord>,
)

/** 最近 10 天（含今天，按日期倒序）的小票，今天永远排第一张 */
fun buildReceiptDays(records: List<TxRecord>): List<ReceiptDay> {
    val today = LocalDate.now()
    val byDay = records.groupBy { it.timeMillis.toLocalDate() }
    val dates = (byDay.keys + today).distinct().sortedDescending().take(10)
    return dates.map { d -> ReceiptDay(d, (byDay[d] ?: emptyList()).sortedBy { it.timeMillis }) }
}

/** 小票纸边：底边为锯齿撕纸口（借鉴 Thermal / DaySlip 小票卡片） */
private class ReceiptShape(private val toothDp: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val t = with(density) { toothDp.dp.toPx() }.coerceAtLeast(1f)
        val path = Path()
        path.moveTo(0f, 0f)
        path.lineTo(size.width, 0f)
        path.lineTo(size.width, size.height - t)
        var x = size.width
        var down = true
        while (x > 0f) {
            x = max(0f, x - t)
            path.lineTo(x, if (down) size.height else size.height - t)
            down = !down
        }
        path.lineTo(0f, 0f)
        path.close()
        return Outline.Generic(path)
    }
}

@Composable
private fun DashedDivider(color: Color) {
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(
            color = color,
            start = Offset(0f, 0f),
            end = Offset(size.width, 0f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f), 0f),
        )
    }
}

@Composable
private fun Barcode(seed: Int, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val rnd = Random(seed.toLong())
        val unit = 1.2.dp.toPx()
        var x = 0f
        while (x < size.width) {
            val bar = (1 + rnd.nextInt(3)) * unit
            val gap = (1 + rnd.nextInt(2)) * unit
            drawRect(color = color, topLeft = Offset(x, 0f), size = Size(bar, size.height))
            x += bar + gap
        }
    }
}

/** 出纸口 + 正在“打印”的小票：纸从出纸口往下滑出，内容逐行揭开，每行像热敏打印机一样一行行吐出来 */
@Composable
private fun ReceiptPage(day: ReceiptDay, catMap: Map<Long, Category>) {
    val print = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(day.date) {
        print.snapTo(0f)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        launch {
            // 热敏打印“嘀嘀”两小声，失败静默忽略
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 32)
                tg.startTone(ToneGenerator.TONE_PROP_ACK, 60)
                delay(170)
                tg.startTone(ToneGenerator.TONE_PROP_BEEP, 50)
                delay(260)
                tg.release()
            }
        }
        launch {
            // 打印过程中按节拍轻震
            repeat(7) {
                delay(148)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
        print.animateTo(1f, tween(1750, easing = LinearOutSlowInEasing))
    }
    Column(Modifier.fillMaxWidth()) {
        // 出纸口（深色槽 + 打印时左右扫动的暖光）
        Box(
            Modifier
                .fillMaxWidth()
                .height(18.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xFF20242B)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.62f)
                    .height(4.dp)
                    .graphicsLayer {
                        val p = print.value
                        translationX = sin(p * PI.toFloat() * 5f) * 42.dp.toPx() * (1f - p)
                        alpha = 0.30f + 0.70f * (1f - p)
                    }
                    .background(Color(0xFFFFB74D), RoundedCornerShape(50)),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().clipToBounds()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = print.value
                        translationY = -(1f - p) * 58.dp.toPx()
                        alpha = (p * 5f).coerceIn(0f, 1f)
                    }
                    .clip(ReceiptShape(6f))
                    .background(Color(0xFFFCF8EF)),
            ) {
                ReceiptPaperContent(day, catMap, print)
            }
        }
    }
}

@Composable
private fun ReceiptPaperContent(
    day: ReceiptDay,
    catMap: Map<Long, Category>,
    print: Animatable<Float, AnimationVector1D>,
) {
    val ink = Color(0xFF23262B)
    val sub = Color(0xFF6B6F76)
    val accent = Color(0xFFD9480F)
    val mono = FontFamily.Monospace
    // v1.24：小票弹窗沿用首页的「隐藏金额」隐私开关，隐藏状态下不泄露任何具体金额
    val hidden = LocalHideAmounts.current
    val rows = day.records.map { it to catMap[it.categoryId] }
    val exp = day.records.filter { it.type != TYPE_INCOME }.sumOf { it.amountCents }
    val inc = day.records.filter { it.type == TYPE_INCOME }.sumOf { it.amountCents }
    val rowStep = 0.46f / rows.size.coerceAtLeast(1)

    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("轻 记"), fontFamily = mono, fontWeight = FontWeight.Black, fontSize = 23.sp, color = ink)
                Text(tr("LIGHT LEDGER · 每日小票"), fontFamily = mono, fontSize = 9.sp, color = sub, letterSpacing = 1.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    day.date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
                    fontFamily = mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ink,
                )
                Text(weekdayCn(day.date), fontFamily = mono, fontSize = 10.sp, color = sub)
            }
        }
        Spacer(Modifier.height(10.dp))
        DashedDivider(sub.copy(alpha = 0.5f))
        Spacer(Modifier.height(8.dp))

        if (rows.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 30.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("∅", fontFamily = mono, fontSize = 34.sp, color = sub.copy(alpha = 0.5f))
                Spacer(Modifier.height(6.dp))
                Text(tr("今天还没有记账"), fontFamily = mono, fontSize = 13.sp, color = ink, fontWeight = FontWeight.Bold)
                Text(tr("空白小票，等你来记第一笔"), fontFamily = mono, fontSize = 10.sp, color = sub)
            }
        } else {
            rows.forEachIndexed { idx, (rec, cat) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .graphicsLayer {
                            val p = print.value
                            val start = 0.12f + idx * rowStep
                            val a = ((p - start) / 0.14f).coerceIn(0f, 1f)
                            alpha = a
                            translationY = (1f - a) * 10.dp.toPx()
                        },
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(cat?.emoji ?: "📦", fontSize = 16.sp, modifier = Modifier.width(26.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOf(tr(cat?.name ?: "未分类"), rec.merchant, rec.note)
                                .filter { it.isNotBlank() }
                                .distinct()
                                .joinToString(" · "),
                            fontFamily = mono,
                            fontSize = 13.sp,
                            color = ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(formatTime(rec.timeMillis), fontFamily = mono, fontSize = 10.sp, color = sub)
                    }
                    Text(
                        if (hidden) (if (rec.type == TYPE_INCOME) "+¥••••" else "-¥••••")
                        else (if (rec.type == TYPE_INCOME) "+¥" else "-¥") + centsToYuan(rec.amountCents).removePrefix("¥"),
                        fontFamily = mono,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (rec.type == TYPE_INCOME) Color(0xFF2E7D32) else ink,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        DashedDivider(sub.copy(alpha = 0.5f))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("共 ${day.records.size} 笔 · 合计支出"), fontFamily = mono, fontSize = 12.sp, color = sub, modifier = Modifier.weight(1f))
            Text(if (hidden) "¥••••" else centsToYuan(exp), fontFamily = mono, fontSize = 17.sp, fontWeight = FontWeight.Black, color = ink)
        }
        if (inc > 0) {
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("收入合计"), fontFamily = mono, fontSize = 12.sp, color = sub, modifier = Modifier.weight(1f))
                Text(if (hidden) "+¥••••" else "+${centsToYuan(inc)}", fontFamily = mono, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            tr("· 每一笔，都算数 ·"),
            fontFamily = mono,
            fontSize = 11.sp,
            color = accent,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Barcode(seed = day.date.toEpochDay().toInt(), color = ink.copy(alpha = 0.82f))
        Spacer(Modifier.height(4.dp))
        Text(
            "NO.${day.date.format(DateTimeFormatter.ofPattern("yyyyMMdd"))}-${day.records.size}",
            fontFamily = mono,
            fontSize = 9.sp,
            color = sub,
            letterSpacing = 2.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
fun ReceiptDialog(
    days: List<ReceiptDay>,
    initialPage: Int,
    catMap: Map<Long, Category>,
    onDismiss: () -> Unit,
) {
    if (days.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val pageCount = days.size
    val pagerState = rememberPagerState(initialPage = initialPage.coerceIn(0, pageCount - 1)) { pageCount }
    val scheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = scheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 20.dp),
        ) {
            Column(
                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("🧾 每日小票"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text(tr("关闭")) }
                }
                val curDay = days[pagerState.currentPage.coerceIn(0, pageCount - 1)]
                Text(
                    (if (curDay.date == LocalDate.now()) tr("今天") else curDay.date.toString()) +
                        " · " + tr("第 ${pagerState.currentPage + 1} / $pageCount 张") +
                        " · " + tr("左右滑动切换日期"),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth().height(520.dp),
                ) { page ->
                    Box(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        val d = days[page.coerceIn(0, pageCount - 1)]
                        key(d.date) { ReceiptPage(d, catMap) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    days.forEachIndexed { i, _ ->
                        val on = i == pagerState.currentPage
                        Box(
                            Modifier
                                .size(width = if (on) 16.dp else 6.dp, height = 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (on) scheme.primary else scheme.outlineVariant),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("每一笔都算数 · 数据只存在本机"),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 首页上的小票入口卡：一张缩小的小票，点开打印今天的每日小票 */
@Composable
fun ReceiptTeaserCard(
    todayRecords: List<TxRecord>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hidden = LocalHideAmounts.current
    val paper = Color(0xFFFCF8EF)
    val ink = Color(0xFF23262B)
    val sub = Color(0xFF6B6F76)
    val exp = todayRecords.filter { it.type != TYPE_INCOME }.sumOf { it.amountCents }
    val count = todayRecords.size
    val shape = remember { ReceiptShape(5f) }
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(shape)
            .background(paper)
            .bounceClick(scaleDown = 0.97f) { onClick() }
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🧾", fontSize = 24.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(tr("今日小票"), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ink)
            Text(
                if (count == 0) tr("今天还没记账 · 点开打印一张空白小票")
                else tr("今天 $count 笔 · 支出 ${if (hidden) "¥••••" else centsToYuan(exp)}"),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = sub,
            )
        }
        Text(tr("打印 →"), fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD9480F))
    }
}