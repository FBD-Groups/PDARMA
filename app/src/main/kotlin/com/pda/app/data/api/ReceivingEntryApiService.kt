package com.pda.app.data.api

import com.pda.app.data.api.model.AnalyzeRequest
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.PhotoUrlsRequest
import com.pda.app.data.api.model.ProductAnalyzeResponse
import com.pda.app.data.api.model.ProductMatchResponse
import com.pda.app.data.api.model.ProductOptionDto
import com.pda.app.data.api.model.ReceivingFormResponse
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReceivingItemSearchPage
import com.pda.app.data.api.model.ReceivingItemUpdateRequest
import com.pda.app.data.api.model.ReceivingUnitPage
import com.pda.app.data.api.model.RequiredAccessoriesResponse
import com.pda.app.data.api.model.ReturnOrderCandidateDto
import com.pda.app.data.api.model.UploadPhotosResponse
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 收货录入（单件收货）用到的接口。和码头收货共用的建批次 / 建包裹 / dock 照片 / 关批次
 * 仍在 [ReceivingApiService]，这里不重复。
 */
interface ReceivingEntryApiService {

    /** 精确运单号找包裹：不传 status、不限日期，本地排除作废（设计 §6.1）。 */
    @GET("api/receiving-items/search")
    suspend fun searchPackages(
        @Query("warehouseId") warehouseId: Int,
        @Query("trackingNumberExact") trackingNumberExact: String,
        @Query("page") page: Int = 1,
        @Query("pageSize") pageSize: Int = 100
    ): Response<ReceivingItemSearchPage>

    @GET("api/receiving-items/{id}")
    suspend fun getPackage(@Path("id") id: Int): Response<ReceivingItemDetailDto>

    @PUT("api/receiving-items/{id}")
    suspend fun updatePackage(@Path("id") id: Int, @Body req: ReceivingItemUpdateRequest): Response<ResponseBody>

    /** 单件照片和「挂到已有包裹」的面单照片都传这里；字段名 files。 */
    @Multipart
    @POST("api/receiving-photos")
    suspend fun uploadReceivingPhoto(@Part file: MultipartBody.Part): Response<UploadPhotosResponse>

    @POST("api/receiving-items/{id}/photos")
    suspend fun attachPackagePhotos(@Path("id") id: Int, @Body req: PhotoUrlsRequest): Response<ResponseBody>

    /** trackingNumber / serialNumber 都是包含匹配，调用方按 receivingItemId 本地过滤。 */
    @GET("api/receiving-unit-details/search")
    suspend fun searchUnits(
        @Query("warehouseId") warehouseId: Int,
        @Query("trackingNumber") trackingNumber: String,
        @Query("serialNumber") serialNumber: String?,
        @Query("page") page: Int,
        @Query("pageSize") pageSize: Int = 100
    ): Response<ReceivingUnitPage>

    @GET("api/receiving-unit-details/product-match")
    suspend fun productMatch(
        @Query("customerId") customerId: Long,
        @Query("upc") upc: String?,
        @Query("ean") ean: String?,
        @Query("sku") sku: String?
    ): Response<ProductMatchResponse>

    @GET("api/receiving-unit-details/product-options")
    suspend fun productOptions(@Query("customerId") customerId: Long): Response<List<ProductOptionDto>>

    @GET("api/receiving-unit-details/required-accessories")
    suspend fun requiredAccessories(
        @Query("productId") productId: Long,
        @Query("sku") sku: String?
    ): Response<RequiredAccessoriesResponse>

    @GET("api/initial-inspection-options/receiving-form")
    suspend fun receivingForm(@Query("customerId") customerId: Long): Response<ReceivingFormResponse>

    /** mode = "product"。和码头收货的 analyze 同一个地址，只是响应结构不同。 */
    @POST("api/analyze")
    suspend fun analyzeProduct(@Body req: AnalyzeRequest): Response<ProductAnalyzeResponse>

    /**
     * 未命中时 body 是字面量 `null`，所以返回原始 [ResponseBody] 自己解码
     * （原因见 [ReceivingApiService.matchReceivingAlert] 的说明）。null 参数不发。
     */
    @GET("api/receiving-alerts/match")
    suspend fun matchAlert(
        @Query("trackingNumber") trackingNumber: String,
        @Query("serialNumber") serialNumber: String?,
        @Query("rmaNumber") rmaNumber: String?
    ): Response<ResponseBody>

    @GET("api/return-orders/match-candidates")
    suspend fun matchCandidates(
        @Query("tracking") tracking: String,
        @Query("warehouseId") warehouseId: Int
    ): Response<List<ReturnOrderCandidateDto>>

    @POST("api/return-orders/match-and-receive")
    suspend fun matchAndReceive(@Body req: MatchAndReceiveRequest): Response<ResponseBody>

    /** 生成（或取回已有的）单件标签号，和网页端「Generate Label」同一个接口；幂等。返回体 PDA 不用。 */
    @POST("api/receiving-unit-details/{id}/label")
    suspend fun generateLabel(@Path("id") unitId: String): Response<ResponseBody>
}
