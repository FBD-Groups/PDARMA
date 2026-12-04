package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.CustomerLock
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.UncertainHint
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import com.pda.app.ui.receivingentry.logic.CustomerSource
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

/** 核对窗口的出口和重新保存的各种结果（I2）、提醒重试、客户改动被拦（M2）、失败提示本地化（I3）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryReviewFixesTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)
    private val sn = "SN12345678"
    private val dupSn = "SN $sn 已在本包裹录入,请去编辑该单元。"

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
    }
    @After fun tearDown() = Dispatchers.resetMain()

    /** 没有 SN、带退货单行的一件，保存超时 → 核对窗口（列表为空）。 */
    private fun TestScope.inNoSerialWindow(): ReceivingEntryViewModel {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Uncertain
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(UncertainHint.None, (vm.uiState.value.dialog as EntryDialog.NoSerial).hint)
        return vm
    }

    // ───────── I2 ─────────

    @Test
    fun `serial query failed window can go back to confirm and the backend dup check guards the resave`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Error("offline") }
        h.entry.packageDetails += detail()
        val vm = readyVm(h)
        shoot(h, vm, upcCode(), snCode(sn))
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryDialog.SerialQueryFailed, vm.uiState.value.dialog)

        vm.leaveSerialCheck()
        var s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertEquals(1, s.photos.size)
        assertEquals(0, s.savedOnPackage)

        // 网络恢复后再存：上次其实存上了 → 后端报 SN 重复，不会多存一件。
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(409, dupSn)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertEquals(EntryEvent.Message(EntryMessage.DuplicateSerial(sn)), events.last())
        assertEquals(3, h.entry.saveRequests.size)
    }

    @Test
    fun `leaving is only possible from the serial query failed window`() = runTest {
        val vm = inNoSerialWindow()
        vm.leaveSerialCheck()
        assertTrue(vm.uiState.value.dialog is EntryDialog.NoSerial)
        assertEquals(SavePhase.Verifying, vm.uiState.value.savePhase)
    }

    // ───────── 重新保存的结果 ─────────

    @Test
    fun `resave neutral keeps the window with the server text, then saved-next counts it`() = runTest {
        val vm = inNoSerialWindow()
        h.entry.saveResults += SaveResponse.Rejected(409, "退货单已结单，禁止匹配。")
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals("d1", h.entry.saveRequests.last().returnOrderDetailId)
        val d = vm.uiState.value.dialog as EntryDialog.NoSerial
        assertEquals(UncertainHint.Neutral("退货单已结单，禁止匹配。"), d.hint)
        assertEquals(SavePhase.Verifying, vm.uiState.value.savePhase)

        vm.confirmUncertainSaved()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertNull(vm.uiState.value.dialog)
    }

    @Test
    fun `resave neutral without server text leaves the message empty for the localized fallback`() = runTest {
        val vm = inNoSerialWindow()
        h.entry.saveResults += SaveResponse.Rejected(409, "Save failed (409)", fromServer = false)
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals(UncertainHint.Neutral(""), (vm.uiState.value.dialog as EntryDialog.NoSerial).hint)
    }

    @Test
    fun `resave still uncertain stays in the window and a later resave saves`() = runTest {
        val vm = inNoSerialWindow()
        h.entry.saveResults += SaveResponse.Uncertain
        vm.resaveUncertain(null)
        advanceUntilIdle()
        val d = vm.uiState.value.dialog as EntryDialog.NoSerial
        assertEquals(UncertainHint.None, d.hint)
        assertEquals(SavePhase.Verifying, vm.uiState.value.savePhase)
        assertEquals(0, vm.uiState.value.savedOnPackage)

        h.entry.saveResults += SaveResponse.Created
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals(3, h.entry.saveRequests.size)
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)
    }

    @Test
    fun `resave failed ends uncertainty and shows the localized error, the unit stays`() = runTest {
        val vm = inNoSerialWindow()
        val events = collectEvents(vm)
        h.entry.saveResults += SaveResponse.Rejected(500, "Save failed (500)", fromServer = false)
        vm.resaveUncertain(null)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertEquals(1, s.photos.size)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.ErrServer)), events)
        // 不确定已结束：「已保存，下一件」不再起作用。
        vm.confirmUncertainSaved()
        assertEquals(0, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `resave cannot be started twice while one is in flight`() = runTest {
        val vm = inNoSerialWindow()
        h.entry.saveResults += SaveResponse.Created
        vm.resaveUncertain(null)
        vm.resaveUncertain(false)
        vm.refreshUncertain()
        advanceUntilIdle()
        assertEquals(2, h.entry.saveRequests.size)
        assertEquals(1, vm.uiState.value.savedOnPackage)
    }

    // ───────── 提醒 ─────────

    @Test
    fun `cancelling the alert window saves nothing and the next save asks again`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold for QA", null, null)
        h.entry.alertFor = { s, _ -> NetworkResult.Success(if (s == ALERT_NONE_PLACEHOLDER) c else null) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        h.entry.packageDetails += detail()
        h.entry.packageDetails += detail()
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        vm.dismissAlerts()
        assertNull(vm.uiState.value.dialog)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.dialog is EntryDialog.Alerts)
        assertTrue(h.entry.saveRequests.isEmpty())
    }

    @Test
    fun `after acknowledging, retrying the same unit does not prompt again`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold for QA", null, null)
        h.entry.alertFor = { s, _ -> NetworkResult.Success(if (s == ALERT_NONE_PLACEHOLDER) c else null) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        val events = collectEvents(vm)
        repeat(3) { h.entry.packageDetails += detail() }
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        h.entry.saveResults += SaveResponse.Rejected(500, "Save failed (500)", fromServer = false)
        vm.acknowledgeAlerts()
        advanceUntilIdle()
        assertEquals(EntryEvent.Message(EntryMessage.ErrServer), events.last())
        assertNull(vm.uiState.value.dialog)
        assertTrue(h.dock.acknowledged.isEmpty())

        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(2, h.entry.saveRequests.size)
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertEquals(listOf("C1"), h.dock.acknowledged)
    }

    // ───────── M2 ─────────

    @Test
    fun `blocked customer change reverts to the database customer so the next save can go through`() = runTest {
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        vm.pickCustomer(ActiveCustomer(8, "UF00088", "Segway"))
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)

        // 打开 ③a 之后别的手机存了一件。
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3)), 1)) }
        h.entry.packageDetails += detail()
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(listOf(EntryEvent.Message(EntryMessage.CustomerChangeBlocked)), events)
        assertEquals(PECRON, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
        assertFalse(s.customerChangedByOperator)
        assertEquals(CustomerLock.Locked, s.pick.customerLock)
        assertEquals(A1, s.product.selected)
        assertTrue(h.entry.customerUpdates.isEmpty())

        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(1, s.savedOnPackage)
        assertEquals("Pecron", h.entry.saveRequests.single().unit.returnType)
    }

    // ───────── I3 ─────────

    @Test
    fun `save failures without server text show localized messages, server 400 text is shown as is`() = runTest {
        val cases = listOf(
            SaveResponse.Rejected(403, "Save failed (403)", fromServer = false) to EntryMessage.ErrNoPermission,
            SaveResponse.Rejected(403, "Forbidden by policy") to EntryMessage.ErrNoPermission,
            SaveResponse.Rejected(0, "java.lang.IllegalStateException: boom", fromServer = false) to EntryMessage.ErrNetwork,
            SaveResponse.Rejected(404, "Save failed (404)", fromServer = false) to EntryMessage.ErrServer,
            SaveResponse.Rejected(422, "Unprocessable") to EntryMessage.ErrServer,
            SaveResponse.Rejected(400, "Save failed (400)", fromServer = false) to EntryMessage.ErrServer,
            SaveResponse.Rejected(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。") to EntryMessage.Text("明细行 SKU 与收货件 SKU 不一致，无法匹配。")
        )
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        val events = collectEvents(vm)
        cases.forEach { (response, expected) ->
            h.entry.packageDetails += detail()
            h.entry.saveResults += response
            vm.save(NextAction.NextUnit)
            advanceUntilIdle()
            assertEquals("$response", EntryEvent.Message(expected), events.last())
            assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)
        }
        assertEquals(cases.size, events.size)
    }
}
