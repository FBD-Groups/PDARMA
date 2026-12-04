package com.pda.app.ui.mystats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pda.app.ui.i18n.LocalAppStrings

/** 最多显示这么多个横轴标签，其余留空，避免挤在一起。 */
private const val MAX_AXIS_LABELS = 8

/** 单系列柱状图。点柱子在上方显示「标签：N 件」。 */
@Composable
fun BarChart(bars: List<Bar>, modifier: Modifier = Modifier) {
    if (bars.isEmpty()) return
    val s = LocalAppStrings.current
    var selected by remember(bars) { mutableStateOf<Int?>(null) }
    val max = bars.maxOf { it.count }.coerceAtLeast(1)
    val barColor = MaterialTheme.colorScheme.primary
    val labelStep = ((bars.size + MAX_AXIS_LABELS - 1) / MAX_AXIS_LABELS).coerceAtLeast(1)

    Column(modifier.fillMaxWidth()) {
        Text(
            text = selected?.let { s.stats_barValue(bars[it].label, bars[it].count) } ?: s.stats_tapBar,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().height(120.dp), verticalAlignment = Alignment.Bottom) {
            bars.forEachIndexed { i, bar ->
                val description = s.stats_barValue(bar.label, bar.count)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { selected = i }
                        .semantics { contentDescription = description }
                        .padding(horizontal = 1.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    if (bar.count > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(bar.count.toFloat() / max)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(if (selected == null || selected == i) barColor else barColor.copy(alpha = 0.45f))
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            bars.forEachIndexed { i, bar ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (i % labelStep == 0) {
                        Text(
                            text = bar.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            // 标签可以比一根柱子宽，相邻的格子是空的，不会重叠
                            modifier = Modifier.wrapContentWidth(unbounded = true)
                        )
                    }
                }
            }
        }
    }
}

/** 按客户：名称 + 数字直接写在横条上方；「其他」用中性色。 */
@Composable
fun CustomerBars(rows: List<CustomerShare>, modifier: Modifier = Modifier) {
    val s = LocalAppStrings.current
    val max = (rows.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { r ->
            val name = when {
                r.isOther -> s.stats_other
                r.name == null -> s.stats_noCustomer
                else -> r.name
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(r.count.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth(r.count.toFloat() / max)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (r.isOther) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
                )
            }
        }
    }
}
