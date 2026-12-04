package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.UncertainHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryUncertainTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)
    private val sn = "SN12345678"

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
    }
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `serial unit retries, finds the same serial and the operator confirms`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { serial, _ ->
            NetworkResult.Success(if (serial != null) UnitPage(listOf(unit("u9", 3, sn = sn, minute = 5)), 1) else UnitPage(emptyList(), 0))
        }
        val vm = readyVm(h)
        shoot(h, vm, upcCode(), snCode(sn))
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(2, h.entry.saveRequests.size)
        assertEquals("u9", (vm.uiState.value.dialog as EntryDialog.SerialFound).unit.id)
        assertEquals(SavePhase.Verifying, vm.uiState.value.savePhase)

        vm.answerSerialFound(true)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertNull(vm.uiState.value.dialog)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.Saved), EntryEvent.GoProduct), events)
    }

    @Test
    fun `serial not found means it was not saved`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.saveResults += SaveResponse.Uncertain
        val vm = readyVm(h)
        shoot(h, vm, upcCode(), snCode(sn))
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.Message(EntryMessage.NotSavedRetry)), events)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)
        assertEquals(0, vm.uiState.value.savedOnPackage)
        assertEquals(1, vm.uiState.value.photos.size)
    }

    @Test
    fun `no serial shows the latest units and resave saves`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1)), 1)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        val d = vm.uiState.value.dialog as EntryDialog.NoSerial
        assertEquals(listOf("u1"), d.units?.recent?.map { it.id })
        assertEquals(UncertainHint.None, d.hint)
        assertEquals(1, h.entry.saveRequests.size)

        h.entry.saveResults += SaveResponse.Created
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals(2, h.entry.saveRequests.size)
        assertEquals(1, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `a new unit blocks the resave`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1)), 1)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1), unit("u2", 3, minute = 2)), 2)) }
        vm.resaveUncertain(null)
        advanceUntilIdle()
        val d = vm.uiState.value.dialog as EntryDialog.NoSerial
        assertTrue(d.hint is UncertainHint.NewUnitAppeared)
        assertEquals(1, h.entry.saveRequests.size)
    }

    @Test
    fun `probably saved lets the operator take it as saved and marks the line`() = runTest {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        h.entry.saveResults += SaveResponse.Rejected(409, "该明细行已被匹配")
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals("d1", h.entry.saveRequests.last().returnOrderDetailId)
        assertEquals(UncertainHint.ProbablySaved, (vm.uiState.value.dialog as EntryDialog.NoSerial).hint)

        h.entry.candidatesResult = NetworkResult.Error("offline")
        vm.confirmUncertainSaved()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertEquals(0, vm.uiState.value.unmatchedLines)
    }
}
