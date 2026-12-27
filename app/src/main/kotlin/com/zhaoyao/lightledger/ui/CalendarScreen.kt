package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.util.DateBounds
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.formatDateHeader
import com.zhaoyao.lightledger.util.monthKeyOf
import com.zhaoyao.lightledger.util.toCn
import com.zhaoyao.lightledger.util.toLocalDate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

private const val CAL_BACK_MONTHS = 120
// v1.37：只允许翻到当前月，不能滑到未来月份
private const val CAL_PAGE_COUNT = CAL_BACK_MONTHS + 1
private const val CAL_BASE_PAGE = CAL_BACK_MONTHS

private fun dayLabel(cents: Long): String {
    val y = cents / 100
    return if (y >= 10000) String.format(Locale.CHINA, tr("¥%.1f万"), y / 10000.0)
    else if (cents % 100 == 0L) "¥$y"
    else String.format(Locale.CHINA, "¥%.1f", cents / 100.0)
}

@Composable
fun CalendarScreen(records: List<TxRecord>, categories: List<Category>, onEdit: (TxRecord) -> Unit) {
    val today = LocalDate.now()
    val baseYm = remember { YearMonth.from(today) }
    val pagerState = rememberPagerState(initialPage = CAL_BASE_PAGE) { CAL_PAGE_COUNT }
    val scope = rememberCoroutineScope()
    var selectedIso by rememberSaveable { mutableStateOf(today.toString()) }
    val catMap = remember(categories) { categories.associateBy { it.id } }
    val haptic = LocalHapticFeedback.current
    val hidden = LocalHideAmounts.current
    val ym = baseYm.plusMonths((pagerState.currentPage - CAL_BASE_PAGE).toLong())
    val rawSelectedDate = LocalDate.parse(selectedIso)
    // v1.37：未来日期不能选中；若旧状态里残留未来日期，自动回到今天
    val selectedDate = DateBounds.clampNotFuture(rawSelectedDate, today)

    // 滑到新的月份停稳后：轻震一下；若选中的日期不在这个月，自动跳到今天（同月）或 1 号
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage to pagerState.isScrollInProgress }
            .filter { !it.second }
            .map { it.first }
            .distinctUntilChanged()
            .drop(1)
            .collect { page ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val newYm = baseYm.plusMonths((page - CAL_BASE_PAGE).toLong())
                if (YearMonth.from(selectedDate) != newYm) {
                    selectedIso = (if (YearMonth.from(today) == newYm) today else newYm.atDay(1)).toString()
                }
            }
    }

    val selectedRecords = remember(records, selectedIso) {
        records.filter { it.timeMillis.toLocalDate() == selectedDate }
    }
    val selectedExpense = selectedRecords.filter { it.type == TYPE_EXPENSE }.sumOf { it.amountCents }
    val selectedIncome = selectedRecords.filter { it.type == TYPE_INCOME }.sumOf { it.amountCents }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 100.dp),
    ) {
        Text(tr("日历"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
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
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ym.toCn(), style = MaterialTheme.typography.titleMedium)
                Text(
                    tr("左右滑动切换月份"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    scope.launch {
                        pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(CAL_PAGE_COUNT - 1))
                    }
                },
                enabled = pagerState.currentPage < CAL_PAGE_COUNT - 1,
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = tr("下个月"))
            }
        }

        // 星期表头
        val weekNames = listOf(tr("一"), tr("二"), tr("三"), tr("四"), tr("五"), tr("六"), tr("日"))
        Row(Modifier.fillMaxWidth()) {
            weekNames.forEach { w ->
                Text(
                    w,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        // 可左右滑动切换月份的日历网格
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(338.dp),
            key = { it },
        ) { page ->
            MonthGrid(
                ym = baseYm.plusMonths((page - CAL_BASE_PAGE).toLong()),
                records = records,
                selectedDate = selectedDate,
                today = today,
                hidden = hidden,
                onSelect = { date ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    selectedIso = date.toString()
                },
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            tr("格子颜色越深，当天花得越多 · 左右滑动切换月份"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatDateHeader(selectedDate),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (selectedExpense > 0) {
                Text(
                    if (hidden) tr("支出 ¥••••") else tr("支出 ${centsToYuan(selectedExpense)}"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selectedIncome > 0) {
                Spacer(Modifier.width(4.dp))
                Text(
                    if (hidden) tr("收 +¥••••") else tr("收 +${centsToYuan(selectedIncome)}"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // 切换日期时，当天明细淡入淡出
        Crossfade(targetState = selectedIso, animationSpec = tween(240), label = "day_detail") { iso ->
            val date = LocalDate.parse(iso)
            val list = remember(records, iso) { records.filter { it.timeMillis.toLocalDate() == date } }
            Column {
                if (list.isEmpty()) {
                    Text(
                        tr("这天没有记录，点右下角「记一笔」可以在当天补记。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    list.forEach { rec ->
                        TxItem(rec, catMap[rec.categoryId]) { onEdit(rec) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(
    ym: YearMonth,
    records: List<TxRecord>,
    selectedDate: LocalDate,
    today: LocalDate,
    hidden: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    val monthKey = ym.toString()
    val first = ym.atDay(1)
    val offset = (first.dayOfWeek.value + 6) % 7
    val days = ym.lengthOfMonth()
    val scheme = MaterialTheme.colorScheme
    val expenseByDay = remember(records, monthKey) {
        records.filter { it.type == TYPE_EXPENSE && monthKeyOf(it.timeMillis) == monthKey }
            .groupBy { it.timeMillis.toLocalDate() }
            .mapValues { e -> e.value.sumOf { it.amountCents } }
    }
    val maxDay = remember(expenseByDay) { expenseByDay.values.maxOrNull() ?: 0L }
    Column {
        for (row in 0 until 6) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val dayIndex = row * 7 + col - offset + 1
                    if (dayIndex in 1..days) {
                        val date = ym.atDay(dayIndex)
                        val cents = expenseByDay[date] ?: 0L
                        val isSelected = date == selectedDate
                        val isToday = date == today
                        val isFuture = DateBounds.isFutureDate(date, today)
                        val heat = if (maxDay > 0 && cents > 0) (cents.toFloat() / maxDay).coerceIn(0.16f, 1f) else 0f
                        val targetBg = when {
                            isSelected -> scheme.primaryContainer
                            isToday -> scheme.surfaceContainerHigh
                            heat > 0f -> scheme.primary.copy(alpha = 0.08f + 0.28f * heat)
                            else -> Color.Transparent
                        }
                        val bg by animateColorAsState(targetBg, tween(240), label = "day_bg")
                        val scale by animateFloatAsState(
                            targetValue = if (isSelected) 1.07f else 1f,
                            animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                            label = "day_scale",
                        )
                        val fg = when {
                            isFuture -> scheme.onSurface.copy(alpha = 0.3f)
                            isSelected -> scheme.onPrimaryContainer
                            else -> scheme.onSurface
                        }
                        Column(
                            Modifier
                                .weight(1f)
                                .height(56.dp)
                                .padding(2.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .clickable(enabled = !isFuture) { onSelect(date) }
                                .padding(top = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "$dayIndex",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = fg,
                            )
                            if (cents > 0) {
                                Text(
                                    if (hidden) "•••" else dayLabel(cents),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) fg else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    } else {
                        Box(Modifier.weight(1f).height(56.dp))
                    }
                }
            }
        }
    }
}