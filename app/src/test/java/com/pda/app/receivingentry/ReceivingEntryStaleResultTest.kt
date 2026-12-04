package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.CustomerLock
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 保存 / 核对在途时这一件或包裹被换掉：晚到的结果不能落到现在这一件上（I1），以及客户锁的过期结果（M1）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryStaleResultTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
    }
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.prepared(): ReceivingEntryViewModel {
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        return vm
    }

    @Test
    fun `discarding the unit while the save is in flight drops the late Saved, only the alert is acknowledged`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold for QA", null, null)
        h.entry.alertFor = { sn, _ -> NetworkResult.Success(if (sn == ALERT_NONE_PLACEHOLDER) c else null) }
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        val vm = prepared()
        val events = collectEvents(vm)
        h.entry.packageDetails += detail()
        h.entry.packageDetails += detail()
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.dialog is EntryDialog.Alerts)

        val gate = CompletableDeferred<Unit>()
        h.entry.saveGate = gate
        h.entry.saveResults += SaveResponse.Created
        vm.acknowledgeAlerts()
        advanceUntilIdle()
        assertEquals(SavePhase.Saving, vm.uiState.value.savePhase)

        // 员工退回 ②、放弃这一件、又拍了新一件。
        vm.discardUnit()
        assertEquals("busy state is kept while the old save runs", SavePhase.Saving, vm.uiState.value.savePhase)
        val newPhoto = shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)                       // 旧保存没结束，不能再开一次
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)

        gate.complete(Unit)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(listOf("C1"), h.dock.acknowledged)
        assertEquals(0, s.savedOnPackage)
        assertEquals(listOf(newPhoto), s.photos.map { it.file })
        assertTrue(newPhoto.exists())
        assertEquals("return order line stays unmatched", 1, s.unmatchedLines)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertNull(s.dialog)
        assertTrue(events.none { it == EntryEvent.GoProduct || it is EntryEvent.Message })
    }

    @Test
    fun `a late customer conflict from package A does not touch package B`() = runTest {
        val vm = prepared()
        val events = collectEvents(vm)
        val gate = CompletableDeferred<Unit>()
        h.entry.packageGate = gate
        h.entry.packageDetails += detail(customer = SEGWAY)   // 包裹 A 在数据库里已是 Segway
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(SavePhase.Checking, vm.uiState.value.savePhase)

        // 回到 ①，拍了新面单（包裹 B，Pecron）。
        vm.startManual("1Z999AA10123456785")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pkg is PackageState.Ready)

        gate.complete(Unit)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(PECRON, s.customer?.customer)
        assertEquals(PECRON, s.packageCustomer)
        assertFalse(s.customerChangedByOperator)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue(events.isEmpty())
        assertTrue(h.entry.customerUpdates.isEmpty())
    }

    @Test
    fun `a late uncertain result does not open the verify window over the new package`() = runTest {
        val vm = prepared()
        val gate = CompletableDeferred<Unit>()
        h.entry.saveGate = gate
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Uncertain
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        vm.startManual("1Z999AA10123456785")
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue("verify must not query units", h.entry.unitQueries.isEmpty())
        vm.resaveUncertain(null)   // 没有待核对的保存：什么都不做
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)
    }

    @Test
    fun `double submit starts only one save`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val gate = CompletableDeferred<Unit>()
        h.entry.saveGate = gate

        vm.save(NextAction.NextUnit)
        vm.save(NextAction.NextUnit)          // 同一帧连点两下
        advanceUntilIdle()
        assertEquals(SavePhase.Saving, vm.uiState.value.savePhase)
        vm.save(NextAction.NextPackage)       // 保存中再点另一个按钮
        advanceUntilIdle()

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertTrue("next unit, not next package", vm.uiState.value.pkg is PackageState.Ready)
    }

    @Test
    fun `a stale return order refresh does not unmark a line a later save matched`() = runTest {
        fun ro(vararg status: String) = ReturnOrderCandidate(
            "r1", "RO-1", PECRON.id, PECRON.name,
            status.mapIndexed { i, st -> ReturnOrderLine("d${i + 1}", "A1", null, st, null) }
        )
        h.entry.candidatesResult = NetworkResult.Success(listOf(ro("Unmatched", "Unmatched")))
        val vm = prepared()
        assertEquals(2, vm.uiState.value.unmatchedLines)

        val refresh1 = CompletableDeferred<Unit>()
        val refresh2 = CompletableDeferred<Unit>()
        h.entry.candidatesGates += refresh1
        h.entry.candidatesGates += refresh2
        h.entry.candidatesQueue += NetworkResult.Success(listOf(ro("Unmatched", "Unmatched")))   // 旧快照
        h.entry.candidatesQueue += NetworkResult.Success(listOf(ro("Matched", "Matched")))       // 最新
        h.entry.packageDetails += detail()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        h.entry.saveResults += SaveResponse.Created

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals("d1", h.entry.saveRequests[0].returnOrderDetailId)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals("d2", h.entry.saveRequests[1].returnOrderDetailId)
        assertEquals(0, vm.uiState.value.unmatchedLines)

        refresh2.complete(Unit)
        advanceUntilIdle()
        refresh1.complete(Unit)     // 第一次刷新最后才回来：已经过期，丢掉
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.unmatchedLines)
        assertEquals(2, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `a customer lock result that arrives after the package was relocated is dropped`() = runTest {
        val vm = prepared()
        val gate = CompletableDeferred<Unit>()
        h.entry.unitsGate = gate
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Checking, vm.uiState.value.pick.customerLock)

        // 保存发现包裹已作废 → 换包裹（客户锁回到 Unknown）。
        val events = collectEvents(vm)
        h.entry.packageDetails += NetworkResult.Error("Receiving item not found", 404)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.Message(EntryMessage.PackageGoneSwitched)), events)
        assertEquals(CustomerLock.Unknown, vm.uiState.value.pick.customerLock)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("stale NoUnits must not unlock", CustomerLock.Unknown, vm.uiState.value.pick.customerLock)
    }

    @Test
    fun `discarding the unit cancels the in-flight customer lock check`() = runTest {
        val vm = prepared()
        val gate = CompletableDeferred<Unit>()
        h.entry.unitsGate = gate
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        vm.discardUnit()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(CustomerLock.Unknown, vm.uiState.value.pick.customerLock)
    }

    @Test
    fun `relocate failure says so instead of claiming the switch`() = runTest {
        val vm = prepared()
        val events = collectEvents(vm)
        h.entry.packageDetails += NetworkResult.Error("Receiving item not found", 404)
        h.entry.packagesResult = NetworkResult.Error("offline")
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.Message(EntryMessage.PackageGoneRelocateFailed)), events)
        assertTrue(vm.uiState.value.pkg is PackageState.LookupFailed)
    }
}
