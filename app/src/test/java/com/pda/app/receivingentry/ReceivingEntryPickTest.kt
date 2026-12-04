package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.CustomerLock
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.logic.CustomerSource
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryPickTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)
    private val segway = ActiveCustomer(8, "UF00088", "Segway")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `customer is locked when the package already has units`() = runTest {
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3)), 1)) }
        val vm = readyVm(h)
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Locked, vm.uiState.value.pick.customerLock)
        vm.pickCustomer(segway)
        assertEquals(PECRON, vm.uiState.value.customer?.customer)
    }

    @Test
    fun `customer can change when the package has no units, conditions and product reload`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Allowed, vm.uiState.value.pick.customerLock)

        vm.pickCustomer(segway)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Operator, s.customer?.source)
        assertTrue(s.customerChangedByOperator)
        assertEquals(listOf(7L, 8L), h.entry.conditionQueries)
        assertEquals(8L, h.entry.matchQueries.last()[0])
    }

    @Test
    fun `after a save on this package the customer is locked without querying units`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)

        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Locked, vm.uiState.value.pick.customerLock)
        assertTrue(h.entry.unitQueries.isEmpty())
    }

    @Test
    fun `picking a product outside the barcode matches clears the codes`() = runTest {
        h.entry.matchResult = NetworkResult.Success(emptyList())
        h.entry.optionsResult = NetworkResult.Success(listOf(A1, B2))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        assertEquals(listOf(A1, B2), vm.uiState.value.pick.products)

        vm.pickProduct(B2)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.product.codesCleared)
        assertNull(s.upc)
        // 选了产品就带 sku + productId，后端按 SKU 能对上：条码清掉、又没有 SN 也能保存。
        assertTrue(s.blockers.isEmpty())
        assertEquals(listOf(12L), h.entry.accessoryQueries)
    }

    @Test
    fun `picked product with cleared codes and no SN saves with sku and productId only`() = runTest {
        h.entry.matchResult = NetworkResult.Success(emptyList())
        h.entry.optionsResult = NetworkResult.Success(listOf(A1, B2))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        vm.pickProduct(B2)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.blockers.isEmpty())

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        val req = h.entry.saveRequests.single().unit
        assertEquals("B2", req.sku)
        assertEquals(12L, req.productId)
        assertNull(req.upc)
        assertNull(req.ean)
        assertNull(req.serialNumber)
        assertEquals(1, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `picked product without any recognized code has no code blocker`() = runTest {
        h.entry.optionsResult = NetworkResult.Success(listOf(A1, B2))
        val vm = readyVm(h)
        shoot(h, vm)   // 照片上什么码都没有
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        vm.pickProduct(A1)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertNull(s.serial)
        assertNull(s.upc)
        assertTrue(s.blockers.isEmpty())
    }

    @Test
    fun `picking a product among the barcode matches keeps the codes`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1, B2))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertNull(vm.uiState.value.product.selected)

        vm.pickProduct(A1)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.product.codesCleared)
        assertEquals(UPC, s.upc)
        assertTrue(s.blockers.isEmpty())
    }

    @Test
    fun `product list is loaded once per customer`() = runTest {
        h.entry.optionsResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        vm.onPickTab(PickTab.Product)
        advanceUntilIdle()
        assertEquals(1, h.entry.optionsCalls)
    }
}
