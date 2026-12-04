package com.pda.app.ui.receivereport

import com.pda.app.data.api.model.ReceivedBatch
import com.pda.app.data.api.model.RecentEntry
import java.time.LocalDate

/** Day-header kind; the visible label is formatted in the Composable (locale-aware). */
enum class DayKind { Today, Yesterday, Older }

/** Receive Report 中的一天分组：分类 + 日期 + 该天的批次（按收货时间倒序）。 */
data class ReceiveReportDay(
    val kind: DayKind,
    val date: LocalDate,
    val batches: List<ReceivedBatch>
)

/** 产品收货的一天分组：该天本人录入的产品明细（按时间倒序）。 */
data class ProductReceivingDay(
    val kind: DayKind,
    val date: LocalDate,
    val entries: List<RecentEntry>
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

/** 同 [buildReceiveReport] 的三天窗口与分组规则；时间解析不出来的明细放不进任何一天，丢弃。 */
fun buildProductReport(entries: List<RecentEntry>, today: LocalDate): List<ProductReceivingDay> {
    val windowStart = today.minusDays(2)
    return entries
        .mapNotNull { e -> e.at?.let { at -> at to e } }
        .filter { (at, _) -> val d = at.toLocalDate(); !d.isBefore(windowStart) && !d.isAfter(today) }
        .groupBy({ (at, _) -> at.toLocalDate() })
        .toSortedMap(compareByDescending { it })
        .map { (date, list) ->
            ProductReceivingDay(
                kind = dayKind(date, today),
                date = date,
                entries = list.sortedByDescending { (at, _) -> at }.map { (_, e) -> e }
            )
        }
}

private fun dayKind(date: LocalDate, today: LocalDate): DayKind = when (date) {
    today -> DayKind.Today
    today.minusDays(1) -> DayKind.Yesterday
    else -> DayKind.Older
}
