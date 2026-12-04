package com.pda.app.mystats

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReportApiService
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.MyStatsRepository
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.time.LocalDate
import java.util.concurrent.TimeUnit

private fun reportApiFor(server: MockWebServer): ReportApiService =
    Retrofit.Builder()
        .baseUrl(server.url("/"))
        .client(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())
        .addConverterFactory(statsTestJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ReportApiService::class.java)

private fun jsonResponse(code: Int, body: String) =
    MockResponse().setResponseCode(code).setBody(body).setHeader("Content-Type", "application/json")

class MyStatsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: MyStatsRepository

    @Before fun setUp() { server = MockWebServer(); server.start(); repo = MyStatsRepository(reportApiFor(server)) }
    @After fun tearDown() { server.shutdown() }

    @Test
    fun `throughput sends every filter and maps the receiving count`() = runTest {
        server.enqueue(jsonResponse(200, THROUGHPUT_JSON))
        val r = repo.throughput(3, LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 3), StatsGranularity.Hour, "U:abc").awaitResult()

        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/reports/daily-throughput", url.encodedPath)
        assertEquals("3", url.queryParameter("warehouseId"))
        assertEquals("2026-11-30", url.queryParameter("dateFrom"))
        assertEquals("2026-12-03", url.queryParameter("dateTo"))
        assertEquals("hour", url.queryParameter("granularity"))
        assertEquals("U:abc", url.queryParameter("actor"))
        assertEquals(31, (r as NetworkResult.Success).data.receiving)
    }

    @Test
    fun `recent asks for the latest receiving rows of this actor`() = runTest {
        server.enqueue(jsonResponse(200, DETAILS_JSON))
        val r = repo.recent(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), "U:abc", 3).awaitResult()

        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/reports/daily-throughput/details", url.encodedPath)
        assertEquals("Receiving", url.queryParameter("stage"))
        assertEquals("U:abc", url.queryParameter("detailActor"))
        assertEquals("3", url.queryParameter("pageSize"))
        assertEquals("1", url.queryParameter("page"))
        assertNull(url.queryParameter("sortBy"))
        assertEquals("E1500-US", (r as NetworkResult.Success).data.first().sku)
    }

    @Test
    fun `receiving details requests the given page and returns total with tracking`() = runTest {
        server.enqueue(jsonResponse(200, DETAILS_JSON))
        val r = repo.receivingDetails(3, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), "U:abc", 100, 2).awaitResult()

        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/reports/daily-throughput/details", url.encodedPath)
        assertEquals("2026-12-01", url.queryParameter("dateFrom"))
        assertEquals("2026-12-03", url.queryParameter("dateTo"))
        assertEquals("Receiving", url.queryParameter("stage"))
        assertEquals("U:abc", url.queryParameter("detailActor"))
        assertEquals("100", url.queryParameter("pageSize"))
        assertEquals("2", url.queryParameter("page"))
        val page = (r as NetworkResult.Success).data
        assertEquals(40, page.total)
        assertEquals("1Z999AA10123456784", page.items.first().trackingNumber)
    }

    @Test
    fun `receiving details 403 keeps the status code`() = runTest {
        server.enqueue(jsonResponse(403, ""))
        val r = repo.receivingDetails(3, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), "U:abc", 100, 1).awaitResult()
        assertEquals(403, (r as NetworkResult.Error).code)
    }

    @Test
    fun `403 keeps the status code`() = runTest {
        server.enqueue(jsonResponse(403, ""))
        val r = repo.throughput(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), StatsGranularity.Hour, "U:abc").awaitResult()
        assertEquals(403, (r as NetworkResult.Error).code)
    }

    @Test
    fun `server text is passed through on 400`() = runTest {
        server.enqueue(jsonResponse(400, "\"Date range is limited to 90 days.\""))
        val r = repo.recent(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), "U:abc", 3).awaitResult()
        assertEquals("Date range is limited to 90 days.", (r as NetworkResult.Error).message)
    }

    @Test
    fun `network failure becomes an error without code`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val r = repo.throughput(3, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), StatsGranularity.Hour, "U:abc").awaitResult()
        assertTrue(r is NetworkResult.Error)
        assertNull((r as NetworkResult.Error).code)
    }
}
