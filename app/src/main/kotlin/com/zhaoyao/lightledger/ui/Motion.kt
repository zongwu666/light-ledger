package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.util.centsToYuan
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.random.Random

/** 隐私模式：为 true 时界面上的金额统一显示为 ¥••••（借鉴 Budget Tamer / 记账猫的一键隐藏） */
val LocalHideAmounts = compositionLocalOf { false }

/**
 * 柔光触感（借鉴澎湃 OS 4「柔光玻璃」）：手指按下的位置亮起一团柔光并慢慢散开，不拦截点击、不消费事件。
 */
@Composable
fun Modifier.touchGlow(tint: Color = Color.White): Modifier {
    val glow = remember { Animatable(0f) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    return this
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pos = down.position
                scope.launch {
                    glow.snapTo(1f)
                    glow.animateTo(0f, tween(760, easing = FastOutSlowInEasing))
                }
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
                scope.launch {
                    if (glow.value > 0.05f) glow.animateTo(0f, tween(420, easing = FastOutSlowInEasing))
                }
            }
        }
        .drawWithContent {
            drawContent()
            val g = glow.value
            if (g > 0.01f) {
                val r = 130.dp.toPx()
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tint.copy(alpha = 0.30f * g), Color.Transparent),
                        center = pos,
                        radius = r,
                    ),
                    radius = r,
                    center = pos,
                )
            }
        }
}

/** 金额数字滚动动画：数值变化时平滑滚到新值并轻轻弹一下，静态首帧直接显示不闪 0 */
@Composable
fun AnimatedMoney(
    cents: Long,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    popOnChange: Boolean = true,
) {
    val anim = remember { Animatable(cents.toFloat()) }
    val pop = remember { Animatable(1f) }
    var lastTarget by remember { mutableLongStateOf(cents) }
    LaunchedEffect(cents) {
        if (lastTarget != cents) {
            lastTarget = cents
            if (popOnChange) {
                launch {
                    pop.snapTo(1f)
                    pop.animateTo(1.07f, tween(110, easing = FastOutSlowInEasing))
                    pop.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 300f))
                }
            }
        }
        anim.animateTo(cents.toFloat(), tween(durationMillis = 700, easing = FastOutSlowInEasing))
    }
    val hidden = LocalHideAmounts.current
    Text(
        text = if (hidden) "¥••••" else centsToYuan(anim.value.roundToLong()),
        style = style,
        color = color,
        fontWeight = fontWeight,
        modifier = modifier.graphicsLayer {
            scaleX = pop.value
            scaleY = pop.value
        },
    )
}

/** 点按回弹：按下缩小、松手带回弹地弹回，并保留水波纹反馈 */
@Composable
fun Modifier.bounceClick(
    enabled: Boolean = true,
    scaleDown: Float = 0.95f,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "bounce_click",
    )
    val indication = LocalIndication.current
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = indication,
            enabled = enabled,
            onClick = onClick,
        )
}

/**
 * 极光流光背景（借鉴记账 App 的极光皮肤 / 玻璃拟态）：
 * 几团柔和光斑缓慢漂移，再加一道斜向玻璃高光周期性扫过。读取动画状态发生在绘制阶段，不触发重组。
 */
@Composable
fun drawAuroraBackdrop(
    scheme: androidx.compose.material3.ColorScheme,
    modifier: Modifier = Modifier,
): Modifier {
    val transition = rememberInfiniteTransition(label = "aurora")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Restart),
        label = "drift",
    )
    val sheen by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4600, easing = LinearEasing), RepeatMode.Restart),
        label = "sheen",
    )
    return modifier.then(
        Modifier.drawAurora(scheme, drift, sheen)
    )
}

private fun Modifier.drawAurora(
    scheme: androidx.compose.material3.ColorScheme,
    drift: Float,
    sheen: Float,
): Modifier = this.drawBehind {
    val w = size.width
    val h = size.height
    val a = drift * 2f * PI.toFloat()
    // 三团缓慢漂移的极光光斑
    val c1 = Offset(w * (0.16f + 0.12f * sin(a)), h * (0.12f + 0.16f * cos(a)))
    val r1 = w * 0.66f
    drawCircle(
        brush = Brush.radialGradient(listOf(scheme.primary.copy(alpha = 0.45f), Color.Transparent), center = c1, radius = r1),
        radius = r1,
        center = c1,
    )
    val c2 = Offset(w * (0.88f + 0.10f * cos(a + 1.4f)), h * (0.88f + 0.16f * sin(a + 0.7f)))
    val r2 = w * 0.60f
    drawCircle(
        brush = Brush.radialGradient(listOf(scheme.tertiary.copy(alpha = 0.42f), Color.Transparent), center = c2, radius = r2),
        radius = r2,
        center = c2,
    )
    val c3 = Offset(w * (0.72f + 0.16f * sin(a * 1.3f + 2f)), h * (0.04f + 0.12f * cos(a * 1.1f)))
    val r3 = w * 0.46f
    drawCircle(
        brush = Brush.radialGradient(listOf(Color(0xFFFFD54F).copy(alpha = 0.30f), Color.Transparent), center = c3, radius = r3),
        radius = r3,
        center = c3,
    )
    // 斜向扫过的玻璃高光带
    val bandW = w * 0.20f
    val sx = -bandW * 1.2f + sheen * (w + bandW * 1.4f)
    drawRect(
        brush = Brush.linearGradient(
            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.11f), Color.Transparent),
            start = Offset(sx, 0f),
            end = Offset(sx + bandW, h),
        ),
        topLeft = Offset(sx, 0f),
        size = Size(bandW, h),
    )
}

/** 一条带流动高光与呼吸端点的圆角进度条，进度变化带弹性 */
@Composable
fun AuroraProgressBar(
    progress: Float,
    fill: Brush,
    track: Color,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 10.dp,
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 120f),
        label = "aurora_bar",
    )
    val transition = rememberInfiniteTransition(label = "bar_shine")
    val shine by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "bar_shine_x",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar_breathe",
    )
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(50))
            .drawBehind {
                drawRect(track)
                val rw = size.width * animated
                if (rw <= 0.5f) return@drawBehind
                clipRect(left = 0f, top = 0f, right = rw, bottom = size.height) {
                    drawRect(brush = fill)
                    // 扫过填充部分的柔光
                    val band = 46.dp.toPx()
                    val sx = -band + shine * (rw + band)
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.42f), Color.Transparent),
                            start = Offset(sx, 0f),
                            end = Offset(sx + band, 0f),
                        ),
                        topLeft = Offset(sx, 0f),
                        size = Size(band, size.height),
                    )
                }
                // 末端呼吸光点
                val r = (height.toPx() * 0.62f).coerceAtLeast(3.dp.toPx())
                drawCircle(
                    color = Color.White.copy(alpha = 0.45f + 0.45f * breathe),
                    radius = r * 0.55f,
                    center = Offset(rw - r * 0.8f, size.height / 2f),
                )
            },
    )
}

// ---------------------------------------------------------------------------
// 撒花 / 金币庆祝粒子
// ---------------------------------------------------------------------------

private data class ConfettiPiece(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val w: Float,
    val h: Float,
    val color: Color,
    val spin: Float,
    val phase: Float,
    val coin: Boolean,
    val delay: Float,
)

class ConfettiState {
    var trigger by mutableIntStateOf(0)
        private set

    fun launch() {
        trigger++
    }
}

@Composable
fun rememberConfettiState(): ConfettiState = remember { ConfettiState() }

private fun spawnConfetti(): List<ConfettiPiece> {
    val palette = listOf(
        Color(0xFFFF6B6B), Color(0xFFFFD93D), Color(0xFF6BCB77), Color(0xFF4D96FF),
        Color(0xFFFF8FAB), Color(0xFFB197FC), Color(0xFFFFA94D), Color(0xFF4DD0E1),
    )
    val rnd = Random(System.nanoTime())
    return List(88) {
        val coin = rnd.nextFloat() < 0.22f
        val angle = (-170f + rnd.nextFloat() * 160f) * PI.toFloat() / 180f
        val speed = 0.85f + rnd.nextFloat() * 1.35f
        ConfettiPiece(
            x = 0.5f + (rnd.nextFloat() - 0.5f) * 0.16f,
            y = 0.44f,
            vx = cos(angle) * speed * 0.8f,
            vy = sin(angle) * speed,
            w = 5f + rnd.nextFloat() * 4f,
            h = 9f + rnd.nextFloat() * 7f,
            color = palette[rnd.nextInt(palette.size)],
            spin = (rnd.nextFloat() - 0.5f) * 760f,
            phase = rnd.nextFloat() * 6.283f,
            coin = coin,
            delay = rnd.nextFloat() * 0.10f,
        )
    }
}

/**
 * 撒花 + 金币粒子：trigger 变为一个新的非空/非 0 值时，从画面中部喷出一束彩色纸片和金币，
 * 带重力、旋转、摆动和淡出，约 2 秒后自动清空。纯 Canvas 解析式轨迹，不逐帧改状态。
 */
@Composable
fun ConfettiBurst(trigger: Any?, modifier: Modifier = Modifier) {
    var pieces by remember { mutableStateOf(emptyList<ConfettiPiece>()) }
    var startNanos by remember { mutableLongStateOf(0L) }
    var nowNanos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(trigger) {
        if (trigger == null || trigger == 0) return@LaunchedEffect
        pieces = spawnConfetti()
        val start = withFrameNanos { it }
        startNanos = start
        nowNanos = start
        while (true) {
            val t = (nowNanos - start) / 1_000_000_000f
            if (t > 2.2f) break
            withFrameNanos { nowNanos = it }
        }
        pieces = emptyList()
    }
    if (pieces.isEmpty()) return
    Canvas(modifier) {
        val start = startNanos
        if (start == 0L) return@Canvas
        val t = (nowNanos - start) / 1_000_000_000f
        val w = size.width
        val h = size.height
        val gravity = 1.9f
        for (p in pieces) {
            val pt = t - p.delay
            if (pt <= 0f || pt > 1.95f) continue
            val fade = ((1.95f - pt) / 0.55f).coerceIn(0f, 1f)
            val x = (p.x + p.vx * pt + 0.035f * sin(pt * 5f + p.phase)) * w
            val y = (p.y + p.vy * pt + 0.5f * gravity * pt * pt) * h
            if (y > h + 40.dp.toPx() || x < -40.dp.toPx() || x > w + 40.dp.toPx()) continue
            val rot = p.spin * pt + p.phase * 57.3f
            if (p.coin) {
                val r = p.h.dp.toPx() * 0.62f
                rotate(rot, Offset(x, y)) {
                    drawCircle(Color(0xFFFFC93C), radius = r, center = Offset(x, y), alpha = fade)
                    drawCircle(Color(0xFFFFE082), radius = r * 0.70f, center = Offset(x, y), alpha = fade)
                    drawCircle(Color(0xFFFFA000), radius = r, center = Offset(x, y), alpha = fade * 0.9f, style = Stroke(width = 1.3.dp.toPx()))
                }
            } else {
                rotate(rot, Offset(x, y)) {
                    drawRoundRect(
                        color = p.color,
                        topLeft = Offset(x - p.w.dp.toPx() / 2f, y - p.h.dp.toPx() / 2f),
                        size = Size(p.w.dp.toPx(), p.h.dp.toPx()),
                        cornerRadius = CornerRadius(1.6.dp.toPx()),
                        alpha = fade,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 分类轮盘（v1.4：指针咔哒抖动 + 扇区经过触感节拍 + 中奖高亮 + 撒花 + 可点轮盘再转）
// ---------------------------------------------------------------------------

@Composable
fun SpinWheelDialog(
    categories: List<Category>,
    onDismiss: () -> Unit,
    onPick: (Category) -> Unit,
) {
    if (categories.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val list = categories
    val n = list.size
    val sector = 360f / n
    val rotation = remember { Animatable(0f) }
    val pointerKick = remember { Animatable(0f) }
    var spinning by remember { mutableStateOf(true) }
    var picked by remember { mutableStateOf<Category?>(null) }
    var pickedIndex by remember { mutableIntStateOf(-1) }
    var spinCount by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    val tracker = remember { VelocityTracker() }
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer()
    val scheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val emojiLayouts = remember(list) { list.map { textMeasurer.measure(it.emoji, TextStyle(fontSize = 24.sp)) } }
    val winnerLayouts = remember(list) { list.map { textMeasurer.measure(it.emoji, TextStyle(fontSize = 30.sp)) } }
    val hubLayout = remember { textMeasurer.measure("¥", TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold)) }
    val glow by rememberInfiniteTransition(label = "winner_glow").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(560, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "winner_glow_value",
    )

    fun sectorAt(deg: Float): Int {
        val pointerAngle = ((-90f - deg) % 360f + 360f) % 360f
        return floor(pointerAngle / sector).toInt().coerceIn(0, n - 1)
    }

    // 真正的转动逻辑：首次进入自动调用一次；「再转一次」/点轮盘按钮在非转动时调用
    suspend fun runSpin() {
        spinning = true
        dragging = false
        picked = null
        pickedIndex = -1
        val target = Random.nextInt(n)
        val base = rotation.value
        // 指针在正上方（-90°）；第 i 个扇区中心角度 = i*sector + sector/2 + rotation
        val desired = ((-90f - (target * sector + sector / 2f)) % 360f + 360f) % 360f
        val current = ((base % 360f) + 360f) % 360f
        val delta = ((desired - current) % 360f + 360f) % 360f
        val finalRot = base + 360f * 6 + delta
        rotation.animateTo(
            targetValue = finalRot,
            animationSpec = tween(durationMillis = 3300, easing = LinearOutSlowInEasing),
        )
        picked = list[target]
        pickedIndex = target
        spinning = false
        spinCount++
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        // 停在结果上，不自动关闭：用户可以点「再转一次」、直接拨动轮盘重转，或点「就它了」确认
    }

    fun spin() {
        if (spinning) return
        scope.launch { runSpin() }
    }
    // 首次进入自动转一次；之后点「再转一次」或直接点轮盘都能转
    LaunchedEffect(Unit) { runSpin() }

    // 扇区经过指针：指针被拨动一下 + 轻触感节拍（节流，避免高频震动）
    LaunchedEffect(n, sector) {
        var lastSector = -1
        var lastTickAt = 0L
        var ticked = 0
        snapshotFlow { rotation.value }.collect { deg ->
            if (!spinning && !dragging) return@collect
            val idx = sectorAt(deg)
            if (idx != lastSector) {
                lastSector = idx
                ticked++
                val now = SystemClock.uptimeMillis()
                if (ticked > 1 && now - lastTickAt > 46L) {
                    lastTickAt = now
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    launch {
                        pointerKick.snapTo(1f)
                        pointerKick.animateTo(0f, spring(dampingRatio = 0.30f, stiffness = 520f))
                    }
                }
            }
        }
    }

    // 停下后撒花：trigger 使用 分类+第几次 作为唯一键
    val confettiTrigger = if (!spinning && picked != null) "${picked?.id}-$spinCount" else null

    Dialog(onDismissRequest = { if (!spinning) onDismiss() }) {
        Box {
            Surface(shape = RoundedCornerShape(28.dp), color = scheme.surface, tonalElevation = 6.dp) {
                Column(
                    Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(tr("分类轮盘"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    AnimatedContent(
                        targetState = if (spinning) null else if (dragging) "drag" else picked,
                        transitionSpec = {
                            (fadeIn(tween(200)) + scaleIn(initialScale = 0.7f, animationSpec = spring(dampingRatio = 0.45f, stiffness = 380f))) togetherWith fadeOut(tween(100))
                        },
                        label = "wheel_subtitle",
                    ) { p ->
                        val isDrag = p == "drag"
                        Text(
                            when {
                                p == null -> tr("转盘转动中，看看落在哪个分类…")
                                isDrag -> tr("松手后轮盘会带着惯性继续转…")
                                else -> tr("转到：${(p as? Category)?.emoji ?: ""} ${tr((p as? Category)?.name ?: "")}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (p is Category) scheme.primary else scheme.onSurfaceVariant,
                            fontWeight = if (p is Category) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .size(264.dp)
                            .clip(CircleShape)
                            .pointerInput(list) {
                                // 手指拨动轮盘：拖动时跟手转，松手按甩动力度带惯性转几圈再停到某个扇区
                                var lastAngle: Float? = null
                                var lastPos = Offset.Zero
                                detectDragGestures(
                                    onDragStart = { off ->
                                        if (!spinning) {
                                            dragging = true
                                            picked = null
                                            pickedIndex = -1
                                            tracker.resetTracking()
                                            val c = Offset(size.width / 2f, size.height / 2f)
                                            lastAngle = Math.toDegrees(
                                                atan2((off.y - c.y).toDouble(), (off.x - c.x).toDouble())
                                            ).toFloat()
                                            lastPos = off
                                            tracker.addPosition(SystemClock.uptimeMillis(), off)
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        if (dragging) {
                                            change.consume()
                                            val c = Offset(size.width / 2f, size.height / 2f)
                                            val cur = change.position
                                            val ang = Math.toDegrees(
                                                atan2((cur.y - c.y).toDouble(), (cur.x - c.x).toDouble())
                                            ).toFloat()
                                            val prev = lastAngle
                                            if (prev != null) {
                                                var d = ang - prev
                                                while (d > 180f) d -= 360f
                                                while (d < -180f) d += 360f
                                                scope.launch { rotation.snapTo(rotation.value + d) }
                                            }
                                            lastAngle = ang
                                            lastPos = cur
                                            tracker.addPosition(change.uptimeMillis, cur)
                                        }
                                    },
                                    onDragEnd = {
                                        if (dragging) {
                                            dragging = false
                                            lastAngle = null
                                            val c = Offset(size.width / 2f, size.height / 2f)
                                            val v = tracker.calculateVelocity()
                                            val rx = lastPos.x - c.x
                                            val ry = lastPos.y - c.y
                                            val r2 = (rx * rx + ry * ry).coerceAtLeast(1f)
                                            // 切向线速度 → 角速度（度/秒，正值为顺时针，与 rotation.value 增大方向一致）
                                            val angVel = ((v.x * (-ry) + v.y * rx) / r2) * (180f / PI.toFloat())
                                            val speed = abs(angVel).coerceAtMost(2600f)
                                            if (speed < 90f) {
                                                // 慢慢挪了一点就松手：直接让轮盘自己再转一次，保证一定能停在某个分类上
                                                scope.launch { runSpin() }
                                            } else {
                                                val dir = if (angVel >= 0f) 1f else -1f
                                                val target = Random.nextInt(n)
                                                val desired = ((-90f - (target * sector + sector / 2f)) % 360f + 360f) % 360f
                                                val base = rotation.value
                                                val current = ((base % 360f) + 360f) % 360f
                                                val cwDelta = ((desired - current) % 360f + 360f) % 360f
                                                val turns = floor((speed / 300f).coerceIn(1.5f, 5.5f))
                                                val finalRot = if (dir > 0) {
                                                    base + turns * 360f + cwDelta
                                                } else {
                                                    base - (turns * 360f + if (cwDelta == 0f) 0f else 360f - cwDelta)
                                                }
                                                val duration = (900 + speed * 0.55f).toInt().coerceIn(1100, 2800)
                                                scope.launch {
                                                    spinning = true
                                                    picked = null
                                                    pickedIndex = -1
                                                    rotation.animateTo(finalRot, tween(duration, easing = LinearOutSlowInEasing))
                                                    picked = list[target]
                                                    pickedIndex = target
                                                    spinning = false
                                                    spinCount++
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    // 同上：保留对话框，方便继续拨动轮盘或确认
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        dragging = false
                                        lastAngle = null
                                    },
                                )
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = !spinning && !dragging,
                            ) { spin() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val r = size.minDimension / 2f - 14.dp.toPx()
                            // 底盘与边缘阴影环
                            drawCircle(color = scheme.surfaceVariant, radius = r + 7.dp.toPx(), center = center)
                            drawCircle(color = scheme.outlineVariant, radius = r + 7.dp.toPx(), center = center, style = Stroke(width = 1.5.dp.toPx()))
                            rotate(degrees = rotation.value, pivot = center) {
                                for (i in 0 until n) {
                                    drawArc(
                                        color = categoryColor(list[i]),
                                        startAngle = i * sector,
                                        sweepAngle = sector - 1.4f,
                                        useCenter = true,
                                        topLeft = Offset(center.x - r, center.y - r),
                                        size = Size(r * 2, r * 2),
                                    )
                                }
                                // 中奖扇区：柔光 + 白色描边呼吸
                                val win = pickedIndex
                                if (!spinning && win in 0 until n) {
                                    drawArc(
                                        color = Color.White.copy(alpha = 0.28f + 0.30f * glow),
                                        startAngle = win * sector,
                                        sweepAngle = sector - 1.4f,
                                        useCenter = true,
                                        topLeft = Offset(center.x - r, center.y - r),
                                        size = Size(r * 2, r * 2),
                                    )
                                    drawArc(
                                        color = Color.White,
                                        startAngle = win * sector,
                                        sweepAngle = sector - 1.4f,
                                        useCenter = true,
                                        topLeft = Offset(center.x - r, center.y - r),
                                        size = Size(r * 2, r * 2),
                                        style = Stroke(width = 3.5.dp.toPx()),
                                        alpha = 0.55f + 0.45f * glow,
                                    )
                                }
                                for (i in 0 until n) {
                                    val ang = Math.toRadians((i * sector).toDouble())
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.55f),
                                        start = center,
                                        end = Offset(center.x + r * cos(ang).toFloat(), center.y + r * sin(ang).toFloat()),
                                        strokeWidth = 2.dp.toPx(),
                                    )
                                }
                                for (i in 0 until n) {
                                    val mid = Math.toRadians((i * sector + sector / 2f).toDouble())
                                    val lr = r * 0.64f
                                    val pos = Offset(center.x + lr * cos(mid).toFloat(), center.y + lr * sin(mid).toFloat())
                                    val isWinner = !spinning && pickedIndex == i
                                    val layout = if (isWinner) winnerLayouts[i] else emojiLayouts[i]
                                    drawText(
                                        textLayoutResult = layout,
                                        topLeft = Offset(pos.x - layout.size.width / 2f, pos.y - layout.size.height / 2f),
                                    )
                                }
                            }
                            // 中心轴（停下时随呼吸光放大一点）
                            val hubScale = if (!spinning && pickedIndex in 0 until n) 1f + 0.14f * glow else 1f
                            drawCircle(color = scheme.primary, radius = 25.dp.toPx() * hubScale, center = center)
                            drawCircle(color = scheme.onPrimary, radius = 19.dp.toPx() * hubScale, center = center)
                            drawText(
                                textLayoutResult = hubLayout,
                                color = scheme.primary,
                                topLeft = Offset(center.x - hubLayout.size.width / 2f, center.y - hubLayout.size.height / 2f),
                            )
                        }
                        // 顶部指针：被扇区拨动时围绕上端摆动
                        Canvas(
                            Modifier
                                .align(Alignment.TopCenter)
                                .size(width = 28.dp, height = 26.dp)
                                .graphicsLayer {
                                    rotationZ = pointerKick.value * 12f
                                    transformOrigin = TransformOrigin(0.5f, 0f)
                                },
                        ) {
                            val path = Path().apply {
                                moveTo(size.width / 2f, size.height)
                                lineTo(0f, 0f)
                                lineTo(size.width, 0f)
                                close()
                            }
                            drawPath(path, color = scheme.primary)
                            drawPath(path, color = Color.White.copy(alpha = 0.35f), style = Stroke(width = 1.dp.toPx()))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row {
                        OutlinedButton(onClick = { if (!spinning) onDismiss() }, enabled = !spinning) { Text(tr("取消")) }
                        Spacer(Modifier.size(10.dp))
                        Button(onClick = { spin() }, enabled = !spinning) { Text(tr("再转一次")) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { picked?.let { onPick(it) } },
                        enabled = !spinning && !dragging && picked != null,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) { Text(if (picked != null) tr("就它了 ✓  ${picked?.emoji ?: ""} ${tr(picked?.name ?: "")}") else tr("等轮盘停下来…")) }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (spinning) tr("转到的分类会自动选上，点保存才记账 · 也可以直接用手指拨动轮盘")
                        else if (picked == null) tr("用手指拨动轮盘，松手看它停在哪")
                        else tr("也可以用手指拨动轮盘重转 · 点保存才记账"),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            // 中奖撒花（覆盖在整个对话框上方）
            ConfettiBurst(trigger = confettiTrigger, modifier = Modifier.matchParentSize())
        }
    }
}