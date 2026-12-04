package com.pda.app.ui.mystats

import com.pda.app.data.api.model.CustomerCount
import com.pda.app.data.api.model.TrendBucket
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.ceil

enum class StatsRange { Today, Week, Month }

data class DateWindow(val from: LocalDate, val to: LocalDate)

/** 设计 §7：今日 = 今天；本周 = 本周一到今天；本月 = 本月 1 号到今天。 */
fun dateWindow(range: StatsRange, today: LocalDate): DateWindow = when (range) {
    StatsRange.Today -> DateWindow(today, today)
    StatsRange.Week -> DateWindow(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today)
    StatsRange.Month -> DateWindow(today.withDayOfMonth(1), today)
}

/** 后端按小时最多 7 天（`DailyThroughputService.MaxHourlyDays`）。 */
const val MAX_HOURLY_DAYS = 7

/** 把窗口切成每段最多 7 天，用来分段请求按小时数据。 */
fun hourlySegments(window: DateWindow): List<DateWindow> {
    val out = mutableListOf<DateWindow>()
    var start = window.from
    while (!start.isAfter(window.to)) {
        val candidate = start.plusDays((MAX_HOURLY_DAYS - 1).toLong())
        val end = if (candidate.isAfter(window.to)) window.to else candidate
        out += DateWindow(start, end)
        start = end.plusDays(1)
    }
    return out
}

/** 后端人员 key：`U:{userId}`，Guid 按 .NET 默认小写；后端精确比较，所以统一转小写。 */
fun actorKey(userId: String): String = "U:" + userId.trim().lowercase()

/** 「有收货的小时数」= 按小时 trend 里 Receiving 大于 0 的桶数。 */
fun activeHours(hourly: List<TrendBucket>): Int = hourly.count { it.receiving > 0 }

/** 平均件/小时；没有收货的小时时为 null（界面显示「—」）。 */
fun itemsPerHour(items: Int, activeHours: Int): Double? =
    if (activeHours <= 0) null else items.toDouble() / activeHours

fun formatPerHour(value: Double?): String =
    value?.let { String.format(Locale.US, "%.1f", it) } ?: "—"

/** 涉及客户数 = customers 里 Receiving 计数大于 0 的个数。 */
fun customerCount(customers: List<CustomerCount>): Int = customers.count { it.receiving > 0 }

/** name 为 null 且不是「其他」时界面显示「未指定客户」。 */
data class CustomerShare(val name: String?, val count: Int, val isOther: Boolean = false)

/** 后端按所有环节总数排序；这里按 Receiving 重新排，取前 [top] 名，其余合并成「其他」。 */
fun customerShares(customers: List<CustomerCount>, top: Int = 3): List<CustomerShare> {
    val sorted = customers
        .filter { it.receiving > 0 }
        .sortedWith(compareByDescending<CustomerCount> { it.receiving }.thenBy { it.name ?: it.code ?: "" })
    val head = sorted.take(top).map { CustomerShare(it.name ?: it.code, it.receiving) }
    val rest = sorted.drop(top).sumOf { it.receiving }
    return if (rest > 0) head + CustomerShare(null, rest, isOther = true) else head
}

data class Bar(val label: String, val count: Int)

/** 今日柱状图至少画这个范围（含两端），有收货的小时落在外面时扩展。 */
const val DAY_START_HOUR = 8
const val DAY_END_HOUR = 17

private val MONTH_SLASH_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
private val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d HH:mm")

/** 今日按小时；本周按天（`M/d`）；本月按天（日期数字）。 */
fun chartBars(range: StatsRange, trend: List<TrendBucket>): List<Bar> = when (range) {
    StatsRange.Today -> {
        val byHour = trend.groupBy { it.start.hour }.mapValues { (_, v) -> v.sumOf { it.receiving } }
        val active = byHour.filterValues { it > 0 }.keys
        val first = minOf(active.minOrNull() ?: DAY_START_HOUR, DAY_START_HOUR)
        val last = maxOf(active.maxOrNull() ?: DAY_END_HOUR, DAY_END_HOUR)
        (first..last).map { h -> Bar("$h:00", byHour[h] ?: 0) }
    }
    StatsRange.Week -> trend.map { Bar(it.start.format(MONTH_SLASH_DAY), it.receiving) }
    StatsRange.Month -> trend.map { Bar(it.start.dayOfMonth.toString(), it.receiving) }
}

/**
 * 把按小时的 trend 合成按天的桶，窗口里每天一个（没数据的天记 0）。
 * 本周窗口不超过 7 天，一次按小时请求就能同时出图和算小时数，省掉按天那一次。
 */
fun dailyFromHourly(hourly: List<TrendBucket>, window: DateWindow): List<TrendBucket> {
    val byDay = hourly.groupBy { it.start.toLocalDate() }.mapValues { (_, v) -> v.sumOf { it.receiving } }
    val out = mutableListOf<TrendBucket>()
    var day = window.from
    while (!day.isAfter(window.to)) {
        out += TrendBucket(day.atStartOfDay(), byDay[day] ?: 0)
        day = day.plusDays(1)
    }
    return out
}

/** 柱状图整张图一个点击区域：按点击的横坐标找对应的柱子（等宽排列）。 */
fun barIndexAt(x: Float, width: Float, count: Int): Int {
    if (count <= 0 || width <= 0f) return 0
    return (x / width * count).toInt().coerceIn(0, count - 1)
}

/**
 * 隔几根柱子标一个横轴标签：相邻两个标签的中心距（step × 每根柱子宽）
 * 至少要放下最宽的标签加上间隔。标签宽度按实际字号量，系统字体放大时自动标得更稀。
 */
fun axisLabelStep(widestLabelPx: Float, gapPx: Float, slotPx: Float): Int {
    if (slotPx <= 0f) return 1
    return ceil((widestLabelPx + gapPx) / slotPx).toInt().coerceAtLeast(1)
}

/** 统计范围的日期：单天显示 `12/3`，多天显示 `12/1–12/3`。 */
fun formatWindow(window: DateWindow): String =
    if (window.from == window.to) window.from.format(MONTH_SLASH_DAY)
    else "${window.from.format(MONTH_SLASH_DAY)}–${window.to.format(MONTH_SLASH_DAY)}"

/** 最近录入的时间：今日档只显示时分，其他档带日期。 */
fun recentTime(at: LocalDateTime?, range: StatsRange): String = when {
    at == null -> "--:--"
    range == StatsRange.Today -> at.format(HOUR_MINUTE)
    else -> at.format(DATE_TIME)
}
