package com.pda.app.ui.receivereport

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pda.app.data.api.model.ReceivedBatch
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.AppStrings
import com.pda.app.ui.i18n.LocalAppLanguage
import com.pda.app.ui.i18n.LocalAppStrings
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
private val StatusDot = Color(0xFF1D9E75)
private const val NO_VALUE = "—"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveReportScreen(
    onBack: () -> Unit,
    onOpenBatch: (batchId: Int, batchNumber: String) -> Unit,
    viewModel: ReceiveReportViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val productState by viewModel.productState.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val strings = LocalAppStrings.current
    val locale = LocalAppLanguage.current.locale

    // 每次进入本页（含从批次详情返回、熄屏后回到前台）只刷新当前页签；已有列表时静默刷新避免闪屏。
    // 转屏也会触发：码头收货照常静默刷新；产品收货 30 秒内加载过就不刷新，刷新时也保留已加载的页。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onEnter() }

    // 放在页签切换之外：切页签再切回来各自的滚动位置还在（rememberLazyListState 可存档，转屏也保留）
    val dockListState = rememberLazyListState()
    val productListState = rememberLazyListState()

    Scaffold(
        topBar = { PdaTopBar(title = strings.report_title, onBack = onBack) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
                ReportTab.entries.forEach { tab ->
                    Tab(
                        selected = tab == selectedTab,
                        onClick = { viewModel.selectTab(tab) },
                        text = {
                            Text(
                                when (tab) {
                                    // 与首页码头收货磁贴同名
                                    ReportTab.Dock -> strings.home_dockReceive
                                    ReportTab.Products -> strings.report_tabProducts
                                }
                            )
                        }
                    )
                }
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when (selectedTab) {
                    ReportTab.Dock -> DockTab(
                        state = uiState,
                        listState = dockListState,
                        strings = strings,
                        locale = locale,
                        onRetry = { viewModel.load(showLoading = true) },
                        onOpenBatch = onOpenBatch
                    )
                    ReportTab.Products -> ProductTab(
                        state = productState,
                        listState = productListState,
                        strings = strings,
                        locale = locale,
                        onRetry = viewModel::retryProducts,
                        onLoadMore = viewModel::loadMoreProducts
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockTab(
    state: ReceiveReportUiState,
    listState: LazyListState,
    strings: AppStrings,
    locale: Locale,
    onRetry: () -> Unit,
    onOpenBatch: (batchId: Int, batchNumber: String) -> Unit
) {
    when (state) {
        is ReceiveReportUiState.Loading -> CenteredMessage(strings.common_loading)
        is ReceiveReportUiState.Empty -> CenteredMessage(strings.report_empty)
        is ReceiveReportUiState.Error -> when (state.reason) {
            DockError.NoWarehouse -> CenteredMessage(strings.home_selectWarehouseFirst)
            DockError.LoadFailed -> CenteredError(strings.report_loadFailed, strings.common_retry, onRetry)
        }
        is ReceiveReportUiState.Success ->
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                state.days.forEach { day ->
                    stickyHeader(key = "header-${day.date}") {
                        val total = day.batches.sumOf { it.itemCount }
                        DayHeader(
                            label = dayHeaderLabel(day.kind, day.date, strings, locale),
                            summary = strings.report_daySummary(day.batches.size, total)
                        )
                    }
                    items(day.batches, key = { it.receivingBatchId }) { batch ->
                        BatchRow(batch, onClick = { onOpenBatch(batch.receivingBatchId, batch.batchNumber) })
                        HorizontalDivider()
                    }
                }
            }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProductTab(
    state: ProductReceivingUiState,
    listState: LazyListState,
    strings: AppStrings,
    locale: Locale,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit
) {
    when (state) {
        ProductReceivingUiState.Idle, ProductReceivingUiState.Loading -> CenteredMessage(strings.common_loading)
        ProductReceivingUiState.NoPermission -> CenteredMessage(strings.report_productNoPermission)
        ProductReceivingUiState.Empty -> CenteredMessage(strings.report_productEmpty)
        ProductReceivingUiState.Error -> CenteredError(strings.report_loadFailed, strings.common_retry, onRetry)
        is ProductReceivingUiState.Success ->
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                state.days.forEach { day ->
                    stickyHeader(key = "product-header-${day.date}") {
                        DayHeader(
                            label = dayHeaderLabel(day.kind, day.date, strings, locale),
                            summary = if (day.countIsPartial) strings.itemCountAtLeast(day.count)
                            else strings.itemCount(day.count)
                        )
                    }
                    itemsIndexed(day.entries, key = { index, entry -> productRowKey(entry, day.date, index) }) { _, entry ->
                        ProductRow(entry)
                        HorizontalDivider()
                    }
                }
                if (state.hasMore) {
                    item(key = "load-more") {
                        LoadMoreFooter(
                            loading = state.loadingMore,
                            failed = state.loadMoreFailed,
                            strings = strings,
                            onLoadMore = onLoadMore
                        )
                    }
                }
            }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CenteredError(message: String, retryLabel: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            TextButton(onClick = onRetry) { Text(retryLabel) }
        }
    }
}

private fun dayHeaderLabel(kind: DayKind, date: LocalDate, strings: AppStrings, locale: Locale): String = when (kind) {
    DayKind.Today -> strings.report_today
    DayKind.Yesterday -> strings.report_yesterday
    DayKind.Older -> date.format(DateTimeFormatter.ofPattern("MMM d", locale))
}

@Composable
private fun DayHeader(label: String, summary: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.weight(1f)
        )
        Text(
            summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

@Composable
private fun BatchRow(batch: ReceivedBatch, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(StatusDot))
        Box(modifier = Modifier.width(10.dp))
        Text(
            batch.batchNumber,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            batch.receivedAt.format(TIME_FORMAT),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Box(modifier = Modifier.width(10.dp))
        Text(
            batch.itemCount.toString(),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(24.dp)
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 列表 key：标签号已去重、唯一；没有标签号的按当天内位置，前缀不同不会与标签号冲突。 */
private fun productRowKey(entry: RecentEntry, date: LocalDate, index: Int): String =
    entry.label?.let { "label:$it" } ?: "row:$date:$index"

/** 一条产品收货明细（只读，不可点）。 */
@Composable
private fun ProductRow(entry: RecentEntry) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            entry.at?.format(TIME_FORMAT) ?: NO_VALUE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(48.dp).padding(top = 2.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.sku ?: NO_VALUE,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                entry.customer?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
            Text(
                entry.serialNumber ?: NO_VALUE,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            entry.trackingNumber?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LoadMoreFooter(loading: Boolean, failed: Boolean, strings: AppStrings, onLoadMore: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            if (failed) {
                Text(
                    strings.report_loadFailed,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            TextButton(onClick = onLoadMore) { Text(strings.report_loadMore) }
        }
    }
}
