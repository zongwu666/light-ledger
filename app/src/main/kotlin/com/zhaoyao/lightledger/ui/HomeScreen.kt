package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.util.DateBounds
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.endMillis
import kotlin.math.roundToInt
import com.zhaoyao.lightledger.util.formatDateHeader
import com.zhaoyao.lightledger.util.startMillis
import com.zhaoyao.lightledger.util.toCn
import com.zhaoyao.lightledger.util.toLocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private const val MONTH_BACK_YEARS = 60
// v1.37：只允许翻到当前月（未来月份还没到，不能滑到 / 选到未来）
private const val MONTH_PAGE_COUNT = MONTH_BACK_YEARS * 12 + 1
private const val MONTH_BASE_PAGE = MONTH_BACK_YEARS * 12

@Composable
fun HomeScreen(
    records: List<TxRecord>,
    categories: List<Category>,
    budgets: Map<String, Long>,
    onToggleHide: () -> Unit,
    onEdit: (TxRecord) -> Unit,
    onDelete: (TxRecord) -> Unit,
    onAdd: (Long) -> Unit,
) {
    val today = LocalDate.now()
    val baseYm = remember { YearMonth.from(today) }
    val pagerState = rememberPagerState(initialPage = MONTH_BASE_PAGE) { MONTH_PAGE_COUNT }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val catMap = remember(categories) { categories.associateBy { it.id } }
    val hidden = LocalHideAmounts.current

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showReceipt by remember { mutableStateOf(false) }
    var showMonthPicker by remember { mutableStateOf(false) }
    var pickerYear by remember { mutableIntStateOf(today.year) }
    val monthCounts = remember(records) {
        records.groupingBy { YearMonth.from(java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.systemDefault()).toLocalDate()) }
            .eachCount()
    }
    val earliestYm = remember(records) {
        records.minOfOrNull { it.timeMillis }?.let {
            YearMonth.from(java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate())
        }
    }
    fun pageOf(ym: YearMonth): Int =
        (MONTH_BASE_PAGE + (ym.year - baseYm.year) * 12 + (ym.monthValue - baseYm.monthValue))
            .coerceIn(0, MONTH_PAGE_COUNT - 1)
    fun jumpTo(ym: YearMonth) {
        val target = pageOf(ym)
        scope.launch {
            if (kotlin.math.abs(target - pagerState.currentPage) <= 24) pagerState.animateScrollToPage(target)
            else pagerState.scrollToPage(target)
        }
    }
    val receiptDays = remember(records) { buildReceiptDays(records) }
    val todayRecords = remember(records) { records.filter { it.timeMillis.toLocalDate() == today } }
    val currentYm = baseYm.plusMonths((pagerState.currentPage - MONTH_BASE_PAGE).toLong())

    // 翻到某个月停稳后轻震一下（第一下是初始页，不震）
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage to pagerState.isScrollInProgress }
            .filter { !it.second }
            .map { it.first }
            .distinctUntilChanged()
            .drop(1)
            .collect { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏：标题 + 搜索 + 隐私一眼隐藏
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("轻记"),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (searchOpen) {
                IconButton(onClick = { searchOpen = false; query = "" }) {
                    Icon(Icons.Default.Close, contentDescription = tr("关闭搜索"))
                }
            } else {
                IconButton(onClick = { searchOpen = true }) {
                    Icon(Icons.Default.Search, contentDescription = tr("搜索"))
                }
                IconButton(onClick = onToggleHide) {
                    Icon(
                        if (hidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (hidden) tr("显示金额") else tr("隐藏金额"),
                    )
                }
            }
        }

        if (searchOpen) {
            SearchBar(query = query, onQueryChange = { query = it })
            SearchResults(records = records, catMap = catMap, query = query, onEdit = onEdit, onDelete = onDelete)
        } else {
            // 月份切换条（也可以左右滑动整页切月）
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                        }
                    },
                    enabled = pagerState.currentPage > 0,
                ) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = tr("上个月"))
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable {
                        pickerYear = currentYm.year
                        showMonthPicker = true
                    }.padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(currentYm.toCn() + " ▾", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(
                        tr("点击选年月 · 左右滑动切换"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(MONTH_PAGE_COUNT - 1))
                        }
                    },
                    enabled = pagerState.currentPage < MONTH_PAGE_COUNT - 1,
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = tr("下个月"))
                }
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).clipToBounds(),
                key = { it },
            ) { page ->
                val ym = baseYm.plusMonths((page - MONTH_BASE_PAGE).toLong())
                MonthPage(
                    ym = ym,
                    records = records,
                    budgets = budgets,
                    catMap = catMap,
                    isCurrentMonth = ym == baseYm,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    onAdd = onAdd,
                    todayRecords = todayRecords,
                    onOpenReceipt = { showReceipt = true },
                )
            }
        }
    }

    if (showMonthPicker) {
        MonthPickerDialog(
            initialYear = pickerYear,
            selectedYm = currentYm,
            currentYm = baseYm,
            earliestYm = earliestYm,
            monthCounts = monthCounts,
            minYear = baseYm.year - MONTH_BACK_YEARS,
            // v1.37：不能选未来年份（不能滑到 / 选到还没到的月份）
            maxYear = baseYm.year,
            onDismiss = { showMonthPicker = false },
            onPick = { ym ->
                showMonthPicker = false
                jumpTo(ym)
            },
        )
    }

    if (showReceipt) {
        ReceiptDialog(
            days = receiptDays,
            initialPage = 0,
            catMap = catMap,
            onDismiss = { showReceipt = false },
        )
    }
}

@Composable
private fun MonthPickerDialog(
    initialYear: Int,
    selectedYm: YearMonth,
    currentYm: YearMonth,
    earliestYm: YearMonth?,
    monthCounts: Map<YearMonth, Int>,
    minYear: Int,
    maxYear: Int,
    onDismiss: () -> Unit,
    onPick: (YearMonth) -> Unit,
) {
    var year by remember(initialYear) { mutableIntStateOf(initialYear.coerceIn(minYear, maxYear)) }
    val years = remember(minYear, maxYear) { (maxYear downTo minYear).toList() }
    val yearState = rememberLazyListState(initialFirstVisibleItemIndex = (maxYear - year).coerceAtLeast(0))
    LaunchedEffect(year) {
        val idx = (maxYear - year).coerceIn(0, years.lastIndex)
        if (kotlin.math.abs(yearState.firstVisibleItemIndex - idx) > 2) yearState.scrollToItem(idx.coerceAtLeast(0))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("选择年月")) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { year = (year - 1).coerceAtLeast(minYear) }, enabled = year > minYear) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = tr("上一年"))
                    }
                    Text(
                        tr("%s年").replace("%s", year.toString()),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { year = (year + 1).coerceAtMost(maxYear) }, enabled = year < maxYear) {
                        Icon(Icons.Default.ChevronRight, contentDescription = tr("下一年"))
                    }
                }
                LazyRow(state = yearState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(years) { y ->
                        val selected = y == year
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { year = y },
                        ) {
                            Text(
                                tr("%s年").replace("%s", y.toString()),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onPick(currentYm) }) { Text(tr("回到本月")) }
                    if (earliestYm != null) {
                        TextButton(onClick = { onPick(earliestYm) }) { Text(tr("最早一笔")) }
                    }
                }
                for (row in 0 until 4) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (col in 0 until 3) {
                            val m = row * 3 + col + 1
                            val ym = YearMonth.of(year, m)
                            val isFuture = DateBounds.isFutureMonth(ym, currentYm)
                            val count = monthCounts[ym] ?: 0
                            val isSelected = ym == selectedYm
                            val isCurrent = ym == currentYm
                            val bg = when {
                                isFuture -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f)
                                isSelected -> MaterialTheme.colorScheme.primary
                                count > 0 -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            }
                            val fg = when {
                                isFuture -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                isSelected -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = bg,
                                contentColor = fg,
                                border = if (isCurrent && !isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                                modifier = Modifier.weight(1f).clickable(enabled = !isFuture) { onPick(ym) },
                            ) {
                                Column(
                                    Modifier.padding(vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        tr("%s月").replace("%s", m.toString()),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isSelected || count > 0) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    Text(
                                        when {
                                            isFuture -> tr("未到")
                                            count > 0 -> tr("%s笔").replace("%s", count.toString())
                                            else -> "—"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) fg.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    tr("带底色和笔数的月份有账单，点一下就能直接跳过去。"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("关闭")) } },
    )
}

@Composable
private fun MonthPage(
    ym: YearMonth,
    records: List<TxRecord>,
    budgets: Map<String, Long>,
    catMap: Map<Long, Category>,
    isCurrentMonth: Boolean,
    onEdit: (TxRecord) -> Unit,
    onDelete: (TxRecord) -> Unit,
    onAdd: (Long) -> Unit,
    todayRecords: List<TxRecord>,
    onOpenReceipt: () -> Unit,
) {
    val monthKey = ym.toString()
    val start = ym.startMillis()
    val end = ym.endMillis()
    val monthRecords = remember(records, monthKey) { records.filter { it.timeMillis in start until end } }
    val expenseTotal = monthRecords.filter { it.type == TYPE_EXPENSE }.sumOf { it.amountCents }
    val incomeTotal = monthRecords.filter { it.type == TYPE_INCOME }.sumOf { it.amountCents }
    val budget = budgets[monthKey] ?: 0L
    val grouped = remember(monthRecords) {
        monthRecords.groupBy { it.timeMillis.toLocalDate() }.toList().sortedByDescending { it.first }
    }
    val hidden = LocalHideAmounts.current
    // 连续记账天数：今天记了就从今天倒数，今天还没记就从昨天倒数（断了不清零、不惩罚）
    val streak = remember(records) {
        val days = records.map { it.timeMillis.toLocalDate() }.toSet()
        var d = LocalDate.now()
        if (d !in days) d = d.minusDays(1)
        var n = 0
        while (d in days) {
            n++
            d = d.minusDays(1)
        }
        n
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "hero-$monthKey") {
            HeroCard(
                ym = ym,
                expenseTotal = expenseTotal,
                incomeTotal = incomeTotal,
                count = monthRecords.size,
                budget = budget,
                isCurrentMonth = isCurrentMonth,
            )
        }
        if (isCurrentMonth) {
            // 每日小票入口（借鉴阿福 / 团团 / 咔皮的“今日小票”仪式感）
            item(key = "receipt-entry") {
                ReceiptTeaserCard(todayRecords = todayRecords, onClick = onOpenReceipt)
            }
            // 温柔的连记：只在“有记录”时鼓励，不显示断签惩罚（借鉴 Duolingo streak 的伦理反思）
            if (streak > 0) {
                item(key = "streak-pill") {
                    val todayDone = todayRecords.isNotEmpty()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("🔥", fontSize = 13.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                todayDone && streak >= 2 -> tr("已连续记账 $streak 天 · 今天也记好啦")
                                todayDone -> tr("新的开始 · 今天记下了第 1 天")
                                else -> tr("已连续记账 $streak 天 · 今天记一笔就接上啦")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (monthRecords.isEmpty()) {
            item(key = "empty-$monthKey") {
                SectionCard(Modifier.padding(top = 10.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("🧾", fontSize = 40.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            tr("这个月还没有记账"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr("点下面按钮记第一笔，或到「我的 → 账单导入」导入微信 / 支付宝账单"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = {
                            val date = if (isCurrentMonth) System.currentTimeMillis()
                            else ym.atDay(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            onAdd(date)
                        }) { Text(tr("＋ 记第一笔")) }
                    }
                }
            }
        } else {
            grouped.forEach { (date, list) ->
                val dayExpense = list.filter { it.type == TYPE_EXPENSE }.sumOf { it.amountCents }
                val dayIncome = list.filter { it.type == TYPE_INCOME }.sumOf { it.amountCents }
                item(key = "header-$monthKey-$date") {
                    Row(
                        Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            formatDateHeader(date),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (dayExpense > 0) {
                            Text(
                                if (hidden) tr("支出 ¥••••") else tr("支出 ${centsToYuan(dayExpense)}"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (dayExpense > 0 && dayIncome > 0) Spacer(Modifier.width(8.dp))
                        if (dayIncome > 0) {
                            Text(
                                if (hidden) tr("收入 +¥••••") else tr("收入 +${centsToYuan(dayIncome)}"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                // 每条明细：首次出现错峰上滑淡入；左滑露出右侧删除按钮，点按钮才删除（底部可撤销）
                itemsIndexed(list, key = { _, rec -> "$monthKey-${rec.id}" }) { idx, rec ->
                    val enter = remember { Animatable(0f) }
                    LaunchedEffect(rec.id) {
                        delay(idx.coerceAtMost(10) * 36L)
                        enter.animateTo(1f, tween(durationMillis = 380, easing = FastOutSlowInEasing))
                    }
                    Box(
                        Modifier
                            .animateItem()
                            .graphicsLayer {
                                alpha = enter.value
                                translationY = (1f - enter.value) * 28.dp.toPx()
                            },
                    ) {
                        SwipeToDeleteRecord(
                            rec = rec,
                            category = catMap[rec.categoryId],
                            onEdit = onEdit,
                            onDelete = onDelete,
                        )
                    }
                }
            }
        }
    }
}

/**
 * v1.21：手指向左滑一下，卡片跟着向左移，右侧露出红色「删除」按钮，不会直接删除；
 * 必须再点一下这个按钮才会真正删除（删除后底部仍可撤销）。
 */
/** v1.21：向左拖为负，卡片可移动范围 [-revealPx, 0]，右侧露出删除按钮。 */
internal fun swipeDeleteDragOffset(current: Float, delta: Float, revealPx: Float): Float =
    (current + delta).coerceIn(-revealPx, 0f)

/** 向左滑过 42% 或快速左滑（velocity 为负）时展开，否则收回。 */
internal fun swipeDeleteShouldOpen(offsetX: Float, velocity: Float, revealPx: Float): Boolean =
    offsetX < -revealPx * 0.42f || velocity < -650f

@Composable
private fun SwipeToDeleteRecord(
    rec: TxRecord,
    category: Category?,
    onEdit: (TxRecord) -> Unit,
    onDelete: (TxRecord) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val revealPx = with(density) { 92.dp.toPx() }
    var expanded by remember(rec.id) { mutableStateOf(false) }
    // v1.22：拖动时用单个 Float 状态同步更新（每个像素都 launch 协程会互相抢 Animatable，手感发涩）
    var offsetX by remember(rec.id) { mutableFloatStateOf(0f) }
    val settleJob = remember(rec.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val snapSpec = spring<Float>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
    fun settle(open: Boolean) {
        expanded = open
        val target = if (open) -revealPx else 0f
        settleJob.value?.cancel()
        settleJob.value = scope.launch {
            Animatable(offsetX).animateTo(target, snapSpec) { offsetX = value }
        }
    }
    val dragState = rememberDraggableState { delta ->
        settleJob.value?.cancel()
        offsetX = swipeDeleteDragOffset(offsetX, delta, revealPx)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.errorContainer),
    ) {
        // 右侧露出的删除按钮：只有它被点击才会删除
        Row(
            Modifier.matchParentSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(92.dp)
                    .background(scheme.error)
                    .clickable(enabled = expanded) {
                        settle(false)
                        onDelete(rec)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.onError)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tr("删除"),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onError,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        // 明细本体：手指向左滑时卡片左移露出右侧按钮，点击删除按钮以外的区域只会收起
        Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .background(scheme.surface)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    onDragStopped = { velocity ->
                        // 向左滑 delta/velocity 为负：滑过阈值或快速左滑才展开；向右滑收回
                        settle(swipeDeleteShouldOpen(offsetX, velocity, revealPx))
                    },
                ),
        ) {
            TxItem(rec, category) {
                if (expanded) settle(false) else onEdit(rec)
            }
        }
    }
}

@Composable
private fun HeroCard(
    ym: YearMonth,
    expenseTotal: Long,
    incomeTotal: Long,
    count: Int,
    budget: Long,
    isCurrentMonth: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(shape)
            .background(scheme.primaryContainer)
            .then(drawAuroraBackdrop(scheme))
            .touchGlow(Color.White),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("${ym.monthValue}月支出"),
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                )
                if (count > 0) {
                    Text(
                        tr("本月已记 $count 笔"),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onPrimaryContainer.copy(alpha = 0.78f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(scheme.onPrimaryContainer.copy(alpha = 0.10f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            AnimatedMoney(
                cents = expenseTotal,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onPrimaryContainer,
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        tr("收入"),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onPrimaryContainer.copy(alpha = 0.75f),
                    )
                    AnimatedMoney(
                        cents = incomeTotal,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onPrimaryContainer,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        tr("结余"),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onPrimaryContainer.copy(alpha = 0.75f),
                    )
                    AnimatedMoney(
                        cents = incomeTotal - expenseTotal,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onPrimaryContainer,
                    )
                }
            }
            if (budget > 0) {
                Spacer(Modifier.height(14.dp))
                val over = expenseTotal > budget
                val ratio = (expenseTotal.toFloat() / budget.toFloat()).coerceIn(0f, 1f)
                val fill = if (over) {
                    Brush.horizontalGradient(listOf(scheme.error, Color(0xFFFF8A65)))
                } else {
                    Brush.horizontalGradient(listOf(scheme.primary, scheme.tertiary))
                }
                AuroraProgressBar(
                    progress = ratio,
                    fill = fill,
                    track = scheme.onPrimaryContainer.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth()) {
                    val pct = (expenseTotal * 100 / budget).toInt()
                    val hidden = LocalHideAmounts.current
                    Text(
                        if (hidden) tr("预算 ¥•••• · 已用 $pct%") else tr("预算 ${centsToYuan(budget)} · 已用 $pct%"),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        when {
                            hidden -> if (over) tr("已超支") else tr("还有结余")
                            over -> tr("超支 ${centsToYuan(expenseTotal - budget)}")
                            else -> tr("剩余 ${centsToYuan(budget - expenseTotal)}")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onPrimaryContainer,
                    )
                }
            } else if (isCurrentMonth) {
                Spacer(Modifier.height(8.dp))
                Text(
                    tr("还没设置本月预算，可在「我的」里设置"),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onPrimaryContainer.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, onQueryChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .focusRequester(focusRequester),
        placeholder = { Text(tr("搜备注 / 商户 / 分类 / 金额")) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = tr("清空"))
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(50),
    )
}

@Composable
private fun SearchResults(
    records: List<TxRecord>,
    catMap: Map<Long, Category>,
    query: String,
    onEdit: (TxRecord) -> Unit,
    onDelete: (TxRecord) -> Unit,
) {
    val q = query.trim().lowercase()
    val filtered = remember(records, q) {
        if (q.isEmpty()) records.take(60)
        else records.filter { rec ->
            val cat = catMap[rec.categoryId]
            val amount = centsToYuan(rec.amountCents)
            val hay = listOf(
                rec.note,
                rec.merchant,
                cat?.let { tr(it.name) } ?: "",
                cat?.emoji ?: "",
                amount,
                amount.replace("¥", "").replace(",", ""),
                (rec.amountCents / 100).toString(),
                formatDateHeader(rec.timeMillis.toLocalDate()),
            ).joinToString(" ").lowercase()
            hay.contains(q)
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp),
    ) {
        item {
            Text(
                if (q.isEmpty()) tr("全部记录 · 最近 ${filtered.size} 笔") else tr("找到 ${filtered.size} 笔"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        if (filtered.isEmpty()) {
            item {
                SectionCard(Modifier.padding(top = 8.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("🔍", fontSize = 36.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (q.isEmpty()) tr("还没有任何记录") else tr("没有找到「$query」相关的记录"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr("换个关键词试试，或点右上角 × 清空搜索"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            itemsIndexed(filtered, key = { _, r -> r.id }) { idx, rec ->
                Column(Modifier.animateItem()) {
                    // 同一天只显示一次日期头
                    val prevDate = filtered.getOrNull(idx - 1)?.timeMillis?.toLocalDate()
                    if (idx == 0 || prevDate != rec.timeMillis.toLocalDate()) {
                        Text(
                            formatDateHeader(rec.timeMillis.toLocalDate()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    SwipeToDeleteRecord(rec = rec, category = catMap[rec.categoryId], onEdit = onEdit, onDelete = onDelete)
                }
            }
        }
    }
}