package com.pda.app

import androidx.lifecycle.SavedStateHandle
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingApiService
import com.pda.app.data.api.model.ReceivedBatch
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.RecentEntryPage
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.data.session.SessionManager
import com.pda.app.mystats.DetailsCall
import com.pda.app.mystats.FakeStatsRepo
import com.pda.app.mystats.TODAY
import com.pda.app.mystats.ThroughputCall
import com.pda.app.mystats.dayBucket
import com.pda.app.mystats.statsUser
import com.pda.app.mystats.throughput
import com.pda.app.ui.receivereport.DockError
import com.pda.app.ui.receivereport.ProductReceivingUiState
import com.pda.app.ui.receivereport.ReceiveReportUiState
import com.pda.app.ui.receivereport.ReceiveReportViewModel
import com.pda.app.ui.receivereport.ReportTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 只记录码头批次请求；其余接口用不到。 */
private class FakeDockReportRepository : ReceivingRepository(
    Proxy.newProxyInstance(
        ReceivingApiService::class.java.classLoader,
        arrayOf(ReceivingApiService::class.java)
    ) { _, _, _ -> error("unused") } as ReceivingApiService,
    Json { ignoreUnknownKeys = true }
) {
    var batchCalls = 0
    var batches: List<ReceivedBatch> = emptyList()
    var error: NetworkResult.Error? = null

    override fun getReceivedBatches(warehouseId: Int, scanUser: String, sinceDate: String): Flow<NetworkResult<List<ReceivedBatch>>> {
        batchCalls++
        return flowOf(NetworkResult.Loading, error ?: NetworkResult.Success(batches))
    }
}

/** 可拨动的时钟：测「数据新鲜就不刷新」。 */
private class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
    fun advance(d: Duration) { now = now.plus(d) }
}

class ReceiveReportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val dockRepo = FakeDockReportRepository()
    private val statsRepo = FakeStatsRepo()
    private val session = SessionManager()
    private val clock = MutableClock(Instant.parse("2026-12-03T10:00:00Z"))
    private val stale: Duration = ReceiveReportViewModel.FRESH_FOR.plusSeconds(1)
    private val pageSize = ReceiveReportViewModel.PRODUCT_PAGE_SIZE

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun vm(handle: SavedStateHandle = SavedStateHandle(mapOf("warehouseId" to "3"))) =
        ReceiveReportViewModel(dockRepo, statsRepo, session, clock, handle)

    /** 第 [page] 页的 [count] 条明细，时间各不相同（都在今天），标签号唯一。 */
    private fun entries(page: Int, count: Int): List<RecentEntry> = (0 until count).map { i ->
        RecentEntry(
            at = LocalDateTime.of(2026, 12, 3, 9, 0).minusSeconds((page - 1) * 1000L + i),
            sku = "SKU",
            serialNumber = "SN$page-$i",
            customer = "Pecron",
            trackingNumber = "1Z$page$i",
            label = "L$page-$i"
        )
    }

    private fun TestScope.productVm(): ReceiveReportViewModel {
        session.start("token", statsUser())
        return vm().also {
            it.onEnter()
            it.selectTab(ReportTab.Products)
            advanceUntilIdle()
        }
    }

    private fun ReceiveReportViewModel.productSuccess() = productState.value as ProductReceivingUiState.Success

    @Test
    fun `product tab loads lazily on first selection with this user's three-day window`() = runTest(dispatcher) {
        session.start("token", statsUser())
        val vm = vm()
        vm.onEnter()
        advanceUntilIdle()
        assertEquals(ProductReceivingUiState.Idle, vm.productState.value)
        assertTrue(statsRepo.detailsCalls.isEmpty())
        assertEquals(1, dockRepo.batchCalls)

        vm.selectTab(ReportTab.Products)
        advanceUntilIdle()
        assertEquals(DetailsCall(3, TODAY.minusDays(2), TODAY, "U:abc-123", 200, 1), statsRepo.detailsCalls.single())
        // 每天总数：同窗口、同人员 key、按天
        assertEquals(
            ThroughputCall(3, TODAY.minusDays(2), TODAY, StatsGranularity.Day, "U:abc-123"),
            statsRepo.throughputCalls.single()
        )
    }

    @Test
    fun `load more fetches the next page and appends until total is reached`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { call ->
            NetworkResult.Success(RecentEntryPage(300, entries(call.page, if (call.page == 1) pageSize else 100)))
        }
        val vm = productVm()
        val first = vm.productSuccess()
        assertTrue(first.hasMore)
        assertEquals(200, first.days.single().entries.size)

        vm.loadMoreProducts()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), statsRepo.detailsCalls.map { it.page })
        val second = vm.productSuccess()
        assertFalse(second.hasMore)
        val serials = second.days.single().entries.map { it.serialNumber }
        assertEquals(300, serials.size)
        assertEquals("SN1-0", serials.first())
        assertEquals("SN2-99", serials.last())

        vm.loadMoreProducts()   // 没有更多了，不再请求
        advanceUntilIdle()
        assertEquals(2, statsRepo.detailsCalls.size)
    }

    @Test
    fun `day header shows the day total from daily-throughput while the oldest day is only partly loaded`() = runTest(dispatcher) {
        // 第一页 200 条：今天 180 条 + 昨天 20 条；昨天实际 200 条
        val yesterday = TODAY.minusDays(1)
        statsRepo.detailsAnswer = {
            val todays = entries(1, 180)
            val yesterdays = (0 until 20).map { i ->
                RecentEntry(yesterday.atTime(18, 0).minusMinutes(i.toLong()), "SKU", "Y$i", "Pecron", label = "Y$i")
            }
            NetworkResult.Success(RecentEntryPage(380, todays + yesterdays))
        }
        statsRepo.throughputAnswer = {
            NetworkResult.Success(throughput(trend = listOf(dayBucket(TODAY.minusDays(2), 0), dayBucket(yesterday, 200), dayBucket(TODAY, 180))))
        }
        val vm = productVm()
        val days = vm.productSuccess().days
        assertTrue(vm.productSuccess().hasMore)
        assertEquals(listOf(180, 20), days.map { it.entries.size })
        assertEquals(listOf(180, 200), days.map { it.count })
        assertEquals(listOf(false, false), days.map { it.countIsPartial })
    }

    @Test
    fun `when day totals fail the partly loaded oldest day is marked as a lower bound`() = runTest(dispatcher) {
        val yesterday = TODAY.minusDays(1)
        statsRepo.detailsAnswer = {
            val yesterdays = (0 until 20).map { i ->
                RecentEntry(yesterday.atTime(18, 0).minusMinutes(i.toLong()), "SKU", "Y$i", "Pecron", label = "Y$i")
            }
            NetworkResult.Success(RecentEntryPage(380, entries(1, 180) + yesterdays))
        }
        statsRepo.throughputAnswer = { NetworkResult.Error("boom", 500) }
        val vm = productVm()
        val days = vm.productSuccess().days
        assertEquals(listOf(180, 20), days.map { it.count })
        assertEquals(listOf(false, true), days.map { it.countIsPartial })
    }

    @Test
    fun `rows repeated across pages are deduped by label`() = runTest(dispatcher) {
        val page1 = entries(1, pageSize)
        statsRepo.detailsAnswer = { call ->
            // 两页之间有新录入：第一页最后两条被挤到第二页开头
            val items = if (call.page == 1) page1 else page1.takeLast(2) + entries(2, 3)
            NetworkResult.Success(RecentEntryPage(205, items))
        }
        val vm = productVm()
        vm.loadMoreProducts()
        advanceUntilIdle()

        val labels = vm.productSuccess().days.flatMap { it.entries }.map { it.label }
        assertEquals(203, labels.size)
        assertEquals(labels.distinct(), labels)
    }

    @Test
    fun `a second load more tap while one is in flight is ignored`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { call -> NetworkResult.Success(RecentEntryPage(300, entries(call.page, if (call.page == 1) pageSize else 100))) }
        val vm = productVm()
        statsRepo.detailsGate = CompletableDeferred()

        vm.loadMoreProducts()
        runCurrent()
        assertTrue(vm.productSuccess().loadingMore)
        vm.loadMoreProducts()
        runCurrent()
        assertEquals(listOf(1, 2), statsRepo.detailsCalls.map { it.page })

        statsRepo.detailsGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(1, 2), statsRepo.detailsCalls.map { it.page })
        assertEquals(300, vm.productSuccess().days.single().entries.size)
    }

    @Test
    fun `a silent refresh while load more is in flight is skipped`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { call -> NetworkResult.Success(RecentEntryPage(300, entries(call.page, if (call.page == 1) pageSize else 100))) }
        val vm = productVm()
        statsRepo.detailsGate = CompletableDeferred()

        vm.loadMoreProducts()
        runCurrent()
        clock.advance(stale)
        vm.onEnter()
        runCurrent()
        assertEquals(listOf(1, 2), statsRepo.detailsCalls.map { it.page })

        statsRepo.detailsGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(300, vm.productSuccess().days.single().entries.size)
    }

    @Test
    fun `re-entering within the freshness window keeps the loaded pages`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { call -> NetworkResult.Success(RecentEntryPage(300, entries(call.page, if (call.page == 1) pageSize else 100))) }
        val vm = productVm()
        vm.loadMoreProducts()
        advanceUntilIdle()

        // 转屏：LaunchedEffect 重跑 onEnter
        clock.advance(Duration.ofSeconds(5))
        vm.onEnter()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), statsRepo.detailsCalls.map { it.page })
        assertEquals(300, vm.productSuccess().days.single().entries.size)

        // 过了新鲜期再回来才刷新
        clock.advance(stale)
        vm.onEnter()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 1), statsRepo.detailsCalls.map { it.page })
    }

    @Test
    fun `switching back to the product tab refreshes it quietly when stale`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(1, entries(1, 1))) }
        val vm = productVm()

        vm.selectTab(ReportTab.Dock)
        vm.selectTab(ReportTab.Products)   // 还新鲜：不刷新
        advanceUntilIdle()
        assertEquals(1, statsRepo.detailsCalls.size)

        vm.selectTab(ReportTab.Dock)
        advanceUntilIdle()
        clock.advance(stale)
        statsRepo.detailsGate = CompletableDeferred()
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(2, entries(1, 2))) }
        vm.selectTab(ReportTab.Products)
        runCurrent()
        assertEquals(2, statsRepo.detailsCalls.size)
        assertEquals(1, vm.productSuccess().days.single().entries.size)   // 旧列表还在，不闪 Loading

        statsRepo.detailsGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, vm.productSuccess().days.single().entries.size)
    }

    @Test
    fun `dock tab reloads quietly on return from a batch detail when stale`() = runTest(dispatcher) {
        session.start("token", statsUser())
        dockRepo.batches = listOf(ReceivedBatch(1, "B-1", LocalDateTime.of(2026, 12, 3, 8, 0), 4))
        val vm = vm()
        vm.onEnter()
        advanceUntilIdle()
        assertEquals(1, dockRepo.batchCalls)

        vm.onEnter()   // 转屏：数据还新鲜
        advanceUntilIdle()
        assertEquals(1, dockRepo.batchCalls)

        clock.advance(stale)
        dockRepo.batches = dockRepo.batches + ReceivedBatch(2, "B-2", LocalDateTime.of(2026, 12, 3, 9, 0), 2)
        vm.onEnter()   // 从批次详情返回
        advanceUntilIdle()
        assertEquals(2, dockRepo.batchCalls)
        val days = (vm.uiState.value as ReceiveReportUiState.Success).days
        assertEquals(listOf("B-2", "B-1"), days.single().batches.map { it.batchNumber })
    }

    @Test
    fun `dock errors are typed so the screen can localize them`() = runTest(dispatcher) {
        session.start("token", statsUser())
        val noWarehouse = vm(SavedStateHandle())
        noWarehouse.onEnter()
        advanceUntilIdle()
        assertEquals(ReceiveReportUiState.Error(DockError.NoWarehouse), noWarehouse.uiState.value)

        dockRepo.error = NetworkResult.Error("Internal Server Error", 500)
        val failing = vm()
        failing.onEnter()
        advanceUntilIdle()
        assertEquals(ReceiveReportUiState.Error(DockError.LoadFailed), failing.uiState.value)
    }

    @Test
    fun `load more failure keeps the list and offers another try`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(300, entries(1, pageSize))) }
        val vm = productVm()
        statsRepo.detailsAnswer = { NetworkResult.Error("boom", 500) }

        vm.loadMoreProducts()
        advanceUntilIdle()
        val state = vm.productSuccess()
        assertTrue(state.loadMoreFailed)
        assertTrue(state.hasMore)
        assertEquals(200, state.days.single().entries.size)
    }

    @Test
    fun `no entries shows empty`() = runTest(dispatcher) {
        val vm = productVm()
        assertEquals(ProductReceivingUiState.Empty, vm.productState.value)
    }

    @Test
    fun `failure shows error and retry recovers`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Error("Load receiving details failed (500)", 500) }
        val vm = productVm()
        assertEquals(ProductReceivingUiState.Error, vm.productState.value)

        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(1, entries(1, 1))) }
        vm.retryProducts()
        advanceUntilIdle()
        assertEquals(1, vm.productSuccess().days.single().entries.size)
    }

    @Test
    fun `server 403 shows no permission`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Error("No permission, contact your administrator", 403) }
        val vm = productVm()
        assertEquals(ProductReceivingUiState.NoPermission, vm.productState.value)
    }

    @Test
    fun `without reports permission shows the message and sends nothing`() = runTest(dispatcher) {
        session.start("token", statsUser(pages = listOf("receiving", "dock-receiving")))
        val vm = vm()
        vm.onEnter()
        vm.selectTab(ReportTab.Products)
        advanceUntilIdle()
        assertEquals(ProductReceivingUiState.NoPermission, vm.productState.value)
        assertTrue(statsRepo.detailsCalls.isEmpty())
        // 码头页签不受影响
        assertEquals(ReceiveReportUiState.Empty, vm.uiState.value)

        clock.advance(stale)
        vm.onEnter()   // 回到本页也不发请求
        advanceUntilIdle()
        assertTrue(statsRepo.detailsCalls.isEmpty())
    }

    @Test
    fun `re-entering refreshes only the active tab and keeps the old list while loading`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(1, entries(1, 1))) }
        val vm = productVm()
        val dockCalls = dockRepo.batchCalls
        val gate = CompletableDeferred<Unit>()
        statsRepo.detailsGate = gate
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(2, entries(1, 2))) }

        clock.advance(stale)
        vm.onEnter()
        runCurrent()
        assertEquals(2, statsRepo.detailsCalls.size)
        assertEquals(dockCalls, dockRepo.batchCalls)
        assertEquals(1, vm.productSuccess().days.single().entries.size)   // 旧列表还在

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, vm.productSuccess().days.single().entries.size)
    }

    @Test
    fun `quiet refresh failure keeps the old list`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(1, entries(1, 1))) }
        val vm = productVm()
        statsRepo.detailsAnswer = { NetworkResult.Error("boom", 500) }

        clock.advance(stale)
        vm.onEnter()
        advanceUntilIdle()
        assertEquals(2, statsRepo.detailsCalls.size)
        assertEquals(1, vm.productSuccess().days.single().entries.size)
    }

    @Test
    fun `selected tab is kept in the saved state`() = runTest(dispatcher) {
        session.start("token", statsUser())
        val handle = SavedStateHandle(mapOf("warehouseId" to "3"))
        vm(handle).selectTab(ReportTab.Products)
        advanceUntilIdle()

        val restored = vm(handle)
        assertEquals(ReportTab.Products, restored.selectedTab.value)
        restored.onEnter()   // 恢复后只加载当前（产品）页签
        advanceUntilIdle()
        assertEquals(0, dockRepo.batchCalls)
        assertEquals(2, statsRepo.detailsCalls.size)
    }
}
