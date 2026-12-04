package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingEntryApiService
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

fun entryApiFor(server: MockWebServer, readTimeoutSeconds: Long = 5): ReceivingEntryApiService =
    Retrofit.Builder()
        .baseUrl(server.url("/"))
        .client(OkHttpClient.Builder().readTimeout(readTimeoutSeconds, TimeUnit.SECONDS).build())
        .addConverterFactory(entryTestJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ReceivingEntryApiService::class.java)

fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body).setHeader("Content-Type", "application/json")

class ReceivingEntryRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: ReceivingEntryRepository

    @Before fun setUp() { server = MockWebServer(); server.start(); repo = ReceivingEntryRepository(entryApiFor(server), entryTestJson) }
    @After fun tearDown() { server.shutdown() }

    @Test
    fun `findPackages sends exact tracking and warehouse without status and maps rows`() = runTest {
        server.enqueue(json(200, """{"items":[{"receivingItemId":3,"trackingNumber":"1Z","status":"C","customerId":7,"receivedDate":"2026-12-01 10:00:00"}],"total":1,"page":1,"size":100}"""))
        val r = repo.findPackages(9, "1Z") .awaitResult() as NetworkResult.Success
        assertEquals(3, r.data.single().receivingItemId)
        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/receiving-items/search", url.encodedPath)
        assertEquals("9", url.queryParameter("warehouseId"))
        assertEquals("1Z", url.queryParameter("trackingNumberExact"))
        assertEquals("100", url.queryParameter("pageSize"))
        assertFalse(url.queryParameterNames.contains("status"))
        assertFalse(url.queryParameterNames.contains("receivedDateFrom"))
    }

    @Test
    fun `http errors keep code and server text`() = runTest {
        server.enqueue(json(400, "\"A receiving item can have at most 10 photos.\""))
        val r = repo.attachPackagePhoto(3, "/api/receiving-photos/a.jpg").awaitResult() as NetworkResult.Error
        assertEquals(400, r.code)
        assertEquals("A receiving item can have at most 10 photos.", r.message)
        val req = server.takeRequest()
        assertEquals("/api/receiving-items/3/photos", req.path)
        assertEquals("""{"urls":["/api/receiving-photos/a.jpg"]}""", req.body.readUtf8())
    }

    @Test
    fun `uploadUnitPhoto posts multipart files to receiving-photos`() = runTest {
        server.enqueue(json(200, """{"urls":["/api/receiving-photos/x.jpg"]}"""))
        val r = repo.uploadUnitPhoto(byteArrayOf(1, 2), "p.jpg").awaitResult() as NetworkResult.Success
        assertEquals("/api/receiving-photos/x.jpg", r.data)
        val req = server.takeRequest()
        assertEquals("/api/receiving-photos", req.path)
        assertTrue(req.body.readUtf8().contains("name=\"files\"; filename=\"p.jpg\""))
        server.enqueue(json(200, """{"urls":[]}"""))
        assertTrue(repo.uploadUnitPhoto(byteArrayOf(1), "p.jpg").awaitResult() is NetworkResult.Error)
    }

    @Test
    fun `searchUnits only sends serialNumber when given`() = runTest {
        server.enqueue(json(200, """{"items":[{"receivingUnitDetailId":"u1","receivingItemId":3,"serialNumber":"S1","createdAt":"2026-12-03 09:00:00"}],"total":1}"""))
        server.enqueue(json(200, """{"items":[],"total":0}"""))
        val page = (repo.searchUnits(9, "1Z", null, 1).awaitResult() as NetworkResult.Success).data
        assertEquals("u1", page.items.single().id)
        repo.searchUnits(9, "1Z", "S1", 2).awaitResult()
        val first = server.takeRequest().requestUrl!!
        val second = server.takeRequest().requestUrl!!
        assertFalse(first.queryParameterNames.contains("serialNumber"))
        assertEquals("100", first.queryParameter("pageSize"))
        assertEquals("S1", second.queryParameter("serialNumber"))
        assertEquals("2", second.queryParameter("page"))
    }

    @Test
    fun `updatePackageCustomer PUTs every field`() = runTest {
        server.enqueue(json(200, """{"receivingItemId":3}"""))
        val pkg = ReceivingItemDetailDto(receivingItemId = 3, carrier = "UPS", trackingNumber = "1Z", rmaNumber = "R1", palletNumber = null, weight = 1.5)
        assertTrue(repo.updatePackageCustomer(pkg, CustomerRef(7, "Pecron")).awaitResult() is NetworkResult.Success)
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        val body = req.body.readUtf8()
        listOf("\"carrier\":\"UPS\"", "\"rmaNumber\":\"R1\"", "\"palletNumber\":null", "\"customerId\":7", "\"customerName\":\"Pecron\"", "\"weight\":1.5")
            .forEach { assertTrue("$it in $body", body.contains(it)) }
    }

    @Test
    fun `product endpoints, form and analyze map to domain`() = runTest {
        server.enqueue(json(200, """{"matchedBy":"barcode","products":[{"productId":11,"sku":"A1","productName":"E1500","upc":"0123","models":[]}]}"""))
        server.enqueue(json(200, """[{"productId":12,"sku":"A2","productName":"E3600"}]"""))
        server.enqueue(json(200, """{"productId":11,"productSku":"A1","accessories":[{"id":"g1","code":"C","name":"Cable"}],"confirmRequired":true}"""))
        server.enqueue(json(200, """{"conditionTypeCode":"C","types":[],"values":[{"typeCode":"C","id":"v","name":"Good","nameZh":"良好","displayOrder":1,"customerId":null}]}"""))
        server.enqueue(json(200, """{"serialNumber":"SN1","upcCode":null,"sku":"A1-BLK","condition":"Good","packagingCondition":"open"}"""))
        server.enqueue(json(200, """[{"returnOrderId":"r","returnOrderNumber":"RO-1","sourceType":"x","status":"Confirmed","customerId":7,"customerName":"Pecron","details":[{"returnOrderDetailId":"d","sku":"A1","serialNumber":null,"matchStatus":"Unmatched","matchedReceivingUnitDetailId":null,"labelSerialNumber":null}]}]"""))

        assertEquals(11L, (repo.matchProducts(7, "0123", null, null).awaitResult() as NetworkResult.Success).data.single().productId)
        assertEquals("A2", (repo.productOptions(7).awaitResult() as NetworkResult.Success).data.single().sku)
        val acc = (repo.requiredAccessories(11, "A1").awaitResult() as NetworkResult.Success).data
        assertTrue(acc.confirmRequired); assertEquals("Cable", acc.accessories.single().name)
        assertEquals("良好", (repo.conditionOptions(7).awaitResult() as NetworkResult.Success).data.single().label(true))
        assertEquals("SN1", (repo.analyzeProduct("B64").awaitResult() as NetworkResult.Success).data.serialNumber)
        assertEquals("d", (repo.matchCandidates("1Z", 9).awaitResult() as NetworkResult.Success).data.single().lines.single().detailId)

        val match = server.takeRequest().requestUrl!!
        assertEquals("0123", match.queryParameter("upc")); assertFalse(match.queryParameterNames.contains("ean"))
        server.takeRequest(); server.takeRequest(); server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains("\"mode\":\"product\""))
        val cands = server.takeRequest().requestUrl!!
        assertEquals("1Z", cands.queryParameter("tracking")); assertEquals("9", cands.queryParameter("warehouseId"))
    }
}
