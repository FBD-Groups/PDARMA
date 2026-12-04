package com.pda.app.ui.mystats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.AppStrings
import com.pda.app.ui.i18n.LocalAppStrings

@Composable
fun MyStatsScreen(onBack: () -> Unit, viewModel: MyStatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    MyStatsContent(state = state, onBack = onBack, onRange = viewModel::selectRange, onRetry = viewModel::retry)
}

@Composable
private fun MyStatsContent(
    state: MyStatsUiState,
    onBack: () -> Unit,
    onRange: (StatsRange) -> Unit,
    onRetry: () -> Unit
) {
    val s = LocalAppStrings.current
    Scaffold(topBar = { PdaTopBar(title = s.stats_title, onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.content == StatsContent.NoPermission) {
                Text(s.stats_noPermission, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                return@Column
            }
            RangeSelector(selected = state.range, onSelect = onRange)
            Text(s.stats_scopeNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (val c = state.content) {
                StatsContent.Loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                StatsContent.Error -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.stats_loadFailed, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetry) { Text(s.common_retry) }
                }
                is StatsContent.Ready -> StatsBody(c.stats)
                StatsContent.NoPermission -> Unit
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeSelector(selected: StatsRange, onSelect: (StatsRange) -> Unit) {
    val s = LocalAppStrings.current
    val ranges = StatsRange.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ranges.forEachIndexed { i, r ->
            SegmentedButton(
                selected = r == selected,
                onClick = { onSelect(r) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = ranges.size)
            ) { Text(r.label(s)) }
        }
    }
}

private fun StatsRange.label(s: AppStrings): String = when (this) {
    StatsRange.Today -> s.stats_today
    StatsRange.Week -> s.stats_week
    StatsRange.Month -> s.stats_month
}

@Composable
private fun StatsBody(stats: MyStats) {
    val s = LocalAppStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard(s.stats_items, stats.receiving.toString(), Modifier.weight(1f))
            MetricCard(s.stats_packages, stats.dock.toString(), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard(s.stats_customers, stats.customerCount.toString(), Modifier.weight(1f))
            MetricCard(s.stats_perHour, formatPerHour(stats.itemsPerHour), Modifier.weight(1f))
        }
        if (stats.receiving == 0) {
            Text(s.stats_empty, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            SectionCard(s.stats_byTime) { BarChart(stats.bars) }
            SectionCard(s.stats_byCustomer) { CustomerBars(stats.customers) }
            if (stats.recent.isNotEmpty()) {
                SectionCard(s.stats_recent) {
                    stats.recent.forEachIndexed { i, e ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        RecentRow(e, stats.range)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    OutlinedCard(modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

private val RECENT_TIME_WIDTH = 84.dp

@Composable
private fun RecentRow(e: RecentEntry, range: StatsRange) {
    val s = LocalAppStrings.current
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                recentTime(e.at, range),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(RECENT_TIME_WIDTH)
            )
            Text(
                e.sku ?: "—",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            "${e.serialNumber ?: "—"} · ${e.customer ?: s.stats_noCustomer}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = RECENT_TIME_WIDTH)
        )
    }
}
