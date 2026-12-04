package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.data.prefs.decodePendingBatches
import com.pda.app.data.prefs.encodePendingBatches
import com.pda.app.data.session.PendingBatchCloser
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class PendingBatchCloserTest {

    @Test
    fun `encode and decode survive junk`() {
        val list = listOf(PendingBatch(1, 9), PendingBatch(22, 3))
        assertEquals(list, decodePendingBatches(encodePendingBatches(list)))
        assertEquals(listOf(PendingBatch(5, 1)), decodePendingBatches("5:1,bad,7:x,"))
        assertEquals(emptyList<PendingBatch>(), decodePendingBatches(null))
    }

    @Test
    fun `close success 409 and 404 remove, other failures keep`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9), PendingBatch(2, 9), PendingBatch(3, 9), PendingBatch(4, 9)))
        val dock = FakeDockRepo().apply {
            closeResults[2] = NetworkResult.Error("closed", 409)
            closeResults[3] = NetworkResult.Error("gone", 404)
            closeResults[4] = NetworkResult.Error("offline")
        }
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeAll(excludeBatchId = null)
        assertEquals(listOf(1, 2, 3, 4), dock.closed)
        assertEquals(listOf(PendingBatch(4, 9)), store.items)
    }

    @Test
    fun `closeAll uses a snapshot and skips the current batch`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9), PendingBatch(7, 9)))
        val dock = FakeDockRepo()
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeAll(excludeBatchId = 7)
        assertEquals(listOf(1), dock.closed)
        assertEquals(listOf(PendingBatch(7, 9)), store.items)
    }

    @Test
    fun `store failure on one batch does not stop the others`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9), PendingBatch(2, 9))).apply { removeErrors += 1 }
        val dock = FakeDockRepo()
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeAll(excludeBatchId = null)
        assertEquals(listOf(1, 2), dock.closed)
        assertEquals(listOf(PendingBatch(1, 9)), store.items)
    }

    @Test
    fun `throwing store in the background does not crash and the scope keeps working`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9), PendingBatch(2, 9))).apply {
            snapshotError = IOException("corrupt")
            removeErrors += 1
        }
        val dock = FakeDockRepo()
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeAllInBackground()
        closer.closeInBackground(1)
        advanceUntilIdle()
        assertEquals(listOf(1), dock.closed)

        store.snapshotError = null
        closer.closeAllInBackground()
        advanceUntilIdle()
        assertEquals(listOf(1, 1, 2), dock.closed)
        assertEquals(listOf(PendingBatch(1, 9)), store.items)
    }

    @Test
    fun `background close runs on the closer scope`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9)))
        val dock = FakeDockRepo()
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeInBackground(1)
        advanceUntilIdle()
        assertEquals(listOf(1), dock.closed)
        assertEquals(emptyList<PendingBatch>(), store.items)
    }
}
