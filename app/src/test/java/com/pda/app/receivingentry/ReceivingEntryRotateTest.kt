package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.SaveResponse
import androidx.lifecycle.ViewModelStore
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PhotoCategory
import com.pda.app.ui.receivingentry.PhotoNotice
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.UploadState
import com.pda.app.ui.receivingentry.logic.SaveBlocker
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 查看器里的旋转 / 删除（② 的「相册」和 ③ 点缩略图共用）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryRotateTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private val rotatedUrl = "/api/receiving-photos/rotated.jpg"

    @Test
    fun `rotate replaces the file, re-uploads and the new url is saved`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        val original = shoot(h, vm, upcCode())
        val before = vm.uiState.value.photos.single()

        h.entry.unitUploadResult = NetworkResult.Success(rotatedUrl)
        vm.rotatePhoto(before.id)
        assertEquals(UploadState.Uploading, vm.uiState.value.photos.single().upload)
        advanceUntilIdle()

        val after = vm.uiState.value.photos.single()
        assertEquals(listOf(original), h.encoder.rotated)
        assertEquals(h.encoder.rotatedOutputs.single(), after.file)
        assertNotEquals(original, after.file)
        assertTrue(after.file.exists())
        assertFalse(original.exists())
        assertEquals(UploadState.Uploaded(rotatedUrl), after.upload)
        assertEquals(2, h.entry.unitUploads)
        // 识别不重跑：结果还在这张照片上，产品照旧。
        assertEquals(before.recognition, after.recognition)
        assertEquals(1, h.scanner.calls)
        assertEquals(1, h.entry.analyzeCalls)
        assertEquals(A1, vm.uiState.value.product.selected)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(rotatedUrl), h.entry.saveRequests.single().unit.photoPaths)
    }

    @Test
    fun `save waits for the upload of the rotated photo`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        shoot(h, vm, upcCode())

        h.entry.unitUploadResult = NetworkResult.Success(rotatedUrl)
        val gate = CompletableDeferred<Unit>()
        h.entry.uploadGate = gate
        vm.rotatePhoto(vm.uiState.value.photos.single().id)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(SavePhase.WaitingUploads, vm.uiState.value.savePhase)
        assertTrue(h.entry.saveRequests.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(rotatedUrl), h.entry.saveRequests.single().unit.photoPaths)
    }

    @Test
    fun `rotate is ignored while the photo is uploading`() = runTest {
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        val gate = CompletableDeferred<Unit>()
        h.entry.uploadGate = gate
        shoot(h, vm)
        val id = vm.uiState.value.photos.single().id
        assertEquals(UploadState.Uploading, vm.uiState.value.photos.single().upload)

        vm.rotatePhoto(id)
        advanceUntilIdle()
        assertTrue(h.encoder.rotated.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()
        vm.rotatePhoto(id)
        advanceUntilIdle()
        assertEquals(1, h.encoder.rotated.size)
    }

    @Test
    fun `retry and a second rotate are ignored while a rotation is in flight`() = runTest {
        h.entry.unitUploadResult = NetworkResult.Error("offline")
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        shoot(h, vm)
        val id = vm.uiState.value.photos.single().id
        assertEquals(UploadState.Failed, vm.uiState.value.photos.single().upload)

        val gate = CompletableDeferred<Unit>()
        h.encoder.rotateGate = gate
        h.entry.unitUploadResult = NetworkResult.Success(rotatedUrl)
        vm.rotatePhoto(id)
        advanceUntilIdle()
        vm.retryUpload(id)
        vm.rotatePhoto(id)
        advanceUntilIdle()
        assertEquals(1, h.encoder.rotated.size)
        assertEquals(1, h.entry.unitUploads)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, h.entry.unitUploads)
        assertEquals(UploadState.Uploaded(rotatedUrl), vm.uiState.value.photos.single().upload)
    }

    @Test
    fun `a rotation that finishes after the photo was deleted is dropped`() = runTest {
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        shoot(h, vm)
        val id = vm.uiState.value.photos.single().id
        val gate = CompletableDeferred<Unit>()
        h.encoder.rotateGate = gate
        vm.rotatePhoto(id)
        advanceUntilIdle()

        vm.deletePhoto(id)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.photos.isEmpty())
        assertFalse(h.encoder.rotatedOutputs.single().exists())
        assertEquals(1, h.entry.unitUploads)
    }

    @Test
    fun `failed rotation keeps the photo, deletes the half-written file and tells the viewer`() = runTest {
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        val original = shoot(h, vm)
        val before = vm.uiState.value.photos.single()
        val events = collectEvents(vm)

        h.encoder.rotateFails = true
        vm.rotatePhoto(before.id)
        advanceUntilIdle()
        val after = vm.uiState.value.photos.single()
        assertEquals(original, after.file)
        assertTrue(original.exists())
        assertFalse(h.encoder.rotatedOutputs.single().exists())
        assertEquals(before.upload, after.upload)
        assertEquals(1, h.entry.unitUploads)
        // 提示放在状态里由查看器自己显示（Snackbar 在全屏查看器下面看不见），不走事件。
        assertEquals(PhotoNotice.RotateFailed, vm.uiState.value.photoNotice)
        assertTrue(events.isEmpty())
        vm.clearPhotoNotice()
        assertNull(vm.uiState.value.photoNotice)
    }

    @Test
    fun `leaving the unit mid-rotate deletes the file being written`() = runTest {
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        val original = shoot(h, vm)
        h.encoder.rotateGate = CompletableDeferred()
        vm.rotatePhoto(vm.uiState.value.photos.single().id)
        advanceUntilIdle()
        val target = h.encoder.rotatedOutputs.single()
        assertTrue(target.exists())

        vm.discardUnit()
        advanceUntilIdle()
        assertFalse(target.exists())
        assertFalse(original.exists())
        assertTrue(vm.uiState.value.photos.isEmpty())
    }

    @Test
    fun `closing the flow mid-rotate deletes the file being written`() = runTest {
        val store = ViewModelStore()
        val vm = h.vmIn(store)
        vm.startManual(TRACKING)
        advanceUntilIdle()
        vm.setCategory(PhotoCategory.Box)
        shoot(h, vm)
        h.encoder.rotateGate = CompletableDeferred()
        vm.rotatePhoto(vm.uiState.value.photos.single().id)
        advanceUntilIdle()
        val target = h.encoder.rotatedOutputs.single()

        store.clear()
        advanceUntilIdle()
        assertFalse(target.exists())
    }

    @Test
    fun `deleting every photo on confirm blocks saving and goes back to capture`() = runTest {
        h.entry.matchResult = NetworkResult.Success(emptyList())
        h.entry.optionsResult = NetworkResult.Success(listOf(A1, B2))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        shoot(h, vm)
        shoot(h, vm)
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        vm.pickProduct(B2)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.blockers.isEmpty())
        val events = collectEvents(vm)

        vm.uiState.value.photos.map { it.id }.forEach(vm::deletePhoto)
        advanceUntilIdle()
        assertEquals(listOf(SaveBlocker.NoPhotos), vm.uiState.value.blockers)
        assertEquals(listOf<EntryEvent>(EntryEvent.GoProduct), events)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.saveRequests.isEmpty())
    }

    @Test
    fun `deleting a rotated photo from the viewer drops its codes and rematches`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        val id = vm.uiState.value.photos.single().id
        vm.rotatePhoto(id)
        advanceUntilIdle()
        val rotated = vm.uiState.value.photos.single().file

        vm.deletePhoto(id)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.photos.isEmpty())
        assertNull(s.upc)
        assertNull(s.product.selected)
        assertFalse(rotated.exists())
    }

    @Test
    fun `rotate and delete are ignored while saving`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        val id = vm.uiState.value.photos.single().id
        val gate = CompletableDeferred<Unit>()
        h.entry.saveGate = gate
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertNotEquals(SavePhase.Idle, vm.uiState.value.savePhase)

        vm.rotatePhoto(id)
        vm.deletePhoto(id)
        advanceUntilIdle()
        assertTrue(h.encoder.rotated.isEmpty())
        assertEquals(1, vm.uiState.value.photos.size)
        gate.complete(Unit)
        advanceUntilIdle()
    }
}
