package com.pda.app.receivingentry

import androidx.lifecycle.ViewModelStore
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.logic.CustomerSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryLabelTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun ai(code: String? = null) =
        ShippingAnalysis(trackingNumber = TRACKING, carrier = "ups", service = null, raw = null, customerCode = code, customerName = null)

    @Test
    fun `label photo finds the package, package customer wins, conditions and alert preview load`() = runTest {
        h.dock.shippingResult = NetworkResult.Success(ai(code = "UF00088"))
        h.entry.alertFor = { _, _ -> NetworkResult.Success(ReceivingAlertInfo("A1", "hold", null, null)) }
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(TRACKING, s.label.tracking)
        assertEquals("UPS", s.label.carrier)
        assertTrue(s.pkg is PackageState.Ready)
        assertEquals(PECRON, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
        assertEquals(CONDITIONS, s.conditions)
        assertEquals("A1", s.alertPreview?.id)
        assertEquals(listOf(Triple(TRACKING, null, null)), h.entry.alertQueries)
        assertEquals(listOf(3 to "/api/receiving-photos/l.jpg"), h.entry.attached)
        assertEquals(0, h.dock.dockUploads)
    }

    @Test
    fun `label customer is used when the package has none`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(customer = null)))
        h.dock.shippingResult = NetworkResult.Success(ai(code = "UF00088"))
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
        assertEquals(CustomerSource.Label, vm.uiState.value.customer?.source)
        assertEquals(listOf(8L), h.entry.conditionQueries)
    }

    @Test
    fun `no tracking marks the label failed and looks nothing up`() = runTest {
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.label.failed)
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
        assertEquals(0, h.entry.findCalls)
    }

    @Test
    fun `lookup failure never creates and retry searches again`() = runTest {
        h.entry.packagesResult = NetworkResult.Error("timeout")
        val vm = readyVm(h)
        assertTrue(vm.uiState.value.pkg is PackageState.LookupFailed)
        assertEquals(0, h.dock.batchCalls)

        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow()))
        vm.retryPackage()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pkg is PackageState.Ready)
        assertEquals(2, h.entry.findCalls)
    }

    @Test
    fun `unexpected resolver exception ends in a retryable failure`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        // createItemResults 故意留空：fake 的 createItem 会抛 NoSuchElementException。
        val vm = readyVm(h)
        assertTrue(vm.uiState.value.pkg is PackageState.LookupFailed)

        h.dock.createItemResults += NetworkResult.Success(77)
        vm.retryPackage()
        advanceUntilIdle()
        assertEquals(77, (vm.uiState.value.pkg as PackageState.Ready).pkg.receivingItemId)
        assertEquals(1, h.dock.batchCalls)
    }

    @Test
    fun `label temp file is deleted when the label job is cancelled by a re-scan`() = runTest {
        h.decoder.gate = CompletableDeferred()
        val f = h.tempJpg()
        val vm = h.vm()
        vm.onLabelCaptured(f)
        runCurrent()
        assertTrue(f.exists())

        vm.startManual(TRACKING)
        advanceUntilIdle()
        assertFalse(f.exists())
    }

    @Test
    fun `manual tracking creates a package without a photo`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val vm = readyVm(h)

        val pkg = vm.uiState.value.pkg as PackageState.Ready
        assertTrue(pkg.created)
        assertEquals(77, pkg.pkg.receivingItemId)
        assertEquals("Manual", vm.uiState.value.label.source)
        val req = h.dock.createItemRequests.single()
        assertEquals("Manual", req.source)
        assertNull(req.photoPaths)
        assertEquals(0, h.dock.dockUploads)
        assertNull(vm.uiState.value.customer)
    }

    @Test
    fun `manual FedEx long barcode is cleaned like dock scan`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val long = "96" + "1".repeat(20) + "123456789012"
        val vm = h.vm()
        vm.startManual(" $long ")
        advanceUntilIdle()

        val req = h.dock.createItemRequests.single()
        assertEquals("123456789012", req.trackingNumber)
        assertEquals("FedEx", req.carrier)
        assertEquals("123456789012", vm.uiState.value.label.tracking)
    }

    @Test
    fun `return order customer fills in when package and label have none`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(customer = null)))
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine(customer = SEGWAY)))
        val vm = readyVm(h)
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
        assertEquals(CustomerSource.ReturnOrder, vm.uiState.value.customer?.source)
        assertEquals(1, vm.uiState.value.unmatchedLines)
    }

    @Test
    fun `leaving closes the batch created this session`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val store = ViewModelStore()
        val vm = h.vmIn(store)
        vm.startManual(TRACKING)
        advanceUntilIdle()
        assertEquals(listOf(PendingBatch(50, 9)), h.store.items)

        store.clear()
        advanceUntilIdle()
        assertEquals(listOf(50), h.dock.closed)
        assertTrue(h.store.items.isEmpty())
    }
}
