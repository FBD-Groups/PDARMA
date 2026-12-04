package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.ui.receivingentry.logic.AlertDecision
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import com.pda.app.ui.receivingentry.logic.ConfirmedAlert
import com.pda.app.ui.receivingentry.logic.decideAlerts
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertGateTest {
    private val g = ReceivingAlertInfo("G", "通用处置", null, null)
    private val s = ReceivingAlertInfo("S", "SN-B 处置", "SN-B", null)
    private fun ok(a: ReceivingAlertInfo?) = NetworkResult.Success(a)
    private val fail = NetworkResult.Error("timeout")

    @Test
    fun `nothing found proceeds without ack`() {
        assertEquals(AlertDecision.Proceed(null), decideAlerts(ok(null), ok(null), emptySet()))
    }

    @Test
    fun `same alert in both queries is shown once as C`() {
        assertEquals(AlertDecision.Confirm(listOf(AlertPrompt(g, AlertRole.Closes))), decideAlerts(ok(g), ok(g), emptySet()))
    }

    @Test
    fun `different W is shown after C`() {
        assertEquals(
            AlertDecision.Confirm(listOf(AlertPrompt(g, AlertRole.Closes), AlertPrompt(s, AlertRole.Other))),
            decideAlerts(ok(g), ok(s), emptySet())
        )
    }

    @Test
    fun `confirmed with the same role is not shown again and C is acked`() {
        val confirmed = setOf(ConfirmedAlert("G", AlertRole.Closes), ConfirmedAlert("S", AlertRole.Other))
        assertEquals(AlertDecision.Proceed("G"), decideAlerts(ok(g), ok(s), confirmed))
    }

    @Test
    fun `role change shows again`() {
        val confirmed = setOf(ConfirmedAlert("S", AlertRole.Other))
        assertEquals(AlertDecision.Confirm(listOf(AlertPrompt(s, AlertRole.Closes))), decideAlerts(ok(s), ok(s), confirmed))
    }

    @Test
    fun `exact query failure shows W only and acks nothing`() {
        assertEquals(AlertDecision.Confirm(listOf(AlertPrompt(s, AlertRole.Other))), decideAlerts(fail, ok(s), emptySet()))
        assertEquals(AlertDecision.Proceed(null), decideAlerts(fail, ok(s), setOf(ConfirmedAlert("S", AlertRole.Other))))
        assertEquals(AlertDecision.Proceed(null), decideAlerts(fail, fail, emptySet()))
    }
}
