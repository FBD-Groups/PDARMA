package com.pda.app.receivingentry

import com.pda.app.ui.i18n.ChineseStrings
import com.pda.app.ui.i18n.EnglishStrings
import com.pda.app.ui.i18n.SpanishStrings
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.hhmm
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class EntryTextsTest {
    private val messages = listOf(
        EntryMessage.Saved, EntryMessage.SavedReturnOrderMissing, EntryMessage.CustomerConflict("Pecron"),
        EntryMessage.CustomerChangeBlocked, EntryMessage.ErrNoCustomer, EntryMessage.ErrProductNotFound,
        EntryMessage.ErrProductAmbiguous, EntryMessage.ErrNoCode, EntryMessage.ErrAccessories,
        EntryMessage.PackageGoneSwitched, EntryMessage.PackageGoneRelocateFailed, EntryMessage.ErrServer,
        EntryMessage.ErrNetwork, EntryMessage.ErrNoPermission, EntryMessage.NotSavedRetry,
        EntryMessage.DuplicateSerial("SN1"), EntryMessage.FixedCustomerLocked, EntryMessage.FixedCheckFailed,
        EntryMessage.FixedCustomerChangeBlocked, EntryMessage.RotateFailed, EntryMessage.Text("raw")
    )

    @Test
    fun `every message and blocker has text in every language`() {
        listOf(ChineseStrings, EnglishStrings, SpanishStrings).forEach { s ->
            messages.forEach { assertTrue("$s $it", it.text(s).isNotBlank()) }
            SaveBlocker.entries.forEach { assertTrue("$s $it", it.text(s).isNotBlank()) }
        }
        assertTrue(EntryMessage.CustomerConflict("Pecron").text(ChineseStrings).contains("Pecron"))
        assertTrue(EntryMessage.DuplicateSerial("SN1").text(EnglishStrings).contains("SN1"))
        assertEquals("raw", EntryMessage.Text("raw").text(SpanishStrings))
    }

    @Test
    fun `fixed customer blockers never ask the operator to pick a customer`() {
        val s = ChineseStrings
        assertEquals(s.rcv_fixedWaitingPackage, SaveBlocker.MissingCustomer.text(s, fixedCustomer = true))
        assertEquals(s.rcv_blockProduct, SaveBlocker.MissingProduct.text(s, fixedCustomer = true))
        assertEquals(s.rcv_blockCustomerProduct, SaveBlocker.MissingProduct.text(s))
    }

    @Test
    fun `time format falls back when unknown`() {
        assertEquals("09:05", LocalDateTime.of(2026, 12, 3, 9, 5).hhmm())
        assertEquals("--:--", null.hhmm())
    }
}
