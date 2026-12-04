package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.ui.receivingentry.logic.SaveCoordinator
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SaveStep
import com.pda.app.ui.receivingentry.logic.UnitDraft
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveCoordinatorUncertainTest {
    private val repo = FakeEntryRepo().apply {
        repeat(3) { packageDetails += NetworkResult.Success(ReceivingItemDetailDto(3, trackingNumber = "1Z", customerId = 7, customerName = "Pecron")) }
    }
    private val coordinator = SaveCoordinator(9, repo, retryDelayMs = 3_000)

    private fun draft(sn: String? = "SN1", ro: String? = "rod-1") = UnitDraft(
        3, "1Z", CustomerRef(7, "Pecron"), false, sn, null, null, 11, "A1", null,
        listOf("/a.jpg"), null, ro
    )

    private val dup = SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。")

    @Test
    fun `serial unit waits 3s and retries once with the same return order line`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(true, null), coordinator.save(draft(), emptySet(), false))
        assertTrue(currentTime >= 3_000)
        assertEquals(listOf("rod-1", "rod-1"), repo.saveRequests.map { it.returnOrderDetailId })
    }

    @Test
    fun `duplicate serial, second uncertain or 403 after retry open the check window`() = runTest {
        for (second in listOf(dup, SaveResponse.Uncertain, SaveResponse.Rejected(403, "No permission"))) {
            val r = FakeEntryRepo().apply {
                packageDetails += NetworkResult.Success(ReceivingItemDetailDto(3, trackingNumber = "1Z", customerId = 7, customerName = "Pecron"))
                saveResults += SaveResponse.Uncertain
                saveResults += second
            }
            val step = SaveCoordinator(9, r).save(draft(), emptySet(), false)
            assertTrue("$second -> $step", step is SaveStep.Uncertain)
            assertTrue((step as SaveStep.Uncertain).pending.lastRequestHadReturnOrder)
            assertEquals(2, r.saveRequests.size)
        }
    }

    @Test
    fun `401 on the retry is session expired`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Rejected(401, "Session expired")
        assertEquals(SaveStep.Failed(SaveFailure.SessionExpired), coordinator.save(draft(), emptySet(), false))
    }

    @Test
    fun `other error ends uncertainty and resumes the return order strip retry`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Rejected(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。")
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(false, null), coordinator.save(draft(), emptySet(), false))
        assertNull(repo.saveRequests[2].returnOrderDetailId)
    }

    @Test
    fun `uncertain again after resuming goes straight to the window, no loop`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Rejected(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。")
        repo.saveResults += SaveResponse.Uncertain
        val step = coordinator.save(draft(), emptySet(), false) as SaveStep.Uncertain
        assertFalse(step.pending.lastRequestHadReturnOrder)
        assertEquals(3, repo.saveRequests.size)
    }

    @Test
    fun `uncertain on the stripped retry auto-retries once without the line`() = runTest {
        repo.saveResults += SaveResponse.Rejected(409, "该收货件刚被他人匹配，请刷新后重新选择。")
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(false, null), coordinator.save(draft(), emptySet(), false))
        assertNull(repo.saveRequests[2].returnOrderDetailId)
    }

    @Test
    fun `no serial never auto-retries`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        val step = coordinator.save(draft(sn = null), emptySet(), false)
        assertTrue(step is SaveStep.Uncertain)
        assertEquals(1, repo.saveRequests.size)
        assertEquals(0L, currentTime)
    }
}
