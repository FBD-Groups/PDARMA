package com.pda.app.receivingentry

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.FixedCustomerCheck
import com.pda.app.ui.receivingentry.logic.checkFixedCustomer
import com.pda.app.ui.receivingentry.logic.WriteBackDecision
import com.pda.app.ui.receivingentry.logic.decideWriteBack
import com.pda.app.ui.receivingentry.logic.isOldPackage
import com.pda.app.ui.receivingentry.logic.pickPackage
import com.pda.app.ui.receivingentry.logic.resolveInitialCustomer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PackageRulesTest {
    private val t0 = LocalDateTime.of(2026, 12, 3, 10, 0)
    private fun row(id: Int, status: String, daysAgo: Long) =
        PackageRow(id, "1Z", null, null, null, null, status, t0.minusDays(daysAgo))

    @Test
    fun `voided packages are dropped and the newest of O or C wins`() {
        assertEquals(2, pickPackage(listOf(row(1, "O", 5), row(2, "C", 1), row(3, "V", 0)))?.receivingItemId)
        assertEquals(1, pickPackage(listOf(row(1, "O", 40), row(3, "v", 0)))?.receivingItemId)
        assertNull(pickPackage(listOf(row(3, "V", 0))))
        assertNull(pickPackage(emptyList()))
    }

    @Test
    fun `packages older than 30 days are flagged`() {
        assertTrue(isOldPackage(t0.minusDays(31), t0))
        assertFalse(isOldPackage(t0.minusDays(30), t0))
        assertFalse(isOldPackage(null, t0))
    }

    @Test
    fun `customer priority is package then label then return order`() {
        val pkg = CustomerRef(1, "P"); val label = CustomerRef(2, "L"); val ro = CustomerRef(3, "R")
        assertEquals(CustomerSource.Package, resolveInitialCustomer(pkg, label, ro)?.source)
        assertEquals(label, resolveInitialCustomer(null, label, ro)?.customer)
        assertEquals(CustomerSource.ReturnOrder, resolveInitialCustomer(null, null, ro)?.source)
        assertNull(resolveInitialCustomer(null, null, null))
    }

    @Test
    fun `write back decision`() {
        val a = CustomerRef(1, "A"); val b = CustomerRef(2, "B")
        assertEquals(WriteBackDecision.Write, decideWriteBack(db = null, local = a, operatorChanged = false))
        assertEquals(WriteBackDecision.Keep, decideWriteBack(db = a, local = a, operatorChanged = true))
        assertEquals(WriteBackDecision.UseDb(a), decideWriteBack(db = a, local = b, operatorChanged = false))
        assertEquals(WriteBackDecision.Write, decideWriteBack(db = a, local = b, operatorChanged = true))
        assertEquals(WriteBackDecision.UseDb(a), decideWriteBack(db = a, local = null, operatorChanged = false))
        assertEquals(WriteBackDecision.Missing, decideWriteBack(db = null, local = null, operatorChanged = false))
    }

    @Test
    fun `fixed customer is used when the package has none or the same one, otherwise mismatch`() {
        val fixed = CustomerRef(8, "Segway")
        val use = FixedCustomerCheck.Use(ChosenCustomer(fixed, CustomerSource.Fixed))
        assertEquals(use, checkFixedCustomer(pkg = null, fixed = fixed))
        assertEquals(use, checkFixedCustomer(pkg = CustomerRef(8, "SEGWAY Inc"), fixed = fixed))
        assertEquals(FixedCustomerCheck.Mismatch(CustomerRef(7, "Pecron")), checkFixedCustomer(pkg = CustomerRef(7, "Pecron"), fixed = fixed))
    }
}
