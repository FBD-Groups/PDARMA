package com.pda.app.data.repository

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReportApiService
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.STAGE_RECEIVING
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.api.model.Throughput
import com.pda.app.data.api.model.toRecentEntry
import com.pda.app.data.api.model.toThroughput
import com.pda.app.data.errorResultFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** 「我的收货」用的报表数据。open：ViewModel 测试里用 fake 覆盖。 */
@Singleton
open class MyStatsRepository @Inject constructor(private val api: ReportApiService) {

    private companion object {
        const val TAG = "PDA/MyStatsRepository"
    }

    open fun throughput(
        warehouseId: Int,
        from: LocalDate,
        to: LocalDate,
        granularity: StatsGranularity,
        actor: String
    ): Flow<NetworkResult<Throughput>> = flow {
        emit(NetworkResult.Loading)
        try {
            val resp = api.dailyThroughput(warehouseId, from.toString(), to.toString(), granularity.query, actor)
            val body = resp.body()
            if (resp.isSuccessful && body != null) {
                emit(NetworkResult.Success(body.toThroughput()))
            } else {
                Log.w(TAG, "throughput failed: ${resp.code()}")
                emit(errorResultFrom(resp, "Load stats failed"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "throughput error", e)
            emit(NetworkResult.Error(e.message ?: "Network error"))
        }
    }.flowOn(Dispatchers.IO)

    open fun recent(
        warehouseId: Int,
        from: LocalDate,
        to: LocalDate,
        actor: String,
        pageSize: Int
    ): Flow<NetworkResult<List<RecentEntry>>> = flow {
        emit(NetworkResult.Loading)
        try {
            val resp = api.details(warehouseId, from.toString(), to.toString(), STAGE_RECEIVING, actor, pageSize, 1)
            val body = resp.body()
            if (resp.isSuccessful && body != null) {
                emit(NetworkResult.Success(body.items.map { it.toRecentEntry() }))
            } else {
                Log.w(TAG, "recent failed: ${resp.code()}")
                emit(errorResultFrom(resp, "Load recent entries failed"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "recent error", e)
            emit(NetworkResult.Error(e.message ?: "Network error"))
        }
    }.flowOn(Dispatchers.IO)
}
