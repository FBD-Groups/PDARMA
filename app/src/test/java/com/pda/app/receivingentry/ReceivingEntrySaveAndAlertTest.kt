package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ReceivingUnitCreateRequest
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReceivingEntrySaveAndAlertTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: ReceivingEntryRepository

    @Before fun setUp() { server = MockWebServer(); server.start(); repo = ReceivingEntryRepository(entryApiFor(server, readTimeoutSeconds = 1), entryTestJson) }
    @After fun tearDown() { server.shutdown() }

    private fun req(ro: String? = "rod-1") = MatchAndReceiveRequest(
        ReceivingUnitCreateRequest(5, "Received", 1, "UPS", "Pecron", listOf("/api/receiving-photos/a.jpg"), serialNumber = "SN1"),
        returnOrderDetailId = ro
    )

    @Test
    fun `exact alert query sends placeholders for missing serial and rma`() = runTest {
        server.enqueue(json(200, "null"))
        repo.matchAlertFor("1Z", ALERT_NONE_PLACEHOLDER, ALERT_NONE_PLACEHOLDER).awaitResult()
        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/receiving-alerts/match", url.encodedPath)
        assertEquals("1Z", url.queryParameter("trackingNumber"))
        assertEquals("__PDA_NONE__", url.queryParameter("serialNumber"))
        assertEquals("__PDA_NONE__", url.queryParameter("rmaNumber"))
    }

    @Test
    fun `wide alert query omits null params`() = runTest {
        server.enqueue(json(200, "null"))
        repo.matchAlertFor("1Z", null, "R1").awaitResult()
        val url = server.takeRequest().requestUrl!!
        assertFalse(url.queryParameterNames.contains("serialNumber"))
        assertEquals("R1", url.queryParameter("rmaNumber"))
    }

    @Test
    fun `alert query separates no alert, hit and failure`() = runTest {
        server.enqueue(json(200, "null"))
        server.enqueue(json(200, """{"id":"a1","trackingNumber":"1Z","serialNumber":"SN-B","rmaNumber":"","instruction":"hold","status":"Active"}"""))
        server.enqueue(json(500, "\"boom\""))
        assertNull((repo.matchAlertFor("1Z", null, null).awaitResult() as NetworkResult.Success).data)
        val hit = (repo.matchAlertFor("1Z", null, null).awaitResult() as NetworkResult.Success).data!!
        assertEquals("SN-B", hit.serialNumber)
        assertTrue(repo.matchAlertFor("1Z", null, null).awaitResult() is NetworkResult.Error)
    }

    @Test
    fun `save sends status and quantity and returns Created on 201`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))
        assertEquals(SaveResponse.Created, (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        val body = server.takeRequest().body.readUtf8()
        listOf("\"status\":\"Received\"", "\"quantity\":1", "\"returnType\":\"Pecron\"", "\"receivingChannel\":\"UPS\"", "\"returnOrderDetailId\":\"rod-1\"")
            .forEach { assertTrue("$it in $body", body.contains(it)) }
    }

    @Test
    fun `save classifies rejected and uncertain outcomes`() = runTest {
        server.enqueue(json(409, "\"SN SN1 已在本包裹录入,请去编辑该单元。\""))
        server.enqueue(json(504, ""))
        server.enqueue(json(500, ""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(json(403, ""))
        assertEquals(SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。"), (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        assertEquals(SaveResponse.Uncertain, (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        // 没有错误体：兜底文字只给日志用，fromServer = false。
        assertEquals(SaveResponse.Rejected(500, "Save failed (500)", fromServer = false), (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        assertEquals(SaveResponse.Uncertain, (repo.matchAndReceive(req(ro = null)).awaitResult() as NetworkResult.Success).data)
        // 403 没有错误体时不能带出 ErrorBodies 的英文兜底「No permission…」当后端原文。
        assertEquals(SaveResponse.Rejected(403, "Save failed (403)", fromServer = false), (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
    }
}
