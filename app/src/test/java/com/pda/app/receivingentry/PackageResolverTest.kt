package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.ui.receivingentry.logic.LabelInput
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import com.pda.app.ui.receivingentry.logic.PackageLookup
import com.pda.app.ui.receivingentry.logic.PackageResolver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class PackageResolverTest {
    private val now = LocalDateTime.of(2026, 12, 3, 10, 0)
    private val entry = FakeEntryRepo()
    private val dock = FakeDockRepo()
    private val store = InMemoryPendingBatchStore()
    private val resolver = PackageResolver(9, entry, dock, store) { now }

    private fun input(photo: Boolean = true, customer: CustomerRef? = CustomerRef(7, "Pecron"), source: String = "Barcode") =
        LabelInput("1Z", carrier = "", customer = customer, source = source, labelPhoto = if (photo) byteArrayOf(1) else null, labelPhotoName = "l.jpg")

    private fun row(id: Int, status: String, daysAgo: Long = 1) =
        PackageRow(id, "1Z", "UPS", null, null, null, status, now.minusDays(daysAgo))

    @Test
    fun `existing open package gets the label photo once via receiving-photos`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "O")))
        val first = resolver.resolve(input()) as PackageLookup.Found
        assertEquals(LabelPhotoStatus.Attached, first.photo)
        assertEquals(listOf(3 to "/api/receiving-photos/l.jpg"), entry.attached)
        val second = resolver.resolve(input()) as PackageLookup.Found
        assertEquals(LabelPhotoStatus.AlreadyAttached, second.photo)
        assertEquals(1, entry.unitUploads)
        assertEquals(0, dock.dockUploads)
        assertEquals(0, dock.batchCalls)
    }

    @Test
    fun `closed package is reused but the photo is not attached`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "C")))
        assertEquals(LabelPhotoStatus.SkippedClosed, (resolver.resolve(input()) as PackageLookup.Found).photo)
        assertEquals(0, entry.unitUploads)
    }

    @Test
    fun `attach 409 and photo-full 400 are skipped silently, other 400 fails`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "O")))
        entry.attachResult = NetworkResult.Error("closed", 409)
        assertEquals(LabelPhotoStatus.SkippedClosed, (resolver.resolve(input()) as PackageLookup.Found).photo)

        val r2 = PackageResolver(9, entry, dock, store) { now }
        entry.attachResult = NetworkResult.Error("A receiving item can have at most 10 photos.", 400)
        assertEquals(LabelPhotoStatus.SkippedFull, (r2.resolve(input()) as PackageLookup.Found).photo)

        val r3 = PackageResolver(9, entry, dock, store) { now }
        entry.attachResult = NetworkResult.Error("Invalid photo url", 400)
        assertEquals(LabelPhotoStatus.Failed, (r3.resolve(input()) as PackageLookup.Found).photo)
    }

    @Test
    fun `package older than 30 days is flagged`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "C", daysAgo = 45)))
        assertTrue((resolver.resolve(input()) as PackageLookup.Found).isOld)
    }

    @Test
    fun `lookup failure never creates`() = runTest {
        entry.packagesResult = NetworkResult.Error("timeout")
        assertTrue(resolver.resolve(input()) is PackageLookup.LookupFailed)
        assertEquals(0, dock.batchCalls)
        assertTrue(dock.createItemRequests.isEmpty())
    }

    @Test
    fun `not found creates one batch for the session with dock photo, customer and source`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(1, "V")))
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Success(77)
        dock.createItemResults += NetworkResult.Success(78)

        val created = resolver.resolve(input()) as PackageLookup.Created
        assertEquals(77, created.pkg.receivingItemId)
        assertEquals(LabelPhotoStatus.Attached, created.photo)
        val req = dock.createItemRequests.single()
        assertEquals(50, req.receivingBatchId)
        assertEquals("Other", req.carrier)
        assertEquals(7L, req.customerId)
        assertEquals("Pecron", req.customerName)
        assertEquals(listOf("/api/dock-receiving-photos/l.jpg"), req.photoPaths)
        assertEquals("Barcode", req.source)
        assertEquals(listOf(PendingBatch(50, 9)), store.items)

        resolver.resolve(input(photo = false, customer = null, source = "Manual"))
        assertEquals(1, dock.batchCalls)
        assertEquals(50, dock.createItemRequests[1].receivingBatchId)
        assertEquals(null, dock.createItemRequests[1].photoPaths)
        assertEquals("Manual", dock.createItemRequests[1].source)
    }

    @Test
    fun `create 409 drops the batch and retries on a new one`() = runTest {
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.batchResults += NetworkResult.Success(BatchInfo(51, "B-51"))
        dock.createItemResults += NetworkResult.Error("batch closed", 409)
        dock.createItemResults += NetworkResult.Success(77)
        assertTrue(resolver.resolve(input()) is PackageLookup.Created)
        assertEquals(listOf(50, 51), dock.createItemRequests.map { it.receivingBatchId })
        assertEquals(listOf(PendingBatch(51, 9)), store.items)
        assertEquals(51, resolver.currentBatchId)
    }

    @Test
    fun `cancelled while the batch is being created still tracks it and the restart reuses it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        dock.batchGate = gate
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Success(77)

        val first = launch { resolver.resolve(input(photo = false)) }
        runCurrent()
        assertEquals(1, dock.batchCalls)
        first.cancel()                                   // 重扫 / 退出：createBatch 还在途
        val restarted = async { resolver.resolve(input(photo = false)) }
        runCurrent()
        gate.complete(Unit)                              // 服务器那边批次建好了
        advanceUntilIdle()

        assertTrue(first.isCancelled)
        assertEquals(50, resolver.currentBatchId)
        assertEquals(listOf(PendingBatch(50, 9)), store.items)
        assertTrue(restarted.await() is PackageLookup.Created)
        assertEquals(1, dock.batchCalls)
        assertEquals(listOf(50), dock.createItemRequests.map { it.receivingBatchId })
    }

    @Test
    fun `pending store failure keeps the batch in memory and still creates the package`() = runTest {
        store.addError = IOException("disk full")
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Success(77)
        assertTrue(resolver.resolve(input(photo = false)) is PackageLookup.Created)
        assertEquals(50, resolver.currentBatchId)
        assertTrue(store.items.isEmpty())
    }

    @Test
    fun `create failure keeps the batch and the retry searches again first`() = runTest {
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Error("timeout")
        assertTrue(resolver.resolve(input()) is PackageLookup.CreateFailed)
        entry.packagesResult = NetworkResult.Success(listOf(row(77, "O")))
        val retry = resolver.resolve(input())
        assertTrue(retry is PackageLookup.Found)
        assertEquals(2, entry.findCalls)
        assertEquals(1, dock.batchCalls)
        // 超时的建包裹请求带了 dock 照片：服务器可能已经挂上，查到时不再传 / 挂第二次。
        assertEquals(LabelPhotoStatus.AlreadyAttached, (retry as PackageLookup.Found).photo)
        assertEquals(0, entry.unitUploads)
        assertTrue(entry.attached.isEmpty())
    }

    @Test
    fun `create rejected with 4xx does not count the photo as attached`() = runTest {
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Error("Invalid photo url", 400)
        assertTrue(resolver.resolve(input()) is PackageLookup.CreateFailed)
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "O")))
        assertEquals(LabelPhotoStatus.Attached, (resolver.resolve(input()) as PackageLookup.Found).photo)
        assertEquals(1, entry.attached.size)
    }

    @Test
    fun `create 400 batch not found drops the batch and retries on a new one`() = runTest {
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.batchResults += NetworkResult.Success(BatchInfo(51, "B-51"))
        dock.createItemResults += NetworkResult.Error("Receiving batch not found.", 400)
        dock.createItemResults += NetworkResult.Success(77)
        assertTrue(resolver.resolve(input()) is PackageLookup.Created)
        assertEquals(listOf(50, 51), dock.createItemRequests.map { it.receivingBatchId })
        assertEquals(listOf(PendingBatch(51, 9)), store.items)
        assertEquals(51, resolver.currentBatchId)
    }

    @Test
    fun `cancelled while the package is being created, a quick rescan finds it instead of creating another`() = runTest {
        val gate = CompletableDeferred<Unit>()
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Success(77)
        dock.createItemGate = gate

        val first = launch { resolver.resolve(input()) }
        runCurrent()
        assertEquals(1, dock.createItemRequests.size)
        first.cancel()                                   // 重扫：createItem 还在途
        val restarted = async { resolver.resolve(input()) }
        runCurrent()
        entry.packagesResult = NetworkResult.Success(listOf(row(77, "O")))
        gate.complete(Unit)                              // 服务器那边包裹建好了
        advanceUntilIdle()

        assertTrue(first.isCancelled)
        val found = restarted.await() as PackageLookup.Found
        assertEquals(77, found.pkg.receivingItemId)
        assertEquals(LabelPhotoStatus.AlreadyAttached, found.photo)
        assertEquals(1, dock.createItemRequests.size)
        assertEquals(2, entry.findCalls)
    }
}
