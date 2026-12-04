package com.pda.app

import com.pda.app.data.api.model.ReceivedBatch
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.ui.receivereport.DayKind
import com.pda.app.ui.receivereport.buildProductReport
import com.pda.app.ui.receivereport.buildReceiveReport
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ReceiveReportTest {

    private val today = LocalDate.of(2026, 6, 17)

    private fun batch(no: String, dt: LocalDateTime, count: Int = 1) =
        ReceivedBatch(receivingBatchId = no.hashCode(), batchNumber = no, receivedAt = dt, itemCount = count)

    @Test
    fun `groups by day descending with Today, Yesterday, Older kinds`() {
        val batches = listOf(
            batch("A", LocalDateTime.of(2026, 6, 17, 9, 0)),
            batch("B", LocalDateTime.of(2026, 6, 16, 14, 0)),
            batch("C", LocalDateTime.of(2026, 6, 15, 8, 0))
        )
        val days = buildReceiveReport(batches, today)
        assertEquals(listOf(DayKind.Today, DayKind.Yesterday, DayKind.Older), days.map { it.kind })
        assertEquals(
            listOf(LocalDate.of(2026, 6, 17), LocalDate.of(2026, 6, 16), LocalDate.of(2026, 6, 15)),
            days.map { it.date }
        )
    }

    @Test
    fun `within a day batches are sorted by time descending`() {
        val batches = listOf(
            batch("early", LocalDateTime.of(2026, 6, 17, 8, 0)),
            batch("late", LocalDateTime.of(2026, 6, 17, 17, 0))
        )
        val days = buildReceiveReport(batches, today)
        assertEquals(1, days.size)
        assertEquals(listOf("late", "early"), days[0].batches.map { it.batchNumber })
    }

    @Test
    fun `excludes batches older than three days`() {
        val batches = listOf(
            batch("in", LocalDateTime.of(2026, 6, 15, 9, 0)),   // today-2, included
            batch("out", LocalDateTime.of(2026, 6, 14, 9, 0))   // today-3, excluded
        )
        val days = buildReceiveReport(batches, today)
        assertEquals(listOf("in"), days.flatMap { it.batches }.map { it.batchNumber })
    }

    @Test
    fun `excludes future dates`() {
        val batches = listOf(batch("future", LocalDateTime.of(2026, 6, 18, 9, 0)))
        assertEquals(0, buildReceiveReport(batches, today).size)
    }

    @Test
    fun `empty input yields empty report`() {
        assertEquals(0, buildReceiveReport(emptyList(), today).size)
    }

    private fun entry(sn: String, dt: LocalDateTime?) =
        RecentEntry(at = dt, sku = "SKU-$sn", serialNumber = sn, customer = "Pecron", trackingNumber = "1Z$sn")

    @Test
    fun `product entries group by day descending with newest first inside a day`() {
        val entries = listOf(
            entry("A", LocalDateTime.of(2026, 6, 17, 8, 0)),
            entry("B", LocalDateTime.of(2026, 6, 15, 9, 0)),
            entry("C", LocalDateTime.of(2026, 6, 17, 16, 30)),
            entry("D", LocalDateTime.of(2026, 6, 16, 11, 0))
        )
        val days = buildProductReport(entries, today)
        assertEquals(listOf(DayKind.Today, DayKind.Yesterday, DayKind.Older), days.map { it.kind })
        assertEquals(listOf("C", "A"), days[0].entries.map { it.serialNumber })
        assertEquals(listOf(2, 1, 1), days.map { it.entries.size })
        assertEquals("1ZC", days[0].entries[0].trackingNumber)
    }

    @Test
    fun `product entries outside the window or without a time are dropped`() {
        val entries = listOf(
            entry("in", LocalDateTime.of(2026, 6, 15, 0, 0)),     // today-2, included
            entry("old", LocalDateTime.of(2026, 6, 14, 23, 59)),  // today-3, excluded
            entry("future", LocalDateTime.of(2026, 6, 18, 0, 1)),
            entry("noTime", null)
        )
        val days = buildProductReport(entries, today)
        assertEquals(listOf("in"), days.flatMap { it.entries }.map { it.serialNumber })
    }

    @Test
    fun `no product entries yields empty report`() {
        assertEquals(0, buildProductReport(emptyList(), today).size)
    }
}
