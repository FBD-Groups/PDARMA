package com.pda.app.mystats

import com.pda.app.data.api.model.CustomerCount
import com.pda.app.data.api.model.TrendBucket
import com.pda.app.ui.mystats.Bar
import com.pda.app.ui.mystats.CustomerShare
import com.pda.app.ui.mystats.DateWindow
import com.pda.app.ui.mystats.StatsRange
import com.pda.app.ui.mystats.activeHours
import com.pda.app.ui.mystats.axisLabelStep
import com.pda.app.ui.mystats.barIndexAt
import com.pda.app.ui.mystats.actorKey
import com.pda.app.ui.mystats.chartBars
import com.pda.app.ui.mystats.customerCount
import com.pda.app.ui.mystats.customerShares
import com.pda.app.ui.mystats.dailyFromHourly
import com.pda.app.ui.mystats.dateWindow
import com.pda.app.ui.mystats.formatPerHour
import com.pda.app.ui.mystats.formatWindow
import com.pda.app.ui.mystats.hourlySegments
import com.pda.app.ui.mystats.itemsPerHour
import com.pda.app.ui.mystats.recentTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class MyStatsMathTest {
    private val thu = LocalDate.of(2026, 12, 3)   // 星期四
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)
    private fun cust(name: String?, receiving: Int, code: String? = null) = CustomerCount(null, name, code, receiving)

    @Test
    fun `date windows follow the spec`() {
        assertEquals(DateWindow(thu, thu), dateWindow(StatsRange.Today, thu))
        assertEquals(DateWindow(d(11, 30), thu), dateWindow(StatsRange.Week, thu))
        assertEquals(DateWindow(d(11, 30), d(11, 30)), dateWindow(StatsRange.Week, d(11, 30)))   // 周一
        assertEquals(DateWindow(d(11, 30), d(12, 6)), dateWindow(StatsRange.Week, d(12, 6)))     // 周日
        assertEquals(DateWindow(d(12, 1), thu), dateWindow(StatsRange.Month, thu))
        assertEquals(DateWindow(d(12, 1), d(12, 1)), dateWindow(StatsRange.Month, d(12, 1)))
    }

    @Test
    fun `hourly requests are cut into segments of at most 7 days`() {
        assertEquals(listOf(DateWindow(d(11, 30), thu)), hourlySegments(DateWindow(d(11, 30), thu)))
        assertEquals(listOf(DateWindow(d(12, 1), d(12, 7))), hourlySegments(DateWindow(d(12, 1), d(12, 7))))
        assertEquals(
            listOf(
                DateWindow(d(12, 1), d(12, 7)), DateWindow(d(12, 8), d(12, 14)), DateWindow(d(12, 15), d(12, 21)),
                DateWindow(d(12, 22), d(12, 28)), DateWindow(d(12, 29), d(12, 31))
            ),
            hourlySegments(DateWindow(d(12, 1), d(12, 31)))
        )
    }

    @Test
    fun `actor key is U colon lower-case user id`() {
        assertEquals("U:3f2a9c1e-aaaa-bbbb-cccc-0123456789ab", actorKey(" 3F2A9C1E-AAAA-BBBB-CCCC-0123456789AB "))
    }

    @Test
    fun `items per hour divides by hours that had receiving`() {
        val hourly = listOf(
            TrendBucket(thu.atTime(8, 0), 0), TrendBucket(thu.atTime(9, 0), 12), TrendBucket(thu.atTime(10, 0), 18)
        )
        assertEquals(2, activeHours(hourly))
        assertEquals(15.0, itemsPerHour(30, 2)!!, 0.0001)
        assertNull(itemsPerHour(0, 0))
        assertEquals("15.0", formatPerHour(15.0))
        assertEquals("7.3", formatPerHour(22.0 / 3))
        assertEquals("—", formatPerHour(null))
    }

    @Test
    fun `customer count ignores customers without receiving`() {
        assertEquals(2, customerCount(listOf(cust("A", 3), cust("B", 0), cust(null, 1))))
    }

    @Test
    fun `customers are re-sorted by receiving and folded after top 3`() {
        // 后端按全部环节总数排：A 总数大但收货少
        val rows = listOf(cust("A", 2), cust("B", 9), cust(null, 0), cust("C", 5), cust(null, 4, code = "UF9"), cust("E", 1))
        assertEquals(
            listOf(CustomerShare("B", 9), CustomerShare("C", 5), CustomerShare("UF9", 4), CustomerShare(null, 3, isOther = true)),
            customerShares(rows)
        )
        assertEquals(listOf(CustomerShare("B", 9), CustomerShare(null, 1)), customerShares(listOf(cust("B", 9), cust(null, 1))))
    }

    @Test
    fun `today bars cover 8 to 17 and stretch to active hours`() {
        val quiet = chartBars(StatsRange.Today, listOf(TrendBucket(thu.atTime(9, 0), 12)))
        assertEquals((8..17).map { "$it:00" }, quiet.map { it.label })
        assertEquals(Bar("9:00", 12), quiet[1])

        val long = chartBars(StatsRange.Today, (0..23).map { TrendBucket(thu.atTime(it, 0), if (it == 6 || it == 20) 1 else 0) })
        assertEquals("6:00", long.first().label)
        assertEquals("20:00", long.last().label)
        assertEquals(15, long.size)
    }

    @Test
    fun `week bars use month slash day and month bars use day of month`() {
        val days = listOf(TrendBucket(d(11, 30).atStartOfDay(), 3), TrendBucket(d(12, 1).atStartOfDay(), 0))
        assertEquals(listOf(Bar("11/30", 3), Bar("12/1", 0)), chartBars(StatsRange.Week, days))
        assertEquals(listOf(Bar("30", 3), Bar("1", 0)), chartBars(StatsRange.Month, days))
    }

    @Test
    fun `recent time shows date outside today`() {
        val at = LocalDateTime.of(2026, 12, 3, 9, 5)
        assertEquals("09:05", recentTime(at, StatsRange.Today))
        assertEquals("12/3 09:05", recentTime(at, StatsRange.Week))
        assertEquals("--:--", recentTime(null, StatsRange.Today))
    }

    @Test
    fun `hourly trend folds into one bucket per day of the window`() {
        val hourly = listOf(
            TrendBucket(d(12, 1).atTime(9, 0), 5),
            TrendBucket(d(12, 1).atTime(14, 0), 3),
            TrendBucket(thu.atTime(8, 0), 2)
        )
        assertEquals(
            listOf(
                TrendBucket(d(11, 30).atStartOfDay(), 0),
                TrendBucket(d(12, 1).atStartOfDay(), 8),
                TrendBucket(d(12, 2).atStartOfDay(), 0),
                TrendBucket(thu.atStartOfDay(), 2)
            ),
            dailyFromHourly(hourly, DateWindow(d(11, 30), thu))
        )
    }

    @Test
    fun `window label is one day or a dash range`() {
        assertEquals("12/3", formatWindow(DateWindow(thu, thu)))
        assertEquals("12/1–12/3", formatWindow(DateWindow(d(12, 1), thu)))
        assertEquals("11/30–12/3", formatWindow(DateWindow(d(11, 30), thu)))
    }

    @Test
    fun `tap x maps to the nearest bar and is clamped`() {
        assertEquals(0, barIndexAt(0f, 100f, 10))
        assertEquals(3, barIndexAt(35f, 100f, 10))
        assertEquals(9, barIndexAt(99.9f, 100f, 10))
        assertEquals(9, barIndexAt(120f, 100f, 10))
        assertEquals(0, barIndexAt(-5f, 100f, 10))
        assertEquals(0, barIndexAt(10f, 0f, 10))
    }

    @Test
    fun `axis label step leaves room for the widest label`() {
        assertEquals(1, axisLabelStep(widestLabelPx = 20f, gapPx = 6f, slotPx = 30f))
        assertEquals(2, axisLabelStep(widestLabelPx = 50f, gapPx = 6f, slotPx = 28f))
        // 系统字体放大 1.3 倍：同一个标签量出来更宽，隔得更稀
        assertEquals(3, axisLabelStep(widestLabelPx = 50f * 1.3f, gapPx = 6f, slotPx = 28f))
        assertEquals(1, axisLabelStep(widestLabelPx = 40f, gapPx = 6f, slotPx = 0f))
    }
}
