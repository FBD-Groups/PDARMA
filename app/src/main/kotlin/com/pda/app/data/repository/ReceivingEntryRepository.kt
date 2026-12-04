package com.pda.app.data.repository

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingEntryApiService
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.AnalyzeRequest
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.MatchAndReceiveResultDto
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.PhotoUrlsRequest
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingAlertDto
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.toAlertInfo
import com.pda.app.data.api.model.toAnalysis
import com.pda.app.data.api.model.toCandidate
import com.pda.app.data.api.model.toConditionOptions
import com.pda.app.data.api.model.toCustomerUpdate
import com.pda.app.data.api.model.toPackageRow
import com.pda.app.data.api.model.toRequirement
import com.pda.app.data.api.model.toUnitPage
import com.pda.app.data.errorResultFrom
import com.pda.app.data.serverErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
open class ReceivingEntryRepository @Inject constructor(
    private val api: ReceivingEntryApiService,
    /** 共享单例；matchAlertFor 要用它手动解码可空 DTO。 */
    private val json: Json
) {
    companion object {
        private const val TAG = "PDA/ReceivingEntryRepository"
        private const val NETWORK_FAIL = "Network error, please check your connection"
        /** 单件搜索接口一页最多 100 条（ReceivingService.cs:1165）。 */
        const val UNIT_PAGE_SIZE = 100
        /** 网关错误时请求可能已经到了后端，和超时一样算结果不确定（设计 §6.5）。 */
        private val UNCERTAIN_HTTP = setOf(502, 503, 504)
        /** 生成标签：第一次 + 失败后重试一次。 */
        private const val LABEL_ATTEMPTS = 2
        private const val LABEL_RETRY_DELAY_MS = 2_000L
        /** 4xx 里只有这两个是「稍后再试」，其他 4xx（400 没有产品、404 等）重试也没用。 */
        private val LABEL_RETRYABLE_4XX = setOf(408, 429)
    }

    /**
     * 保存后生成标签用的后台 scope。不用调用方的 viewModelScope：存完最后一件马上退出页面，
     * ViewModel 被清掉也要把请求发完（和 ReceivingRepository.acknowledgeAlertBestEffort 同理）。
     */
    internal val labelScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var labelRetryDelayMs: Long = LABEL_RETRY_DELAY_MS

    /** 通用：Loading → 成功映射 / HTTP 错误（保留状态码和后端原文）/ 异常。 */
    private fun <T, R> call(
        name: String,
        fallback: String,
        block: suspend () -> Response<T>,
        map: (T) -> R
    ): Flow<NetworkResult<R>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<R> = try {
            val resp = block()
            val body = resp.body()
            if (resp.isSuccessful && body != null) NetworkResult.Success(map(body)) else errorResultFrom(resp, fallback)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$name: ${e.message}", e)
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    /** 不关心响应体的写操作（PUT、挂照片）。 */
    private fun callNoBody(
        name: String,
        fallback: String,
        block: suspend () -> Response<ResponseBody>
    ): Flow<NetworkResult<Unit>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<Unit> = try {
            val resp = block()
            if (resp.isSuccessful) {
                resp.body()?.close()
                NetworkResult.Success(Unit)
            } else errorResultFrom(resp, fallback)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$name: ${e.message}", e)
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    open fun findPackages(warehouseId: Int, tracking: String): Flow<NetworkResult<List<PackageRow>>> =
        call("findPackages", "Package lookup failed", { api.searchPackages(warehouseId, tracking) }) { page ->
            page.items.mapNotNull { it.toPackageRow() }
        }

    open fun getPackage(id: Int): Flow<NetworkResult<ReceivingItemDetailDto>> =
        call("getPackage", "Failed to load package", { api.getPackage(id) }) { it }

    open fun updatePackageCustomer(pkg: ReceivingItemDetailDto, customer: CustomerRef): Flow<NetworkResult<Unit>> =
        callNoBody("updatePackageCustomer", "Failed to update package") {
            api.updatePackage(pkg.receivingItemId, pkg.toCustomerUpdate(customer))
        }

    open fun uploadUnitPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<String> = try {
            val part = MultipartBody.Part.createFormData("files", filename, bytes.toRequestBody("image/jpeg".toMediaType()))
            val resp = api.uploadReceivingPhoto(part)
            val url = resp.body()?.urls?.firstOrNull()
            when {
                !resp.isSuccessful -> errorResultFrom(resp, "Photo upload failed")
                url.isNullOrBlank() -> NetworkResult.Error("Photo upload failed: no URL returned")
                else -> NetworkResult.Success(url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "uploadUnitPhoto: ${e.message}", e)
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    open fun attachPackagePhoto(id: Int, url: String): Flow<NetworkResult<Unit>> =
        callNoBody("attachPackagePhoto", "Failed to attach photo") {
            api.attachPackagePhotos(id, PhotoUrlsRequest(listOf(url)))
        }

    open fun searchUnits(warehouseId: Int, tracking: String, serial: String?, page: Int): Flow<NetworkResult<UnitPage>> =
        call("searchUnits", "Failed to load units", { api.searchUnits(warehouseId, tracking, serial, page, UNIT_PAGE_SIZE) }) {
            it.toUnitPage()
        }

    open fun matchProducts(customerId: Long, upc: String?, ean: String?, sku: String?): Flow<NetworkResult<List<ProductCandidate>>> =
        call("matchProducts", "Product match failed", { api.productMatch(customerId, upc, ean, sku) }) { r ->
            r.products.map { it.toCandidate() }
        }

    open fun productOptions(customerId: Long): Flow<NetworkResult<List<ProductCandidate>>> =
        call("productOptions", "Failed to load products", { api.productOptions(customerId) }) { list ->
            list.map { it.toCandidate() }
        }

    open fun requiredAccessories(productId: Long, sku: String?): Flow<NetworkResult<AccessoryRequirement>> =
        call("requiredAccessories", "Failed to load accessories", { api.requiredAccessories(productId, sku) }) {
            it.toRequirement()
        }

    open fun conditionOptions(customerId: Long): Flow<NetworkResult<List<ConditionOption>>> =
        call("conditionOptions", "Failed to load conditions", { api.receivingForm(customerId) }) {
            it.toConditionOptions()
        }

    open fun analyzeProduct(base64: String): Flow<NetworkResult<ProductAnalysis>> =
        call("analyzeProduct", "AI analysis failed", { api.analyzeProduct(AnalyzeRequest(mode = "product", photos = listOf(base64))) }) {
            it.toAnalysis()
        }

    open fun matchCandidates(tracking: String, warehouseId: Int): Flow<NetworkResult<List<ReturnOrderCandidate>>> =
        call("matchCandidates", "Failed to load return orders", { api.matchCandidates(tracking, warehouseId) }) { list ->
            list.map { it.toCandidate() }
        }

    /**
     * 收货提醒查询。和码头收货的 [ReceivingRepository.matchAlert] 不同：带 SN / RMA，
     * 并且**查询失败返回 Error**，`Success(null)` 只表示确实没有提醒（设计 §6.7 规则 5 要分开）。
     * 精确查询由调用方把缺的字段传成 [com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER]。
     */
    open fun matchAlertFor(tracking: String, serial: String?, rma: String?): Flow<NetworkResult<ReceivingAlertInfo?>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<ReceivingAlertInfo?> = try {
            val resp = api.matchAlert(tracking, serial, rma)
            if (resp.isSuccessful) {
                val text = resp.body()?.string()
                // 未命中是字面量 null：必须用可空 serializer 手动解码（见 ReceivingApiService.matchReceivingAlert 的说明）。
                val dto = if (text.isNullOrBlank()) null else json.decodeFromString<ReceivingAlertDto?>(text)
                NetworkResult.Success(dto?.toAlertInfo())
            } else errorResultFrom(resp, "Alert check failed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "matchAlertFor: ${e.message}")
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    /**
     * 保存单件。永远 emit `Success(SaveResponse)`：201 = Created；IOException（超时、断网）或 502/503/504 = Uncertain；
     * 其他 HTTP 错误 = Rejected(状态码, 后端原文)。非 IO 异常（比如序列化）按确定失败 Rejected(0, …) 处理。
     */
    open fun matchAndReceive(req: MatchAndReceiveRequest): Flow<NetworkResult<SaveResponse>> = flow {
        emit(NetworkResult.Loading)
        val outcome: SaveResponse = try {
            val resp = api.matchAndReceive(req)
            when {
                resp.isSuccessful -> {
                    val unitId = createdUnitId(resp.body())
                    if (unitId != null) {
                        generateLabelBestEffort(unitId)
                    } else {
                        Log.w(TAG, "matchAndReceive: 201 without unit id, label not generated")
                    }
                    SaveResponse.Created
                }
                resp.code() in UNCERTAIN_HTTP -> SaveResponse.Uncertain
                else -> {
                    // 只有错误体里的原文才算后端文字；兜底的「Save failed (404)」只用于日志。
                    val server = serverErrorText(resp)
                    SaveResponse.Rejected(resp.code(), server ?: "Save failed (${resp.code()})", fromServer = server != null)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "matchAndReceive uncertain: ${e.message}")
            SaveResponse.Uncertain
        } catch (e: Exception) {
            Log.e(TAG, "matchAndReceive: ${e.message}", e)
            SaveResponse.Rejected(0, e.message ?: NETWORK_FAIL, fromServer = false)
        }
        emit(NetworkResult.Success(outcome))
    }.flowOn(Dispatchers.IO)

    /**
     * 201 的返回体里读新单件 ID（Retrofit 已经把 body 整个读进内存，这里只是本地解析）。
     * 为空、不是 JSON、没有 ID 时返回 null：不生成标签，保存照样算成功。
     */
    private fun createdUnitId(body: ResponseBody?): String? = try {
        body?.use { json.decodeFromString<MatchAndReceiveResultDto>(it.string()).receivingUnitDetailId?.takeIf(String::isNotBlank) }
    } catch (e: Exception) {
        Log.w(TAG, "matchAndReceive: cannot read unit id (${e.message})")
        null
    }

    /**
     * 保存后自动生成标签号（设计 §6.5「保存后自动生成标签」）。不等结果、不提示员工：
     * 断网 / 超时 / 5xx / 408 / 429 隔 [labelRetryDelayMs] 重试一次，其他 4xx 不重试；都失败只记日志，网页端可以再点「Generate Label」补。
     */
    private fun generateLabelBestEffort(unitId: String) {
        labelScope.launch {
            repeat(LABEL_ATTEMPTS) { attempt ->
                if (attempt > 0) delay(labelRetryDelayMs)
                when (requestLabel(unitId)) {
                    LabelResult.Done -> return@launch
                    LabelResult.GiveUp -> { Log.w(TAG, "label for $unitId rejected, not retrying"); return@launch }
                    LabelResult.Retry -> Unit
                }
            }
            Log.w(TAG, "label for $unitId not generated after $LABEL_ATTEMPTS attempts")
        }
    }

    private enum class LabelResult { Done, Retry, GiveUp }

    private suspend fun requestLabel(unitId: String): LabelResult = try {
        val resp = api.generateLabel(unitId)
        resp.body()?.close()
        resp.errorBody()?.close()
        when {
            resp.isSuccessful -> LabelResult.Done
            resp.code() in 400..499 && resp.code() !in LABEL_RETRYABLE_4XX -> { Log.w(TAG, "generateLabel $unitId: HTTP ${resp.code()}"); LabelResult.GiveUp }
            else -> { Log.w(TAG, "generateLabel $unitId: HTTP ${resp.code()}"); LabelResult.Retry }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "generateLabel $unitId: ${e.message}")
        LabelResult.Retry
    }
}
