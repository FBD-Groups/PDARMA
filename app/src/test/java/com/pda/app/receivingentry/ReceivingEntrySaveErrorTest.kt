package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.SavePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
class ReceivingEntrySaveErrorTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `raw error text before submitting is shown as the localized server error`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.selectCondition("New")
        h.entry.packageDetails += NetworkResult.Error("Unable to resolve host \"fbd.shipswithus.com\"")
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        assertEquals(listOf(EntryEvent.Message(EntryMessage.ErrServer)), events)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)
        assertTrue(h.entry.saveRequests.isEmpty())
    }
}
