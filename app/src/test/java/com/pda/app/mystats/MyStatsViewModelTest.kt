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
