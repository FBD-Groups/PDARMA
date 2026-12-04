package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.ui.receivingentry.PhotoCategory
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.UploadState
import com.pda.app.ui.receivingentry.logic.SaveBlocker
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
class ReceivingEntryPhotoTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `product photo upc gives a unique match and loads accessories`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.accessoriesResult = NetworkResult.Success(AccessoryRequirement(true, listOf(Accessory("g1", "Cable"))))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())

        val s = vm.uiState.value
        assertEquals(UPC, s.upc)
        assertEquals(A1, s.product.selected)
        assertEquals(listOf(listOf<Any?>(7L, UPC, null, null)), h.entry.matchQueries)
        assertEquals(listOf(11L), h.entry.accessoryQueries)
        assertEquals("Cable", s.product.accessories?.accessories?.single()?.name)
        assertEquals(UploadState.Uploaded("/api/receiving-photos/l.jpg"), s.photos.single().upload)
        assertFalse(s.photos.single().recognizing)
    }

    @Test
    fun `same codes from a second photo do not query product-match again`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        shoot(h, vm, upcCode())
        assertEquals(1, h.entry.matchQueries.size)
        assertEquals(2, vm.uiState.value.productPhotos)
    }

    @Test
    fun `box photos are uploaded but not recognized`() = runTest {
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        shoot(h, vm)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.entry.analyzeCalls)
        assertEquals(1, h.entry.unitUploads)
        assertEquals(1, vm.uiState.value.boxPhotos)
        assertNull(vm.uiState.value.photos.single().recognition)
    }

    @Test
    fun `photo limit is ten`() = runTest {
        val vm = readyVm(h)
        repeat(ReceivingEntryViewModel.MAX_PHOTOS) { shoot(h, vm) }
        val extra = shoot(h, vm)
        assertEquals(10, vm.uiState.value.photos.size)
        assertFalse(extra.exists())
    }

    @Test
    fun `deleting the photo drops its codes and the auto product`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        val f = shoot(h, vm, upcCode())
        vm.deletePhoto(vm.uiState.value.photos.single().id)
        advanceUntilIdle()
        assertNull(vm.uiState.value.upc)
        assertNull(vm.uiState.value.product.selected)
        assertFalse(f.exists())
    }

    @Test
    fun `failed upload blocks saving until retried`() = runTest {
        h.entry.unitUploadResult = NetworkResult.Error("offline")
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertTrue(SaveBlocker.PhotoUploadFailed in vm.uiState.value.blockers)

        h.entry.unitUploadResult = NetworkResult.Success("/api/receiving-photos/b.jpg")
        vm.retryUpload(vm.uiState.value.photos.single().id)
        advanceUntilIdle()
        assertFalse(SaveBlocker.PhotoUploadFailed in vm.uiState.value.blockers)
        assertEquals(2, h.entry.unitUploads)
    }

    @Test
    fun `ai condition preselects an option until the operator picks one`() = runTest {
        h.entry.analyzeResult = NetworkResult.Success(ProductAnalysis(null, null, null, "Damage"))
        val vm = readyVm(h)
        shoot(h, vm)
        assertEquals("Damaged", vm.uiState.value.condition)

        vm.selectCondition("New")
        shoot(h, vm)
        assertEquals("New", vm.uiState.value.condition)
    }
}
