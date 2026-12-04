package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.CustomerLock
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.LabelState
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 设置页设计 §3 / §5：设了固定客户 A（这里是 Segway）时的产品收货。默认包裹是 Pecron 的（B）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryFixedCustomerTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher, fixedCustomer = SEGWAY)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private val hasUnits = { _: String?, _: Int -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3)), 1)) }

    private fun TestScope.readyWithPackage(customer: com.pda.app.data.api.model.CustomerRef?): ReceivingEntryViewModel {
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(customer = customer)))
        return readyVm(h)
    }

    /** 拍一张 UPC 照片 → 唯一产品 A1 + 状况 New，可以保存。 */
    private fun TestScope.makeSavable(vm: ReceivingEntryViewModel) {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        shoot(h, vm, upcCode())
        vm.selectCondition("New")
    }

    @Test
    fun `fixed customer is read on entry and shown in the state`() = runTest {
        val vm = h.vm()
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.fixedCustomer)
    }

    @Test
    fun `no package creates one with the fixed customer`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val vm = readyVm(h)

        val req = h.dock.createItemRequests.single()
        assertEquals(SEGWAY.id, req.customerId)
        assertEquals(SEGWAY.name, req.customerName)
        val s = vm.uiState.value
        assertTrue((s.pkg as PackageState.Ready).created)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Fixed, s.customer?.source)
        assertNull(s.dialog)
    }

    @Test
    fun `package without customer uses the fixed customer and writes it back on save`() = runTest {
        val vm = readyWithPackage(null)
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
        assertEquals(CustomerSource.Fixed, vm.uiState.value.customer?.source)
        assertFalse(vm.uiState.value.customerChangedByOperator)

        makeSavable(vm)
        h.entry.packageDetails += detail(customer = null)
        h.entry.packageDetails += detail(customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        assertEquals(listOf(SEGWAY), h.entry.customerUpdates)
        assertEquals("Segway", h.entry.saveRequests.single().unit.returnType)
        assertEquals(1, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `package already of the fixed customer is received without asking`() = runTest {
        val vm = readyWithPackage(SEGWAY)
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Fixed, s.customer?.source)
        assertEquals(listOf(8L), h.entry.conditionQueries)
    }

    @Test
    fun `package of another customer asks and blocks product photos`() = runTest {
        val vm = readyVm(h)
        val s = vm.uiState.value
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY), s.dialog)
        assertNull(s.customer)
        // 不按 B 的客户查状况 / 产品。
        assertTrue(h.entry.conditionQueries.isEmpty())

        val f = h.tempJpg()
        vm.onPhotoCaptured(f)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.photos.isEmpty())
        assertFalse(f.exists())
    }

    @Test
    fun `yes with no units switches to the fixed customer as an operator change and writes it back`() = runTest {
        val vm = readyVm(h)
        vm.confirmFixedCustomer()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Fixed, s.customer?.source)
        assertTrue(s.customerChangedByOperator)
        assertEquals(listOf(null to 1), h.entry.unitQueries)
        assertEquals(listOf(8L), h.entry.conditionQueries)

        makeSavable(vm)
        h.entry.packageDetails += detail(customer = PECRON)
        h.entry.packageDetails += detail(customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        // 保存前按现有流程再查一次单件，再写回 A。
        assertEquals(2, h.entry.unitQueries.size)
        assertEquals(listOf(SEGWAY), h.entry.customerUpdates)
        assertEquals(1, h.entry.saveRequests.size)

        // 「保存，下一件」回到 ② 后不再问。
        val after = vm.uiState.value
        assertNull(after.dialog)
        assertEquals(SEGWAY, after.customer?.customer)
        assertTrue(after.customerChangedByOperator)
    }

    @Test
    fun `yes with units shows locked and goes back to label`() = runTest {
        h.entry.unitPages = hasUnits
        val vm = readyVm(h)
        val events = collectEvents(vm)
        vm.confirmFixedCustomer()
        advanceUntilIdle()

        assertEquals(listOf(EntryEvent.GoLabel, EntryEvent.Message(EntryMessage.FixedCustomerLocked)), events)
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(PackageState.Idle, s.pkg)
        assertEquals(LabelState(), s.label)
        assertNull(s.customer)
        assertEquals(SEGWAY, s.fixedCustomer)
        assertTrue(h.entry.customerUpdates.isEmpty())
    }

    @Test
    fun `yes when the unit query fails says retry and goes back to label`() = runTest {
        h.entry.unitPages = { _, _ -> NetworkResult.Error("offline") }
        val vm = readyVm(h)
        val events = collectEvents(vm)
        vm.confirmFixedCustomer()
        advanceUntilIdle()

        assertEquals(listOf(EntryEvent.GoLabel, EntryEvent.Message(EntryMessage.FixedCheckFailed)), events)
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
    }

    @Test
    fun `buttons do nothing while the unit check is in flight`() = runTest {
        h.entry.unitsGate = CompletableDeferred()
        val vm = readyVm(h)
        val events = collectEvents(vm)
        vm.confirmFixedCustomer()
        advanceUntilIdle()
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY, checking = true), vm.uiState.value.dialog)

        vm.rejectFixedCustomer()
        vm.confirmFixedCustomer()
        advanceUntilIdle()
        assertTrue(events.isEmpty())
        assertEquals(1, h.entry.unitQueries.size)

        h.entry.unitsGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
    }

    @Test
    fun `no abandons the package and goes back to label`() = runTest {
        val vm = readyVm(h)
        val events = collectEvents(vm)
        vm.rejectFixedCustomer()
        advanceUntilIdle()

        assertEquals(listOf(EntryEvent.GoLabel), events)
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(PackageState.Idle, s.pkg)
        assertEquals(LabelState(), s.label)
        assertEquals(SEGWAY, s.fixedCustomer)
        assertTrue(h.entry.unitQueries.isEmpty())

        // 下一个包裹照常收。
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(id = 4, customer = SEGWAY)))
        vm.startManual("1Z999AA10123456785")
        advanceUntilIdle()
        assertNull(vm.uiState.value.dialog)
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
    }

    @Test
    fun `label AI customer and return order customer are ignored`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(customer = null)))
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine(customer = PECRON)))
        h.dock.shippingResult = NetworkResult.Success(
            ShippingAnalysis(trackingNumber = TRACKING, carrier = "ups", service = null, raw = null, customerCode = "UF00106", customerName = null)
        )
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(TRACKING, s.label.tracking)
        assertNull(s.label.customer)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Fixed, s.customer?.source)
        assertEquals(listOf(8L), h.entry.conditionQueries)
    }

    @Test
    fun `pick screen offers only the product tab and customer cannot be picked`() = runTest {
        val vm = readyWithPackage(null)
        assertEquals(listOf(PickTab.Product), vm.uiState.value.pickTabs)

        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        // 没走客户能不能改的判断，也没查单件；产品列表照常按 A 加载。
        assertEquals(CustomerLock.Unknown, vm.uiState.value.pick.customerLock)
        assertTrue(h.entry.unitQueries.isEmpty())
        assertEquals(1, h.entry.optionsCalls)

        vm.pickCustomer(ActiveCustomer(7, "UF00106", "Pecron"))
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
    }

    @Test
    fun `save conflict with another customer asks again instead of switching`() = runTest {
        val vm = readyWithPackage(null)
        makeSavable(vm)
        // 保存时读到包裹已被别人设成 Pecron。
        h.entry.packageDetails += detail(customer = PECRON)
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY), s.dialog)
        // 客户、照片和产品都不动（设置页设计 §3.5）；弹窗开着时不能保存。
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(A1, s.product.selected)
        assertEquals(1, s.photos.size)
        assertTrue(h.entry.saveRequests.isEmpty())
        assertTrue(events.none { it is EntryEvent.Message && it.message is EntryMessage.CustomerConflict })

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.saveRequests.isEmpty())
    }

    @Test
    fun `yes after a save conflict keeps the picked product and the next save writes the fixed customer back`() = runTest {
        val vm = readyWithPackage(null)
        h.entry.matchResult = NetworkResult.Success(listOf(A1, B2))
        shoot(h, vm, upcCode())
        vm.selectCondition("New")
        vm.pickProduct(B2)
        advanceUntilIdle()
        h.entry.packageDetails += detail(customer = PECRON)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY), vm.uiState.value.dialog)

        vm.confirmFixedCustomer()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertEquals(SEGWAY, s.customer?.customer)
        assertTrue(s.customerChangedByOperator)
        assertEquals(B2, s.product.selected)
        assertTrue(s.product.pickedManually)
        assertEquals(1, s.photos.size)

        // 再存：按员工主动改走写回（先查单件），把 A 写回包裹。
        h.entry.packageDetails += detail(customer = PECRON)
        h.entry.packageDetails += detail(customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(SEGWAY), h.entry.customerUpdates)
        assertEquals("Segway", h.entry.saveRequests.single().unit.returnType)
        assertEquals(1, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `yes when this session already saved on the package shows locked`() = runTest {
        val vm = readyWithPackage(null)
        val events = collectEvents(vm)
        makeSavable(vm)
        h.entry.packageDetails += detail(customer = null)
        h.entry.packageDetails += detail(customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)

        // 下一件保存时，包裹已被别人改成 Pecron。
        makeSavable(vm)
        h.entry.packageDetails += detail(customer = PECRON)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY), vm.uiState.value.dialog)

        val queries = h.entry.unitQueries.size
        vm.confirmFixedCustomer()
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.GoLabel, EntryEvent.Message(EntryMessage.FixedCustomerLocked)), events.takeLast(2))
        assertEquals(queries, h.entry.unitQueries.size)
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
        assertEquals(1, h.entry.saveRequests.size)
        assertEquals(listOf(SEGWAY), h.entry.customerUpdates)
    }

    @Test
    fun `no customer on save shows a server error and does not open the pick screen`() = runTest {
        val vm = readyWithPackage(SEGWAY)
        makeSavable(vm)
        h.entry.packageDetails += detail(customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Rejected(400, "The package has no customer. Pick the package customer before receiving units.")
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        assertEquals(listOf(EntryEvent.Message(EntryMessage.ErrServer)), events)
        assertEquals(CustomerLock.Unknown, vm.uiState.value.pick.customerLock)
        assertTrue(h.entry.unitQueries.isEmpty())
        assertEquals(0, h.entry.optionsCalls)
    }

    @Test
    fun `photos taken before the dialog are kept after yes and products are matched under the fixed customer`() = runTest {
        h.entry.findGate = CompletableDeferred()
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        assertEquals(PackageState.Looking, vm.uiState.value.pkg)
        val f = shoot(h, vm, upcCode())
        assertEquals(1, vm.uiState.value.photos.size)
        // 还没有客户：不查产品。
        assertTrue(h.entry.matchQueries.isEmpty())

        h.entry.findGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY), vm.uiState.value.dialog)
        assertEquals(1, vm.uiState.value.photos.size)

        vm.confirmFixedCustomer()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(1, s.photos.size)
        assertTrue(f.exists())
        assertEquals(listOf(listOf<Any?>(SEGWAY.id, UPC, null, null)), h.entry.matchQueries)
        assertEquals(A1, s.product.selected)
    }

    @Test
    fun `lookup waits for a delayed fixed customer read`() = runTest {
        h.prefs.fixedReadGate = CompletableDeferred()
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val vm = readyVm(h)
        assertEquals(PackageState.Looking, vm.uiState.value.pkg)
        assertEquals(0, h.entry.findCalls)
        assertTrue(h.dock.createItemRequests.isEmpty())
        assertNull(vm.uiState.value.fixedCustomer)

        h.prefs.fixedReadGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.fixedCustomer)
        assertEquals(SEGWAY.id, h.dock.createItemRequests.single().customerId)
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
        assertEquals(CustomerSource.Fixed, vm.uiState.value.customer?.source)
    }

    @Test
    fun `return orders of other customers are dropped before auto match and display`() = runTest {
        val noCustomer = ReturnOrderCandidate("r2", "RO-2", null, null, listOf(ReturnOrderLine("d2", "A1", null, "Unmatched", null)))
        // RO-1 是 Pecron 的，不过滤的话按顺序会先被自动匹配上。
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine(sku = "A1", customer = PECRON), noCustomer))
        val vm = readyWithPackage(null)
        assertEquals(listOf("RO-2"), vm.uiState.value.returnOrders.candidates.map { it.number })
        assertEquals(1, vm.uiState.value.unmatchedLines)

        makeSavable(vm)
        assertEquals("d2", vm.uiState.value.returnOrderLine?.detailId)
        h.entry.packageDetails += detail(customer = null)
        h.entry.packageDetails += detail(customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals("d2", h.entry.saveRequests.single().returnOrderDetailId)
        // 下一件后台刷新的候选同样过滤。
        assertEquals(listOf("RO-2"), vm.uiState.value.returnOrders.candidates.map { it.number })
    }

    /** P1（Pecron）先点「是」改成 A，保存时发现 P1 已作废，换到 Tracking 相同的新包裹 [next]。 */
    private fun TestScope.confirmThenRelocate(next: PackageRow): ReceivingEntryViewModel {
        val vm = readyVm(h)
        vm.confirmFixedCustomer()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.customerChangedByOperator)
        makeSavable(vm)
        h.entry.packagesResult = NetworkResult.Success(listOf(next))
        h.entry.packageDetails += NetworkResult.Error("not found", 404)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(next.receivingItemId, vm.uiState.value.packageRow?.receivingItemId)
        return vm
    }

    @Test
    fun `relocating to a package of another customer asks again`() = runTest {
        val vm = confirmThenRelocate(pkgRow(id = 4, customer = PECRON))
        val s = vm.uiState.value
        assertEquals(EntryDialog.FixedCustomerMismatch(PECRON, SEGWAY), s.dialog)
        assertFalse(s.customerChangedByOperator)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(A1, s.product.selected)
        assertTrue(h.entry.customerUpdates.isEmpty())
        assertTrue(h.entry.saveRequests.isEmpty())

        // 弹窗开着不能保存，不会把 A 盖到 P2 的 B 上。
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.saveRequests.isEmpty())

        // 对 P2 再点「是」：重新查 P2 的单件，产品留着，保存时写回 A。
        val queries = h.entry.unitQueries.size
        vm.confirmFixedCustomer()
        advanceUntilIdle()
        assertEquals(queries + 1, h.entry.unitQueries.size)
        assertTrue(vm.uiState.value.customerChangedByOperator)
        assertEquals(A1, vm.uiState.value.product.selected)
        h.entry.packageDetails += detail(id = 4, customer = PECRON)
        h.entry.packageDetails += detail(id = 4, customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(SEGWAY), h.entry.customerUpdates)
        assertEquals(1, h.entry.saveRequests.size)
    }

    @Test
    fun `relocating to a package without customer uses the fixed customer without asking`() = runTest {
        val vm = confirmThenRelocate(pkgRow(id = 4, customer = null))
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertFalse(s.customerChangedByOperator)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(A1, s.product.selected)

        // 包裹没客户：按普通写回把 A 写上，不当成员工改客户（不再查单件）。
        val queries = h.entry.unitQueries.size
        h.entry.packageDetails += detail(id = 4, customer = null)
        h.entry.packageDetails += detail(id = 4, customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(queries, h.entry.unitQueries.size)
        assertEquals(listOf(SEGWAY), h.entry.customerUpdates)
        assertEquals(1, h.entry.saveRequests.size)
    }

    @Test
    fun `relocating to a package of the fixed customer uses it without asking`() = runTest {
        val vm = confirmThenRelocate(pkgRow(id = 4, customer = SEGWAY))
        val s = vm.uiState.value
        assertNull(s.dialog)
        assertFalse(s.customerChangedByOperator)
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(A1, s.product.selected)

        h.entry.packageDetails += detail(id = 4, customer = SEGWAY)
        h.entry.saveResults += SaveResponse.Created
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.customerUpdates.isEmpty())
        assertEquals(1, h.entry.saveRequests.size)
    }

    @Test
    fun `units appearing before save block the change and abandon the package`() = runTest {
        var calls = 0
        h.entry.unitPages = { _, _ ->
            calls++
            if (calls == 1) NetworkResult.Success(UnitPage(emptyList(), 0)) else NetworkResult.Success(UnitPage(listOf(unit("u1", 3)), 1))
        }
        val vm = readyVm(h)
        vm.confirmFixedCustomer()
        advanceUntilIdle()
        makeSavable(vm)
        h.entry.packageDetails += detail(customer = PECRON)
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        assertEquals(listOf(EntryEvent.GoLabel, EntryEvent.Message(EntryMessage.FixedCustomerChangeBlocked)), events)
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
        assertTrue(h.entry.customerUpdates.isEmpty())
        assertTrue(h.entry.saveRequests.isEmpty())
    }

    @Test
    fun `failing to read the fixed customer falls back to all`() = runTest {
        val h2 = EntryHarness(dispatcher, fixedCustomer = SEGWAY).apply { prefs.fixedReadError = java.io.IOException("disk") }
        val vm = readyVm(h2)
        val s = vm.uiState.value
        assertNull(s.fixedCustomer)
        assertNull(s.dialog)
        assertEquals(PECRON, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
    }
}

/** 「全部」时行为不变（现有测试覆盖细节，这里只核对固定客户相关的开关都是关的）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryAllCustomersTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `all customers keeps package customer, both pick tabs and no banner`() = runTest {
        val vm = readyVm(h)
        val s = vm.uiState.value
        assertNull(s.fixedCustomer)
        assertNull(s.dialog)
        assertEquals(PECRON, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
        assertEquals(PickTab.entries, s.pickTabs)
    }
}
