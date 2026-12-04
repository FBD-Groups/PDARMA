package com.pda.app.receivingentry

import com.pda.app.data.api.model.ConditionOption
import com.pda.app.ui.receivingentry.logic.preselectCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConditionPreselectTest {
    private val options = listOf(ConditionOption("New", "全新"), ConditionOption("Warning", "轻微"), ConditionOption("Damaged", "损坏"))

    @Test
    fun `maps ai verdict to an existing option name`() {
        assertEquals("Damaged", preselectCondition("Damage", options))
        assertEquals("Warning", preselectCondition(" fair ", options))
        assertEquals("New", preselectCondition("NEW", options))
    }

    @Test
    fun `no mapping or no matching option gives null`() {
        assertNull(preselectCondition("Good", options))
        assertNull(preselectCondition("Excellent", options))
        assertNull(preselectCondition(null, options))
    }
}
