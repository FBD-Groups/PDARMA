package com.pda.app.receivingentry

import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.ui.receivingentry.logic.mergeLabelRecognition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelRecognitionTest {
    private val customers = listOf(ActiveCustomer(7, "UF00106", "Pecron"), ActiveCustomer(8, "UF00088", "Segway"))
    private fun ai(tracking: String?, carrier: String? = null, code: String? = null) =
        ShippingAnalysis(trackingNumber = tracking, carrier = carrier, service = null, raw = null, customerCode = code, customerName = null)

    @Test
    fun `ai tracking wins over barcode and customer needs an id`() {
        val r = mergeLabelRecognition("FWD12345678", ai("1Z999AA10123456784", "ups", "UF00106-RMA"), customers)!!
        assertEquals("1Z999AA10123456784", r.tracking)
        assertEquals("UPS", r.carrier)
        assertEquals(CustomerRef(7, "Pecron"), r.customer)
        assertEquals("AI", r.source)
    }

    @Test
    fun `barcode is used when ai has no tracking`() {
        val r = mergeLabelRecognition("9400136110139348703814", ai(null), customers)!!
        assertEquals("9400136110139348703814", r.tracking)
        assertEquals("Barcode", r.source)
        assertEquals("", r.carrier)
        assertNull(r.customer)
    }

    @Test
    fun `unknown customer code is not a customer`() {
        assertNull(mergeLabelRecognition(null, ai("1Z999AA10123456784", code = "UF09999"), customers)!!.customer)
    }

    @Test
    fun `fedex long ai tracking is shortened and carrier guessed`() {
        val r = mergeLabelRecognition(null, ai("9612345678901234567890123456789012"), customers)!!
        assertEquals("123456789012", r.tracking)
        assertEquals("FedEx", r.carrier)
    }

    @Test
    fun `nothing recognized gives null`() {
        assertNull(mergeLabelRecognition(null, null, customers))
        assertNull(mergeLabelRecognition("FWD12345678", ai("N/A"), customers))
    }
}
