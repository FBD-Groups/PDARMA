package com.pda.app.receivingentry

import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryCheckInput
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.ui.receivingentry.logic.DraftCheck
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.UnitDraft
import com.pda.app.ui.receivingentry.logic.accessoryChecks
import com.pda.app.ui.receivingentry.logic.buildUnitRequest
import com.pda.app.ui.receivingentry.logic.codesAfterProductPick
import com.pda.app.ui.receivingentry.logic.saveBlockers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftRulesTest {

    private fun draft() = UnitDraft(
        receivingItemId = 5, tracking = "1Z", customer = CustomerRef(7, "Pecron"), customerChangedByOperator = false,
        serial = " SN1 ", upc = "012345678905", ean = null, productId = 11, productSku = "A1",
        condition = "Damaged", photoUrls = listOf("/api/receiving-photos/a.jpg"),
        accessoryChecks = emptyList(), returnOrderDetailId = "rod-1"
    )

    @Test
    fun `request uses product sku, customer as returnType, carrier fallback Other`() {
        val req = buildUnitRequest(draft(), customerName = "Pecron", carrier = " ", withReturnOrder = true)
        assertEquals("Received", req.unit.status)
        assertEquals(1, req.unit.quantity)
        assertEquals("Other", req.unit.receivingChannel)
        assertEquals("Pecron", req.unit.returnType)
        assertEquals("SN1", req.unit.serialNumber)
        assertEquals("A1", req.unit.sku)
        assertEquals(11L, req.unit.productId)
        assertNull(req.unit.accessoryChecks)
        assertEquals("rod-1", req.returnOrderDetailId)
        assertEquals("UPS", buildUnitRequest(draft(), "Pecron", "UPS", withReturnOrder = false).unit.receivingChannel)
        assertNull(buildUnitRequest(draft(), "Pecron", "UPS", withReturnOrder = false).returnOrderDetailId)
    }

    @Test
    fun `picked product without any code still sends sku and productId`() {
        val req = buildUnitRequest(draft().copy(serial = null, upc = null, ean = null), "Pecron", "UPS", withReturnOrder = false).unit
        assertNull(req.serialNumber)
        assertNull(req.upc)
        assertNull(req.ean)
        assertEquals("A1", req.sku)
        assertEquals(11L, req.productId)
    }

    @Test
    fun `manual pick keeps codes only when the product is among barcode matches`() {
        val matches = listOf(ProductCandidate(11, "A1", "a"), ProductCandidate(12, "A2", "b"))
        assertEquals("U" to "E", codesAfterProductPick(12, matches, "U", "E"))
        assertEquals(null to null, codesAfterProductPick(99, matches, "U", "E"))
        assertEquals(null to null, codesAfterProductPick(11, emptyList(), "U", null))
    }

    @Test
    fun `accessory checks only when confirmation is required`() {
        val req = AccessoryRequirement(true, listOf(Accessory("a1", "Cable"), Accessory("a2", "Manual")))
        assertEquals(listOf(AccessoryCheckInput("a1", true), AccessoryCheckInput("a2", false)), accessoryChecks(req, mapOf("a1" to true, "a2" to false)))
        assertNull(accessoryChecks(AccessoryRequirement(false, emptyList()), emptyMap()))
        assertNull(accessoryChecks(null, emptyMap()))
    }

    @Test
    fun `save blockers`() {
        val ok = DraftCheck(
            hasPackage = true, hasPhotos = true, customerId = 7, productId = 11,
            accessoryIds = listOf("a1"), accessoryAnswers = mapOf("a1" to true),
            accessoriesRequired = true, photoUploadFailed = false
        )
        assertTrue(saveBlockers(ok).isEmpty())
        assertEquals(listOf(SaveBlocker.NoPackage), saveBlockers(ok.copy(hasPackage = false)))
        assertEquals(listOf(SaveBlocker.MissingCustomer, SaveBlocker.MissingProduct), saveBlockers(ok.copy(customerId = null, productId = null)))
        assertEquals(listOf(SaveBlocker.MissingProduct), saveBlockers(ok.copy(productId = null)))
        assertEquals(listOf(SaveBlocker.NoPhotos), saveBlockers(ok.copy(hasPhotos = false)))
        assertEquals(listOf(SaveBlocker.AccessoriesIncomplete), saveBlockers(ok.copy(accessoryAnswers = emptyMap())))
        assertTrue(saveBlockers(ok.copy(accessoryAnswers = emptyMap(), accessoriesRequired = false)).isEmpty())
        assertEquals(listOf(SaveBlocker.PhotoUploadFailed), saveBlockers(ok.copy(photoUploadFailed = true)))
    }
}
