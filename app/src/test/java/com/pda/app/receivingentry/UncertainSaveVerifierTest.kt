package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.logic.ResaveOutcome
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SerialCheck
import com.pda.app.ui.receivingentry.logic.UncertainSave
import com.pda.app.ui.receivingentry.logic.UncertainSaveVerifier
import com.pda.app.ui.receivingentry.logic.UnitDraft
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UncertainSaveVerifierTest {
    private val repo = FakeEntryRepo()
    private val verifier = UncertainSaveVerifier(9, repo)

    private fun pending(sn: String? = null, ro: String? = "rod-1", lastHadRo: Boolean = true) = UncertainSave(
        draft = UnitDraft(3, "1Z", CustomerRef(7, "Pecron"), false, sn, "012345678905", null, 11, "A1", null, listOf("/a.jpg"), null, ro),
        customerName = "Pecron", carrier = "UPS", tracking = "1Z", lastRequestHadReturnOrder = lastHadRo, ackAlertId = null
    )

    private fun units(vararg u: com.pda.app.data.api.model.UnitRow) = NetworkResult.Success(UnitPage(u.toList(), u.size))

    @Test
    fun `serial check compares exactly within this package`() = runTest {
        repo.unitPages = { _, _ -> units(unit("other", 99, sn = "sn 1"), unit("mine", 3, sn = "s n1")) }
        val found = verifier.checkSerial(pending(sn = "SN1")) as SerialCheck.SameSerialFound
        assertEquals("mine", found.unit.id)
        assertEquals("SN1", repo.unitQueries.first().first)

        repo.unitPages = { _, _ -> units(unit("other", 99, sn = "SN1"), unit("mine", 3, sn = "SN10")) }
        assertEquals(SerialCheck.NotFound, verifier.checkSerial(pending(sn = "SN1")))

        repo.unitPages = { _, _ -> NetworkResult.Error("x") }
        assertEquals(SerialCheck.QueryFailed, verifier.checkSerial(pending(sn = "SN1")))
    }

    @Test
    fun `load units gives latest three and every id`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3, minute = 1), unit("b", 3, minute = 4), unit("c", 3, minute = 2), unit("d", 3, minute = 3), unit("x", 99)) }
        val view = verifier.loadUnits(pending())!!
        assertEquals(listOf("b", "d", "c"), view.recent.map { it.id })
        assertEquals(setOf("a", "b", "c", "d"), view.knownIds)
        repo.unitPages = { _, _ -> NetworkResult.Error("x") }
        assertNull(verifier.loadUnits(pending()))
    }

    @Test
    fun `resave refuses when a new unit id appeared or the query failed`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3, minute = 1), unit("new", 3, minute = 9)) }
        val r = verifier.resave(pending(), knownIds = setOf("a"), withReturnOrder = true) as ResaveOutcome.NewUnitAppeared
        assertEquals("new", r.unit.id)
        assertEquals(setOf("a", "new"), r.units.knownIds)

        repo.unitPages = { _, _ -> NetworkResult.Error("x") }
        assertEquals(ResaveOutcome.QueryFailed, verifier.resave(pending(), setOf("a"), true))
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `resave with the line classifies the 409s`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3)) }
        val cases = listOf(
            SaveResponse.Created to ResaveOutcome.Saved(true),
            SaveResponse.Rejected(409, "该明细行已被匹配，请刷新后重新选择。") to ResaveOutcome.ProbablySaved(pending()),
            SaveResponse.Rejected(409, "退货单当前为 Received，只有已确认或收货中的退货单可以匹配。") to ResaveOutcome.ProbablySaved(pending()),
            SaveResponse.Rejected(409, "该明细行刚被他人匹配，请刷新后重新选择。") to ResaveOutcome.Failed(SaveFailure.Other("该明细行刚被他人匹配，请刷新后重新选择。")),
            SaveResponse.Rejected(409, "退货单已结单，禁止匹配。") to ResaveOutcome.Neutral(pending(), "退货单已结单，禁止匹配。"),
            SaveResponse.Rejected(409, "This receiving item has been voided; units cannot be added.") to ResaveOutcome.Failed(SaveFailure.PackageGone),
            SaveResponse.Uncertain to ResaveOutcome.StillUncertain(pending()),
            SaveResponse.Rejected(403, "No permission") to ResaveOutcome.StillUncertain(pending()),
            SaveResponse.Rejected(500, "Save failed (500)") to ResaveOutcome.Failed(SaveFailure.ServerError)
        )
        for ((resp, expected) in cases) {
            repo.saveResults += resp
            assertEquals(resp.toString(), expected, verifier.resave(pending(), setOf("a"), withReturnOrder = true))
            assertEquals("rod-1", repo.saveRequests.last().returnOrderDetailId)
        }
    }

    @Test
    fun `resave without the line sends none and 409 is a normal failure`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3)) }
        repo.saveResults += SaveResponse.Rejected(409, "退货单已结单，禁止匹配。")
        assertEquals(ResaveOutcome.Failed(SaveFailure.Other("退货单已结单，禁止匹配。")), verifier.resave(pending(), setOf("a"), withReturnOrder = false))
        assertNull(repo.saveRequests.single().returnOrderDetailId)

        repo.saveResults += SaveResponse.Uncertain
        val still = verifier.resave(pending(), setOf("a"), withReturnOrder = false) as ResaveOutcome.StillUncertain
        assertEquals(false, still.pending.lastRequestHadReturnOrder)
    }
}
