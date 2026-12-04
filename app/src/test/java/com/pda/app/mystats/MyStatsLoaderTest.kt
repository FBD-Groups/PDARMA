package com.pda.app.mystats

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.ui.mystats.Bar
import com.pda.app.ui.mystats.MyStatsLoader
import com.pda.app.ui.mystats.StatsRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `week uses one hourly request for both the day chart and the hour count`() = runTest {
        repo.throughputAnswer = {
            NetworkResult.Success(
                throughput(
                    receiving = 42,
                    trend = listOf(hourBucket(d(11, 30), 15, 2)) + (8..12).map { hourBucket(d(12, 1), it, 8) } + hourBucket(d(12, 1), 13, 0)
                )
            )
        }

        val r = loader.load(3, "ABC-123", StatsRange.Week, TODAY) as NetworkResult.Success

        assertEquals(listOf(ThroughputCall(3, d(11, 30), TODAY, StatsGranularity.Hour, "U:abc-123")), repo.throughputCalls)
        assertEquals(7.0, r.data.itemsPerHour!!, 0.0001)   // 42 件 ÷ 6 个有收货的小时
        // 每天一根柱子，没数据的天也画出来
        assertEquals(
            listOf(Bar("11/30", 2), Bar("12/1", 40), Bar("12/2", 0), Bar("12/3", 0)),
            r.data.bars
        )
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
        val r = loader.load(3, "ABC-123", StatsRange.Month, TODAY)
        assertEquals(500, (r as NetworkResult.Error).code)
    }

    @Test
    fun `failed recent keeps the totals and only flags the recent section`() = runTest {
        repo.throughputAnswer = {
            NetworkResult.Success(throughput(receiving = 12, dock = 2, trend = listOf(hourBucket(TODAY, 9, 12))))
        }
        repo.recentAnswer = { NetworkResult.Error("boom", 500) }

        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY) as NetworkResult.Success

        with(r.data) {
            assertEquals(12, receiving)
            assertEquals(2, dock)
            assertEquals(12.0, itemsPerHour!!, 0.0001)
            assertEquals(Bar("9:00", 12), bars[1])
            assertTrue(recent.isEmpty())
            assertTrue(recentFailed)
        }
    }

    @Test
    fun `successful recent is not flagged`() = runTest {
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY) as NetworkResult.Success
        assertFalse(r.data.recentFailed)
    }

    @Test
    fun `failed main request fails the range even when recent succeeds`() = runTest {
        repo.throughputAnswer = { NetworkResult.Error("boom", 502) }
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY)
        assertEquals(502, (r as NetworkResult.Error).code)
    }

    @Test
    fun `home card skips recent and shows no rate without active hours`() = runTest {
        val r = loader.load(3, "ABC-123", StatsRange.Today, TODAY, withRecent = false)
        assertTrue(repo.recentCalls.isEmpty())
        assertNull((r as NetworkResult.Success).data.itemsPerHour)
    }
}
