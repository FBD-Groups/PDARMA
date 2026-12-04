package com.pda.app.mystats

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.ui.mystats.Bar
import com.pda.app.ui.mystats.MyStatsLoader
import com.pda.app.ui.mystats.StatsRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MyStatsLoaderTest {
    private val repo = FakeStatsRepo()
    private val loader = MyStatsLoader(repo)
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)

    @Test
    fun `today sends one hourly request plus recent`() = runTest {
        repo.throughputAnswer = {
            NetworkResult.Success(
                throughput(
                    receiving = 30, dock = 4,
                    trend = listOf(hourBucket(TODAY, 8, 0), hourBucket(TODAY, 9, 12), hourBucket(TODAY, 10, 18)),
                    customers = listOf(cust("Pecron", 20), cust("Segway", 10), cust("Idle", 0))
                )
            )
        }
        repo.recentAnswer = { NetworkResult.Success(listOf(RecentEntry(null, "E1500-US", "SN1", "Pecron"))) }

        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY) as NetworkResult.Success

        assertEquals(listOf(ThroughputCall(3, TODAY, TODAY, StatsGranularity.Hour, "U:abc-123")), repo.throughputCalls)
        assertEquals(listOf(RecentCall(3, TODAY, TODAY, "U:abc-123", 3)), repo.recentCalls)
        with(r.data) {
            assertEquals(30, receiving)
            assertEquals(4, dock)
            assertEquals(2, customerCount)
            assertEquals(15.0, itemsPerHour!!, 0.0001)
            assertEquals(10, bars.size)
            assertEquals(Bar("9:00", 12), bars[1])
            assertEquals(2, customers.size)
            assertEquals(1, recent.size)
        }
    }

    @Test
    fun `week charts by day and counts hours from a separate hourly request`() = runTest {
        repo.throughputAnswer = { call ->
            NetworkResult.Success(
                if (call.granularity == StatsGranularity.Day) {
                    throughput(receiving = 40, trend = listOf(dayBucket(d(11, 30), 10), dayBucket(d(12, 1), 30), dayBucket(d(12, 2), 0), dayBucket(TODAY, 0)))
                } else {
                    throughput(receiving = 40, trend = (8..12).map { hourBucket(d(12, 1), it, 8) } + hourBucket(d(12, 1), 13, 0))
                }
            )
        }

        val r = loader.load(3, "ABC-123", StatsRange.Week, TODAY) as NetworkResult.Success

        assertEquals(
            setOf(
                ThroughputCall(3, d(11, 30), TODAY, StatsGranularity.Day, "U:abc-123"),
                ThroughputCall(3, d(11, 30), TODAY, StatsGranularity.Hour, "U:abc-123")
            ),
            repo.throughputCalls.toSet()
        )
        assertEquals(2, repo.throughputCalls.size)
        assertEquals(8.0, r.data.itemsPerHour!!, 0.0001)
        assertEquals(listOf("11/30", "12/1", "12/2", "12/3"), r.data.bars.map { it.label })
    }

    @Test
    fun `month merges five hourly segments`() = runTest {
        val endOfMonth = d(12, 31)
        repo.throughputAnswer = { call ->
            NetworkResult.Success(
                if (call.granularity == StatsGranularity.Day) throughput(receiving = 100)
                else throughput(trend = listOf(hourBucket(call.from, 9, 5), hourBucket(call.from, 10, 5), hourBucket(call.from, 11, 0)))
            )
        }

        val r = loader.load(3, "ABC-123", StatsRange.Month, endOfMonth) as NetworkResult.Success

        val hourly = repo.throughputCalls.filter { it.granularity == StatsGranularity.Hour }.map { it.from to it.to }.toSet()
        assertEquals(
            setOf(d(12, 1) to d(12, 7), d(12, 8) to d(12, 14), d(12, 15) to d(12, 21), d(12, 22) to d(12, 28), d(12, 29) to d(12, 31)),
            hourly
        )
        assertEquals(1, repo.throughputCalls.count { it.granularity == StatsGranularity.Day })
        assertEquals(10.0, r.data.itemsPerHour!!, 0.0001)   // 100 件 ÷ (5 段 × 2 小时)
    }

    @Test
    fun `any failed request fails the whole range`() = runTest {
        repo.throughputAnswer = { call ->
            if (call.granularity == StatsGranularity.Hour) NetworkResult.Error("boom", 500) else NetworkResult.Success(throughput(receiving = 1))
        }
        val r = loader.load(3, "ABC-123", StatsRange.Week, TODAY)
        assertEquals(500, (r as NetworkResult.Error).code)
    }

    @Test
    fun `failed recent also fails`() = runTest {
        repo.recentAnswer = { NetworkResult.Error("no", 403) }
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY)
        assertEquals(403, (r as NetworkResult.Error).code)
    }

    @Test
    fun `home card skips recent and shows no rate without active hours`() = runTest {
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY, withRecent = false)
        assertTrue(repo.recentCalls.isEmpty())
        assertNull((r as NetworkResult.Success).data.itemsPerHour)
    }
}
