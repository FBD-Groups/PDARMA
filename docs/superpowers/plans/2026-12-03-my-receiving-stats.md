# 我的收货统计 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 做出「我的收货」统计页（今日 / 本周 / 本月，4 个指标、柱状图、按客户、最近录入）和首页的「今日我的收货」卡片、「我的收货」磁贴，数据全部来自现有报表接口，按本人过滤。

**Architecture:** 新增 `ReportApiService`（`daily-throughput` 和 `/details` 两个接口）和 `MyStatsRepository`（沿用 `Flow<NetworkResult<T>>` + `flowOn(IO)`）。统计换算放在纯 Kotlin 的 `ui/mystats/MyStatsMath.kt`，全部单测。`MyStatsLoader` 按档位决定发几次请求（今日 1 次按小时；本周 / 本月按天出图，另按 ≤7 天一段请求按小时数据算「有收货的小时数」），并发请求后合成一个 `MyStats`。统计页的 ViewModel 和首页的 ViewModel 都用它。

**Tech Stack:** Kotlin 2.0、Jetpack Compose（Material 3 1.3，`SingleChoiceSegmentedButtonRow`）、Hilt（KSP）、Retrofit + kotlinx.serialization、Coroutines、JUnit4 + kotlinx-coroutines-test + MockWebServer。

**前置:** 第 ① 份计划 `2026-12-03-receiving-entry-1-data-logic.md` 和第 ② 份计划 `2026-12-03-receiving-entry-2-viewmodel-ui.md` 已全部完成。本计划用到：
- 第 ① 份的 `errorResultFrom`（`data/ErrorBodies.kt`）、`ServerTime.parse`（`data/ServerTime.kt`）、`awaitResult`（`data/NetworkResultExt.kt`）、`PagePermissions.canViewReports`（`data/session/PagePermissions.kt`）；
- 第 ② 份 Task 17 改过的首页：两行磁贴、`goWith` 帮助函数、第二行给「我的收货」留的 `Spacer(Modifier.weight(1f))`。

**设计依据:** `docs/superpowers/specs/2026-12-03-pda-receiving-entry-design.md`（下称「设计」）§4「0 首页」「4 我的收货」、§5、§7、§8。

**后端接口核对**（`RMA/rma-system/backend/RmaSystem.Application/Services/Reports/DailyThroughputService.cs`）：
- `GET /api/reports/daily-throughput` 的参数有 `warehouseId`、`dateFrom`、`dateTo`、`granularity`（`hour` / `day`）和 `actor`。按小时最多 7 天，超过 7 天后端会自动退回按天，所以本月要分段请求。
- 返回里的 `summary[]`、`trend[]` 和 `customers[]` 都按环节计数，环节名就是字典的 key（`"Dock"`、`"Receiving"`，大小写原样）。`trend[].bucket` 是不带时区的本地时间，形如 `2026-12-03T09:00:00`。
- `actor` 按 `ActorKey == actor` 精确比较。key 是 `U:{Guid}`，Guid 按 .NET 默认小写输出。
- `GET /api/reports/daily-throughput/details` 的参数同上，另加 `stage`、`detailActor`、`page`、`pageSize`（最大 200）。默认按时间倒序，默认排除作废的记录。
- 两个接口都要求 `reports` 页面权限，否则返回 403。

---

## 与设计文档的偏差 / 待确认项的取舍

1. 设计 §11 第 2 条（本月件/小时）：按设计默认的「分段请求」做。本月最多 31 天，按小时要切成 5 段，加上按天和最近录入，一次最多 7 个请求，并发发出。
2. 设计 §11 第 3 条（本月柱状图）：按天显示，每 4 根柱子标一个日期。
3. 今日柱状图默认只画 8:00–17:00。有收货的小时落在这个范围外时自动扩展，不画满 24 小时，柱子不会太细。
4. 一档里的任何一个请求失败，整页显示「加载失败」和重试按钮，不显示部分数据。这样数字之间不会对不上。
5. 首页卡片在首页每次回到前台（`ON_RESUME`）时刷新，收完货返回首页就能看到新数字。
6. 「我的收货」磁贴对所有账号都显示。没有 `reports` 权限时，点进去显示「没有报表权限，请联系管理员」（设计 §8），首页不显示「今日我的收货」卡片。

## 运行测试的命令

```powershell
.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsMathTest"
```

全部单测 / 编译：

```powershell
.\gradlew.bat testDebugUnitTest
```

```powershell
.\gradlew.bat assembleDebug
```

## 文件结构

新建（`app/src/main/kotlin/com/pda/app/` 下）：

| 文件 | 职责 |
|---|---|
| `data/api/ReportApiService.kt` | `daily-throughput`、`/details` |
| `data/api/model/ReportModels.kt` | DTO、领域模型（`Throughput` / `TrendBucket` / `CustomerCount` / `RecentEntry`）、映射 |
| `data/repository/MyStatsRepository.kt` | 两个接口的仓库 |
| `di/TimeModule.kt` | 提供 `java.time.Clock`（测试里换成固定时间） |
| `ui/mystats/MyStatsMath.kt` | 日期窗口、分段、件/小时、客户数、前 3 + 其他、柱子、时间格式 |
| `ui/mystats/MyStatsLoader.kt` | 按档位组织请求、合成 `MyStats`（统计页和首页共用） |
| `ui/mystats/MyStatsUiState.kt` | 页面状态 |
| `ui/mystats/MyStatsViewModel.kt` | 统计页 ViewModel |
| `ui/mystats/StatsCharts.kt` | 柱状图、按客户横条 |
| `ui/mystats/MyStatsScreen.kt` | 统计页 |

修改：

| 文件 | 改动 |
|---|---|
| `di/NetworkModule.kt` | 提供 `ReportApiService` |
| `ui/i18n/AppStrings.kt`、`ChineseStrings.kt`、`EnglishStrings.kt`、`SpanishStrings.kt` | 统计页和首页卡片文字 |
| `ui/home/HomeUiState.kt`、`HomeViewModel.kt`、`HomeScreen.kt` | 今日卡片、「我的收货」磁贴、回到前台刷新 |
| `MainActivity.kt` | 路由 `my-stats/{warehouseId}` |

测试（`app/src/test/java/com/pda/app/` 下）：新建 `mystats/StatsTestSupport.kt`、`mystats/ReportModelsTest.kt`、`mystats/MyStatsRepositoryTest.kt`、`mystats/MyStatsMathTest.kt`、`mystats/MyStatsLoaderTest.kt`、`mystats/MyStatsViewModelTest.kt`；修改 `AppStringsParityTest.kt`。

---

### Task 1: 报表接口、DTO、领域模型、Clock

设计 §5「统计」「最近录入」、§7 指标来源。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/api/model/ReportModels.kt`
- Create: `app/src/main/kotlin/com/pda/app/data/api/ReportApiService.kt`
- Create: `app/src/main/kotlin/com/pda/app/di/TimeModule.kt`
- Modify: `app/src/main/kotlin/com/pda/app/di/NetworkModule.kt`
- Create: `app/src/test/java/com/pda/app/mystats/StatsTestSupport.kt`
- Test: `app/src/test/java/com/pda/app/mystats/ReportModelsTest.kt`

- [ ] **Step 1: 写测试公共文件和失败的测试**

`app/src/test/java/com/pda/app/mystats/StatsTestSupport.kt`（后面的任务会往里加 fake）：

```kotlin
package com.pda.app.mystats

import kotlinx.serialization.json.Json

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
```

`app/src/test/java/com/pda/app/mystats/ReportModelsTest.kt`：

```kotlin
package com.pda.app.mystats

import com.pda.app.data.api.model.DailyThroughputDto
import com.pda.app.data.api.model.TrendBucket
import com.pda.app.data.api.model.WorkDetailPageDto
import com.pda.app.data.api.model.toRecentEntry
import com.pda.app.data.api.model.toThroughput
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class ReportModelsTest {

    @Test
    fun `throughput keeps only receiving and dock counts`() {
        val t = statsTestJson.decodeFromString<DailyThroughputDto>(THROUGHPUT_JSON).toThroughput()
        assertEquals(31, t.receiving)
        assertEquals(4, t.dock)
        assertEquals(
            listOf(
                TrendBucket(LocalDateTime.of(2026, 12, 3, 8, 0), 0),
                TrendBucket(LocalDateTime.of(2026, 12, 3, 9, 0), 12)
            ),
            t.trend
        )
    }

    @Test
    fun `customer rows read the receiving count and tolerate missing keys`() {
        val c = statsTestJson.decodeFromString<DailyThroughputDto>(THROUGHPUT_JSON).toThroughput().customers
        assertEquals(2, c.size)
        assertEquals("Pecron", c[0].name)
        assertEquals("UF00106", c[0].code)
        assertEquals(5, c[0].receiving)
        assertNull(c[1].name)
        assertEquals(0, c[1].receiving)
    }

    @Test
    fun `missing summary stage counts as zero`() {
        val t = statsTestJson.decodeFromString<DailyThroughputDto>("""{"summary":[],"trend":[],"customers":[]}""").toThroughput()
        assertEquals(0, t.receiving)
        assertEquals(0, t.dock)
    }

    @Test
    fun `detail rows map to recent entries and blank becomes null`() {
        val items = statsTestJson.decodeFromString<WorkDetailPageDto>(DETAILS_JSON).items.map { it.toRecentEntry() }
        assertEquals(LocalDateTime.of(2026, 12, 3, 10, 42, 13, 517_000_000), items[0].at)
        assertEquals("E1500-US", items[0].sku)
        assertEquals("SN123", items[0].serialNumber)
        assertEquals("Pecron", items[0].customer)
        assertNull(items[1].serialNumber)
        assertNull(items[1].sku)
        assertNull(items[1].customer)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.ReportModelsTest"`
Expected: 编译失败（`DailyThroughputDto` 等不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/data/api/model/ReportModels.kt`：

```kotlin
package com.pda.app.data.api.model

import com.pda.app.data.ServerTime
import kotlinx.serialization.Serializable
import java.time.LocalDateTime

/** 后端 WorkStages 的环节名，也是 counts 字典的 key（大小写原样）。 */
const val STAGE_DOCK = "Dock"
const val STAGE_RECEIVING = "Receiving"

/** 报表时间粒度，值就是 `granularity` 查询参数。 */
enum class StatsGranularity(val query: String) { Hour("hour"), Day("day") }

// ── DTO（只声明 PDA 用到的字段，其余靠 ignoreUnknownKeys 忽略）──────────────────

@Serializable
data class StageSummaryDto(val stage: String = "", val current: Int = 0)

@Serializable
data class TrendPointDto(val bucket: String = "", val counts: Map<String, Int> = emptyMap())

@Serializable
data class CustomerRowDto(
    val customerId: Long? = null,
    val customer: String? = null,
    val customerCode: String? = null,
    val counts: Map<String, Int> = emptyMap()
)

@Serializable
data class DailyThroughputDto(
    val granularity: String = "day",
    val summary: List<StageSummaryDto> = emptyList(),
    val trend: List<TrendPointDto> = emptyList(),
    val customers: List<CustomerRowDto> = emptyList()
)

@Serializable
data class WorkDetailRowDto(
    val at: String = "",
    val stage: String = "",
    val serialNumber: String? = null,
    val trackingNumber: String? = null,
    val sku: String? = null,
    val customer: String? = null
)

@Serializable
data class WorkDetailPageDto(val total: Int = 0, val items: List<WorkDetailRowDto> = emptyList())

// ── 领域模型 ─────────────────────────────────────────────────────────────────

data class TrendBucket(val start: LocalDateTime, val receiving: Int)

data class CustomerCount(val customerId: Long?, val name: String?, val code: String?, val receiving: Int)

/** 一次 daily-throughput 请求里 PDA 关心的部分：只看 Receiving / Dock。 */
data class Throughput(
    val receiving: Int,
    val dock: Int,
    val trend: List<TrendBucket>,
    val customers: List<CustomerCount>
)

data class RecentEntry(val at: LocalDateTime?, val sku: String?, val serialNumber: String?, val customer: String?)

private fun String?.clean(): String? = this?.trim()?.ifEmpty { null }

fun DailyThroughputDto.toThroughput(): Throughput = Throughput(
    receiving = summary.firstOrNull { it.stage == STAGE_RECEIVING }?.current ?: 0,
    dock = summary.firstOrNull { it.stage == STAGE_DOCK }?.current ?: 0,
    trend = trend.mapNotNull { p ->
        ServerTime.parse(p.bucket)?.let { TrendBucket(it, p.counts[STAGE_RECEIVING] ?: 0) }
    },
    customers = customers.map {
        CustomerCount(it.customerId, it.customer.clean(), it.customerCode.clean(), it.counts[STAGE_RECEIVING] ?: 0)
    }
)

fun WorkDetailRowDto.toRecentEntry(): RecentEntry =
    RecentEntry(ServerTime.parse(at), sku.clean(), serialNumber.clean(), customer.clean())
```

`app/src/main/kotlin/com/pda/app/data/api/ReportApiService.kt`：

```kotlin
package com.pda.app.data.api

import com.pda.app.data.api.model.DailyThroughputDto
import com.pda.app.data.api.model.WorkDetailPageDto
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

/** 作业日报（只读，要求 reports 页面权限）。日期用 `yyyy-MM-dd`，按服务器时间算边界。 */
interface ReportApiService {

    /** `actor` 是人员 key `U:{userId}`，后端精确比较。 */
    @GET("api/reports/daily-throughput")
    suspend fun dailyThroughput(
        @Query("warehouseId") warehouseId: Int,
        @Query("dateFrom") dateFrom: String,
        @Query("dateTo") dateTo: String,
        @Query("granularity") granularity: String,
        @Query("actor") actor: String
    ): Response<DailyThroughputDto>

    /** 不传 sortBy 时后端按时间倒序，默认排除作废。 */
    @GET("api/reports/daily-throughput/details")
    suspend fun details(
        @Query("warehouseId") warehouseId: Int,
        @Query("dateFrom") dateFrom: String,
        @Query("dateTo") dateTo: String,
        @Query("stage") stage: String,
        @Query("detailActor") detailActor: String,
        @Query("pageSize") pageSize: Int,
        @Query("page") page: Int
    ): Response<WorkDetailPageDto>
}
```

`app/src/main/kotlin/com/pda/app/di/TimeModule.kt`：

```kotlin
package com.pda.app.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/** 统计按「今天」取日期窗口；注入 Clock 让测试能固定日期。 */
@Module
@InstallIn(SingletonComponent::class)
object TimeModule {
    @Provides
    fun provideClock(): Clock = Clock.systemDefaultZone()
}
```

`NetworkModule.kt`：顶部加 `import com.pda.app.data.api.ReportApiService`，在 `provideReceivingEntryApiService` 后面加：

```kotlin
    @Provides
    @Singleton
    fun provideReportApiService(retrofit: Retrofit): ReportApiService =
        retrofit.create(ReportApiService::class.java)
```

- [ ] **Step 4: 跑测试并编译**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.ReportModelsTest"`
Expected: PASS（4 个用例）。

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/api/model/ReportModels.kt app/src/main/kotlin/com/pda/app/data/api/ReportApiService.kt app/src/main/kotlin/com/pda/app/di/TimeModule.kt app/src/main/kotlin/com/pda/app/di/NetworkModule.kt app/src/test/java/com/pda/app/mystats/StatsTestSupport.kt app/src/test/java/com/pda/app/mystats/ReportModelsTest.kt
git commit -m "feat(my-stats): report API, DTOs and domain models" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: `MyStatsRepository`

设计 §9 `data/repository/MyStatsRepository.kt`、§10「仓库层测试」。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/repository/MyStatsRepository.kt`
- Test: `app/src/test/java/com/pda/app/mystats/MyStatsRepositoryTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.mystats

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReportApiService
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.MyStatsRepository
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.time.LocalDate
import java.util.concurrent.TimeUnit

private fun reportApiFor(server: MockWebServer): ReportApiService =
    Retrofit.Builder()
        .baseUrl(server.url("/"))
        .client(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())
        .addConverterFactory(statsTestJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ReportApiService::class.java)

private fun jsonResponse(code: Int, body: String) =
    MockResponse().setResponseCode(code).setBody(body).setHeader("Content-Type", "application/json")

class MyStatsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: MyStatsRepository

    @Before fun setUp() { server = MockWebServer(); server.start(); repo = MyStatsRepository(reportApiFor(server)) }
    @After fun tearDown() { server.shutdown() }

    @Test
    fun `throughput sends every filter and maps the receiving count`() = runTest {
        server.enqueue(jsonResponse(200, THROUGHPUT_JSON))
        val r = repo.throughput(3, LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 3), StatsGranularity.Hour, "U:abc").awaitResult()

        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/reports/daily-throughput", url.encodedPath)
        assertEquals("3", url.queryParameter("warehouseId"))
        assertEquals("2026-11-30", url.queryParameter("dateFrom"))
        assertEquals("2026-12-03", url.queryParameter("dateTo"))
        assertEquals("hour", url.queryParameter("granularity"))
        assertEquals("U:abc", url.queryParameter("actor"))
        assertEquals(31, (r as NetworkResult.Success).data.receiving)
    }

    @Test
    fun `recent asks for the latest receiving rows of this actor`() = runTest {
        server.enqueue(jsonResponse(200, DETAILS_JSON))
        val r = repo.recent(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), "U:abc", 3).awaitResult()

        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/reports/daily-throughput/details", url.encodedPath)
        assertEquals("Receiving", url.queryParameter("stage"))
        assertEquals("U:abc", url.queryParameter("detailActor"))
        assertEquals("3", url.queryParameter("pageSize"))
        assertEquals("1", url.queryParameter("page"))
        assertNull(url.queryParameter("sortBy"))
        assertEquals("E1500-US", (r as NetworkResult.Success).data.first().sku)
    }

    @Test
    fun `403 keeps the status code`() = runTest {
        server.enqueue(jsonResponse(403, ""))
        val r = repo.throughput(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), StatsGranularity.Hour, "U:abc").awaitResult()
        assertEquals(403, (r as NetworkResult.Error).code)
    }

    @Test
    fun `server text is passed through on 400`() = runTest {
        server.enqueue(jsonResponse(400, "\"Date range is limited to 90 days.\""))
        val r = repo.recent(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), "U:abc", 3).awaitResult()
        assertEquals("Date range is limited to 90 days.", (r as NetworkResult.Error).message)
    }

    @Test
    fun `network failure becomes an error without code`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val r = repo.throughput(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), StatsGranularity.Hour, "U:abc").awaitResult()
        assertTrue(r is NetworkResult.Error)
        assertNull((r as NetworkResult.Error).code)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsRepositoryTest"`
Expected: 编译失败（`MyStatsRepository` 不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/data/repository/MyStatsRepository.kt`：

```kotlin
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
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsRepositoryTest"`
Expected: PASS（5 个用例）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/repository/MyStatsRepository.kt app/src/test/java/com/pda/app/mystats/MyStatsRepositoryTest.kt
git commit -m "feat(my-stats): MyStatsRepository" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: 统计换算（纯函数）

设计 §7 指标表和几点说明、§10「统计换算：件/小时、涉及客户数、7 天分段合并、按客户前 3 + 其他」。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsMath.kt`
- Test: `app/src/test/java/com/pda/app/mystats/MyStatsMathTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.mystats

import com.pda.app.data.api.model.CustomerCount
import com.pda.app.data.api.model.TrendBucket
import com.pda.app.ui.mystats.Bar
import com.pda.app.ui.mystats.CustomerShare
import com.pda.app.ui.mystats.DateWindow
import com.pda.app.ui.mystats.StatsRange
import com.pda.app.ui.mystats.activeHours
import com.pda.app.ui.mystats.actorKey
import com.pda.app.ui.mystats.chartBars
import com.pda.app.ui.mystats.customerCount
import com.pda.app.ui.mystats.customerShares
import com.pda.app.ui.mystats.dateWindow
import com.pda.app.ui.mystats.formatPerHour
import com.pda.app.ui.mystats.hourlySegments
import com.pda.app.ui.mystats.itemsPerHour
import com.pda.app.ui.mystats.recentTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class MyStatsMathTest {
    private val thu = LocalDate.of(2026, 12, 3)   // 星期四
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)
    private fun cust(name: String?, receiving: Int, code: String? = null) = CustomerCount(null, name, code, receiving)

    @Test
    fun `date windows follow the spec`() {
        assertEquals(DateWindow(thu, thu), dateWindow(StatsRange.Today, thu))
        assertEquals(DateWindow(d(11, 30), thu), dateWindow(StatsRange.Week, thu))
        assertEquals(DateWindow(d(11, 30), d(11, 30)), dateWindow(StatsRange.Week, d(11, 30)))   // 周一
        assertEquals(DateWindow(d(11, 30), d(12, 6)), dateWindow(StatsRange.Week, d(12, 6)))     // 周日
        assertEquals(DateWindow(d(12, 1), thu), dateWindow(StatsRange.Month, thu))
        assertEquals(DateWindow(d(12, 1), d(12, 1)), dateWindow(StatsRange.Month, d(12, 1)))
    }

    @Test
    fun `hourly requests are cut into segments of at most 7 days`() {
        assertEquals(listOf(DateWindow(d(11, 30), thu)), hourlySegments(DateWindow(d(11, 30), thu)))
        assertEquals(listOf(DateWindow(d(12, 1), d(12, 7))), hourlySegments(DateWindow(d(12, 1), d(12, 7))))
        assertEquals(
            listOf(
                DateWindow(d(12, 1), d(12, 7)), DateWindow(d(12, 8), d(12, 14)), DateWindow(d(12, 15), d(12, 21)),
                DateWindow(d(12, 22), d(12, 28)), DateWindow(d(12, 29), d(12, 31))
            ),
            hourlySegments(DateWindow(d(12, 1), d(12, 31)))
        )
    }

    @Test
    fun `actor key is U colon lower-case user id`() {
        assertEquals("U:3f2a9c1e-aaaa-bbbb-cccc-0123456789ab", actorKey(" 3F2A9C1E-AAAA-BBBB-CCCC-0123456789AB "))
    }

    @Test
    fun `items per hour divides by hours that had receiving`() {
        val hourly = listOf(
            TrendBucket(thu.atTime(8, 0), 0), TrendBucket(thu.atTime(9, 0), 12), TrendBucket(thu.atTime(10, 0), 18)
        )
        assertEquals(2, activeHours(hourly))
        assertEquals(15.0, itemsPerHour(30, 2)!!, 0.0001)
        assertNull(itemsPerHour(0, 0))
        assertEquals("15.0", formatPerHour(15.0))
        assertEquals("7.3", formatPerHour(22.0 / 3))
        assertEquals("—", formatPerHour(null))
    }

    @Test
    fun `customer count ignores customers without receiving`() {
        assertEquals(2, customerCount(listOf(cust("A", 3), cust("B", 0), cust(null, 1))))
    }

    @Test
    fun `customers are re-sorted by receiving and folded after top 3`() {
        // 后端按全部环节总数排：A 总数大但收货少
        val rows = listOf(cust("A", 2), cust("B", 9), cust(null, 0), cust("C", 5), cust(null, 4, code = "UF9"), cust("E", 1))
        assertEquals(
            listOf(CustomerShare("B", 9), CustomerShare("C", 5), CustomerShare("UF9", 4), CustomerShare(null, 3, isOther = true)),
            customerShares(rows)
        )
        assertEquals(listOf(CustomerShare("B", 9), CustomerShare(null, 1)), customerShares(listOf(cust("B", 9), cust(null, 1))))
    }

    @Test
    fun `today bars cover 8 to 17 and stretch to active hours`() {
        val quiet = chartBars(StatsRange.Today, listOf(TrendBucket(thu.atTime(9, 0), 12)))
        assertEquals((8..17).map { "$it:00" }, quiet.map { it.label })
        assertEquals(Bar("9:00", 12), quiet[1])

        val long = chartBars(StatsRange.Today, (0..23).map { TrendBucket(thu.atTime(it, 0), if (it == 6 || it == 20) 1 else 0) })
        assertEquals("6:00", long.first().label)
        assertEquals("20:00", long.last().label)
        assertEquals(15, long.size)
    }

    @Test
    fun `week bars use month slash day and month bars use day of month`() {
        val days = listOf(TrendBucket(d(11, 30).atStartOfDay(), 3), TrendBucket(d(12, 1).atStartOfDay(), 0))
        assertEquals(listOf(Bar("11/30", 3), Bar("12/1", 0)), chartBars(StatsRange.Week, days))
        assertEquals(listOf(Bar("30", 3), Bar("1", 0)), chartBars(StatsRange.Month, days))
    }

    @Test
    fun `recent time shows date outside today`() {
        val at = LocalDateTime.of(2026, 12, 3, 9, 5)
        assertEquals("09:05", recentTime(at, StatsRange.Today))
        assertEquals("12/3 09:05", recentTime(at, StatsRange.Week))
        assertEquals("--:--", recentTime(null, StatsRange.Today))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsMathTest"`
Expected: 编译失败（`com.pda.app.ui.mystats` 下的函数不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsMath.kt`：

```kotlin
package com.pda.app.ui.mystats

import com.pda.app.data.api.model.CustomerCount
import com.pda.app.data.api.model.TrendBucket
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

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

/** 最近录入的时间：今日档只显示时分，其他档带日期。 */
fun recentTime(at: LocalDateTime?, range: StatsRange): String = when {
    at == null -> "--:--"
    range == StatsRange.Today -> at.format(HOUR_MINUTE)
    else -> at.format(DATE_TIME)
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsMathTest"`
Expected: PASS（9 个用例）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsMath.kt app/src/test/java/com/pda/app/mystats/MyStatsMathTest.kt
git commit -m "feat(my-stats): stats math (windows, segments, per-hour, top customers, bars)" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: `MyStatsLoader`（按档位组织请求）

设计 §7「本周要请求两次」「本月分段请求再合并」「首页卡片复用今日档的数据」。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsLoader.kt`
- Modify: `app/src/test/java/com/pda/app/mystats/StatsTestSupport.kt`（加 fake 和构造器）
- Test: `app/src/test/java/com/pda/app/mystats/MyStatsLoaderTest.kt`

- [ ] **Step 1: 在 StatsTestSupport.kt 加 fake，再写失败的测试**

`StatsTestSupport.kt` 顶部 import 改成：

```kotlin
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReportApiService
import com.pda.app.data.api.model.CustomerCount
import com.pda.app.data.api.model.RecentEntry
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
```

文件末尾加：

```kotlin
/** 2026-12-03 是星期四：本周窗口 11-30 ~ 12-03。 */
val TODAY: LocalDate = LocalDate.of(2026, 12, 3)

data class ThroughputCall(val warehouseId: Int, val from: LocalDate, val to: LocalDate, val granularity: StatsGranularity, val actor: String)
data class RecentCall(val warehouseId: Int, val from: LocalDate, val to: LocalDate, val actor: String, val pageSize: Int)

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
```

`app/src/test/java/com/pda/app/mystats/MyStatsLoaderTest.kt`：

```kotlin
package com.pda.app.mystats

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.ui.mystats.Bar
import com.pda.app.ui.mystats.MyStatsLoader
import com.pda.app.ui.mystats.StatsRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MyStatsLoaderTest {
    private val repo = FakeStatsRepo()
    private val loader = MyStatsLoader(repo)
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)

    @Test
    fun `today sends one hourly request plus recent`() = runTest {
        repo.throughputAnswer = {
            NetworkResult.Success(
                throughput(
                    receiving = 30, dock = 4,
                    trend = listOf(hourBucket(TODAY, 8, 0), hourBucket(TODAY, 9, 12), hourBucket(TODAY, 10, 18)),
                    customers = listOf(cust("Pecron", 20), cust("Segway", 10), cust("Idle", 0))
                )
            )
        }
        repo.recentAnswer = { NetworkResult.Success(listOf(RecentEntry(null, "E1500-US", "SN1", "Pecron"))) }

        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY) as NetworkResult.Success

        assertEquals(listOf(ThroughputCall(3, TODAY, TODAY, StatsGranularity.Hour, "U:abc-123")), repo.throughputCalls)
        assertEquals(listOf(RecentCall(3, TODAY, TODAY, "U:abc-123", 3)), repo.recentCalls)
        with(r.data) {
            assertEquals(30, receiving)
            assertEquals(4, dock)
            assertEquals(2, customerCount)
            assertEquals(15.0, itemsPerHour!!, 0.0001)
            assertEquals(10, bars.size)
            assertEquals(Bar("9:00", 12), bars[1])
            assertEquals(2, customers.size)
            assertEquals(1, recent.size)
        }
    }

    @Test
    fun `week charts by day and counts hours from a separate hourly request`() = runTest {
        repo.throughputAnswer = { call ->
            NetworkResult.Success(
                if (call.granularity == StatsGranularity.Day) {
                    throughput(receiving = 40, trend = listOf(dayBucket(d(11, 30), 10), dayBucket(d(12, 1), 30), dayBucket(d(12, 2), 0), dayBucket(TODAY, 0)))
                } else {
                    throughput(receiving = 40, trend = (8..12).map { hourBucket(d(12, 1), it, 8) } + hourBucket(d(12, 1), 13, 0))
                }
            )
        }

        val r = loader.load(3, "ABC-123", StatsRange.Week, TODAY) as NetworkResult.Success

        assertEquals(
            setOf(
                ThroughputCall(3, d(11, 30), TODAY, StatsGranularity.Day, "U:abc-123"),
                ThroughputCall(3, d(11, 30), TODAY, StatsGranularity.Hour, "U:abc-123")
            ),
            repo.throughputCalls.toSet()
        )
        assertEquals(2, repo.throughputCalls.size)
        assertEquals(8.0, r.data.itemsPerHour!!, 0.0001)
        assertEquals(listOf("11/30", "12/1", "12/2", "12/3"), r.data.bars.map { it.label })
    }

    @Test
    fun `month merges five hourly segments`() = runTest {
        val endOfMonth = d(12, 31)
        repo.throughputAnswer = { call ->
            NetworkResult.Success(
                if (call.granularity == StatsGranularity.Day) throughput(receiving = 100)
                else throughput(trend = listOf(hourBucket(call.from, 9, 5), hourBucket(call.from, 10, 5), hourBucket(call.from, 11, 0)))
            )
        }

        val r = loader.load(3, "ABC-123", StatsRange.Month, endOfMonth) as NetworkResult.Success

        val hourly = repo.throughputCalls.filter { it.granularity == StatsGranularity.Hour }.map { it.from to it.to }.toSet()
        assertEquals(
            setOf(d(12, 1) to d(12, 7), d(12, 8) to d(12, 14), d(12, 15) to d(12, 21), d(12, 22) to d(12, 28), d(12, 29) to d(12, 31)),
            hourly
        )
        assertEquals(1, repo.throughputCalls.count { it.granularity == StatsGranularity.Day })
        assertEquals(10.0, r.data.itemsPerHour!!, 0.0001)   // 100 件 ÷ (5 段 × 2 小时)
    }

    @Test
    fun `any failed request fails the whole range`() = runTest {
        repo.throughputAnswer = { call ->
            if (call.granularity == StatsGranularity.Hour) NetworkResult.Error("boom", 500) else NetworkResult.Success(throughput(receiving = 1))
        }
        val r = loader.load(3, "ABC-123", StatsRange.Week, TODAY)
        assertEquals(500, (r as NetworkResult.Error).code)
    }

    @Test
    fun `failed recent also fails`() = runTest {
        repo.recentAnswer = { NetworkResult.Error("no", 403) }
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY)
        assertEquals(403, (r as NetworkResult.Error).code)
    }

    @Test
    fun `home card skips recent and shows no rate without active hours`() = runTest {
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY, withRecent = false)
        assertTrue(repo.recentCalls.isEmpty())
        assertNull((r as NetworkResult.Success).data.itemsPerHour)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsLoaderTest"`
Expected: 编译失败（`MyStatsLoader` 不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsLoader.kt`：

```kotlin
package com.pda.app.ui.mystats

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
    val recent: List<RecentEntry>
)

/**
 * 按档位发请求（设计 §7）：
 * - 今日：一次按小时，既出图也算「有收货的小时数」；
 * - 本周 / 本月：一次按天出图，另把窗口切成 ≤7 天一段请求按小时数据，合并算小时数。
 * 所有请求并发；任何一个失败，整档失败（不显示对不上的部分数据）。
 */
class MyStatsLoader @Inject constructor(private val repo: MyStatsRepository) {

    companion object {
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
        val mainGranularity = if (range == StatsRange.Today) StatsGranularity.Hour else StatsGranularity.Day

        val main = async { repo.throughput(warehouseId, window.from, window.to, mainGranularity, actor).awaitResult() }
        val hourly = if (range == StatsRange.Today) emptyList() else hourlySegments(window).map { seg ->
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

        val failure = (listOf<NetworkResult<*>>(mainResult) + hourlyResults + listOfNotNull(recentResult))
            .filterIsInstance<NetworkResult.Error>()
            .firstOrNull()
        if (failure != null) return@coroutineScope failure

        val data = (mainResult as NetworkResult.Success).data
        val hours = if (range == StatsRange.Today) {
            activeHours(data.trend)
        } else {
            hourlyResults.sumOf { activeHours((it as NetworkResult.Success).data.trend) }
        }
        val recentRows = (recentResult as? NetworkResult.Success)?.data.orEmpty()

        NetworkResult.Success(
            MyStats(
                range = range,
                window = window,
                receiving = data.receiving,
                dock = data.dock,
                customerCount = customerCount(data.customers),
                itemsPerHour = itemsPerHour(data.receiving, hours),
                bars = chartBars(range, data.trend),
                customers = customerShares(data.customers),
                recent = recentRows
            )
        )
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsLoaderTest"`
Expected: PASS（6 个用例）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsLoader.kt app/src/test/java/com/pda/app/mystats/StatsTestSupport.kt app/src/test/java/com/pda/app/mystats/MyStatsLoaderTest.kt
git commit -m "feat(my-stats): loader that plans requests per range" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: 界面文字（中 / 英 / 西）

设计 §9「用户可见文字走现有的 `AppStrings`，补齐三种语言」。`AppStringsParityTest` 里原有的用例会检查每个无参字符串在三种语言里都不为空。

**Files:**
- Modify: `app/src/main/kotlin/com/pda/app/ui/i18n/AppStrings.kt`、`ChineseStrings.kt`、`EnglishStrings.kt`、`SpanishStrings.kt`（各自末尾 `}` 之前）
- Modify: `app/src/test/java/com/pda/app/AppStringsParityTest.kt`

- [ ] **Step 1: 先给测试加参数化用例（会编译失败）**

在 `AppStringsParityTest` 类里加：

```kotlin
    @Test
    fun `my stats parameterized strings interpolate in every language`() {
        impls.forEach { (name, s) ->
            val v = s.stats_barValue("9:00", 12)
            assertTrue("$name barValue", v.contains("9:00") && v.contains("12"))
        }
    }
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.AppStringsParityTest"`
Expected: 编译失败（`stats_barValue` 不存在）。

- [ ] **Step 3: 接口加字段**

`AppStrings.kt` 末尾 `}` 之前加：

```kotlin
    // ── My Receiving ──────────────────────────────────────────────────────────
    val home_myStats: String
    val home_todayMine: String
    val stats_title: String
    val stats_today: String
    val stats_week: String
    val stats_month: String
    val stats_scopeNote: String
    val stats_items: String
    val stats_packages: String
    val stats_customers: String
    val stats_perHour: String
    val stats_byTime: String
    val stats_byCustomer: String
    val stats_recent: String
    val stats_other: String
    val stats_noCustomer: String
    val stats_empty: String
    val stats_noPermission: String
    val stats_loadFailed: String
    val stats_tapBar: String
    fun stats_barValue(label: String, count: Int): String
```

- [ ] **Step 4: 中文**

`ChineseStrings.kt` 末尾 `}` 之前加：

```kotlin
    override val home_myStats = "我的收货"
    override val home_todayMine = "今日我的收货"
    override val stats_title = "我的收货"
    override val stats_today = "今日"
    override val stats_week = "本周"
    override val stats_month = "本月"
    override val stats_scopeNote = "仅统计本人录入（当前仓库）"
    override val stats_items = "收货件数"
    override val stats_packages = "码头包裹数"
    override val stats_customers = "涉及客户数"
    override val stats_perHour = "平均件/小时"
    override val stats_byTime = "按时间"
    override val stats_byCustomer = "按客户"
    override val stats_recent = "最近录入"
    override val stats_other = "其他"
    override val stats_noCustomer = "未指定客户"
    override val stats_empty = "这段时间还没有收货"
    override val stats_noPermission = "没有报表权限，请联系管理员"
    override val stats_loadFailed = "加载失败"
    override val stats_tapBar = "点柱子看数量"
    override fun stats_barValue(label: String, count: Int) = "$label：$count 件"
```

- [ ] **Step 5: 英文**

`EnglishStrings.kt` 末尾 `}` 之前加：

```kotlin
    override val home_myStats = "My Receiving"
    override val home_todayMine = "My receiving today"
    override val stats_title = "My Receiving"
    override val stats_today = "Today"
    override val stats_week = "This week"
    override val stats_month = "This month"
    override val stats_scopeNote = "Only units you entered (current warehouse)"
    override val stats_items = "Units received"
    override val stats_packages = "Dock packages"
    override val stats_customers = "Customers"
    override val stats_perHour = "Avg units/hour"
    override val stats_byTime = "By time"
    override val stats_byCustomer = "By customer"
    override val stats_recent = "Recent entries"
    override val stats_other = "Other"
    override val stats_noCustomer = "No customer"
    override val stats_empty = "No receiving in this period"
    override val stats_noPermission = "No report permission, contact your administrator"
    override val stats_loadFailed = "Failed to load"
    override val stats_tapBar = "Tap a bar to see the count"
    override fun stats_barValue(label: String, count: Int) = "$label: $count units"
```

- [ ] **Step 6: 西班牙文**

`SpanishStrings.kt` 末尾 `}` 之前加：

```kotlin
    override val home_myStats = "Mis recepciones"
    override val home_todayMine = "Mis recepciones de hoy"
    override val stats_title = "Mis recepciones"
    override val stats_today = "Hoy"
    override val stats_week = "Esta semana"
    override val stats_month = "Este mes"
    override val stats_scopeNote = "Solo unidades registradas por ti (almacén actual)"
    override val stats_items = "Unidades recibidas"
    override val stats_packages = "Paquetes en muelle"
    override val stats_customers = "Clientes"
    override val stats_perHour = "Prom. unidades/hora"
    override val stats_byTime = "Por tiempo"
    override val stats_byCustomer = "Por cliente"
    override val stats_recent = "Registros recientes"
    override val stats_other = "Otros"
    override val stats_noCustomer = "Sin cliente"
    override val stats_empty = "Sin recepciones en este periodo"
    override val stats_noPermission = "Sin permiso de informes, contacta al administrador"
    override val stats_loadFailed = "Error al cargar"
    override val stats_tapBar = "Toca una barra para ver la cantidad"
    override fun stats_barValue(label: String, count: Int) = "$label: $count unidades"
```

- [ ] **Step 7: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.AppStringsParityTest"`
Expected: PASS（原有用例 + 新用例）。

- [ ] **Step 8: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/i18n app/src/test/java/com/pda/app/AppStringsParityTest.kt
git commit -m "feat(my-stats): strings in Chinese, English and Spanish" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: `MyStatsViewModel`

设计 §4「4 我的收货」三档切换、§8「没有 reports 时显示『没有报表权限，请联系管理员』」「Admin 视为全部页面」。权限在进页面时按 `allowedPages` / `roles` 判断，不等接口 403；接口仍返回 403 时也显示同一句提示。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsUiState.kt`
- Create: `app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsViewModel.kt`
- Test: `app/src/test/java/com/pda/app/mystats/MyStatsViewModelTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.mystats

import androidx.lifecycle.SavedStateHandle
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.mystats.MyStatsLoader
import com.pda.app.ui.mystats.MyStatsViewModel
import com.pda.app.ui.mystats.StatsContent
import com.pda.app.ui.mystats.StatsRange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class MyStatsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repo = FakeStatsRepo()
    private val session = SessionManager()
    private val clock = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC)

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun vm(warehouseId: String? = "3") =
        MyStatsViewModel(MyStatsLoader(repo), session, clock, SavedStateHandle(mapOf("warehouseId" to warehouseId)))

    private fun TestScope.readyVm(): MyStatsViewModel {
        session.start("token", statsUser())
        return vm().also { advanceUntilIdle() }
    }

    @Test
    fun `without reports permission shows the message and sends nothing`() = runTest(dispatcher) {
        session.start("token", statsUser(pages = listOf("receiving", "dock-receiving")))
        val vm = vm()
        advanceUntilIdle()
        assertEquals(StatsContent.NoPermission, vm.uiState.value.content)
        assertTrue(repo.throughputCalls.isEmpty())
    }

    @Test
    fun `admin without pages can view`() = runTest(dispatcher) {
        session.start("token", statsUser(pages = emptyList(), roles = listOf("Admin")))
        val vm = vm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.content is StatsContent.Ready)
    }

    @Test
    fun `opens on today with an hourly request for this user`() = runTest(dispatcher) {
        val vm = readyVm()
        assertEquals(StatsRange.Today, vm.uiState.value.range)
        assertEquals(StatsRange.Today, (vm.uiState.value.content as StatsContent.Ready).stats.range)
        assertEquals(ThroughputCall(3, TODAY, TODAY, StatsGranularity.Hour, "U:abc-123"), repo.throughputCalls.single())
    }

    @Test
    fun `switching to week reloads by day from monday`() = runTest(dispatcher) {
        val vm = readyVm()
        vm.selectRange(StatsRange.Week)
        advanceUntilIdle()
        assertEquals(StatsRange.Week, (vm.uiState.value.content as StatsContent.Ready).stats.range)
        assertTrue(repo.throughputCalls.contains(ThroughputCall(3, LocalDate.of(2026, 11, 30), TODAY, StatsGranularity.Day, "U:abc-123")))
    }

    @Test
    fun `selecting the current range again does not reload`() = runTest(dispatcher) {
        val vm = readyVm()
        vm.selectRange(StatsRange.Today)
        advanceUntilIdle()
        assertEquals(1, repo.throughputCalls.size)
    }

    @Test
    fun `server 403 shows the no permission message`() = runTest(dispatcher) {
        repo.throughputAnswer = { NetworkResult.Error("No permission, contact your administrator", 403) }
        val vm = readyVm()
        assertEquals(StatsContent.NoPermission, vm.uiState.value.content)
    }

    @Test
    fun `failure shows error and retry recovers`() = runTest(dispatcher) {
        repo.throughputAnswer = { NetworkResult.Error("boom", 500) }
        val vm = readyVm()
        assertEquals(StatsContent.Error, vm.uiState.value.content)

        repo.throughputAnswer = { NetworkResult.Success(throughput(receiving = 2)) }
        vm.retry()
        advanceUntilIdle()
        assertEquals(2, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)
    }

    @Test
    fun `a slower earlier range never overwrites the latest`() = runTest(dispatcher) {
        val vm = readyVm()
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.selectRange(StatsRange.Week)
        runCurrent()
        vm.selectRange(StatsRange.Month)
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(StatsRange.Month, vm.uiState.value.range)
        assertEquals(StatsRange.Month, (vm.uiState.value.content as StatsContent.Ready).stats.range)
    }

    @Test
    fun `missing warehouse shows error`() = runTest(dispatcher) {
        session.start("token", statsUser())
        val vm = vm(warehouseId = null)
        advanceUntilIdle()
        assertEquals(StatsContent.Error, vm.uiState.value.content)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsViewModelTest"`
Expected: 编译失败（`MyStatsViewModel` 不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsUiState.kt`：

```kotlin
package com.pda.app.ui.mystats

sealed interface StatsContent {
    data object Loading : StatsContent
    /** 没有 reports 页面权限（进页面前判断，或接口返回 403）。 */
    data object NoPermission : StatsContent
    data object Error : StatsContent
    data class Ready(val stats: MyStats) : StatsContent
}

data class MyStatsUiState(
    val range: StatsRange = StatsRange.Today,
    val content: StatsContent = StatsContent.Loading
)
```

`app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsViewModel.kt`：

```kotlin
package com.pda.app.ui.mystats

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.session.PagePermissions
import com.pda.app.data.session.SessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class MyStatsViewModel @Inject constructor(
    private val loader: MyStatsLoader,
    private val sessionManager: SessionManager,
    private val clock: Clock,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private companion object {
        const val TAG = "PDA/MyStatsViewModel"
    }

    private val warehouseId: Int? = savedStateHandle.get<String>("warehouseId")?.toIntOrNull()

    private val _uiState = MutableStateFlow(MyStatsUiState())
    val uiState: StateFlow<MyStatsUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        load()
    }

    fun selectRange(range: StatsRange) {
        val current = _uiState.value
        if (range == current.range && current.content !is StatsContent.Error) return
        _uiState.update { it.copy(range = range) }
        load()
    }

    fun retry() = load()

    private fun load() {
        val user = sessionManager.session.value?.user
        if (user == null || !PagePermissions.canViewReports(user)) {
            _uiState.update { it.copy(content = StatsContent.NoPermission) }
            return
        }
        val wid = warehouseId
        if (wid == null) {
            Log.w(TAG, "load: missing warehouseId")
            _uiState.update { it.copy(content = StatsContent.Error) }
            return
        }
        val range = _uiState.value.range
        // 换档时取消上一档，慢的旧请求不会盖掉新档的数据
        loadJob?.cancel()
        _uiState.update { it.copy(content = StatsContent.Loading) }
        loadJob = viewModelScope.launch {
            val result = loader.load(wid, user.userId, range, LocalDate.now(clock))
            val content = when (result) {
                is NetworkResult.Success -> StatsContent.Ready(result.data)
                is NetworkResult.Error -> {
                    Log.w(TAG, "load $range failed: ${result.code} ${result.message}")
                    if (result.code == 403) StatsContent.NoPermission else StatsContent.Error
                }
                NetworkResult.Loading -> StatsContent.Loading
            }
            _uiState.update { it.copy(content = content) }
        }
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.mystats.MyStatsViewModelTest"`
Expected: PASS（9 个用例）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsUiState.kt app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsViewModel.kt app/src/test/java/com/pda/app/mystats/MyStatsViewModelTest.kt
git commit -m "feat(my-stats): MyStatsViewModel with range switch and permission gate" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: 统计页界面

设计 §4「4 我的收货」：三档切换 + 「仅统计本人录入（当前仓库）」、4 个指标、柱状图、按客户（前 3 + 其他）、最近 3 条（时间、SKU、SN · 客户，不显示状况）。

图表规则：
- 只有一个系列，用主题主色、单一颜色，所以不需要图例，标题就说明了画的是什么。
- 柱子顶端圆角 4dp，从底线长出来，柱与柱之间留 2dp 空隙。网格线和坐标轴都弱化。
- 柱子不逐根标数字。点一下柱子，上方显示「标签：N 件」（触屏上相当于悬停提示），每根柱子都有 `contentDescription`，读屏能读出来。
- 按客户的横条旁边直接写名称和数字，所以颜色不是唯一的区分方式。「其他」用中性灰。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/mystats/StatsCharts.kt`
- Create: `app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsScreen.kt`

- [ ] **Step 1: 新建 `StatsCharts.kt`**

```kotlin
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
```

- [ ] **Step 2: 新建 `MyStatsScreen.kt`**

```kotlin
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
```

- [ ] **Step 3: 编译**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL（页面还没接路由，下一个任务接）。

- [ ] **Step 4: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/mystats/StatsCharts.kt app/src/main/kotlin/com/pda/app/ui/mystats/MyStatsScreen.kt
git commit -m "feat(my-stats): stats screen with bar chart and customer bars" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: 首页卡片、磁贴、路由

设计 §4「0 首页」：新增「我的收货」磁贴（打开 4），顶部「今日我的收货」卡片（件数、码头包裹数、件/小时，点卡片进入 4）；§7「首页卡片复用今日档的数据」；§8「没有 reports 时首页不显示卡片」。

`HomeViewModel` 依赖 `WarehouseRepository` 和 DataStore 版的 `UserPreferences`，现在没有单测。卡片的数字全部来自 `MyStatsLoader`，已经在 Task 4 测过。这里只做接线，靠编译和 Task 9 的真机检查验证。

**Files:**
- Modify: `app/src/main/kotlin/com/pda/app/ui/home/HomeUiState.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/home/HomeViewModel.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/home/HomeScreen.kt`
- Modify: `app/src/main/kotlin/com/pda/app/MainActivity.kt`

- [ ] **Step 1: `HomeUiState.kt` 整个文件替换为**

```kotlin
package com.pda.app.ui.home

import com.pda.app.data.api.model.WarehouseDto

data class HomeUiState(
    val userFullName: String = "",
    val warehouseState: WarehouseState = WarehouseState.Loading,
    val selectedWarehouse: WarehouseDto? = null,
    /** 同时有 receiving 和 dock-receiving 页面权限（设计 §8）。 */
    val canUseReceivingEntry: Boolean = false,
    /** 「今日我的收货」卡片；没有 reports 权限时 Hidden，首页不显示（设计 §8）。 */
    val today: TodayStats = TodayStats.Hidden
)

sealed interface WarehouseState {
    data object Loading : WarehouseState
    data class Success(val warehouses: List<WarehouseDto>) : WarehouseState
    data class Error(val message: String) : WarehouseState
}

sealed interface TodayStats {
    data object Hidden : TodayStats
    data object Loading : TodayStats
    data object Failed : TodayStats
    data class Ready(val receiving: Int, val dock: Int, val itemsPerHour: Double?) : TodayStats
}
```

- [ ] **Step 2: `HomeViewModel.kt` 整个文件替换为**

（保留第 ② 份计划加的 `canUseReceivingEntry`。新增两个构造参数，Hilt 自动注入，没有别处手动构造 `HomeViewModel`。）

```kotlin
package com.pda.app.ui.home

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.WarehouseDto
import com.pda.app.data.prefs.UserPreferences
import com.pda.app.data.repository.WarehouseRepository
import com.pda.app.data.session.PagePermissions
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.mystats.MyStatsLoader
import com.pda.app.ui.mystats.StatsRange
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val warehouseRepository: WarehouseRepository,
    private val userPreferences: UserPreferences,
    private val statsLoader: MyStatsLoader,
    private val clock: Clock
) : ViewModel() {

    private companion object {
        const val TAG = "PDA/HomeViewModel"
    }

    private val canViewReports = PagePermissions.canViewReports(sessionManager.session.value?.user)

    private val _uiState = MutableStateFlow(
        HomeUiState(
            userFullName = sessionManager.session.value?.user?.fullName ?: "",
            canUseReceivingEntry = PagePermissions.canUseReceivingEntry(sessionManager.session.value?.user),
            today = if (canViewReports) TodayStats.Loading else TodayStats.Hidden
        )
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var todayJob: Job? = null

    init {
        loadWarehouses()
    }

    fun loadWarehouses() {
        warehouseRepository.getWarehouses()
            .onEach { result ->
                when (result) {
                    is NetworkResult.Loading ->
                        _uiState.update { it.copy(warehouseState = WarehouseState.Loading) }
                    is NetworkResult.Success -> {
                        val list = result.data
                        val selected = resolveSelected(list)
                        selected?.let { sessionManager.selectWarehouse(it) }
                        _uiState.update {
                            it.copy(warehouseState = WarehouseState.Success(list), selectedWarehouse = selected)
                        }
                        refreshToday()
                    }
                    is NetworkResult.Error ->
                        _uiState.update { it.copy(warehouseState = WarehouseState.Error(result.message)) }
                }
            }
            .launchIn(viewModelScope)
    }

    /** 优先用 DataStore 记住的仓库（仍在列表中），否则取首个启用仓库。 */
    private suspend fun resolveSelected(list: List<WarehouseDto>): WarehouseDto? {
        if (list.isEmpty()) return null
        val savedId = userPreferences.selectedWarehouseId.first()
        return list.firstOrNull { it.id == savedId }
            ?: list.firstOrNull { it.isActive }
            ?: list.first()
    }

    fun selectWarehouse(warehouse: WarehouseDto) {
        Log.i(TAG, "selectWarehouse: ${warehouse.warehouseCode}")
        sessionManager.selectWarehouse(warehouse)
        // 换仓库：旧仓库的数字不能留着，先显示加载中
        _uiState.update {
            it.copy(selectedWarehouse = warehouse, today = if (canViewReports) TodayStats.Loading else TodayStats.Hidden)
        }
        viewModelScope.launch { userPreferences.setSelectedWarehouseId(warehouse.id) }
        refreshToday()
    }

    /**
     * 刷新「今日我的收货」卡片（设计 §7：复用今日档的数据，不取最近录入）。
     * 首页每次回到前台都会调用；已有数字时静默刷新，失败也保留旧数字。
     */
    fun refreshToday() {
        if (!canViewReports) return
        val warehouse = _uiState.value.selectedWarehouse ?: return
        val userId = sessionManager.session.value?.user?.userId ?: return
        todayJob?.cancel()
        if (_uiState.value.today !is TodayStats.Ready) {
            _uiState.update { it.copy(today = TodayStats.Loading) }
        }
        todayJob = viewModelScope.launch {
            val result = statsLoader.load(warehouse.id, userId, StatsRange.Today, LocalDate.now(clock), withRecent = false)
            _uiState.update { s ->
                s.copy(
                    today = when (result) {
                        is NetworkResult.Success ->
                            TodayStats.Ready(result.data.receiving, result.data.dock, result.data.itemsPerHour)
                        is NetworkResult.Error -> {
                            Log.w(TAG, "refreshToday failed: ${result.code} ${result.message}")
                            if (s.today is TodayStats.Ready) s.today else TodayStats.Failed
                        }
                        NetworkResult.Loading -> s.today
                    }
                )
            }
        }
    }

    fun logout() {
        Log.i(TAG, "logout")
        sessionManager.clear()
    }
}
```

- [ ] **Step 3: `HomeScreen.kt`**

1. 函数参数在 `onNavigateToReceivingEntry: (Int) -> Unit,` 后加：

```kotlin
    onNavigateToMyStats: (Int) -> Unit,
```

2. import 加：

```kotlin
import androidx.compose.material.icons.filled.BarChart
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.pda.app.ui.mystats.formatPerHour
```

3. 在 `val strings = LocalAppStrings.current` 下一行加：

```kotlin
    // 每次回到首页（比如收完货返回）刷新今日卡片
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshToday() }
```

4. 在 `val goWith: ((Int) -> Unit) -> Unit = { ... }` 定义的下一行（第一行磁贴 `Row` 之前）加卡片：

```kotlin
            if (uiState.today != TodayStats.Hidden) {
                TodayCard(
                    today = uiState.today,
                    enabled = uiState.selectedWarehouse != null,
                    onClick = { goWith(onNavigateToMyStats) }
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
```

5. 第二行磁贴里「收货报表」后面的 `Spacer(Modifier.weight(1f))` 换成：

```kotlin
                ActionTile(
                    label = strings.home_myStats,
                    icon = Icons.Default.BarChart,
                    enabled = uiState.selectedWarehouse != null,
                    modifier = Modifier.weight(1f)
                ) { goWith(onNavigateToMyStats) }
```

（磁贴对所有账号都显示；没有 reports 权限时点进去显示提示，设计 §8。）

6. 文件末尾（`ActionTile` 后面）加：

```kotlin
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodayCard(today: TodayStats, enabled: Boolean, onClick: () -> Unit) {
    val strings = LocalAppStrings.current
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(strings.home_todayMine, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(8.dp))
            when (today) {
                TodayStats.Loading -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                TodayStats.Failed -> Text(
                    strings.stats_loadFailed,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
                is TodayStats.Ready -> Row(modifier = Modifier.fillMaxWidth()) {
                    TodayFigure(strings.stats_items, today.receiving.toString(), Modifier.weight(1f))
                    TodayFigure(strings.stats_packages, today.dock.toString(), Modifier.weight(1f))
                    TodayFigure(strings.stats_perHour, formatPerHour(today.itemsPerHour), Modifier.weight(1f))
                }
                TodayStats.Hidden -> Unit
            }
        }
    }
}

@Composable
private fun TodayFigure(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
```

- [ ] **Step 4: `MainActivity.kt`**

import 加：

```kotlin
import com.pda.app.ui.mystats.MyStatsScreen
```

`HomeScreen(...)` 调用里在 `onNavigateToReceivingEntry = { ... }` 后加参数：

```kotlin
                                onNavigateToMyStats = { warehouseId ->
                                    navController.navigate("my-stats/$warehouseId")
                                }
```

在 `composable("receive-report/{warehouseId}")` 之前加：

```kotlin
                        composable(
                            route = "my-stats/{warehouseId}",
                            arguments = listOf(navArgument("warehouseId") { type = NavType.StringType })
                        ) {
                            MyStatsScreen(onBack = { navController.popBackStack() })
                        }
```

- [ ] **Step 5: 编译 + 全部单测 + lint**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

Run: `.\gradlew.bat testDebugUnitTest`
Expected: 全部 PASS。

Run: `.\gradlew.bat lint`
Expected: 没有新增 Error（Warning 可以有）。

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/home app/src/main/kotlin/com/pda/app/MainActivity.kt
git commit -m "feat(my-stats): home today card, My Receiving tile and route" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: 真机验收

单测覆盖不了真实后端的计数口径和界面排版。用测试账号在 PDA 上逐条走一遍，结果记在 PR 描述里。对照数据用网页端「作业日报」：选同一仓库、同一日期，人员选自己。

**Files:** 无代码改动。

- [ ] **Step 1: 装到手机**

Run: `.\gradlew.bat installDebug`
Expected: Installed on 1 device。

- [ ] **Step 2: 按清单逐条验**

| # | 操作 | 期望 |
|---|---|---|
| 1 | 有 `reports` 权限的账号登录 | 首页顶部有「今日我的收货」卡片（件数 / 码头包裹数 / 件/小时），第二行有「收货报表」「我的收货」 |
| 2 | 对照网页作业日报（今天、本人） | 收货件数 = Receiving，码头包裹数 = Dock |
| 3 | 点卡片 | 进入「我的收货」，默认「今日」，标注「仅统计本人录入（当前仓库）」 |
| 4 | 今日柱状图 | 8:00–17:00 每小时一根；早于 8 点或晚于 17 点有收货时图表自动扩展；点柱子显示「9:00：12 件」 |
| 5 | 切「本周」 | 从本周一到今天每天一根，标签 `M/d`；件/小时 = 件数 ÷ 网页按小时看到的有收货小时数 |
| 6 | 切「本月」 | 从 1 号到今天每天一根，每 4 根标一个日期；件/小时有数字（分段请求合并） |
| 7 | 按客户 | 最多 3 个客户 + 「其他」，按收货件数从多到少排（和网页按总数的顺序可能不同） |
| 8 | 最近录入 | 最新 3 条：时间、SKU、SN · 客户；本周 / 本月档的时间带日期 |
| 9 | 在「收货录入」保存一件后回到首页 | 卡片的件数加 1，不用重新登录 |
| 10 | 首页换仓库 | 卡片先转圈，再显示新仓库的数字 |
| 11 | 没有 `reports` 权限的账号 | 首页没有卡片；点「我的收货」显示「没有报表权限，请联系管理员」；收货录入照常可用 |
| 12 | 管理员账号（`allowedPages` 为空、`roles` 含 Admin） | 有卡片，统计页能打开 |
| 13 | 今天还没收货的账号 | 指标都是 0，件/小时显示「—」，下面显示「这段时间还没有收货」 |
| 14 | 统计页断网后切档 | 显示「加载失败」和重试按钮；恢复网络点重试后正常 |
| 15 | 中文 / 英文 / 西班牙文各切一次 | 统计页和卡片文字都跟着变，没有空白 |

- [ ] **Step 3: 记录**

不符合期望的条目开 issue 或在本分支修，修完重跑对应条目。

---

## 设计覆盖对照（本计划部分）

| 设计条目 | 任务 |
|---|---|
| §4 0 首页「我的收货」磁贴、「今日我的收货」卡片（件数、码头包裹数、件/小时，点卡片进入 4） | 8 |
| §4 4 三档切换、「仅统计本人录入（当前仓库）」 | 6、7 |
| §4 4 四个指标 | 3、4、7 |
| §4 4 柱状图（今日按小时，本周 / 本月按天） | 3、7 |
| §4 4 按客户前 3 + 其他 | 3、7 |
| §4 4 最近录入 3 条（时间、SKU、SN · 客户，不显示状况） | 2、4、7 |
| §5 `daily-throughput`、`/details`（`stage=Receiving&detailActor=…`） | 1、2 |
| §7 `actor = U:{userId}`、日期窗口 | 3、4 |
| §7 指标来源（summary / customers / trend 的 Receiving、Dock） | 1、3 |
| §7 件/小时 = 件数 ÷ 有收货的小时数；本周请求两次；本月按 7 天分段请求再合并 | 3、4 |
| §7 按客户按 Receiving 重新排序 | 3 |
| §7 首页卡片复用今日档的数据 | 4、8 |
| §8 没有 reports：统计页提示、首页不显示卡片、收货录入不受影响；Admin 视为全部页面 | 6、8（权限判断在第 ① 份 Task 13） |
| §9 `ReportApiService`、`MyStatsRepository`、`ui/mystats/` 三件套、路由 `my-stats/{warehouseId}`、三种语言 | 1、2、5、6、7、8 |
| §10 统计换算单测；仓库层 MockWebServer（成功、403、400 文字、断网） | 2、3、4 |
| §10 手工测试「没有 reports 权限的账号」 | 9 |
| §11 第 2、3 条（本月件/小时、本月柱状图） | 偏差 1、2 |
