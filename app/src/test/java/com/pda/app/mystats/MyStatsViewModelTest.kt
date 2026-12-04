package com.pda.app.mystats

import androidx.lifecycle.SavedStateHandle
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.api.model.WarehouseDto
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.mystats.DateWindow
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun `switching to week reloads from monday`() = runTest(dispatcher) {
        val vm = readyVm()
        vm.selectRange(StatsRange.Week)
        advanceUntilIdle()
        assertEquals(StatsRange.Week, (vm.uiState.value.content as StatsContent.Ready).stats.range)
        assertTrue(repo.throughputCalls.contains(ThroughputCall(3, LocalDate.of(2026, 11, 30), TODAY, StatsGranularity.Hour, "U:abc-123")))
        assertEquals(DateWindow(LocalDate.of(2026, 11, 30), TODAY), vm.uiState.value.window)
    }

    @Test
    fun `tapping the current range again reloads quietly`() = runTest(dispatcher) {
        val vm = readyVm()
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        repo.throughputAnswer = { NetworkResult.Success(throughput(receiving = 9)) }

        vm.selectRange(StatsRange.Today)
        runCurrent()
        assertEquals(2, repo.throughputCalls.size)
        assertTrue(vm.uiState.value.refreshing)
        assertEquals(0, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)   // 旧数据还在

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.refreshing)
        assertEquals(9, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)
    }

    @Test
    fun `resume refresh keeps old numbers shown and swaps in the new ones`() = runTest(dispatcher) {
        repo.throughputAnswer = { NetworkResult.Success(throughput(receiving = 3)) }
        val vm = readyVm()
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        repo.throughputAnswer = { NetworkResult.Success(throughput(receiving = 5)) }

        vm.refresh()
        runCurrent()
        assertEquals(3, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(5, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)
    }

    @Test
    fun `resume while the first load is running sends nothing extra`() = runTest(dispatcher) {
        session.start("token", statsUser())
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        val vm = vm()
        runCurrent()
        vm.refresh()
        runCurrent()
        assertEquals(1, repo.throughputCalls.size)
        assertEquals(StatsContent.Loading, vm.uiState.value.content)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.content is StatsContent.Ready)
    }

    @Test
    fun `quiet refresh failure keeps the old numbers`() = runTest(dispatcher) {
        repo.throughputAnswer = { NetworkResult.Success(throughput(receiving = 3)) }
        val vm = readyVm()
        repo.throughputAnswer = { NetworkResult.Error("boom", 500) }

        vm.refresh()
        advanceUntilIdle()
        assertEquals(3, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)
        assertFalse(vm.uiState.value.refreshing)
    }

    @Test
    fun `resume after a failure reloads`() = runTest(dispatcher) {
        repo.throughputAnswer = { NetworkResult.Error("boom", 500) }
        val vm = readyVm()
        repo.throughputAnswer = { NetworkResult.Success(throughput(receiving = 4)) }

        vm.refresh()
        advanceUntilIdle()
        assertEquals(4, (vm.uiState.value.content as StatsContent.Ready).stats.receiving)
    }

    @Test
    fun `scope shows the session warehouse code when it matches the route`() = runTest(dispatcher) {
        session.start("token", statsUser())
        session.selectWarehouse(WarehouseDto(3, "CA01", "Ontario", true))
        assertEquals("CA01", vm().uiState.value.warehouseCode)
        assertNull(vm(warehouseId = "4").uiState.value.warehouseCode)
        advanceUntilIdle()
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
