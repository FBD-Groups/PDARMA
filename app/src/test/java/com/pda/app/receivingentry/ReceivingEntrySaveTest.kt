package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import com.pda.app.ui.receivingentry.logic.CustomerSource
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntrySaveTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    /** 包裹 3（Pecron）+ 一张 UPC 照片 → 唯一产品 A1 + 状况 New，可以保存。 */
    private fun TestScope.prepared(): ReceivingEntryViewModel {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.selectCondition("New")
        return vm
    }

    @Test
    fun `save next unit counts, marks the return order line and goes back to product`() = runTest {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        val vm = prepared()
        h.entry.candidatesResult = NetworkResult.Error("offline")   // 保存后的刷新失败 → 保留本地标记
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(1, s.savedOnPackage)
        assertTrue(s.photos.isEmpty())
        assertEquals(0, s.unmatchedLines)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue(s.pkg is PackageState.Ready)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.Saved), EntryEvent.GoProduct), events)
        val req = h.entry.saveRequests.single()
        assertEquals("d1", req.returnOrderDetailId)
        assertEquals("A1", req.unit.sku)
        assertEquals("New", req.unit.condition)
        assertEquals(UPC, req.unit.upc)
        assertEquals(2, h.entry.candidatesCalls)
    }

    @Test
    fun `save next package resets everything and goes to label`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)
        vm.save(NextAction.NextPackage)
        advanceUntilIdle()
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
        assertEquals(0, vm.uiState.value.savedOnPackage)
        assertEquals(EntryEvent.GoLabel, events.last())
    }

    @Test
    fun `blockers stop the save before any request and flag accessories`() = runTest {
        h.entry.accessoriesResult = NetworkResult.Success(AccessoryRequirement(true, listOf(Accessory("g1", "Cable"))))
        val vm = prepared()
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.saveRequests.isEmpty())
        assertTrue(vm.uiState.value.accessoryError)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)

        vm.answerAccessory("g1", false)
        assertTrue(!vm.uiState.value.accessoryError)
    }

    @Test
    fun `save waits for uploads to finish`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val gate = CompletableDeferred<Unit>()
        h.entry.uploadGate = gate
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(SavePhase.WaitingUploads, vm.uiState.value.savePhase)
        assertTrue(h.entry.saveRequests.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)
        assertEquals(listOf("/api/receiving-photos/l.jpg"), h.entry.saveRequests.single().unit.photoPaths)
    }

    @Test
    fun `alert must be acknowledged, then the save acks the closing one`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold for QA", null, null)
        h.entry.alertFor = { sn, _ -> NetworkResult.Success(if (sn == ALERT_NONE_PLACEHOLDER) c else null) }
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryDialog.Alerts(listOf(AlertPrompt(c, AlertRole.Closes))), vm.uiState.value.dialog)
        assertTrue(h.entry.saveRequests.isEmpty())

        vm.acknowledgeAlerts()
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)
        assertEquals(listOf("C1"), h.dock.acknowledged)
    }

    @Test
    fun `customer conflict switches to the package customer and stays on confirm`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail(customer = SEGWAY)
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
        assertEquals(SEGWAY, s.packageCustomer)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue(h.entry.saveRequests.isEmpty())
        assertEquals(listOf(EntryEvent.Message(EntryMessage.CustomerConflict("Segway"))), events)
        assertEquals(8L, h.entry.matchQueries.last()[0])
    }

    @Test
    fun `product not found opens product pick`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(400, "No active product in product master data matches this UPC/EAN.")
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(
            listOf(EntryEvent.Message(EntryMessage.ErrProductNotFound), EntryEvent.OpenPick(PickTab.Product)),
            events
        )
        assertEquals(1, h.entry.optionsCalls)
    }

    @Test
    fun `voided package switches to a new package`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(409, "This receiving item has been voided.")
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(status = "V")))
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        assertEquals(77, vm.uiState.value.packageRow?.receivingItemId)
        assertEquals(0, vm.uiState.value.savedOnPackage)
        assertEquals(1, vm.uiState.value.photos.size)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.PackageGoneSwitched)), events)
    }

    @Test
    fun `return order missing after the strip retry is reported`() = runTest {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(409, "该收货件刚被他人匹配，请刷新后重新选择。")
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryEvent.Message(EntryMessage.SavedReturnOrderMissing), events.first())
        assertEquals(1, vm.uiState.value.unmatchedLines)
    }
}
