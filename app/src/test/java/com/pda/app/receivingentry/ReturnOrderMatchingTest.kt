package com.pda.app.receivingentry

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.ui.receivingentry.logic.agreedCandidateCustomer
import com.pda.app.ui.receivingentry.logic.candidatesForFixedCustomer
import com.pda.app.ui.receivingentry.logic.findAutoMatchLine
import com.pda.app.ui.receivingentry.logic.lineLabel
import com.pda.app.ui.receivingentry.logic.markLineUsed
import com.pda.app.ui.receivingentry.logic.unmatchedLineCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReturnOrderMatchingTest {

    private fun line(id: String, sku: String? = null, sn: String? = null, status: String = "Unmatched") =
        ReturnOrderLine(id, sku, sn, status, null)

    private fun order(vararg lines: ReturnOrderLine, customerId: Long? = 7, name: String? = "Pecron") =
        ReturnOrderCandidate("ro", "RO-1", customerId, name, lines.toList())

    @Test
    fun `serial line wins even after a sku line`() {
        val c = listOf(order(line("a", sku = "A1"), line("b", sn = "sn 001")))
        assertEquals("b", findAutoMatchLine(c, sn = "SN001", sku = "A1")?.detailId)
    }

    @Test
    fun `exact sku beats an earlier UNKNOWN wildcard`() {
        val c = listOf(order(line("w", sku = "unknown"), line("e", sku = " a1 ")))
        assertEquals("e", findAutoMatchLine(c, sn = null, sku = "A1")?.detailId)
        assertEquals("w", findAutoMatchLine(c, sn = null, sku = "B2")?.detailId)
    }

    @Test
    fun `unit without sku never takes sku or wildcard lines`() {
        val c = listOf(order(line("w", sku = "UNKNOWN"), line("e", sku = "A1")))
        assertNull(findAutoMatchLine(c, sn = "X1", sku = null))
    }

    @Test
    fun `serial line with a different serial is skipped, matched lines ignored`() {
        val c = listOf(order(line("s", sn = "OTHER"), line("m", sku = "A1", status = "Matched")))
        assertNull(findAutoMatchLine(c, sn = "SN1", sku = "A1"))
    }

    @Test
    fun `marking a line used moves the next unit to the next wildcard`() {
        var c = listOf(order(line("w1", sku = "UNKNOWN"), line("w2", sku = "UNKNOWN")))
        assertEquals(2, unmatchedLineCount(c))
        c = markLineUsed(c, "w1")
        assertEquals("w2", findAutoMatchLine(c, sn = null, sku = "A1")?.detailId)
        assertEquals(1, unmatchedLineCount(c))
    }

    @Test
    fun `agreed customer needs same name and an id`() {
        assertEquals(CustomerRef(7, "Pecron"), agreedCandidateCustomer(listOf(order(), order(name = "pecron"))))
        assertNull(agreedCandidateCustomer(listOf(order(), order(customerId = 8, name = "Segway"))))
        assertNull(agreedCandidateCustomer(listOf(order(customerId = null))))
        assertNull(agreedCandidateCustomer(emptyList()))
    }

    @Test
    fun `line label gives order number and 1-based line index`() {
        val c = listOf(order(line("a"), line("b")))
        assertEquals("RO-1" to 2, lineLabel(c, "b"))
        assertNull(lineLabel(c, "zz"))
    }

    @Test
    fun `fixed customer keeps only its own and customerless return orders`() {
        val mine = order(line("a"), customerId = 8, name = "Segway")
        val none = order(line("b"), customerId = null, name = null)
        val other = order(line("c"), customerId = 7, name = "Pecron")
        val all = listOf(mine, none, other)
        assertEquals(listOf(mine, none), candidatesForFixedCustomer(all, CustomerRef(8, "Segway")))
        assertEquals(all, candidatesForFixedCustomer(all, null))
    }
}
