package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.Template
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.util.ZONE
import com.zhaoyao.lightledger.util.centsToPlain
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.evalAmountExpression
import com.zhaoyao.lightledger.util.formatDateHeader
import com.zhaoyao.lightledger.util.toLocalDate
import com.zhaoyao.lightledger.util.toLocalDateTime
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.delay

/** 键盘按键：按下弹性缩小 + 轻触感反馈 */
@Composable
private fun SpringKey(
    modifier: Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
        label = "key_scale",
    )
    val haptic = LocalHapticFeedback.current
    val m = modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
    val click = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    if (primary) {
        Button(
            onClick = click,
            modifier = m,
            enabled = enabled,
            contentPadding = PaddingValues(0.dp),
            shape = RoundedCornerShape(16.dp),
            interactionSource = interaction,
        ) { content() }
    } else {
        FilledTonalButton(
            onClick = click,
            modifier = m,
            enabled = enabled,
            contentPadding = PaddingValues(0.dp),
            shape = RoundedCornerShape(16.dp),
            interactionSource = interaction,
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun AddTransactionSheet(
    record: TxRecord?,
    prefill: TxRecord? = null,
    categories: List<Category>,
    templates: List<Template>,
    initialDate: Long,
    /** 智能预选（借鉴一木 / 钱迹）：新增时默认选中该类型上次用过的分类 */
    defaultCategoryForType: (Int) -> Long = { -1L },
    onDismiss: () -> Unit,
    onSave: (TxRecord) -> Unit,
    onDelete: (TxRecord) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val seed = record ?: prefill
    var type by remember(seed) { mutableIntStateOf(seed?.type ?: TYPE_EXPENSE) }
    var expr by remember(seed) { mutableStateOf(seed?.let { centsToPlain(it.amountCents) } ?: "") }
    var categoryId by remember(seed) {
        mutableLongStateOf(seed?.categoryId ?: defaultCategoryForType(seed?.type ?: TYPE_EXPENSE))
    }
    var note by remember(seed) { mutableStateOf(seed?.note ?: "") }
    var timeMillis by remember(seed) { mutableLongStateOf(seed?.timeMillis ?: initialDate) }
    var showDatePicker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showWheel by remember { mutableStateOf(false) }

    val cats = remember(categories, type) { categories.filter { it.type == type } }
    val topCats = remember(cats) {
        cats.filter { c -> c.parentId == 0L || cats.none { it.id == c.parentId } }
    }
    LaunchedEffect(type, cats) {
        if (cats.none { it.id == categoryId }) {
            val preferred = defaultCategoryForType(type)
            categoryId = when {
                cats.any { it.id == preferred } -> preferred
                topCats.isNotEmpty() -> topCats.first().id
                else -> cats.firstOrNull()?.id ?: -1L
            }
        }
    }
    val selectedCategory = cats.firstOrNull { it.id == categoryId }
    val activeRoot = selectedCategory?.let { sel ->
        if (sel.parentId > 0L) cats.firstOrNull { it.id == sel.parentId } else sel
    }
    val activeChildren = activeRoot?.let { root -> cats.filter { it.parentId == root.id } } ?: emptyList()

    val evaluated = evalAmountExpression(expr)
    val saveCents: Long? = evaluated?.movePointRight(2)?.setScale(0, RoundingMode.HALF_UP)?.toLong()?.takeIf { it > 0 }
    val hasOperator = expr.contains('+') || expr.contains('-')

    // 每次输入金额时数字轻轻弹一下（从底部基线回弹）
    val amountScale = remember { Animatable(1f) }
    LaunchedEffect(expr) {
        if (expr.isNotEmpty()) {
            amountScale.snapTo(1.035f)
            amountScale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 280f))
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            // 支出 / 收入 切换 + 删除
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = type == TYPE_EXPENSE,
                    onClick = { type = TYPE_EXPENSE },
                    label = { Text(tr("支出")) },
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = type == TYPE_INCOME,
                    onClick = { type = TYPE_INCOME },
                    label = { Text(tr("收入")) },
                )
                Spacer(Modifier.weight(1f))
                if (record != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(tr("删除"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            // 金额显示
            Row(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = amountScale.value
                        scaleY = amountScale.value
                        transformOrigin = TransformOrigin(0f, 1f)
                    },
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    "¥",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    expr.ifEmpty { "0" },
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (hasOperator && evaluated != null) {
                    Text(
                        "= ${centsToYuan(evaluated.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong())}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }

            // 钱币可视化（借鉴阿福记账“钱币舞台”）：输入的金额实时变成真实面额的钱币，每张弹跳入场
            Spacer(Modifier.height(6.dp))
            MoneyPieces(cents = saveCents ?: 0L, modifier = Modifier.fillMaxWidth())

            // 常用模板
            if (templates.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    templates.forEach { t ->
                        AssistChip(
                            onClick = {
                                type = t.type
                                val c = categories.firstOrNull { it.id == t.categoryId }
                                if (c != null) categoryId = c.id
                                expr = centsToPlain(t.amountCents)
                                if (t.note.isNotBlank()) note = t.note
                            },
                            label = { Text("${tr(t.name)} ${shortYuan(t.amountCents)}") },
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("分类"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showWheel = true }) { Text(tr("🎡 转盘帮我选")) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                topCats.forEach { c ->
                    val isSelected = activeRoot?.id == c.id
                    val chipScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.08f else 1f,
                        animationSpec = spring(dampingRatio = 0.40f, stiffness = 460f),
                        label = "cat_chip_${c.id}",
                    )
                    FilterChip(
                        modifier = Modifier.graphicsLayer {
                            scaleX = chipScale
                            scaleY = chipScale
                        },
                        selected = isSelected,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            categoryId = c.id
                        },
                        label = { Text("${c.emoji} ${tr(c.name)}") },
                    )
                }
            }
            if (activeRoot != null && activeChildren.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    tr("${activeRoot.emoji} ${tr(activeRoot.name)} · 细分"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    activeChildren.forEach { child ->
                        val isChildSelected = categoryId == child.id
                        val childScale by animateFloatAsState(
                            targetValue = if (isChildSelected) 1.08f else 1f,
                            animationSpec = spring(dampingRatio = 0.40f, stiffness = 460f),
                            label = "sub_cat_chip_${child.id}",
                        )
                        FilterChip(
                            modifier = Modifier.graphicsLayer {
                                scaleX = childScale
                                scaleY = childScale
                            },
                            selected = isChildSelected,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                categoryId = child.id
                            },
                            label = {
                                val emoji = child.emoji.ifBlank { activeRoot.emoji }
                                Text("$emoji ${tr(child.name)}")
                            },
                        )
                    }
                }
            }

            val autoMerchant = prefill?.merchant?.takeIf { it.isNotBlank() && record == null }
            if (autoMerchant != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    tr("🏪 商户：$autoMerchant（自动识别，已存入记录）"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = { showDatePicker = true }) {
                    Text(formatDateHeader(timeMillis.toLocalDate()))
                }
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    placeholder = { Text(tr("备注（选填）")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))
            // 数字键盘（每个键都有弹簧回弹 + 触感）
            val rows = listOf(
                listOf("7", "8", "9", "⌫"),
                listOf("4", "5", "6", "+"),
                listOf("1", "2", "3", "-"),
                listOf("0", ".", "=", tr("保存")),
            )
            rows.forEach { row ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { key ->
                        val modifier = Modifier.weight(1f).height(54.dp)
                        when (key) {
                            tr("保存") -> SpringKey(
                                modifier = modifier,
                                primary = true,
                                enabled = saveCents != null && categoryId > 0,
                                onClick = {
                                    val cents = saveCents ?: return@SpringKey
                                    if (categoryId <= 0) return@SpringKey
                                    onSave(
                                        TxRecord(
                                            id = record?.id ?: 0,
                                            type = type,
                                            amountCents = cents,
                                            categoryId = categoryId,
                                            note = note.trim(),
                                            merchant = record?.merchant ?: prefill?.merchant ?: "",
                                            timeMillis = timeMillis,
                                            source = record?.source ?: prefill?.source ?: "manual",
                                            extId = record?.extId ?: prefill?.extId ?: "",
                                        )
                                    )
                                },
                            ) { Text(tr("保存")) }
                            "=" -> SpringKey(
                                modifier = modifier,
                                onClick = {
                                    val v = evalAmountExpression(expr)
                                    if (v != null) expr = v.stripTrailingZeros().toPlainString()
                                },
                            ) { Text("=") }
                            "⌫" -> SpringBackspaceKey(
                                modifier = modifier,
                                onClick = { expr = expr.dropLast(1) },
                                onLongClick = { expr = "" },
                            )
                            else -> SpringKey(
                                modifier = modifier,
                                onClick = {
                                    if (expr.length >= 16) return@SpringKey
                                    if (key == ".") {
                                        val lastTerm = expr.takeLastWhile { it.isDigit() || it == '.' }
                                        if (lastTerm.contains('.')) return@SpringKey
                                        if (expr.isEmpty() || expr.last() in "+-") {
                                            expr += "0."
                                            return@SpringKey
                                        }
                                    }
                                    if (key == "+" || key == "-") {
                                        if (expr.isNotEmpty() && expr.last() in "+-.") {
                                            expr = expr.dropLast(1) + key
                                        } else {
                                            expr += key
                                        }
                                        return@SpringKey
                                    }
                                    if (expr == "0") expr = key else expr += key
                                },
                            ) { Text(key, style = MaterialTheme.typography.titleMedium) }
                        }
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        // v1.37：记账日期不能选未来（未来还没到，允许选未来会造成账目日期错乱）
        val pickerToday = java.time.LocalDate.now()
        val todayUtcMillis = pickerToday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val dpState = rememberDatePickerState(
            initialSelectedDateMillis = timeMillis.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= todayUtcMillis
                override fun isSelectableYear(year: Int): Boolean = year <= pickerToday.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val sel = dpState.selectedDateMillis
                    if (sel != null) {
                        val newDate = Instant.ofEpochMilli(sel).atZone(ZoneOffset.UTC).toLocalDate()
                        val oldTime = timeMillis.toLocalDateTime().toLocalTime()
                        timeMillis = newDate.atTime(oldTime).atZone(ZONE).toInstant().toEpochMilli()
                    }
                    showDatePicker = false
                }) { Text(tr("确定")) }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text(tr("取消")) } },
        ) {
            DatePicker(state = dpState)
        }
    }

    if (showWheel) {
        SpinWheelDialog(
            categories = topCats.ifEmpty { cats },
            onDismiss = { showWheel = false },
            onPick = { picked ->
                categoryId = picked.id
                showWheel = false
            },
        )
    }

    if (confirmDelete && record != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("删除这笔记录？")) },
            text = {
                val catName = tr(categories.firstOrNull { it.id == record.categoryId }?.name ?: "这笔")
                Text(tr("「$catName」${centsToYuan(record.amountCents)}，删除后无法恢复"))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(record)
                }) { Text(tr("删除"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(tr("取消")) }
            },
        )
    }
}

/** 退格键：单击删一位，长按一键清空（借鉴记账键盘手感） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpringBackspaceKey(
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
        label = "key_scale_bs",
    )
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Backspace, contentDescription = tr("退格，长按清空"))
    }
}

// ---------------------------------------------------------------------------
// 钱币可视化（借鉴阿福记账“钱币舞台”：金额实时拆成真实面额的钱币组合）
// ---------------------------------------------------------------------------

private data class MoneyPiece(val denomCents: Long, val count: Int)

private val MONEY_DENOMS = longArrayOf(10000, 5000, 2000, 1000, 500, 100, 50, 10)

private fun decomposeMoney(cents: Long): List<MoneyPiece> {
    var rest = cents.coerceAtLeast(0)
    val out = ArrayList<MoneyPiece>()
    for (d in MONEY_DENOMS) {
        val n = rest / d
        if (n > 0) {
            out.add(MoneyPiece(d, n.toInt()))
            rest -= n * d
        }
    }
    return out
}

private fun moneyPieceColor(denom: Long): Color = when (denom) {
    10000L -> Color(0xFFEF7B7B)
    5000L -> Color(0xFF6FCB7A)
    2000L -> Color(0xFFFFB04D)
    1000L -> Color(0xFF5AA9F8)
    500L -> Color(0xFF9575CD)
    100L -> Color(0xFF9CCC65)
    50L -> Color(0xFFFFD23F)
    else -> Color(0xFFB6C2CA)
}

private fun moneyPieceLabel(denom: Long): String = when (denom) {
    10000L -> "100"
    5000L -> "50"
    2000L -> "20"
    1000L -> "10"
    500L -> "5"
    100L -> "1"
    50L -> tr("5角")
    else -> tr("1角")
}

@Composable
private fun MoneyPieces(cents: Long, modifier: Modifier = Modifier) {
    val pieces = remember(cents) { decomposeMoney(cents) }
    val scroll = rememberScrollState()
    LaunchedEffect(pieces) { scroll.animateScrollTo(0) }
    if (pieces.isEmpty()) {
        Text(
            tr("输入金额，看看它变成哪些 3D 钱币 💰"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    Row(
        modifier = modifier.horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        pieces.forEachIndexed { i, p ->
            key(p.denomCents) {
                val a = remember { Animatable(0f) }
                LaunchedEffect(cents) {
                    a.snapTo(0f)
                    delay(i * 32L)
                    a.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 380f))
                }
                val v = a.value
                val coin = p.denomCents <= 50L
                val base = moneyPieceColor(p.denomCents)
                val label = moneyPieceLabel(p.denomCents)
                Box(
                    Modifier
                        .graphicsLayer {
                            scaleX = v.coerceAtLeast(0.01f)
                            scaleY = v.coerceAtLeast(0.01f)
                            alpha = v.coerceIn(0f, 1f)
                            translationY = (1f - v) * 16.dp.toPx()
                            rotationZ = (1f - v) * (if (i % 2 == 0) -12f else 12f)
                            rotationX = (1f - v) * 46f
                            cameraDistance = 12f * density
                        }
                        .padding(bottom = 3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coin) {
                        // 3D 硬币：两层侧面厚度 + 竖向渐变正面 + 白色高光描边
                        Box(
                            Modifier
                                .offset(y = 3.dp)
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(lerp(base, Color.Black, 0.45f)),
                        )
                        Box(
                            Modifier
                                .offset(y = 1.5.dp)
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(lerp(base, Color.Black, 0.22f)),
                        )
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(lerp(base, Color.White, 0.62f), base, lerp(base, Color.Black, 0.12f)),
                                    ),
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                color = Color(0xFF1F2329),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Black,
                            )
                        }
                        if (p.count > 1) {
                            Box(
                                Modifier
                                    .offset(x = 11.dp, y = 10.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFF1F2329))
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    "×${p.count}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    } else {
                        // 3D 纸币叠：后两层错位厚度 + 竖向渐变正面 + 高光描边
                        val shape = RoundedCornerShape(9.dp)
                        Box {
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .graphicsLayer { translationY = 3.dp.toPx() }
                                    .clip(shape)
                                    .background(lerp(base, Color.Black, 0.46f)),
                            )
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .graphicsLayer { translationY = 1.5.dp.toPx() }
                                    .clip(shape)
                                    .background(lerp(base, Color.Black, 0.22f)),
                            )
                            Row(
                                Modifier
                                    .clip(shape)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(lerp(base, Color.White, 0.58f), base, lerp(base, Color.Black, 0.10f)),
                                        ),
                                    )
                                    .border(1.dp, Color.White.copy(alpha = 0.55f), shape)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    label,
                                    color = Color(0xFF1F2329),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Black,
                                )
                                if (p.count > 1) {
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        "×${p.count}",
                                        color = Color(0xFF1F2329).copy(alpha = 0.75f),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}