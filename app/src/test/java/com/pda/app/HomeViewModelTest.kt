package com.pda.app

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.WarehouseApiService
import com.pda.app.data.api.model.WarehouseDto
import com.pda.app.data.prefs.UserPreferences
import com.pda.app.data.repository.WarehouseRepository
import com.pda.app.data.session.SessionManager
import com.pda.app.mystats.FakeStatsRepo
import com.pda.app.mystats.TODAY
import com.pda.app.mystats.hourBucket
import com.pda.app.mystats.statsUser
import com.pda.app.mystats.throughput
import com.pda.app.ui.home.HomeUiState
import com.pda.app.ui.home.HomeViewModel
import com.pda.app.ui.home.TodayStats
import com.pda.app.ui.home.WarehouseState
import com.pda.app.ui.mystats.MyStatsLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private class HomeTestWarehouseApi(var response: () -> Response<List<WarehouseDto>>) : WarehouseApiService {
    override suspend fun getWarehouses(): Response<List<WarehouseDto>> = response()
}

private class HomeTestPrefs : UserPreferences {
    override val lastUsername = flowOf<String?>(null)
    override val lastPassword = flowOf<String?>(null)
    override val rememberUsername = flowOf(true)
    override val selectedWarehouseId = flowOf<Int?>(null)
    override val dockInputMethod = flowOf<String?>(null)
    override val appLanguage = flowOf<String?>(null)
    override suspend fun saveLoginCredentials(username: String, password: String, remember: Boolean) {}
    override suspend fun setSelectedWarehouseId(id: Int) {}
    override suspend fun setDockInputMethod(name: String) {}
    override suspend fun setAppLanguage(name: String) {}
    override val fixedCustomer = flowOf<com.pda.app.data.api.model.CustomerRef?>(null)
    override suspend fun setFixedCustomer(customer: com.pda.app.data.api.model.CustomerRef?) {}
}

private class HomeTestClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
}

class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val statsRepo = FakeStatsRepo()
    private val session = SessionManager()
    private val clock = HomeTestClock(Instant.parse("2026-12-03T10:00:00Z"))
    private val ca01 = WarehouseDto(3, "CA01", "Ontario", true)
    private val nj01 = WarehouseDto(4, "NJ01", "Edison", true)
    private val warehouseApi = HomeTestWarehouseApi { Response.success(listOf(ca01, nj01)) }

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun vm() = HomeViewModel(session, WarehouseRepository(warehouseApi), HomeTestPrefs(), MyStatsLoader(statsRepo), clock)

    /**
     * WarehouseRepository 在 Dispatchers.IO 上取数据，虚拟时间等不到它；
     * 轮询到 [done] 成立（默认：仓库列表落定），再把主线程上排着的（今日卡片请求）跑完。
     */
    private fun TestScope.settle(
        vm: HomeViewModel,
        done: (HomeUiState) -> Boolean = { it.warehouseState !is WarehouseState.Loading }
    ) {
        repeat(400) {
            advanceUntilIdle()
            if (done(vm.uiState.value)) {
                advanceUntilIdle()
                return
            }
            Thread.sleep(5)
        }
        error("warehouse list never settled")
    }

    private fun answerToday(receiving: Int) {
        statsRepo.throughputAnswer = {
            NetworkResult.Success(throughput(receiving = receiving, dock = 1, trend = listOf(hourBucket(TODAY, 9, receiving))))
        }
    }

    @Test
    fun `card is hidden without reports permission and nothing is requested`() = runTest(dispatcher) {
        session.start("token", statsUser(pages = listOf("receiving", "dock-receiving")))
        val vm = vm()
        assertEquals(TodayStats.Hidden, vm.uiState.value.today)
        settle(vm)
        vm.refreshToday()
        advanceUntilIdle()
        assertEquals(TodayStats.Hidden, vm.uiState.value.today)
        assertTrue(statsRepo.throughputCalls.isEmpty())
    }

    @Test
    fun `card goes from loading to ready with today's numbers`() = runTest(dispatcher) {
        session.start("token", statsUser())
        val gate = CompletableDeferred<Unit>()
        statsRepo.gate = gate
        answerToday(12)
        val vm = vm()
        settle(vm)
        assertEquals(TodayStats.Loading, vm.uiState.value.today)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(TodayStats.Ready(TODAY, 12, 1), vm.uiState.value.today)
        assertEquals(3, statsRepo.throughputCalls.single().warehouseId)
        assertTrue(statsRepo.recentCalls.isEmpty())
    }

    @Test
    fun `failed refresh on the same day keeps the old numbers`() = runTest(dispatcher) {
        session.start("token", statsUser())
        answerToday(12)
        val vm = vm()
        settle(vm)
        val ready = vm.uiState.value.today
        assertTrue(ready is TodayStats.Ready)

        statsRepo.throughputAnswer = { NetworkResult.Error("boom", 500) }
        vm.refreshToday()
        advanceUntilIdle()
        assertEquals(ready, vm.uiState.value.today)
    }

    @Test
    fun `failed refresh on a new day drops yesterday's numbers`() = runTest(dispatcher) {
        session.start("token", statsUser())
        answerToday(12)
        val vm = vm()
        settle(vm)
        assertTrue(vm.uiState.value.today is TodayStats.Ready)

        clock.now = Instant.parse("2026-12-04T08:00:00Z")
        statsRepo.throughputAnswer = { NetworkResult.Error("boom", 500) }
        vm.refreshToday()
        advanceUntilIdle()
        assertEquals(TodayStats.Failed, vm.uiState.value.today)
    }

    @Test
    fun `first load failure shows failed`() = runTest(dispatcher) {
        session.start("token", statsUser())
        statsRepo.throughputAnswer = { NetworkResult.Error("boom", 500) }
        val vm = vm()
        settle(vm)
        assertEquals(TodayStats.Failed, vm.uiState.value.today)
    }

    @Test
    fun `server 403 hides the card and stops asking`() = runTest(dispatcher) {
        session.start("token", statsUser())
        answerToday(12)
        val vm = vm()
        settle(vm)
        assertTrue(vm.uiState.value.today is TodayStats.Ready)

        statsRepo.throughputAnswer = { NetworkResult.Error("No permission", 403) }
        vm.refreshToday()
        advanceUntilIdle()
        assertEquals(TodayStats.Hidden, vm.uiState.value.today)

        val calls = statsRepo.throughputCalls.size
        vm.refreshToday()
        vm.selectWarehouse(nj01)
        advanceUntilIdle()
        assertEquals(TodayStats.Hidden, vm.uiState.value.today)
        assertEquals(calls, statsRepo.throughputCalls.size)
    }

    @Test
    fun `switching warehouse clears the old numbers and loads the new warehouse`() = runTest(dispatcher) {
        session.start("token", statsUser())
        answerToday(12)
        val vm = vm()
        settle(vm)
        assertTrue(vm.uiState.value.today is TodayStats.Ready)

        val gate = CompletableDeferred<Unit>()
        statsRepo.gate = gate
        answerToday(5)
        vm.selectWarehouse(nj01)
        runCurrent()
        assertEquals(TodayStats.Loading, vm.uiState.value.today)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(TodayStats.Ready(TODAY, 5, 1), vm.uiState.value.today)
        assertEquals(4, statsRepo.throughputCalls.last().warehouseId)
    }

    @Test
    fun `empty warehouse list does not leave the card spinning`() = runTest(dispatcher) {
        session.start("token", statsUser())
        warehouseApi.response = { Response.success(emptyList()) }
        val vm = vm()
        settle(vm)
        assertEquals(TodayStats.Hidden, vm.uiState.value.today)
        assertTrue(statsRepo.throughputCalls.isEmpty())
    }

    @Test
    fun `failed warehouse list does not leave the card spinning`() = runTest(dispatcher) {
        session.start("token", statsUser())
        warehouseApi.response = { Response.error(500, "{}".toResponseBody("application/json".toMediaType())) }
        val vm = vm()
        settle(vm)
        assertTrue(vm.uiState.value.warehouseState is WarehouseState.Error)
        assertEquals(TodayStats.Hidden, vm.uiState.value.today)

        // 重试成功后卡片正常加载
        warehouseApi.response = { Response.success(listOf(ca01)) }
        answerToday(7)
        vm.loadWarehouses()
        settle(vm) { it.warehouseState is WarehouseState.Success }
        assertEquals(TodayStats.Ready(TODAY, 7, 1), vm.uiState.value.today)
    }
}
