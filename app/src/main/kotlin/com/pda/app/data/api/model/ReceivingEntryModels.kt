package com.pda.app.data.api.model

import kotlinx.serialization.Serializable
import java.time.LocalDateTime

// ───────────── DTO：包裹 ─────────────

/** GET /api/receiving-items/{id}（后端 ReceivingItemDetail）。 */
@Serializable
data class ReceivingItemDetailDto(
    val receivingItemId: Int,
    val receivingBatchId: Int = 0,
    val warehouseId: Int? = null,
    val carrier: String? = null,
    val trackingNumber: String? = null,
    val rmaNumber: String? = null,
    val workOrderNumber: String? = null,
    val palletNumber: String? = null,
    val customerId: Long? = null,
    val customerName: String? = null,
    val status: String = "",
    val needsReview: Boolean = false,
    val condition: String? = null,
    val weight: Double? = null,
    val photoUrls: List<String> = emptyList()
)

/** PUT /api/receiving-items/{id}：全量覆盖。字段故意都不给默认值，null 也会显式发出去，调用方必须逐个带回。 */
@Serializable
data class ReceivingItemUpdateRequest(
    val carrier: String?,
    val trackingNumber: String?,
    val rmaNumber: String?,
    val palletNumber: String?,
    val customerId: Long?,
    val customerName: String?,
    val condition: String?,
    val weight: Double?,
    val needsReview: Boolean?,
    val workOrderNumber: String?
)

/** POST /api/receiving-items/{id}/photos 的请求体。 */
@Serializable
data class PhotoUrlsRequest(val urls: List<String>)

// ───────────── DTO：单件 ─────────────

/** GET /api/receiving-unit-details/search 的行（后端 ReceivingUnitRow，只取用得到的字段）。 */
@Serializable
data class ReceivingUnitRowDto(
    val receivingUnitDetailId: String = "",
    val receivingItemId: Int = 0,
    val trackingNumber: String? = null,
    val serialNumber: String? = null,
    val sku: String? = null,
    val createdAt: String? = null
)

@Serializable
data class ReceivingUnitPage(
    val items: List<ReceivingUnitRowDto> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val size: Int = 20
)

// ───────────── DTO：产品 / 配件 / 初检 / AI ─────────────

@Serializable
data class ProductMatchResponse(val matchedBy: String? = null, val products: List<ProductMatchDto> = emptyList())

@Serializable
data class ProductMatchDto(
    val productId: Long,
    val sku: String = "",
    val productName: String = "",
    val upc: String? = null,
    val ean: String? = null
)

@Serializable
data class ProductOptionDto(val productId: Long, val sku: String = "", val productName: String = "")

@Serializable
data class RequiredAccessoriesResponse(
    val productId: Long? = null,
    val productSku: String? = null,
    val accessories: List<RequiredAccessoryDto> = emptyList(),
    val confirmRequired: Boolean = true
)

@Serializable
data class RequiredAccessoryDto(val id: String, val code: String? = null, val name: String = "")

@Serializable
data class ReceivingFormResponse(
    val conditionTypeCode: String? = null,
    val values: List<ReceivingFormValueDto> = emptyList()
)

@Serializable
data class ReceivingFormValueDto(
    val typeCode: String = "",
    val id: String = "",
    val name: String = "",
    val nameZh: String? = null,
    val displayOrder: Int = 0
)

/** POST /api/analyze mode=product 的响应（后端 GeminiAnalyzeService 输出的 camelCase 扁平对象）。 */
@Serializable
data class ProductAnalyzeResponse(
    val serialNumber: String? = null,
    val upcCode: String? = null,
    val sku: String? = null,
    val condition: String? = null
)

// ───────────── DTO：退货单 / 保存 ─────────────

@Serializable
data class ReturnOrderCandidateDto(
    val returnOrderId: String = "",
    val returnOrderNumber: String = "",
    val status: String = "",
    val customerId: Long? = null,
    val customerName: String? = null,
    val details: List<ReturnOrderCandidateDetailDto> = emptyList()
)

@Serializable
data class ReturnOrderCandidateDetailDto(
    val returnOrderDetailId: String = "",
    val sku: String? = null,
    val serialNumber: String? = null,
    val matchStatus: String = "",
    val matchedReceivingUnitDetailId: String? = null
)

/**
 * match-and-receive 的 unit。共享 Json 没开 encodeDefaults，所以必须发出去的字段
 * （status / quantity / receivingChannel / returnType / photoPaths）都**不给默认值**（设计 §6.5「序列化」）。
 */
@Serializable
data class ReceivingUnitCreateRequest(
    val receivingItemId: Int,
    val status: String,
    val quantity: Int,
    val receivingChannel: String,
    val returnType: String,
    val photoPaths: List<String>,
    val serialNumber: String? = null,
    val upc: String? = null,
    val ean: String? = null,
    val sku: String? = null,
    val productId: Long? = null,
    val condition: String? = null,
    val accessoryChecks: List<AccessoryCheckInput>? = null
)

@Serializable
data class AccessoryCheckInput(val accessoryId: String, val present: Boolean)

@Serializable
data class MatchAndReceiveRequest(
    val unit: ReceivingUnitCreateRequest,
    val returnOrderDetailId: String? = null
)

// ───────────── 领域模型（给 ViewModel / 逻辑用，不带网络冗余字段） ─────────────

data class CustomerRef(val id: Long, val name: String)

data class PackageRow(
    val receivingItemId: Int,
    val trackingNumber: String,
    val carrier: String?,
    val customerId: Long?,
    val customerName: String?,
    val rmaNumber: String?,
    val status: String,
    val receivedDate: LocalDateTime?
)

data class UnitRow(
    val id: String,
    val receivingItemId: Int,
    val serialNumber: String?,
    val sku: String?,
    val createdAt: LocalDateTime?
)

data class UnitPage(val items: List<UnitRow>, val total: Int)

data class ProductCandidate(val productId: Long, val sku: String, val productName: String)

data class Accessory(val id: String, val name: String)

/** confirmRequired 已经合并了「accessories 为空」：为 false 时不显示配件区、不带 accessoryChecks。 */
data class AccessoryRequirement(val confirmRequired: Boolean, val accessories: List<Accessory>)

data class ProductAnalysis(
    val serialNumber: String?,
    val upcCode: String?,
    val sku: String?,
    val condition: String?
)

data class ConditionOption(val name: String, val nameZh: String?) {
    /** 中文界面显示 nameZh，没有就显示 name；提交永远用 name（设计 §6.4）。 */
    fun label(chinese: Boolean): String = if (chinese) nameZh?.takeIf { it.isNotBlank() } ?: name else name
}

data class ReturnOrderLine(
    val detailId: String,
    val sku: String?,
    val serialNumber: String?,
    val matchStatus: String,
    val matchedUnitId: String?
)

data class ReturnOrderCandidate(
    val id: String,
    val number: String,
    val customerId: Long?,
    val customerName: String?,
    val lines: List<ReturnOrderLine>
)

data class ReceivingAlertInfo(
    val id: String,
    val instruction: String,
    val serialNumber: String?,
    val rmaNumber: String?
)

/** match-and-receive 201 的返回体，只取新单件的 ID（保存后生成标签用）。 */
@Serializable
data class MatchAndReceiveResultDto(val receivingUnitDetailId: String? = null)

/** match-and-receive 的结果分三类：设计 §6.5「超时、断网、502 / 503 / 504」都算不确定。 */
sealed interface SaveResponse {
    data object Created : SaveResponse
    /**
     * fromServer = message 是后端错误体里的原文；false 时 message 只是兜底 / 异常文字（可能是英文），
     * 只能记日志，不能给员工看（按状态码换成中文提示）。
     */
    data class Rejected(val code: Int, val message: String, val fromServer: Boolean = true) : SaveResponse
    data object Uncertain : SaveResponse
}
