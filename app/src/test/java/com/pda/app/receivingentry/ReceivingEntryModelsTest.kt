package com.pda.app.receivingentry

import com.pda.app.data.ServerTime
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ReceivingAlertDto
import com.pda.app.data.api.model.ReceivingFormResponse
import com.pda.app.data.api.model.ReceivingFormValueDto
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReceivingItemRowDto
import com.pda.app.data.api.model.ReceivingUnitCreateRequest
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.customerRef
import com.pda.app.data.api.model.toAlertInfo
import com.pda.app.data.api.model.toConditionOptions
import com.pda.app.data.api.model.toCustomerUpdate
import com.pda.app.data.api.model.toPackageRow
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ReceivingEntryModelsTest {

    private fun unit() = ReceivingUnitCreateRequest(
        receivingItemId = 5, status = "Received", quantity = 1,
        receivingChannel = "Other", returnType = "Pecron", photoPaths = emptyList()
    )

    @Test
    fun `status and quantity are always encoded`() {
        val body = entryTestJson.encodeToString(MatchAndReceiveRequest(unit()))
        assertTrue(body, body.contains("\"status\":\"Received\""))
        assertTrue(body, body.contains("\"quantity\":1"))
        assertTrue(body, body.contains("\"photoPaths\":[]"))
        assertFalse(body, body.contains("returnOrderDetailId"))
        assertFalse(body, body.contains("serialNumber"))
    }

    @Test
    fun `package row parses new nullable fields`() {
        val dto = entryTestJson.decodeFromString(
            ReceivingItemRowDto.serializer(),
            """{"receivingItemId":9,"trackingNumber":"1Z1","customerId":7,"customerName":"Pecron","rmaNumber":"R1","status":"C","receivedDate":"2026-11-02 08:30:00","extra":1}"""
        )
        val row = dto.toPackageRow()!!
        assertEquals(9, row.receivingItemId)
        assertEquals(7L, row.customerId)
        assertEquals("C", row.status)
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 30), row.receivedDate)
    }

    @Test
    fun `server time accepts space T fraction and Z`() {
        val expected = LocalDateTime.of(2026, 12, 3, 9, 5, 7)
        assertEquals(expected, ServerTime.parse("2026-12-03 09:05:07"))
        assertEquals(expected, ServerTime.parse("2026-12-03T09:05:07"))
        assertEquals(expected.withNano(120_000_000), ServerTime.parse("2026-12-03T09:05:07.12Z"))
        assertNull(ServerTime.parse("garbage"))
        assertNull(ServerTime.parse(null))
    }

    @Test
    fun `customer update copies every field and only swaps customer`() {
        val d = ReceivingItemDetailDto(
            receivingItemId = 1, carrier = "UPS", trackingNumber = "1Z", rmaNumber = "R9", workOrderNumber = "W1",
            palletNumber = "P1", customerId = null, customerName = null, condition = "Good", weight = 2.5, needsReview = true
        )
        val req = d.toCustomerUpdate(CustomerRef(7, "Pecron"))
        assertEquals("UPS", req.carrier); assertEquals("1Z", req.trackingNumber); assertEquals("R9", req.rmaNumber)
        assertEquals("W1", req.workOrderNumber); assertEquals("P1", req.palletNumber); assertEquals("Good", req.condition)
        assertEquals(2.5, req.weight!!, 0.0); assertEquals(true, req.needsReview)
        assertEquals(7L, req.customerId); assertEquals("Pecron", req.customerName)
        assertNull(d.customerRef())
        val body = entryTestJson.encodeToString(req.copy(rmaNumber = null))
        assertTrue("full overwrite must send explicit nulls: $body", body.contains("\"rmaNumber\":null"))
    }

    @Test
    fun `condition options keep only the condition type and hide names over 32 chars`() {
        val form = ReceivingFormResponse(
            conditionTypeCode = "COND",
            values = listOf(
                ReceivingFormValueDto(typeCode = "COND", name = "Good", nameZh = "良好"),
                ReceivingFormValueDto(typeCode = "PKG", name = "Sealed"),
                ReceivingFormValueDto(typeCode = "COND", name = "x".repeat(33)),
                ReceivingFormValueDto(typeCode = "COND", name = "Damaged", nameZh = null)
            )
        )
        val options = form.toConditionOptions()
        assertEquals(listOf("Good", "Damaged"), options.map { it.name })
        assertEquals("良好", options[0].label(chinese = true))
        assertEquals("Good", options[0].label(chinese = false))
        assertEquals("Damaged", options[1].label(chinese = true))
        assertTrue(ReceivingFormResponse(conditionTypeCode = null).toConditionOptions().isEmpty())
    }

    @Test
    fun `alert needs id and instruction`() {
        assertNull(ReceivingAlertDto(id = "", instruction = "x").toAlertInfo())
        assertNull(ReceivingAlertDto(id = "a", instruction = " ").toAlertInfo())
        val info = ReceivingAlertDto(id = "a", instruction = "hold", serialNumber = "S1", rmaNumber = "").toAlertInfo()!!
        assertEquals("S1", info.serialNumber)
    }
}
