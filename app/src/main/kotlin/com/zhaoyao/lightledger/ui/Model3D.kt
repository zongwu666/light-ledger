package com.zhaoyao.lightledger.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// ---------------------------------------------------------------------------
// 3D 视觉组件：全部用 Compose Canvas 手绘（不引入额外依赖，也不会上传任何数据）
// ---------------------------------------------------------------------------

private fun easeOutBack(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    val c1 = 1.70158f
    val c3 = c1 + 1f
    return 1f + c3 * (t - 1f).pow(3) + c1 * (t - 1f).pow(2)
}

/**
 * 3D 等距柱状图：立体方柱 + 等距底座 + 柔和投影。
 * 入场时柱子从底座错峰弹出；静止时有极轻微的呼吸摆动；按住左右拖动可以旋转观察视角。
 */
@Composable
fun BarChart3D(
    values: List<Long>,
    labels: List<String>,
    highlightIndex: Int,
    modifier: Modifier = Modifier,
    height: Dp = 224.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val grow = remember { Animatable(0f) }
    LaunchedEffect(values) {
        grow.snapTo(0f)
        grow.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessVeryLow))
    }
    val infinite = rememberInfiniteTransition(label = "bar3d")
    val sway by infinite.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(4600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "barSway",
    )
    var dragYaw by remember { mutableFloatStateOf(0f) }
    val maxValue = max(1L, values.maxOrNull() ?: 1L)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { _, dragAmount ->
                    dragYaw = (dragYaw + dragAmount * 0.18f).coerceIn(-16f, 16f)
                }
            },
    ) {
        val n = values.size
        if (n == 0) return@Canvas
        val w = size.width
        val h = size.height
        val yaw = Math.toRadians((33f + sway + dragYaw).toDouble())
        val ky = 0.52f
        // 等距投影的两个水平基向量：ex 指向右前，ez 指向左前
        val ex = Offset(cos(yaw).toFloat(), sin(yaw).toFloat() * ky)
        val ez = Offset(-sin(yaw).toFloat() * 0.78f, cos(yaw).toFloat() * ky * 0.78f)

        val padX = 12.dp.toPx()
        val labelZone = 28.dp.toPx()
        val step = min((w - padX * 2) / (n + 0.75f), 66.dp.toPx())
        val a = step * 0.30f
        val b = step * 0.34f
        // 留出顶部空间给数值标签：旋转视角时左侧柱子会抬高，不能顶出画布
        val maxBarH = h * 0.42f
        val halfSpan = step * (n - 1) / 2f
        val dipY = ex.y * a + ez.y * b
        val g0 = Offset(w / 2f, h - labelZone - (halfSpan * ex.y + dipY) - 2.dp.toPx())

        // 等距底座
        val hx = halfSpan + step * 0.62f
        val hz = b + step * 0.52f
        val floorPts = listOf(
            g0 + ex * hx + ez * hz,
            g0 + ex * hx - ez * hz,
            g0 - ex * hx - ez * hz,
            g0 - ex * hx + ez * hz,
        )
        val floorPath = Path().apply {
            moveTo(floorPts[0].x, floorPts[0].y)
            for (k in 1..3) lineTo(floorPts[k].x, floorPts[k].y)
            close()
        }
        drawPath(
            path = floorPath,
            brush = Brush.linearGradient(
                colors = listOf(scheme.surfaceVariant.copy(alpha = 0.46f), scheme.surfaceVariant.copy(alpha = 0.10f)),
                start = floorPts[2],
                end = floorPts[0],
            ),
        )
        val gridColor = scheme.onSurface.copy(alpha = 0.055f)
        for (k in 0..4) {
            val t = k / 4f
            val from = g0 + ex * (-hx + 2 * hx * t) + ez * hz
            val to = g0 + ex * (-hx + 2 * hx * t) - ez * hz
            drawLine(gridColor, from, to, strokeWidth = 1.dp.toPx())
        }
        for (k in 0..2) {
            val t = k / 2f
            val from = g0 - ex * hx + ez * (-hz + 2 * hz * t)
            val to = g0 + ex * hx + ez * (-hz + 2 * hz * t)
            drawLine(gridColor, from, to, strokeWidth = 1.dp.toPx())
        }
        drawPath(floorPath, color = scheme.onSurface.copy(alpha = 0.075f), style = Stroke(width = 1.dp.toPx()))

        // 柔和投影（先全部画完，免得盖住已经画好的柱子；空档不投影，保持底座干净）
        for (i in 0 until n) {
            if (values[i] <= 0) continue
            val xi = (i - (n - 1) / 2f) * step
            val g = g0 + ex * xi
            val shadowC = g + Offset(0f, 3.dp.toPx())
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.20f), Color.Black.copy(alpha = 0.06f), Color.Transparent),
                    center = shadowC,
                    radius = step * 0.62f,
                ),
                topLeft = Offset(shadowC.x - step * 0.62f, shadowC.y - step * 0.28f),
                size = Size(step * 1.24f, step * 0.56f),
            )
        }

        // 逐根绘制（左后 → 右前，保证遮挡顺序）
        for (i in 0 until n) {
            val xi = (i - (n - 1) / 2f) * step
            val g = g0 + ex * xi
            val c1 = g + ex * a + ez * b // 前
            val c2 = g + ex * a - ez * b // 右
            val c3 = g - ex * a - ez * b // 后
            val c4 = g - ex * a + ez * b // 左
            val isHi = i == highlightIndex
            val raw = ((grow.value * 1.38f) - i * 0.055f).coerceIn(0f, 1f)
            val t = easeOutBack(raw)
            val value = values[i]
            val base = if (isHi) scheme.primary else lerp(scheme.primary, scheme.primaryContainer, 0.64f)
            val hBase = if (value <= 0) 0f else (value.toFloat() / maxValue) * maxBarH
            val bh = if (value <= 0) 0f else max(5.dp.toPx(), hBase * t)

            if (value <= 0) {
                // 空档：在底座上留一块淡淡的地砖
                val tile = Path().apply {
                    moveTo(c1.x, c1.y); lineTo(c2.x, c2.y); lineTo(c3.x, c3.y); lineTo(c4.x, c4.y); close()
                }
                drawPath(tile, color = scheme.onSurface.copy(alpha = 0.055f))
                drawPath(tile, color = scheme.onSurface.copy(alpha = 0.10f), style = Stroke(width = 1.dp.toPx()))
            } else {
                val up = Offset(0f, bh)
                val t1 = c1 - up
                val t2 = c2 - up
                val t3 = c3 - up
                val t4 = c4 - up

                // 左侧面（受光稍亮）
                val leftPath = Path().apply {
                    moveTo(c4.x, c4.y); lineTo(c1.x, c1.y); lineTo(t1.x, t1.y); lineTo(t4.x, t4.y); close()
                }
                drawPath(
                    path = leftPath,
                    brush = Brush.linearGradient(
                        colors = listOf(lerp(base, Color.White, 0.16f), lerp(base, Color.Black, 0.18f)),
                        start = Offset(c1.x, t1.y),
                        end = Offset(c1.x, c1.y),
                    ),
                )
                // 右侧面（背光稍暗）
                val rightPath = Path().apply {
                    moveTo(c1.x, c1.y); lineTo(c2.x, c2.y); lineTo(t2.x, t2.y); lineTo(t1.x, t1.y); close()
                }
                drawPath(
                    path = rightPath,
                    brush = Brush.linearGradient(
                        colors = listOf(lerp(base, Color.Black, 0.06f), lerp(base, Color.Black, 0.28f)),
                        start = Offset(c1.x, t1.y),
                        end = Offset(c1.x, c1.y),
                    ),
                )

                // 顶面
                val topPath = Path().apply {
                    moveTo(t1.x, t1.y); lineTo(t2.x, t2.y); lineTo(t3.x, t3.y); lineTo(t4.x, t4.y); close()
                }
                drawPath(
                    path = topPath,
                    brush = Brush.linearGradient(
                        colors = listOf(lerp(base, Color.White, 0.58f), lerp(base, Color.White, 0.22f)),
                        start = t3,
                        end = t1,
                    ),
                )
                drawPath(topPath, color = Color.White.copy(alpha = 0.42f), style = Stroke(width = 1.dp.toPx()))
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = t1,
                    end = c1,
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // 柱顶数值
            if (value > 0 && raw > 0.35f) {
                val topAnchor = Offset(
                    (g.x + 0f),
                    min(c3.y, c1.y) - bh - 4.dp.toPx(),
                )
                val valueLayout = measurer.measure(
                    AnnotatedString(shortYuan(value)),
                    style = TextStyle(
                        color = if (isHi) scheme.primary else scheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontWeight = if (isHi) FontWeight.Bold else FontWeight.Medium,
                    ),
                )
                drawText(
                    textLayoutResult = valueLayout,
                    topLeft = Offset(topAnchor.x - valueLayout.size.width / 2f, topAnchor.y - valueLayout.size.height),
                )
            }

            // 底部横轴标签
            val labelLayout = measurer.measure(
                AnnotatedString(labels.getOrElse(i) { "" }),
                style = TextStyle(
                    color = if (isHi) scheme.primary else scheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = if (isHi) FontWeight.Bold else FontWeight.Normal,
                ),
            )
            drawText(
                textLayoutResult = labelLayout,
                topLeft = Offset(g.x - labelLayout.size.width / 2f + (ex.x * a + ez.x * b) * 0.35f, c1.y + 6.dp.toPx()),
            )
        }
    }
}

/**
 * 3D 立体环形图（甜甜圈）：顶面 + 向下挤出的侧壁 + 落地阴影。
 * 选中的扇区会沿半径方向弹出并微微抬高；progress 控制旋转生长，depthFactor 控制立体厚度（用于切换动画）。
 */
@Composable
fun Donut3D(
    sweeps: List<Float>,
    colors: List<Color>,
    selected: Int,
    progress: Float,
    depthFactor: Float,
    onSliceTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnTap by rememberUpdatedState(onSliceTap)
    Canvas(
        modifier
            .pointerInput(sweeps) {
                detectTapGestures { off ->
                    val cx = size.width / 2f
                    val cy = (size.height - 17.dp.toPx()) / 2f
                    val dx = off.x - cx
                    val dy = off.y - cy
                    val r = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    val strokeW = 24.dp.toPx()
                    val ringR = min(size.width.toFloat(), size.height.toFloat() - 17.dp.toPx()) / 2f - 7.dp.toPx() - 2.dp.toPx() - strokeW / 2f
                    if (r < ringR - strokeW / 2f - 14.dp.toPx() || r > ringR + strokeW / 2f + 14.dp.toPx()) return@detectTapGestures
                    val angle = ((Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())) + 90.0 + 360.0) % 360.0).toFloat()
                    var acc = 0f
                    var hit = -1
                    sweeps.forEachIndexed { i, sweep ->
                        if (hit == -1 && angle >= acc && angle < acc + sweep) hit = i
                        acc += sweep
                    }
                    if (hit >= 0) currentOnTap(hit)
                }
            },
    ) {
        val maxDepth = 17.dp.toPx()
        val cx = size.width / 2f
        val cy = (size.height - maxDepth) / 2f
        val popMax = 7.dp.toPx()
        val strokeW = 24.dp.toPx()
        val ringR = min(size.width, size.height - maxDepth) / 2f - popMax - 2.dp.toPx() - strokeW / 2f
        val outerR = ringR + strokeW / 2f
        val depthPx = maxDepth * depthFactor

        // 落地阴影
        val shadowCy = cy + depthPx + 6.dp.toPx()
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color.Black.copy(alpha = 0.22f), Color.Black.copy(alpha = 0.08f), Color.Transparent),
                center = Offset(cx, shadowCy),
                radius = outerR * 1.25f,
            ),
            topLeft = Offset(cx - outerR * 1.12f, shadowCy - outerR * 0.60f),
            size = Size(outerR * 2.24f, outerR * 1.20f),
        )

        val pivot = Offset(cx, cy)
        rotate(degrees = (1f - progress) * -140f, pivot = pivot) {
            // 侧壁：把同一批圆弧向下叠 12 层，越往下越暗
            if (depthPx > 0.5f) {
                val layers = 12
                for (k in layers downTo 1) {
                    val dy = depthPx * k / layers
                    val dark = 0.24f + 0.24f * (k.toFloat() / layers)
                    var angle = -90f
                    sweeps.forEachIndexed { i, sweep ->
                        val isSel = selected == i
                        val dim = selected >= 0 && !isSel
                        val off = if (isSel) popMax else 0f
                        val midRad = Math.toRadians((angle + sweep / 2f).toDouble())
                        val ccx = cx + cos(midRad).toFloat() * off
                        val ccy = cy + dy + sin(midRad).toFloat() * off
                        val c = colors.getOrElse(i) { Color.Gray }
                        val col = lerp(c, Color.Black, dark).let { if (dim) it.copy(alpha = 0.35f) else it }
                        drawArc(
                            color = col,
                            startAngle = angle,
                            sweepAngle = max(2f, (sweep - 1.2f) * progress),
                            useCenter = false,
                            topLeft = Offset(ccx - ringR, ccy - ringR),
                            size = Size(ringR * 2f, ringR * 2f),
                            style = Stroke(width = strokeW),
                        )
                        angle += sweep
                    }
                }
            }

            // 顶面 + 内圈高光 + 外沿暗线
            var angle = -90f
            sweeps.forEachIndexed { i, sweep ->
                val isSel = selected == i
                val dim = selected >= 0 && !isSel
                val off = if (isSel) popMax else 0f
                val lift = if (isSel) 2.dp.toPx() else 0f
                val midRad = Math.toRadians((angle + sweep / 2f).toDouble())
                val ccx = cx + cos(midRad).toFloat() * off
                val ccy = cy + sin(midRad).toFloat() * off - lift
                val c = colors.getOrElse(i) { Color.Gray }
                val sw = max(2f, (sweep - 1.2f) * progress)
                val topCol = lerp(c, Color.White, 0.10f).let { if (dim) it.copy(alpha = 0.32f) else it }
                drawArc(
                    color = topCol,
                    startAngle = angle,
                    sweepAngle = sw,
                    useCenter = false,
                    topLeft = Offset(ccx - ringR, ccy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = strokeW),
                )
                val hiR = ringR - strokeW * 0.30f
                drawArc(
                    color = Color.White.copy(alpha = if (dim) 0.10f else if (isSel) 0.55f else 0.32f),
                    startAngle = angle + 2f,
                    sweepAngle = max(1f, sw - 4f),
                    useCenter = false,
                    topLeft = Offset(ccx - hiR, ccy - hiR),
                    size = Size(hiR * 2f, hiR * 2f),
                    style = Stroke(width = strokeW * 0.20f),
                )
                val edgeR = ringR + strokeW * 0.42f
                drawArc(
                    color = lerp(c, Color.Black, 0.22f).copy(alpha = if (dim) 0.10f else 0.35f),
                    startAngle = angle + 1f,
                    sweepAngle = max(1f, sw - 2f),
                    useCenter = false,
                    topLeft = Offset(ccx - edgeR, ccy - edgeR),
                    size = Size(edgeR * 2f, edgeR * 2f),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                angle += sweep
            }
        }
    }
}

/**
 * 3D 金币堆：三枚错落叠放的金币（带侧面厚度、金属高光、内环与「¥」），
 * 会轻轻上下浮动，右上角有呼吸闪烁的星光。
 */
@Composable
fun CoinStack3D(modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val infinite = rememberInfiniteTransition(label = "coin3d")
    val floatT by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "coinFloat",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val floatY = (floatT - 0.5f) * 6.dp.toPx()

        // 地面阴影：金币上浮时阴影略微收小
        val shadowC = Offset(cx, h * 0.87f)
        val shadowW = w * (0.68f - floatT * 0.04f)
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color.Black.copy(alpha = 0.26f), Color.Black.copy(alpha = 0.08f), Color.Transparent),
                center = shadowC,
                radius = w * 0.50f,
            ),
            topLeft = Offset(shadowC.x - shadowW, shadowC.y - shadowW * 0.30f),
            size = Size(shadowW * 2f, shadowW * 0.60f),
        )

        val cw = w * 0.74f
        val ch = cw * 0.40f
        val th = w * 0.105f
        val baseCy = h * 0.70f + floatY
        val rimDark = Color(0xFFB07417)
        val rimMid = Color(0xFFE3AC3C)
        val rimLight = Color(0xFFFFD970)
        val topLight = Color(0xFFFFF6D2)
        val topMid = Color(0xFFFFD86B)
        val topDark = Color(0xFFF2B33D)

        for (k in 0..2) {
            val x = cx + when (k) {
                1 -> w * 0.035f
                2 -> -w * 0.02f
                else -> 0f
            }
            val cy = baseCy - k * th * 0.92f
            val sideBrush = Brush.horizontalGradient(
                colors = listOf(rimDark, rimMid, rimLight, rimMid, rimDark),
                startX = x - cw / 2f,
                endX = x + cw / 2f,
            )
            // 侧面：底部椭圆 + 中间连接带
            drawOval(sideBrush, topLeft = Offset(x - cw / 2f, cy - ch / 2f + th), size = Size(cw, ch))
            drawRect(sideBrush, topLeft = Offset(x - cw / 2f, cy), size = Size(cw, th))
            // 顶面
            val topBrush = Brush.linearGradient(
                colors = listOf(topLight, topMid, topDark),
                start = Offset(x, cy - ch / 2f),
                end = Offset(x, cy + ch / 2f),
            )
            drawOval(topBrush, topLeft = Offset(x - cw / 2f, cy - ch / 2f), size = Size(cw, ch))
            // 内环
            val inset = cw * 0.09f
            drawOval(
                color = Color(0xFFD99A2B).copy(alpha = 0.65f),
                topLeft = Offset(x - cw / 2f + inset, cy - ch / 2f + ch * 0.17f),
                size = Size(cw - inset * 2f, ch * 0.66f),
                style = Stroke(width = 1.2.dp.toPx()),
            )
            // 左上高光弧
            drawArc(
                color = Color.White.copy(alpha = 0.72f),
                startAngle = 196f,
                sweepAngle = 62f,
                useCenter = false,
                topLeft = Offset(x - cw / 2f + inset * 0.6f, cy - ch / 2f + ch * 0.10f),
                size = Size(cw - inset * 1.2f, ch * 0.80f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
            )
            if (k == 2) {
                val tl = measurer.measure(
                    AnnotatedString("¥"),
                    style = TextStyle(color = Color(0xFF8A5A10), fontSize = 18.sp, fontWeight = FontWeight.Black),
                )
                drawText(
                    textLayoutResult = tl,
                    topLeft = Offset(x - tl.size.width / 2f, cy - tl.size.height / 2f - ch * 0.02f),
                )
            }
        }

        // 右上角星光（闪烁）
        val spC = Offset(cx + cw * 0.52f, baseCy - 2 * th * 0.92f - ch * 0.36f + floatY * 0.35f)
        val spR = w * (0.065f + 0.035f * floatT)
        val spCol = Color.White.copy(alpha = 0.50f + 0.42f * (1f - floatT))
        drawLine(spCol, Offset(spC.x - spR, spC.y), Offset(spC.x + spR, spC.y), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawLine(spCol, Offset(spC.x, spC.y - spR), Offset(spC.x, spC.y + spR), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawLine(
            spCol.copy(alpha = spCol.alpha * 0.55f),
            Offset(spC.x - spR * 0.45f, spC.y - spR * 0.45f),
            Offset(spC.x + spR * 0.45f, spC.y + spR * 0.45f),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            spCol.copy(alpha = spCol.alpha * 0.55f),
            Offset(spC.x - spR * 0.45f, spC.y + spR * 0.45f),
            Offset(spC.x + spR * 0.45f, spC.y - spR * 0.45f),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}