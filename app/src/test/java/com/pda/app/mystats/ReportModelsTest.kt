package com.pda.app.mystats

import com.pda.app.data.api.model.DailyThroughputDto
import com.pda.app.data.api.model.TrendBucket
import com.pda.app.data.api.model.WorkDetailPageDto
import com.pda.app.data.api.model.toRecentEntry
import com.pda.app.data.api.model.toRecentEntryPage
import com.pda.app.data.api.model.toThroughput
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class ReportModelsTest {

    @Test
    fun `throughput keeps only receiving and dock counts`() {
        val t = statsTestJson.decodeFromString<DailyThroughputDto>(THROUGHPUT_JSON).toThroughput()
        assertEquals(31, t.receiving)
        assertEquals(4, t.dock)
        assertEquals(
            listOf(
                TrendBucket(LocalDateTime.of(2026, 12, 3, 8, 0), 0),
                TrendBucket(LocalDateTime.of(2026, 12, 3, 9, 0), 12)
            ),
            t.trend
        )
    }

    @Test
    fun `customer rows read the receiving count and tolerate missing keys`() {
        val c = statsTestJson.decodeFromString<DailyThroughputDto>(THROUGHPUT_JSON).toThroughput().customers
        assertEquals(2, c.size)
        assertEquals("Pecron", c[0].name)
        assertEquals("UF00106", c[0].code)
        assertEquals(5, c[0].receiving)
        assertNull(c[1].name)
        assertEquals(0, c[1].receiving)
    }

    @Test
    fun `trend buckets with an unparsable time are skipped`() {
        val json = """{"trend":[{"bucket":"not-a-time","counts":{"Receiving":5}},{"bucket":"2026-12-03T09:00:00","counts":{"Receiving":2}}]}"""
        val t = statsTestJson.decodeFromString<DailyThroughputDto>(json).toThroughput()
        assertEquals(listOf(TrendBucket(LocalDateTime.of(2026, 12, 3, 9, 0), 2)), t.trend)
    }

    @Test
    fun `missing summary stage counts as zero`() {
        val t = statsTestJson.decodeFromString<DailyThroughputDto>("""{"summary":[],"trend":[],"customers":[]}""").toThroughput()
        assertEquals(0, t.receiving)
        assertEquals(0, t.dock)
    }

    @Test
    fun `detail rows map to recent entries and blank becomes null`() {
        val items = statsTestJson.decodeFromString<WorkDetailPageDto>(DETAILS_JSON).items.map { it.toRecentEntry() }
        assertEquals(LocalDateTime.of(2026, 12, 3, 10, 42, 13, 517_000_000), items[0].at)
        assertEquals("E1500-US", items[0].sku)
        assertEquals("SN123", items[0].serialNumber)
        assertEquals("Pecron", items[0].customer)
        assertNull(items[1].serialNumber)
        assertNull(items[1].sku)
        assertNull(items[1].customer)
    }

    @Test
    fun `detail rows keep the tracking number and the page keeps the total`() {
        val page = statsTestJson.decodeFromString<WorkDetailPageDto>(DETAILS_JSON).toRecentEntryPage()
        assertEquals(40, page.total)
        assertEquals(2, page.items.size)
        assertEquals("1Z999AA10123456784", page.items[0].trackingNumber)
        assertNull(page.items[1].trackingNumber)
    }
}
