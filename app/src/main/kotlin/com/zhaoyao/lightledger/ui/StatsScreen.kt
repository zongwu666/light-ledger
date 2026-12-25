package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.monthKeyOf
import com.zhaoyao.lightledger.util.startMillis
import com.zhaoyao.lightledger.util.toLocalDate
import com.zhaoyao.lightledger.util.weekStart
import com.zhaoyao.lightledger.util.weekdayCn
import com.zhaoyao.lightledger.util.endMillis
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** 柱子生长动画：从 0 带一点过冲地弹到目标高度，按序号错峰 */
@Composable
private fun GrowingBar(
    targetHeight: Dp,
    color: Color,
    width: Dp,
    delayMillis: Int,
    corner: Dp = 6.dp,
    modifier: Modifier = Modifier,
) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(targetHeight, color) {
        anim.snapTo(0f)
        if (delayMillis > 0) delay(delayMillis.toLong())
        anim.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow))
    }
    Box(
        modifier
            .width(width)
            .height((targetHeight * anim.value).coerceAtLeast(0.dp))
            .background(color, RoundedCornerShape(corner)),
    )
}

/** 列表行错峰滑入 */
@Composable
private fun StaggeredReveal(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val d = index.coerceAtMost(9) * 45L
        if (d > 0) delay(d)
        anim.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
    }
    Box(
        modifier.graphicsLayer {
            alpha = anim.value
            translationX = (1f - anim.value) * 26.dp.toPx()
        },
    ) { content() }
}

@Composable
fun StatsScreen(records: List<TxRecord>, categories: List<Category>) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    // 3D 立体图表开关（默认开启；可在统计页右上角随时切回 2D 平面图表）
    var use3D by rememberSaveable { mutableStateOf(true) }
    val catMap = remember(categories) { categories.associateBy { it.id } }
    val today = LocalDate.now()
    val haptic = LocalHapticFeedback.current

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 100.dp),
    ) {
        Text(tr("统计"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text(tr("周报")) })
            FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text(tr("月报")) })
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = use3D,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    use3D = !use3D
                },
                label = { Text(if (use3D) tr("🧊 3D 立体") else tr("🧊 2D 平面")) },
            )
        }
        Spacer(Modifier.height(12.dp))
        if (mode == 0) WeeklyReport(records, catMap, today, use3D) else MonthlyReport(records, catMap, today, use3D)
    }
}

@Composable
private fun WeeklyReport(records: List<TxRecord>, catMap: Map<Long, Category>, today: LocalDate, use3D: Boolean) {
    val start = weekStart(today)
    val curStart = start.startMillis()
    val hidden = LocalHideAmounts.current
    val curEnd = start.plusDays(7).startMillis()
    val prevStart = start.minusWeeks(1).startMillis()
    val prevEnd = curStart

    val cur = remember(records, curStart) { records.filter { it.timeMillis in curStart until curEnd } }
    val prev = remember(records, prevStart) { records.filter { it.timeMillis in prevStart until prevEnd } }
    val curExpense = cur.filter { it.type == TYPE_EXPENSE }
    val exp = curExpense.sumOf { it.amountCents }
    val inc = cur.filter { it.type == TYPE_INCOME }.sumOf { it.amountCents }
    val prevExp = prev.filter { it.type == TYPE_EXPENSE }.sumOf { it.amountCents }
    val delta = exp - prevExp
    val pctText = if (prevExp > 0) String.format(Locale.CHINA, "%+.1f%%", delta * 100.0 / prevExp) else "—"

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("本周支出"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AnimatedMoney(exp, MaterialTheme.typography.headlineLarge, MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val deltaColor = when {
                        delta > 0 -> Color(0xFFE53935)
                        delta < 0 -> Color(0xFF2E7D32)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        if (hidden) tr("较上周 ${if (delta >= 0) "+" else "-"}¥••••（$pctText）")
                        else tr("较上周 ${if (delta >= 0) "+" else "-"}${centsToYuan(kotlin.math.abs(delta))}（$pctText）"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = deltaColor,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            // 3D 金币堆（轻微浮动 + 星光闪烁）
            CoinStack3D(Modifier.size(84.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (hidden) tr("本周收入 ¥•••• · 日均支出 ¥••••")
            else tr("本周收入 ${centsToYuan(inc)} · 日均支出 ${centsToYuan(if (exp > 0) exp / 7 else 0)}"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Spacer(Modifier.height(12.dp))
    // 每日柱状图（2D 弹跳生长 / 3D 等距立体柱可切换）
    val dayTotals = remember(curExpense) {
        (0..6).map { off ->
            val d = start.plusDays(off.toLong())
            d to curExpense.filter { it.timeMillis.toLocalDate() == d }.sumOf { it.amountCents }
        }
    }
    val maxDay = max(1L, dayTotals.maxOf { it.second })
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("每天花了多少"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (use3D) {
                Text(
                    tr("3D 立体柱"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (use3D) {
            Text(
                tr("按住左右拖动可旋转视角"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            BarChart3D(
                values = dayTotals.map { it.second },
                labels = dayTotals.map { weekdayCn(it.first).removePrefix(tr("周")) },
                highlightIndex = dayTotals.indexOfFirst { it.first == today },
                height = 230.dp,
            )
        } else {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                dayTotals.forEachIndexed { idx, (date, total) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (total > 0) { if (hidden) "••" else shortYuan(total) } else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(96.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            val h = if (total > 0) (6 + 86 * (total.toFloat() / maxDay.toFloat())).dp else 4.dp
                            GrowingBar(
                                targetHeight = h,
                                color = if (date == today) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.primaryContainer,
                                width = 20.dp,
                                delayMillis = idx * 48,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            weekdayCn(date).removePrefix(tr("周")),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (date == today) FontWeight.Bold else FontWeight.Normal,
                            color = if (date == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    CategoryRankCard(curExpense, catMap, exp, tr("本周分类排行"))

    Spacer(Modifier.height(12.dp))
    TopMerchantCard(curExpense)
}

@Composable
private fun MonthlyReport(records: List<TxRecord>, catMap: Map<Long, Category>, today: LocalDate, use3D: Boolean) {
    val ym = YearMonth.from(today)
    val key = ym.toString()
    val hidden = LocalHideAmounts.current
    val monthRecords = remember(records, key) { records.filter { monthKeyOf(it.timeMillis) == key } }
    val expRecords = monthRecords.filter { it.type == TYPE_EXPENSE }
    val exp = expRecords.sumOf { it.amountCents }
    val inc = monthRecords.filter { it.type == TYPE_INCOME }.sumOf { it.amountCents }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("${ym.monthValue}月支出"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AnimatedMoney(exp, MaterialTheme.typography.headlineLarge, MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("本月 ${expRecords.size} 笔支出"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(4.dp))
            // 3D 金币堆（轻微浮动 + 星光闪烁）
            CoinStack3D(Modifier.size(84.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (hidden) tr("本月收入 ¥•••• · 结余 ¥••••")
            else tr("本月收入 ${centsToYuan(inc)} · 结余 ${centsToYuan(inc - exp)}"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Spacer(Modifier.height(12.dp))
    // 环形图（旋转生长 + 中心金额滚动）
    val slices = remember(expRecords) {
        expRecords.groupBy { it.categoryId }
            .map { (cid, list) -> Triple(catMap[cid], list.sumOf { it.amountCents }, cid) }
            .sortedByDescending { it.second }
    }
    SectionCard {
        Text(tr("分类占比"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(
            tr("点一下环形图的扇区，或点下面的分类，看这一项花了多少"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        if (slices.isEmpty()) {
            Text(tr("本月还没有支出记录"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val total = slices.sumOf { it.second }.coerceAtLeast(1L)
            var selected by remember(slices) { mutableIntStateOf(-1) }
            val haptic = LocalHapticFeedback.current
            // 环形图入场：从 0 边长出边旋转，像轮盘转到位置（切换 2D/3D 时重播）
            val ringAnim = remember { Animatable(0f) }
            LaunchedEffect(slices, use3D) {
                ringAnim.snapTo(0f)
                ringAnim.animateTo(1f, tween(durationMillis = 1150, easing = FastOutSlowInEasing))
            }
            // 3D 模式下的立体厚度：从 0 弹到 1，像压模成型
            val depthAnim = remember { Animatable(1f) }
            LaunchedEffect(use3D, slices) {
                if (use3D) {
                    depthAnim.snapTo(0f)
                    depthAnim.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow))
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(if (use3D) 200.dp else 184.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (use3D) {
                        Donut3D(
                            sweeps = slices.map { it.second.toFloat() / total.toFloat() * 360f },
                            colors = slices.map { categoryColor(it.first) },
                            selected = selected,
                            progress = ringAnim.value,
                            depthFactor = depthAnim.value,
                            onSliceTap = { hit ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selected = if (selected == hit) -1 else hit
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(slices) {
                                    detectTapGestures { off ->
                                        val c = Offset(size.width / 2f, size.height / 2f)
                                        val dx = off.x - c.x
                                        val dy = off.y - c.y
                                        val r = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                                        val outer = minOf(size.width, size.height) / 2f
                                        if (r < outer - 44.dp.toPx() || r > outer) return@detectTapGestures
                                        val angle = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0 + 360.0) % 360.0).toFloat()
                                        var acc = 0f
                                        var hit = -1
                                        slices.forEachIndexed { i, s ->
                                            val sweep = s.second.toFloat() / total.toFloat() * 360f
                                            if (hit == -1 && angle >= acc && angle < acc + sweep) hit = i
                                            acc += sweep
                                        }
                                        if (hit >= 0) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selected = if (selected == hit) -1 else hit
                                        }
                                    }
                                },
                        ) {
                            val strokeBase = 26.dp.toPx()
                            val progress = ringAnim.value
                            rotate(degrees = (1f - progress) * -140f) {
                                var startAngle = -90f
                                slices.forEachIndexed { i, s ->
                                    val sweep = s.second.toFloat() / total.toFloat() * 360f
                                    val isSel = selected == i
                                    val dim = selected >= 0 && !isSel
                                    val strokeW = if (isSel) 38.dp.toPx() else strokeBase
                                    val midRad = Math.toRadians((startAngle + sweep / 2f).toDouble())
                                    val offPx = if (isSel) 8.dp.toPx() else 0f
                                    val cx = size.width / 2f + cos(midRad).toFloat() * offPx
                                    val cy = size.height / 2f + sin(midRad).toFloat() * offPx
                                    val color = categoryColor(s.first).let { if (dim) it.copy(alpha = 0.28f) else it }
                                    drawArc(
                                        color = color,
                                        startAngle = startAngle,
                                        sweepAngle = max(1.5f, (sweep - 1.5f) * progress),
                                        useCenter = false,
                                        topLeft = Offset(cx - (size.width - strokeW) / 2f, cy - (size.height - strokeW) / 2f),
                                        size = Size(size.width - strokeW, size.height - strokeW),
                                        style = Stroke(width = strokeW),
                                    )
                                    startAngle += sweep
                                }
                            }
                        }
                    }
                    val sel = slices.getOrNull(selected)
                    Column(
                        modifier = Modifier.padding(bottom = if (use3D) 17.dp else 0.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (sel != null) {
                            Text(
                                tr("${sel.first?.emoji ?: "📦"} ${tr(sel.first?.name ?: "未分类")}"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            AnimatedMoney(sel.second, MaterialTheme.typography.titleMedium, categoryColor(sel.first), fontWeight = FontWeight.Bold)
                            Text(
                                String.format(Locale.CHINA, tr("%.1f%% · 再点取消"), sel.second * 100.0 / total),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(tr("本月支出"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AnimatedMoney(exp, MaterialTheme.typography.titleLarge, MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                            Text(
                                tr("点扇区看分类明细"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            slices.forEachIndexed { index, (cat, sum, _) ->
                val pct = sum * 100.0 / total
                val isSel = selected == index
                StaggeredReveal(index) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSel) categoryColor(cat).copy(alpha = 0.16f) else Color.Transparent)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selected = if (selected == index) -1 else index
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).background(categoryColor(cat), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr("${cat?.emoji ?: "📦"} ${tr(cat?.name ?: "未分类")}"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            String.format(Locale.CHINA, "%.1f%%", pct),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(56.dp),
                            textAlign = TextAlign.End,
                        )
                        Text(
                            if (LocalHideAmounts.current) "¥••••" else centsToYuan(sum),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(96.dp),
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    // 本月洞察：日均支出、最大一笔、记账天数（借鉴记账猫 / 三秒记账的轻量洞察）
    val daysElapsed = today.dayOfMonth.coerceAtLeast(1)
    val avgPerDay = exp / daysElapsed
    val maxRec = expRecords.maxByOrNull { it.amountCents }
    val activeDays = expRecords.map { it.timeMillis.toLocalDate() }.distinct().size
    SectionCard {
        Text(tr("本月洞察"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InsightTile(Modifier.weight(1f), 0, tr("📅 日均支出"), avgPerDay)
            InsightTile(Modifier.weight(1f), 1, tr("💸 最大一笔"), maxRec?.amountCents ?: 0L)
            Column(Modifier.weight(1f)) {
                StaggeredReveal(2) {
                    Column {
                        Text(tr("✍️ 记账天数"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Text(tr("$activeDays 天"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (maxRec != null) {
            Spacer(Modifier.height(10.dp))
            val mCat = catMap[maxRec.categoryId]
            Text(
                tr("最大一笔：${mCat?.emoji ?: "📦"} ${tr(mCat?.name ?: "未分类")} · ${if (LocalHideAmounts.current) "¥••••" else centsToYuan(maxRec.amountCents)} · ${com.zhaoyao.lightledger.util.formatDateHeader(maxRec.timeMillis.toLocalDate())}"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    // 近 6 个月趋势（柱子弹跳生长）
    val months = remember(ym) { (5 downTo 0).map { ym.minusMonths(it.toLong()) } }
    val monthTotals = remember(records, ym) {
        months.map { m ->
            m to records.filter { it.type == TYPE_EXPENSE && monthKeyOf(it.timeMillis) == m.toString() }.sumOf { it.amountCents }
        }
    }
    val maxMonth = max(1L, monthTotals.maxOf { it.second })
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("近 6 个月支出趋势"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (use3D) {
                Text(
                    tr("3D 立体柱"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (use3D) {
            Text(
                tr("按住左右拖动可旋转视角"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            BarChart3D(
                values = monthTotals.map { it.second },
                labels = monthTotals.map { tr("${it.first.monthValue}月") },
                highlightIndex = monthTotals.indexOfFirst { it.first == ym },
                height = 232.dp,
            )
        } else {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                monthTotals.forEachIndexed { idx, (m, total) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (total > 0) { if (hidden) "••" else shortYuan(total) } else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.BottomCenter) {
                            val h = if (total > 0) (6 + 90 * (total.toFloat() / maxMonth.toFloat())).dp else 4.dp
                            GrowingBar(
                                targetHeight = h,
                                color = if (m == ym) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                                width = 26.dp,
                                delayMillis = idx * 55,
                                corner = 8.dp,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr("${m.monthValue}月"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (m == ym) FontWeight.Bold else FontWeight.Normal,
                            color = if (m == ym) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    CategoryRankCard(expRecords, catMap, exp, tr("本月分类排行"))
}

@Composable
private fun CategoryRankCard(expRecords: List<TxRecord>, catMap: Map<Long, Category>, total: Long, title: String) {
    val rank = remember(expRecords) {
        expRecords.groupBy { it.categoryId }
            .map { (cid, list) -> catMap[cid] to list.sumOf { it.amountCents } }
            .sortedByDescending { it.second }
    }
    val hidden = LocalHideAmounts.current
    SectionCard {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        if (rank.isEmpty()) {
            Text(tr("暂无支出记录"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            rank.forEachIndexed { idx, (cat, sum) ->
                val ratio = if (total > 0) sum.toFloat() / total.toFloat() else 0f
                // 排行进度条：从 0 错峰拉长
                val prog = remember { Animatable(0f) }
                LaunchedEffect(ratio, total) {
                    prog.snapTo(0f)
                    if (idx > 0) delay(idx * 65L)
                    prog.animateTo(ratio, tween(720, easing = FastOutSlowInEasing))
                }
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("${cat?.emoji ?: "📦"} ${tr(cat?.name ?: "未分类")}"),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${(ratio * 100).toInt()}%  ${if (hidden) "¥••••" else centsToYuan(sum)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { prog.value },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = categoryColor(cat),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun InsightTile(modifier: Modifier, index: Int, label: String, cents: Long) {
    Column(modifier) {
        StaggeredReveal(index) {
            Column {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                AnimatedMoney(
                    cents = cents,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    popOnChange = false,
                )
            }
        }
    }
}

@Composable
private fun TopMerchantCard(expRecords: List<TxRecord>) {
    val hidden = LocalHideAmounts.current
    val top = remember(expRecords) {
        expRecords.groupBy { it.merchant.ifBlank { it.note }.ifBlank { tr("未备注") } }
            .mapValues { e -> e.value.sumOf { it.amountCents } }
            .toList()
            .sortedByDescending { it.second }
            .take(3)
    }
    SectionCard {
        Text(tr("常去的商户 / 备注 Top 3"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        if (top.isEmpty()) {
            Text(tr("暂无数据"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            top.forEachIndexed { i, (name, sum) ->
                StaggeredReveal(i) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${i + 1}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(24.dp),
                        )
                        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(if (hidden) "¥••••" else centsToYuan(sum), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}