package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import com.pda.app.ui.receivingentry.logic.ConfirmedAlert
import com.pda.app.ui.receivingentry.logic.SaveCoordinator
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SaveStep
import com.pda.app.ui.receivingentry.logic.UnitDraft
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveCoordinatorTest {
    private val repo = FakeEntryRepo()
    private val coordinator = SaveCoordinator(9, repo, retryDelayMs = 3_000)
    private val pecron = CustomerRef(7, "Pecron")

    private fun draft(customer: CustomerRef? = pecron, changed: Boolean = false, ro: String? = "rod-1", sn: String? = "SN1") = UnitDraft(
        receivingItemId = 3, tracking = "1Z-OLD", customer = customer, customerChangedByOperator = changed,
        serial = sn, upc = "012345678905", ean = null, productId = 11, productSku = "A1", condition = null,
        photoUrls = listOf("/api/receiving-photos/a.jpg"), accessoryChecks = null, returnOrderDetailId = ro
    )

    private fun pkg(customer: CustomerRef? = pecron, tracking: String = "1Z", rma: String? = "R1") =
        NetworkResult.Success(ReceivingItemDetailDto(3, carrier = "UPS", trackingNumber = tracking, rmaNumber = rma, customerId = customer?.id, customerName = customer?.name))

    @Test
    fun `db without customer gets a full PUT then re-read and saves with db tracking`() = runTest {
        repo.packageDetails += pkg(customer = null)
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Created
        val step = coordinator.save(draft(), emptySet(), savedOnPackageThisSession = false)
        assertEquals(SaveStep.Saved(returnOrderAttached = true, ackAlertId = null), step)
        assertEquals(listOf(pecron), repo.customerUpdates)
        val unit = repo.saveRequests.single().unit
        assertEquals("Pecron", unit.returnType)
        assertEquals("UPS", unit.receivingChannel)
        assertTrue(repo.alertQueries.all { it.first == "1Z" })
    }

    @Test
    fun `db with another customer and no operator change stops with conflict`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerConflict(CustomerRef(8, "Segway")), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `operator change is blocked when this session already saved on the package`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerChangeBlocked(CustomerRef(8, "Segway")), coordinator.save(draft(changed = true), emptySet(), savedOnPackageThisSession = true))
        assertTrue(repo.unitQueries.isEmpty())
    }

    @Test
    fun `operator change rechecks units before PUT`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        repo.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u", 3)), 1)) }
        assertEquals(SaveStep.CustomerChangeBlocked(CustomerRef(8, "Segway")), coordinator.save(draft(changed = true), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())

        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        repo.packageDetails += pkg()
        repo.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        repo.saveResults += SaveResponse.Created
        assertTrue(coordinator.save(draft(changed = true), emptySet(), false) is SaveStep.Saved)
        assertEquals(listOf(pecron), repo.customerUpdates)
    }

    @Test
    fun `someone else wins the PUT race`() = runTest {
        repo.packageDetails += pkg(customer = null)
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerConflict(CustomerRef(8, "Segway")), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `alert queries use db rma, placeholders only on the exact one`() = runTest {
        repo.packageDetails += pkg(rma = null)
        repo.saveResults += SaveResponse.Created
        coordinator.save(draft(sn = null), emptySet(), false)
        assertTrue(repo.alertQueries.contains(Triple("1Z", ALERT_NONE_PLACEHOLDER, ALERT_NONE_PLACEHOLDER)))
        assertTrue(repo.alertQueries.contains(Triple("1Z", null, null)))
    }

    @Test
    fun `alert must be confirmed, then save acks C`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold", null, null)
        repo.alertFor = { _, _ -> NetworkResult.Success(c) }
        repo.packageDetails += pkg()
        assertEquals(SaveStep.ConfirmAlerts(listOf(AlertPrompt(c, AlertRole.Closes))), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.saveRequests.isEmpty())

        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(true, "C1"), coordinator.save(draft(), setOf(ConfirmedAlert("C1", AlertRole.Closes)), false))
    }

    @Test
    fun `400 or 409 with return order retries once without it`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(409, "该收货件刚被他人匹配，请刷新后重新选择。")
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(returnOrderAttached = false, ackAlertId = null), coordinator.save(draft(), emptySet(), false))
        assertEquals("rod-1", repo.saveRequests[0].returnOrderDetailId)
        assertNull(repo.saveRequests[1].returnOrderDetailId)
    }

    @Test
    fun `retry without return order that still fails is classified`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。")
        repo.saveResults += SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。")
        assertEquals(SaveStep.Failed(SaveFailure.DuplicateSerial("SN SN1 已在本包裹录入,请去编辑该单元。")), coordinator.save(draft(), emptySet(), false))
        assertEquals(2, repo.saveRequests.size)
    }

    @Test
    fun `no return order means no retry, 500 maps to ServerError`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(500, "Save failed (500)")
        assertEquals(SaveStep.Failed(SaveFailure.ServerError), coordinator.save(draft(ro = null), emptySet(), false))
        assertEquals(1, repo.saveRequests.size)
    }

    @Test
    fun `no return order means a 409 is not retried`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(409, "退货单已结单，禁止匹配。")
        assertEquals(SaveStep.Failed(SaveFailure.Other("退货单已结单，禁止匹配。")), coordinator.save(draft(ro = null), emptySet(), false))
        assertEquals(1, repo.saveRequests.size)
    }

    @Test
    fun `package load failure is an error`() = runTest {
        repo.packageDetails += NetworkResult.Error("offline")
        assertEquals(SaveStep.Error("offline", null), coordinator.save(draft(), emptySet(), false))
        repo.packageDetails += NetworkResult.Error("No permission", 403)
        assertEquals(SaveStep.Error("No permission", 403), coordinator.save(draft(), emptySet(), false))
    }

    @Test
    fun `voided package fails as gone before any write-back`() = runTest {
        repo.packageDetails += NetworkResult.Success(ReceivingItemDetailDto(3, trackingNumber = "1Z", status = "V"))
        assertEquals(SaveStep.Failed(SaveFailure.PackageGone), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())
        assertTrue(repo.alertQueries.isEmpty())
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `deleted package 404 fails as gone`() = runTest {
        repo.packageDetails += NetworkResult.Error("Failed to load package (404)", 404)
        assertEquals(SaveStep.Failed(SaveFailure.PackageGone), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `draft without customer uses the db customer, neither side is missing customer`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerConflict(CustomerRef(8, "Segway")), coordinator.save(draft(customer = null), emptySet(), false))

        repo.packageDetails += pkg(customer = null)
        assertEquals(SaveStep.Failed(SaveFailure.NoCustomer), coordinator.save(draft(customer = null), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())
        assertTrue(repo.saveRequests.isEmpty())
    }
}
