package com.pda.app.ui.receivereport

import com.pda.app.data.api.model.ReceivedBatch
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.TrendBucket
import java.time.LocalDate

/** Day-header kind; the visible label is formatted in the Composable (locale-aware). */
enum class DayKind { Today, Yesterday, Older }

/** Receive Report 中的一天分组：分类 + 日期 + 该天的批次（按收货时间倒序）。 */
data class ReceiveReportDay(
    val kind: DayKind,
    val date: LocalDate,
    val batches: List<ReceivedBatch>
)

/**
 * 产品收货的一天分组：该天本人录入的产品明细（按时间倒序）。
 * [count] 是表头件数：有当天总数时用总数，否则是已加载条数；
 * [countIsPartial] 表示当天还有没加载的明细、[count] 只是下限，表头显示「N+ 件」。
 */
data class ProductReceivingDay(
    val kind: DayKind,
    val date: LocalDate,
    val entries: List<RecentEntry>,
    val count: Int = entries.size,
    val countIsPartial: Boolean = false
)

/**
 * 纯函数（可单测）：把已收货批次过滤到最近三天（today、today-1、today-2），
 * 按天倒序分组，每天内按收货时间倒序。标签文案由 UI 层按语言格式化。
 */
fun buildReceiveReport(batches: List<ReceivedBatch>, today: LocalDate): List<ReceiveReportDay> {
    val windowStart = today.minusDays(2)
    return batches
        .filter { val d = it.receivedAt.toLocalDate(); !d.isBefore(windowStart) && !d.isAfter(today) }
        .groupBy { it.receivedAt.toLocalDate() }
        .toSortedMap(compareByDescending { it })
        .map { (date, list) ->
            ReceiveReportDay(
                kind = dayKind(date, today),
                date = date,
                batches = list.sortedByDescending { it.receivedAt }
            )
        }
}

/**
 * 同 [buildReceiveReport] 的三天窗口与分组规则；时间解析不出来的明细放不进任何一天，丢弃。
 *
 * 明细按时间倒序分页，还有下一页（[hasMore]）时最早那一天只加载了一部分，
 * 所以表头件数优先取 [dayTotals]（daily-throughput 按天的总数，与首页卡片同口径）。
 * 某天没有总数（请求失败）时退回已加载条数，最早那天在 [hasMore] 时标成「N+」。
 */
fun buildProductReport(
    entries: List<RecentEntry>,
    today: LocalDate,
    dayTotals: Map<LocalDate, Int>? = null,
    hasMore: Boolean = false
): List<ProductReceivingDay> {
    val windowStart = today.minusDays(2)
    val groups = entries
        .mapNotNull { e -> e.at?.let { at -> at to e } }
        .filter { (at, _) -> val d = at.toLocalDate(); !d.isBefore(windowStart) && !d.isAfter(today) }
        .groupBy({ (at, _) -> at.toLocalDate() })
        .toSortedMap(compareByDescending { it })
        .toList()
    return groups.mapIndexed { index, (date, list) ->
        val loaded = list.size
        val total = dayTotals?.get(date)
        ProductReceivingDay(
            kind = dayKind(date, today),
            date = date,
            entries = list.sortedByDescending { (at, _) -> at }.map { (_, e) -> e },
            // 总数与明细是两次请求，中间有新录入时总数可能偏小，取较大的
            count = if (total != null) maxOf(total, loaded) else loaded,
            countIsPartial = total == null && hasMore && index == groups.lastIndex
        )
    }
}

/** daily-throughput 按天的 trend → 每天的收货件数。 */
fun receivingDayTotals(trend: List<TrendBucket>): Map<LocalDate, Int> =
    trend.groupBy { it.start.toLocalDate() }.mapValues { (_, buckets) -> buckets.sumOf { it.receiving } }

/**
 * 追加一页明细并去重：两页之间有新录入时，按时间倒序的分页会把上一页末尾挤到下一页。
 * 有标签号按标签号去重（唯一），没有时按整条相等。
 */
fun mergeProductEntries(existing: List<RecentEntry>, page: List<RecentEntry>): List<RecentEntry> =
    (existing + page).distinctBy { it.label ?: it }

private fun dayKind(date: LocalDate, today: LocalDate): DayKind = when (date) {
    today -> DayKind.Today
    today.minusDays(1) -> DayKind.Yesterday
    else -> DayKind.Older
}
