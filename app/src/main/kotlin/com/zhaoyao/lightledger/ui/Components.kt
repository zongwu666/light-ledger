package com.zhaoyao.lightledger.ui

import com.zhaoyao.lightledger.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import com.zhaoyao.lightledger.util.centsToPlain
import com.zhaoyao.lightledger.util.centsToYuan
import com.zhaoyao.lightledger.util.formatTime

val CatColors = listOf(
    Color(0xFFEF9A9A), Color(0xFFFFB74D), Color(0xFFFFD54F), Color(0xFF81C784), Color(0xFF4DB6AC),
    Color(0xFF64B5F6), Color(0xFF9575CD), Color(0xFFF06292), Color(0xFFA1887F), Color(0xFF90A4AE),
)

fun categoryColor(cat: Category?): Color {
    if (cat == null) return CatColors.last()
    val idx = ((cat.sortOrder % CatColors.size) + CatColors.size) % CatColors.size
    return CatColors[idx]
}

fun shortYuan(cents: Long): String {
    val plain = centsToPlain(cents).trimEnd('0').trimEnd('.')
    return "¥$plain"
}

@Composable
fun TxItem(record: TxRecord, category: Category?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .bounceClick(scaleDown = 0.97f) { onClick() }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(categoryColor(category).copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text(category?.emoji ?: "📦", style = MaterialTheme.typography.titleMedium) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                tr(category?.name ?: "未分类"),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            val sub = listOf(record.merchant, record.note)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            val sign = if (record.type == TYPE_INCOME) "+" else "-"
            val color = if (record.type == TYPE_INCOME) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurface
            Text(
                if (LocalHideAmounts.current) "$sign¥••••" else "$sign${centsToYuan(record.amountCents)}",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
            Text(
                formatTime(record.timeMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}