package com.pda.app.data.api.model

import kotlinx.serialization.Serializable
import java.time.LocalDateTime

// ── Requests ──────────────────────────────────────────────────────────────────

@Serializable
data class CreateBatchRequest(val warehouseId: Int)

@Serializable
data class AnalyzeRequest(val mode: String, val photos: List<String>)

/**
 * 对齐 web ReceivingItemCreateRequest。可空字段默认 null：在共享 Json（encodeDefaults
 * 默认 false）下，null 字段不会被序列化，等价于 web 的 "trim 后空则不传"。
 */
@Serializable
data class CreateItemRequest(
    val receivingBatchId: Int,
    val trackingNumber: String? = null,
    val carrier: String? = null,
    val customerId: Long? = null,
    val customerName: String? = null,
    val condition: String? = null,
    /** 对齐网页 / 后端 PhotoPaths；单张时传 listOf(url)。 */
    val photoPaths: List<String>? = null,
    val source: String,
    val rawJson: String? = null,
    val needsReview: Boolean? = null
)

// ── Responses ─────────────────────────────────────────────────────────────────

@Serializable
data class CreateBatchResponse(val receivingBatchId: Int, val batchNumber: String)

@Serializable
data class UploadPhotosResponse(val urls: List<String> = emptyList())

@Serializable
data class ShippingAnalyzeResponse(
    val mode: String? = null,
    val trackingNumber: String? = null,
    val carrier: String? = null,
    val service: String? = null,
    /** 标签上的 UF+数字客户编码（有编码时 AI 通常不返回 customerName）。 */
    val customerCode: String? = null,
    val customerName: String? = null,
    val raw: String? = null
)

/** GET /api/receiving-items/search 分页结果（判重只用 total）。 */
@Serializable
data class ReceivingItemSearchPage(
    val items: List<ReceivingItemRowDto> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val size: Int = 20
)

@Serializable
data class ReceivingItemRowDto(
    val receivingItemId: Int? = null,
    val trackingNumber: String? = null,
    // 以下为收货录入新加（设计 §9），码头查重只用上面两个字段，不受影响。
    val carrier: String? = null,
    val customerId: Long? = null,
    val customerName: String? = null,
    val rmaNumber: String? = null,
    val status: String? = null,
    val receivedDate: String? = null
)

@Serializable
data class CreateItemResponse(val receivingItemId: Int)

@Serializable
data class CloseBatchResponse(val receivingBatchId: Int, val status: String)

@Serializable
data class VoidItemResponse(val receivingItemId: Int, val status: String)

/**
 * GET /api/receiving-alerts/match / POST .../acknowledge 的返回体。服务端 camelCase
 * 序列化，`id` 是 Guid 字符串。字段按 PDA 用得上的精简（不需要 email）。
 */
@Serializable
data class ReceivingAlertDto(
    val id: String,
    val trackingNumber: String? = null,
    val instruction: String? = null,
    val status: String? = null,
    // 收货录入用来判断宽查询的结果是不是本件（设计 §6.7）。
    val serialNumber: String? = null,
    val rmaNumber: String? = null
)

@Serializable
data class ReceivingItemDto(
    val receivingItemId: Int,
    val trackingNo: String? = null,
    val carrier: String? = null,
    val customerName: String? = null,
    val needsReview: Boolean? = null,
    /** "O" | "C" | "V"；缺省按 Open 处理。 */
    val status: String? = null
)

/** GET /api/receiving-batches 返回的批次行（Receive Report 用）。 */
@Serializable
data class ReceivingBatchDto(
    val receivingBatchId: Int,
    val batchNumber: String,
    val warehouseId: Int? = null,
    val status: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val createdUser: String? = null,
    val itemCount: Int = 0
)

// ── Clean domain models (UI never sees raw DTOs) ────────────────────────────────

data class BatchInfo(val batchId: Int, val batchNumber: String)

data class ShippingAnalysis(
    val trackingNumber: String?,
    val carrier: String?,
    val service: String?,
    val raw: String?,
    val customerCode: String? = null,
    val customerName: String? = null
)

data class ReceivingItemUi(
    val receivingItemId: Int,
    val trackingNo: String,
    val carrier: String,
    val needsReview: Boolean,
    val customerName: String = ""
)

/** 命中的收货预警（UI 弹窗用，只保留展示需要的字段）。 */
data class ReceivingAlertUi(val id: String, val instruction: String)

/** 一条已收货批次（Receive Report 用）。receivedAt = 后端 EndTime（关批时间）。 */
data class ReceivedBatch(
    val receivingBatchId: Int,
    val batchNumber: String,
    val receivedAt: LocalDateTime,
    val itemCount: Int
)
