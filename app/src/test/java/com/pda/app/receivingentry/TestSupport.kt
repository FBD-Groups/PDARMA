package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.CreateItemRequest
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
    override suspend fun snapshot(): List<PendingBatch> = items.toList()
    override suspend fun add(batch: PendingBatch) { if (items.none { it.batchId == batch.batchId }) items += batch }
    override suspend fun remove(batchId: Int) { items.removeAll { it.batchId == batchId } }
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

    override fun createBatch(warehouseId: Int): Flow<NetworkResult<BatchInfo>> { batchCalls++; return result(batchResults.removeFirst()) }
    override fun createItem(req: CreateItemRequest): Flow<NetworkResult<Int>> { createItemRequests += req; return result(createItemResults.removeFirst()) }
    override fun uploadPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> { dockUploads++; return result(dockUploadResult) }
    override fun closeBatch(batchId: Int): Flow<NetworkResult<Unit>> { closed += batchId; return result(closeResults[batchId] ?: NetworkResult.Success(Unit)) }
}
