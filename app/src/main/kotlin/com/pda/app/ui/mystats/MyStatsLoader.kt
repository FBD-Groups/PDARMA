package com.pda.app.ui.mystats

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.MyStatsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate
import javax.inject.Inject

/** 一档统计合成后的结果。 */
data class MyStats(
    val range: StatsRange,
    val window: DateWindow,
    val receiving: Int,
    val dock: Int,
    val customerCount: Int,
    val itemsPerHour: Double?,
    val bars: List<Bar>,
    val customers: List<CustomerShare>,
    val recent: List<RecentEntry>,
    /** 最近录入那次请求失败：其余数字照常显示，只在「最近录入」里提示加载失败。 */
    val recentFailed: Boolean = false
)

/**
 * 按档位发请求（设计 §7）：
 * - 今日：一次按小时，既出图也算「有收货的小时数」；
 * - 本周：窗口不超过 7 天，也是一次按小时，按天合并出图，同时算小时数；
 * - 本月：一次按天出图，另把窗口切成 ≤7 天一段请求按小时数据，合并算小时数。
 * 所有请求并发。任何一个 daily-throughput 请求失败，整档失败（不显示对不上的部分数据）；
 * 最近录入失败只影响那一块。
 */
class MyStatsLoader @Inject constructor(private val repo: MyStatsRepository) {

    companion object {
        private const val TAG = "PDA/MyStatsLoader"
        const val RECENT_COUNT = 3
    }

    suspend fun load(
        warehouseId: Int,
        userId: String,
        range: StatsRange,
        today: LocalDate,
        withRecent: Boolean = true
    ): NetworkResult<MyStats> = coroutineScope {
        val actor = actorKey(userId)
        val window = dateWindow(range, today)
        // 本月超过后端按小时的 7 天上限，主请求按天，小时数另外分段取
        val mainGranularity = if (range == StatsRange.Month) StatsGranularity.Day else StatsGranularity.Hour

        val main = async { repo.throughput(warehouseId, window.from, window.to, mainGranularity, actor).awaitResult() }
        val hourly = if (range != StatsRange.Month) emptyList() else hourlySegments(window).map { seg ->
            async { repo.throughput(warehouseId, seg.from, seg.to, StatsGranularity.Hour, actor).awaitResult() }
        }
        val recent = if (withRecent) {
            async { repo.recent(warehouseId, window.from, window.to, actor, RECENT_COUNT).awaitResult() }
        } else {
            null
        }

        val mainResult = main.await()
        val hourlyResults = hourly.awaitAll()
        val recentResult = recent?.await()

        val failure = (listOf<NetworkResult<*>>(mainResult) + hourlyResults)
            .filterIsInstance<NetworkResult.Error>()
            .firstOrNull()
        if (failure != null) return@coroutineScope failure

        val data = (mainResult as NetworkResult.Success).data
        val hours = if (range == StatsRange.Month) {
            hourlyResults.sumOf { activeHours((it as NetworkResult.Success).data.trend) }
        } else {
            activeHours(data.trend)
        }
        val bars = if (range == StatsRange.Week) {
            chartBars(range, dailyFromHourly(data.trend, window))
        } else {
            chartBars(range, data.trend)
        }
        val recentFailed = recentResult is NetworkResult.Error
        if (recentResult is NetworkResult.Error) {
            Log.w(TAG, "load $range: recent failed (${recentResult.code} ${recentResult.message}), showing totals only")
        }

        NetworkResult.Success(
            MyStats(
                range = range,
                window = window,
                receiving = data.receiving,
                dock = data.dock,
                customerCount = customerCount(data.customers),
                itemsPerHour = itemsPerHour(data.receiving, hours),
                bars = bars,
                customers = customerShares(data.customers),
                recent = (recentResult as? NetworkResult.Success)?.data.orEmpty(),
                recentFailed = recentFailed
            )
        )
    }
}
