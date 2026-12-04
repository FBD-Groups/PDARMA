package com.pda.app.data.repository

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingEntryApiService
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.AnalyzeRequest
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.PhotoUrlsRequest
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.toAnalysis
import com.pda.app.data.api.model.toCandidate
import com.pda.app.data.api.model.toConditionOptions
import com.pda.app.data.api.model.toCustomerUpdate
import com.pda.app.data.api.model.toPackageRow
import com.pda.app.data.api.model.toRequirement
import com.pda.app.data.api.model.toUnitPage
import com.pda.app.data.errorResultFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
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
    }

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
}
