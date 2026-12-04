package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ShippingAnalysis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import com.pda.app.data.api.model.CreateItemRequest
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.UnitRow
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import java.lang.reflect.Proxy

/** 跟 NetworkModule.provideJson() 保持一致。 */
val entryTestJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

/** 任何方法一调用就抛异常的接口实现：给只用到少数方法的 fake 仓库当构造参数。 */
inline fun <reified T : Any> throwingProxy(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
        when (m.name) {
            "toString" -> "throwingProxy<${T::class.java.simpleName}>"
            "hashCode" -> 0
            "equals" -> false
            else -> throw UnsupportedOperationException("unused: ${m.name}")
        }
    } as T

fun <T> result(r: NetworkResult<T>): Flow<NetworkResult<T>> = flowOf(NetworkResult.Loading, r)

class InMemoryPendingBatchStore(initial: List<PendingBatch> = emptyList()) : PendingBatchStore {
    val items = initial.toMutableList()
    /** 模拟 DataStore 读写异常（IOException / CorruptionException）。 */
    var snapshotError: Exception? = null
    var addError: Exception? = null
    val removeErrors = mutableSetOf<Int>()

    override suspend fun snapshot(): List<PendingBatch> { snapshotError?.let { throw it }; return items.toList() }
    override suspend fun add(batch: PendingBatch) {
        addError?.let { throw it }
        if (items.none { it.batchId == batch.batchId }) items += batch
    }
    override suspend fun remove(batchId: Int) {
        if (batchId in removeErrors) throw java.io.IOException("remove $batchId failed")
        items.removeAll { it.batchId == batchId }
    }
}

/** 码头收货仓库的 fake：建批次 / 建包裹 / dock 照片 / 关批次。 */
class FakeDockRepo : ReceivingRepository(throwingProxy(), entryTestJson) {
    val batchResults = ArrayDeque<NetworkResult<BatchInfo>>()
    var batchCalls = 0
    val createItemResults = ArrayDeque<NetworkResult<Int>>()
    val createItemRequests = mutableListOf<CreateItemRequest>()
    var dockUploadResult: NetworkResult<String> = NetworkResult.Success("/api/dock-receiving-photos/l.jpg")
    var dockUploads = 0
    val closeResults = mutableMapOf<Int, NetworkResult<Unit>>()
    val closed = mutableListOf<Int>()

    /** 不为 null 时，建批次会挂起到它 complete（模拟请求在途）。 */
    var batchGate: CompletableDeferred<Unit>? = null

    override fun createBatch(warehouseId: Int): Flow<NetworkResult<BatchInfo>> {
        batchCalls++
        val r = batchResults.removeFirst()
        val gate = batchGate ?: return result(r)
        return flow { emit(NetworkResult.Loading); gate.await(); emit(r) }
    }
    /** 不为 null 时，建包裹会挂起到它 complete（模拟请求在途）。 */
    var createItemGate: CompletableDeferred<Unit>? = null

    override fun createItem(req: CreateItemRequest): Flow<NetworkResult<Int>> {
        createItemRequests += req
        val r = createItemResults.removeFirst()
        val gate = createItemGate ?: return result(r)
        return flow { emit(NetworkResult.Loading); gate.await(); emit(r) }
    }
    override fun uploadPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> { dockUploads++; return result(dockUploadResult) }
    override fun closeBatch(batchId: Int): Flow<NetworkResult<Unit>> { closed += batchId; return result(closeResults[batchId] ?: NetworkResult.Success(Unit)) }

    var shippingResult: NetworkResult<ShippingAnalysis> = NetworkResult.Error("no ai")
    val acknowledged = mutableListOf<String>()

    override fun analyzeShipping(base64: String): Flow<NetworkResult<ShippingAnalysis>> = result(shippingResult)
    override fun acknowledgeAlertBestEffort(id: String) { acknowledged += id }
}

/** 收货录入仓库的 fake：每个用到的方法一个可替换的结果 + 调用记录。 */
class FakeEntryRepo : ReceivingEntryRepository(throwingProxy(), entryTestJson) {
    var packagesResult: NetworkResult<List<PackageRow>> = NetworkResult.Success(emptyList())
    var findCalls = 0
    val packageDetails = ArrayDeque<NetworkResult<ReceivingItemDetailDto>>()
    val customerUpdates = mutableListOf<CustomerRef>()
    var updateResult: NetworkResult<Unit> = NetworkResult.Success(Unit)
    var unitUploadResult: NetworkResult<String> = NetworkResult.Success("/api/receiving-photos/l.jpg")
    var unitUploads = 0
    var attachResult: NetworkResult<Unit> = NetworkResult.Success(Unit)
    val attached = mutableListOf<Pair<Int, String>>()
    var unitPages: (serial: String?, page: Int) -> NetworkResult<UnitPage> = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
    val unitQueries = mutableListOf<Pair<String?, Int>>()
    var alertFor: (serial: String?, rma: String?) -> NetworkResult<ReceivingAlertInfo?> = { _, _ -> NetworkResult.Success(null) }
    val alertQueries = mutableListOf<Triple<String, String?, String?>>()
    val saveResults = ArrayDeque<SaveResponse>()
    val saveRequests = mutableListOf<MatchAndReceiveRequest>()

    /** 不为 null 时，读包裹 / 查单件 / 保存会挂起到它 complete（模拟慢网络，请求在途）。结果在真正返回时才取。 */
    var packageGate: CompletableDeferred<Unit>? = null
    var unitsGate: CompletableDeferred<Unit>? = null
    var saveGate: CompletableDeferred<Unit>? = null

    private fun <T> gated(gate: CompletableDeferred<Unit>?, r: () -> NetworkResult<T>): Flow<NetworkResult<T>> =
        if (gate == null) result(r()) else flow { emit(NetworkResult.Loading); gate.await(); emit(r()) }

    /** 不为 null 时，查包裹会挂起到它 complete。 */
    var findGate: CompletableDeferred<Unit>? = null

    override fun findPackages(warehouseId: Int, tracking: String): Flow<NetworkResult<List<PackageRow>>> { findCalls++; return gated(findGate) { packagesResult } }
    override fun getPackage(id: Int): Flow<NetworkResult<ReceivingItemDetailDto>> = gated(packageGate) { packageDetails.removeFirst() }
    override fun updatePackageCustomer(pkg: ReceivingItemDetailDto, customer: CustomerRef): Flow<NetworkResult<Unit>> { customerUpdates += customer; return result(updateResult) }
    /** 不为 null 时，上传会挂起到它 complete。 */
    var uploadGate: CompletableDeferred<Unit>? = null

    override fun uploadUnitPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> = flow {
        unitUploads++
        emit(NetworkResult.Loading)
        uploadGate?.await()
        emit(unitUploadResult)
    }
    override fun attachPackagePhoto(id: Int, url: String): Flow<NetworkResult<Unit>> { attached += id to url; return result(attachResult) }
    override fun searchUnits(warehouseId: Int, tracking: String, serial: String?, page: Int): Flow<NetworkResult<UnitPage>> {
        unitQueries += serial to page; return gated(unitsGate) { unitPages(serial, page) }
    }
    override fun matchAlertFor(tracking: String, serial: String?, rma: String?): Flow<NetworkResult<ReceivingAlertInfo?>> { alertQueries += Triple(tracking, serial, rma); return result(alertFor(serial, rma)) }
    override fun matchAndReceive(req: MatchAndReceiveRequest): Flow<NetworkResult<SaveResponse>> {
        saveRequests += req; return gated(saveGate) { NetworkResult.Success(saveResults.removeFirst()) }
    }

    var matchResult: NetworkResult<List<ProductCandidate>> = NetworkResult.Success(emptyList())
    /** 每次 product-match 的 [customerId, upc, ean, sku]。 */
    val matchQueries = mutableListOf<List<Any?>>()
    var optionsResult: NetworkResult<List<ProductCandidate>> = NetworkResult.Success(emptyList())
    var optionsCalls = 0
    var accessoriesResult: NetworkResult<AccessoryRequirement> = NetworkResult.Success(AccessoryRequirement(false, emptyList()))
    val accessoryQueries = mutableListOf<Long>()
    var conditionsResult: NetworkResult<List<ConditionOption>> = NetworkResult.Success(emptyList())
    val conditionQueries = mutableListOf<Long>()
    var analyzeResult: NetworkResult<ProductAnalysis> = NetworkResult.Error("no ai")
    var analyzeCalls = 0
    var candidatesResult: NetworkResult<List<ReturnOrderCandidate>> = NetworkResult.Success(emptyList())
    /** 按调用顺序取的结果（调用时就定下，模拟当时的服务器快照）；取完用 [candidatesResult]。 */
    val candidatesQueue = ArrayDeque<NetworkResult<List<ReturnOrderCandidate>>>()
    /** 按调用顺序取的闸门；null 或取完 = 立即返回。 */
    val candidatesGates = ArrayDeque<CompletableDeferred<Unit>?>()
    var candidatesCalls = 0

    override fun matchProducts(customerId: Long, upc: String?, ean: String?, sku: String?): Flow<NetworkResult<List<ProductCandidate>>> {
        matchQueries += listOf(customerId, upc, ean, sku); return result(matchResult)
    }
    override fun productOptions(customerId: Long): Flow<NetworkResult<List<ProductCandidate>>> { optionsCalls++; return result(optionsResult) }
    override fun requiredAccessories(productId: Long, sku: String?): Flow<NetworkResult<AccessoryRequirement>> {
        accessoryQueries += productId; return result(accessoriesResult)
    }
    override fun conditionOptions(customerId: Long): Flow<NetworkResult<List<ConditionOption>>> {
        conditionQueries += customerId; return result(conditionsResult)
    }
    override fun analyzeProduct(base64: String): Flow<NetworkResult<ProductAnalysis>> { analyzeCalls++; return result(analyzeResult) }
    override fun matchCandidates(tracking: String, warehouseId: Int): Flow<NetworkResult<List<ReturnOrderCandidate>>> {
        candidatesCalls++
        val r = candidatesQueue.removeFirstOrNull() ?: candidatesResult
        return gated(candidatesGates.removeFirstOrNull()) { r }
    }
}

fun unit(id: String, itemId: Int, sn: String? = null, minute: Int = 0) =
    UnitRow(id, itemId, sn, "SKU", java.time.LocalDateTime.of(2026, 12, 3, 9, minute))
