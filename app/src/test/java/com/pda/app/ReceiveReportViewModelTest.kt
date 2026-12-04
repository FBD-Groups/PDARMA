package com.pda.app

import androidx.lifecycle.SavedStateHandle
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingApiService
import com.pda.app.data.api.model.ReceivedBatch
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.RecentEntryPage
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.data.session.SessionManager
import com.pda.app.mystats.DetailsCall
import com.pda.app.mystats.FakeStatsRepo
import com.pda.app.mystats.TODAY
import com.pda.app.mystats.statsUser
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
import java.time.Instant
import java.time.LocalDateTime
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

    override fun getReceivedBatches(warehouseId: Int, scanUser: String, sinceDate: String): Flow<NetworkResult<List<ReceivedBatch>>> {
        batchCalls++
        return flowOf(NetworkResult.Loading, NetworkResult.Success(batches))
    }
}

class ReceiveReportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val dockRepo = FakeDockReportRepository()
    private val statsRepo = FakeStatsRepo()
    private val session = SessionManager()
    private val clock = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC)

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun vm(handle: SavedStateHandle = SavedStateHandle(mapOf("warehouseId" to "3"))) =
        ReceiveReportViewModel(dockRepo, statsRepo, session, clock, handle)

    /** 第 [page] 页的 [count] 条明细，时间各不相同（都在今天）。 */
    private fun entries(page: Int, count: Int): List<RecentEntry> = (0 until count).map { i ->
        RecentEntry(
            at = LocalDateTime.of(2026, 12, 3, 9, 0).minusSeconds((page - 1) * 1000L + i),
            sku = "SKU",
            serialNumber = "SN$page-$i",
            customer = "Pecron",
            trackingNumber = "1Z$page$i"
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
        assertEquals(
            DetailsCall(3, TODAY.minusDays(2), TODAY, "U:abc-123", ReceiveReportViewModel.PRODUCT_PAGE_SIZE, 1),
            statsRepo.detailsCalls.single()
        )
    }

    @Test
    fun `load more fetches the next page and appends until total is reached`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { call -> NetworkResult.Success(RecentEntryPage(150, entries(call.page, if (call.page == 1) 100 else 50))) }
        val vm = productVm()
        val first = vm.productSuccess()
        assertTrue(first.hasMore)
        assertEquals(100, first.days.single().entries.size)

        vm.loadMoreProducts()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), statsRepo.detailsCalls.map { it.page })
        val second = vm.productSuccess()
        assertFalse(second.hasMore)
        val serials = second.days.single().entries.map { it.serialNumber }
        assertEquals(150, serials.size)
        assertEquals("SN1-0", serials.first())
        assertEquals("SN2-49", serials.last())

        vm.loadMoreProducts()   // 没有更多了，不再请求
        advanceUntilIdle()
        assertEquals(2, statsRepo.detailsCalls.size)
    }

    @Test
    fun `load more failure keeps the list and offers another try`() = runTest(dispatcher) {
        statsRepo.detailsAnswer = { NetworkResult.Success(RecentEntryPage(150, entries(1, 100))) }
        val vm = productVm()
        statsRepo.detailsAnswer = { NetworkResult.Error("boom", 500) }

        vm.loadMoreProducts()
        advanceUntilIdle()
        val state = vm.productSuccess()
        assertTrue(state.loadMoreFailed)
        assertTrue(state.hasMore)
        assertEquals(100, state.days.single().entries.size)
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

        vm.onEnter()
        advanceUntilIdle()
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
