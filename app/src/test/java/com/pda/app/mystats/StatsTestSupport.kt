package com.pda.app.mystats

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReportApiService
import com.pda.app.data.api.model.CustomerCount
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.RecentEntryPage
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.api.model.Throughput
import com.pda.app.data.api.model.TrendBucket
import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.repository.MyStatsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** 跟 NetworkModule.provideJson() 保持一致。 */
val statsTestJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

/** 照后端 DailyThroughputResponse 的真实形状写的样例（字段多于 PDA 用到的）。 */
const val THROUGHPUT_JSON = """
{"from":"2026-12-03T00:00:00","to":"2026-12-03T23:59:59","previousFrom":"2026-12-02T00:00:00","previousTo":"2026-12-02T23:59:59",
 "granularity":"hour",
 "summary":[{"stage":"Dock","current":4,"previous":1,"delta":3,"deltaPct":300.0},
            {"stage":"Receiving","current":31,"previous":0,"delta":31,"deltaPct":null},
            {"stage":"Inspection","current":9,"previous":0,"delta":9,"deltaPct":null}],
 "outbound":{"shipped":0,"scrapped":0,"returned":0},
 "trend":[{"bucket":"2026-12-03T08:00:00","counts":{"Dock":1,"Receiving":0}},
          {"bucket":"2026-12-03T09:00:00","counts":{"Dock":0,"Receiving":12}}],
 "operators":[{"actorKey":"U:abc","actor":"Kyle","counts":{"Receiving":31},"total":31}],
 "customers":[{"customerId":7,"customer":"Pecron","counts":{"Dock":2,"Receiving":5},"total":7,"customerCode":"UF00106"},
              {"customerId":null,"customer":null,"counts":{"Dock":2},"total":2,"customerCode":null}]}
"""

const val DETAILS_JSON = """
{"total":40,"page":1,"pageSize":3,
 "items":[{"at":"2026-12-03T10:42:13.517","stage":"Receiving","eventType":null,"actor":"Kyle","label":null,
           "serialNumber":"SN123","trackingNumber":"1Z999AA10123456784","sku":"E1500-US","customer":"Pecron",
           "quantity":1,"fromStatus":null,"toStatus":null,"warehouse":"FBD","place":null,"note":null},
          {"at":"2026-12-03T10:40:00","stage":"Receiving","serialNumber":"","sku":null,"customer":null}]}
"""

/** 2026-12-03 是星期四：本周窗口 11-30 ~ 12-03。 */
val TODAY: LocalDate = LocalDate.of(2026, 12, 3)

data class ThroughputCall(val warehouseId: Int, val from: LocalDate, val to: LocalDate, val granularity: StatsGranularity, val actor: String)
data class RecentCall(val warehouseId: Int, val from: LocalDate, val to: LocalDate, val actor: String, val pageSize: Int)
data class DetailsCall(val warehouseId: Int, val from: LocalDate, val to: LocalDate, val actor: String, val pageSize: Int, val page: Int)

private val unusedReportApi = object : ReportApiService {
    override suspend fun dailyThroughput(warehouseId: Int, dateFrom: String, dateTo: String, granularity: String, actor: String) =
        error("unused")
    override suspend fun details(warehouseId: Int, dateFrom: String, dateTo: String, stage: String, detailActor: String, pageSize: Int, page: Int) =
        error("unused")
}

/** 记录调用、按调用参数给结果；[gate] 不为 null 时 throughput 等它完成才出结果。 */
class FakeStatsRepo : MyStatsRepository(unusedReportApi) {
    val throughputCalls = mutableListOf<ThroughputCall>()
    val recentCalls = mutableListOf<RecentCall>()
    var throughputAnswer: (ThroughputCall) -> NetworkResult<Throughput> = { NetworkResult.Success(throughput()) }
    var recentAnswer: (RecentCall) -> NetworkResult<List<RecentEntry>> = { NetworkResult.Success(emptyList()) }
    var gate: CompletableDeferred<Unit>? = null
    val detailsCalls = mutableListOf<DetailsCall>()
    var detailsAnswer: (DetailsCall) -> NetworkResult<RecentEntryPage> = { NetworkResult.Success(RecentEntryPage(0, emptyList())) }
    /** 不为 null 时 receivingDetails 等它完成才出结果。 */
    var detailsGate: CompletableDeferred<Unit>? = null

    override fun throughput(warehouseId: Int, from: LocalDate, to: LocalDate, granularity: StatsGranularity, actor: String): Flow<NetworkResult<Throughput>> {
        val call = ThroughputCall(warehouseId, from, to, granularity, actor)
        throughputCalls += call
        val waitFor = gate
        return flow {
            emit(NetworkResult.Loading)
            waitFor?.await()
            emit(throughputAnswer(call))
        }
    }

    override fun recent(warehouseId: Int, from: LocalDate, to: LocalDate, actor: String, pageSize: Int): Flow<NetworkResult<List<RecentEntry>>> {
        val call = RecentCall(warehouseId, from, to, actor, pageSize)
        recentCalls += call
        return flow {
            emit(NetworkResult.Loading)
            emit(recentAnswer(call))
        }
    }

    override fun receivingDetails(warehouseId: Int, from: LocalDate, to: LocalDate, actor: String, pageSize: Int, page: Int): Flow<NetworkResult<RecentEntryPage>> {
        val call = DetailsCall(warehouseId, from, to, actor, pageSize, page)
        detailsCalls += call
        val waitFor = detailsGate
        return flow {
            emit(NetworkResult.Loading)
            waitFor?.await()
            emit(detailsAnswer(call))
        }
    }
}

fun throughput(
    receiving: Int = 0,
    dock: Int = 0,
    trend: List<TrendBucket> = emptyList(),
    customers: List<CustomerCount> = emptyList()
) = Throughput(receiving, dock, trend, customers)

fun hourBucket(day: LocalDate, hour: Int, n: Int) = TrendBucket(day.atTime(hour, 0), n)
fun dayBucket(day: LocalDate, n: Int) = TrendBucket(day.atStartOfDay(), n)
fun cust(name: String?, receiving: Int) = CustomerCount(null, name, null, receiving)

fun statsUser(
    userId: String = "ABC-123",
    pages: List<String> = listOf("reports"),
    roles: List<String> = emptyList()
) = UserInfoDto(userId = userId, username = "tester", email = "tester@example.com", fullName = "Tester", roles = roles, allowedPages = pages)
