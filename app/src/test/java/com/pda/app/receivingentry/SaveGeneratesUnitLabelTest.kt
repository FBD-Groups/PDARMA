package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ReceivingUnitCreateRequest
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** 设计 §6.5「保存后自动生成标签」：201 后在后台调 /label，失败重试一次，不影响保存结果。 */
class SaveGeneratesUnitLabelTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: ReceivingEntryRepository

    @Before fun setUp() {
        server = MockWebServer(); server.start()
        repo = ReceivingEntryRepository(entryApiFor(server, readTimeoutSeconds = 5), entryTestJson)
        repo.labelRetryDelayMs = 50
    }
    // 后台生成标签的协程不能活到下一个测试：否则可能打到复用同一端口的新 MockWebServer 上，抢走它排好的响应。
    @After fun tearDown() { repo.labelScope.cancel(); server.shutdown() }

    private fun req() = MatchAndReceiveRequest(
        ReceivingUnitCreateRequest(5, "Received", 1, "UPS", "Pecron", listOf("/api/receiving-photos/a.jpg"), serialNumber = "SN1")
    )

    private fun created(body: String) = MockResponse().setResponseCode(201).setBody(body).setHeader("Content-Type", "application/json")
    private suspend fun save() = (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data

    private fun next() = server.takeRequest(5, TimeUnit.SECONDS)
    private fun assertNoMoreRequests() = assertNull(server.takeRequest(500, TimeUnit.MILLISECONDS))

    private fun assertLabelRequest(unitId: String) {
        val r = next()
        assertNotNull("expected a label request for $unitId", r)
        assertEquals("POST", r!!.method)
        assertEquals("/api/receiving-unit-details/$unitId/label", r.path)
    }

    // awaitResult 拿到 Created 就取消了 flow：标签请求照样发出，说明它不依赖调用方的协程（存完马上退出页面也能发完）。
    @Test
    fun `a 201 with the unit id generates its label once`() = runTest {
        server.enqueue(created("""{"receivingUnitDetailId":"u-1","returnOrderId":null}"""))
        server.enqueue(json(200, """{"labelSerialNumber":"261204NJPECR0001"}"""))
        assertEquals(SaveResponse.Created, save())
        assertEquals("/api/return-orders/match-and-receive", next()!!.path)
        assertLabelRequest("u-1")
        assertNoMoreRequests()
    }

    @Test
    fun `save returns without waiting for the label`() = runTest {
        server.enqueue(created("""{"receivingUnitDetailId":"u-1"}"""))
        // 标签接口一直不回：保存也要马上返回（真实时间的超时，不用 runTest 的虚拟时间）。
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val result = withContext(Dispatchers.Default) { withTimeout(3_000) { save() } }
        assertEquals(SaveResponse.Created, result)
        next()
        assertLabelRequest("u-1")
    }

    @Test
    fun `a timed out label request is retried once`() = runTest {
        repo.labelScope.cancel()
        repo = ReceivingEntryRepository(entryApiFor(server, readTimeoutSeconds = 1), entryTestJson)
        repo.labelRetryDelayMs = 50
        server.enqueue(created("""{"receivingUnitDetailId":"u-5"}"""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(json(200, """{"labelSerialNumber":"X"}"""))
        assertEquals(SaveResponse.Created, save())
        next()
        assertLabelRequest("u-5")
        assertLabelRequest("u-5")
        assertNoMoreRequests()
    }

    @Test
    fun `no unit id in the body means no label call and the save still counts`() = runTest {
        listOf("{}", "", "not json", """{"receivingUnitDetailId":"  "}""").forEach { body ->
            server.enqueue(created(body))
            assertEquals("body=$body", SaveResponse.Created, save())
            next()
        }
        assertNoMoreRequests()
    }

    @Test
    fun `a server error is retried once`() = runTest {
        server.enqueue(created("""{"receivingUnitDetailId":"u-2"}"""))
        server.enqueue(json(500, "\"boom\""))
        server.enqueue(json(200, """{"labelSerialNumber":"X"}"""))
        assertEquals(SaveResponse.Created, save())
        next()
        assertLabelRequest("u-2")
        assertLabelRequest("u-2")
        assertNoMoreRequests()

        server.enqueue(created("""{"receivingUnitDetailId":"u-3"}"""))
        server.enqueue(json(502, ""))
        server.enqueue(json(503, ""))
        assertEquals(SaveResponse.Created, save())
        next()
        assertLabelRequest("u-3")
        assertLabelRequest("u-3")
        // 两次都失败：放弃，不再发第三次。
        assertNoMoreRequests()
    }

    @Test
    fun `a 4xx is not retried, except 408 and 429`() = runTest {
        server.enqueue(created("""{"receivingUnitDetailId":"u-4"}"""))
        server.enqueue(json(400, "\"Unit has no product\""))
        assertEquals(SaveResponse.Created, save())
        next()
        assertLabelRequest("u-4")
        assertNoMoreRequests()

        server.enqueue(created("""{"receivingUnitDetailId":"u-6"}"""))
        server.enqueue(json(429, ""))
        server.enqueue(json(200, """{"labelSerialNumber":"X"}"""))
        assertEquals(SaveResponse.Created, save())
        next()
        assertLabelRequest("u-6")
        assertLabelRequest("u-6")
        assertNoMoreRequests()
    }

    @Test
    fun `rejected and uncertain saves never ask for a label`() = runTest {
        server.enqueue(json(409, "\"dup\""))
        server.enqueue(json(504, ""))
        assertTrue(save() is SaveResponse.Rejected)
        assertEquals(SaveResponse.Uncertain, save())
        next(); next()
        assertNoMoreRequests()
    }
}
