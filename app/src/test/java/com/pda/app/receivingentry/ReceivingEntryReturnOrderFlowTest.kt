package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.SavePhase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** ③ 的「下一件」/「保存」和退货单候选：查询中不能存、查失败可重试、多件退货单一件件收完。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryReturnOrderFlowTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
    }
    @After fun tearDown() = Dispatchers.resetMain()

    /** RO-1 两行都是 A1；[firstStatus] 是 d1 的状态（服务器上已经被匹配时是 Matched）。 */
    private fun twoLineRo(firstStatus: String = "Unmatched") = ReturnOrderCandidate(
        "r1", "RO-1", PECRON.id, PECRON.name,
        listOf(ReturnOrderLine("d1", "A1", null, firstStatus, null), ReturnOrderLine("d2", "A1", null, "Unmatched", null))
    )

    @Test
    fun `save waits for the return order candidates instead of saving without the line`() = runTest {
        val gate = CompletableDeferred<Unit>()
        h.entry.candidatesGates += gate
        h.entry.candidatesQueue += NetworkResult.Success(listOf(roWithLine()))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertTrue(vm.uiState.value.returnOrders.loading)
        assertTrue(vm.uiState.value.blockers.isEmpty())
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created

        // 候选还没回来：两种保存都不发请求，也不进忙碌状态。
        vm.save(NextAction.NextPackage)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.saveRequests.isEmpty())
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.returnOrders.loading)
        vm.save(NextAction.NextPackage)
        advanceUntilIdle()
        assertEquals("d1", h.entry.saveRequests.single().returnOrderDetailId)
    }

    @Test
    fun `retry reloads the candidates after a failed fetch and brings back next unit`() = runTest {
        h.entry.candidatesQueue += NetworkResult.Error("offline")
        h.entry.candidatesResult = NetworkResult.Success(listOf(twoLineRo()))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertTrue(vm.uiState.value.returnOrders.failed)
        assertFalse(vm.uiState.value.hasMoreOnReturnOrder)
        assertEquals(1, h.entry.candidatesCalls)

        vm.retryReturnOrders()
        assertTrue(vm.uiState.value.returnOrders.loading)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.returnOrders.failed)
        assertFalse(s.returnOrders.loading)
        assertEquals(listOf("RO-1"), s.returnOrders.candidates.map { it.number })
        assertEquals(2, h.entry.candidatesCalls)
        assertEquals("d1", s.returnOrderLine?.detailId)
        assertTrue(s.hasMoreOnReturnOrder)

        // 没失败时「重试」什么也不做。
        vm.retryReturnOrders()
        advanceUntilIdle()
        assertEquals(2, h.entry.candidatesCalls)
    }

    @Test
    fun `next unit on a two line return order, the second unit is the last one`() = runTest {
        h.entry.candidatesQueue += NetworkResult.Success(listOf(twoLineRo()))
        // 存完后刷新：服务器上 d1 已经被这一件匹配。
        h.entry.candidatesQueue += NetworkResult.Success(listOf(twoLineRo(firstStatus = "Matched")))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertTrue(vm.uiState.value.hasMoreOnReturnOrder)
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.Message(EntryMessage.Saved), EntryEvent.GoProduct), events)
        assertEquals("d1", h.entry.saveRequests.single().returnOrderDetailId)
        assertEquals(2, h.entry.candidatesCalls)
        assertEquals(1, vm.uiState.value.savedOnPackage)

        // 第二件：挂 d2，存完退货单就收齐了，只剩「保存」。
        shoot(h, vm, upcCode())
        val s = vm.uiState.value
        assertEquals("d2", s.returnOrderLine?.detailId)
        assertEquals(1, s.unmatchedLines)
        assertFalse(s.hasMoreOnReturnOrder)
    }

    @Test
    fun `refresh failing after a save keeps the local mark and hides next unit on the last unit`() = runTest {
        h.entry.candidatesQueue += NetworkResult.Success(listOf(twoLineRo()))
        h.entry.candidatesResult = NetworkResult.Error("offline")
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(2, h.entry.candidatesCalls)
        val afterSave = vm.uiState.value.returnOrders
        // 刷新失败不算「查询失败」（候选还是对的），本地把 d1 标成已匹配。
        assertFalse(afterSave.failed)
        assertEquals(listOf("Matched", "Unmatched"), afterSave.candidates.single().lines.map { it.matchStatus })

        shoot(h, vm, upcCode())
        val s = vm.uiState.value
        assertEquals("d2", s.returnOrderLine?.detailId)
        assertFalse(s.hasMoreOnReturnOrder)
    }

    @Test
    fun `retry is refused while the uncertain-save check is open`() = runTest {
        h.entry.candidatesQueue += NetworkResult.Error("offline")
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1)), 1)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertTrue(vm.uiState.value.returnOrders.failed)
        h.entry.packageDetails += detail()

        vm.save(NextAction.NextPackage)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.dialog is EntryDialog.NoSerial)

        vm.retryReturnOrders()
        advanceUntilIdle()
        assertEquals(1, h.entry.candidatesCalls)
        assertTrue(vm.uiState.value.returnOrders.failed)
    }

    @Test
    fun `an uncertain save started with save goes to the label step once taken as saved`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1)), 1)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        h.entry.packageDetails += detail()
        val events = collectEvents(vm)

        vm.save(NextAction.NextPackage)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.dialog is EntryDialog.NoSerial)
        assertEquals(SavePhase.Verifying, vm.uiState.value.savePhase)

        vm.confirmUncertainSaved()
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.Message(EntryMessage.Saved), EntryEvent.GoLabel), events)
        val s = vm.uiState.value
        assertEquals(PackageState.Idle, s.pkg)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue(s.photos.isEmpty())
        // 换包裹不刷新退货单候选（只有「下一件」才刷新）。
        assertEquals(1, h.entry.candidatesCalls)
    }
}
