package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.AccessoryCheckInput
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingUnitCreateRequest

/** 保存一件需要的全部本地信息。由 ViewModel 在点保存时组装。 */
data class UnitDraft(
    val receivingItemId: Int,
    /** ① 时的包裹 Tracking；保存时以数据库里读到的为准（设计 §6.7 规则 2）。 */
    val tracking: String,
    val customer: CustomerRef?,
    /** 员工在 ③a 主动改过客户（只有包裹上没有单件时才允许）。 */
    val customerChangedByOperator: Boolean,
    val serial: String?,
    val upc: String?,
    val ean: String?,
    val productId: Long?,
    /** 产品资料的 SKU，不是 AI 读到的（设计 §6.2）。 */
    val productSku: String?,
    val condition: String?,
    val photoUrls: List<String>,
    val accessoryChecks: List<AccessoryCheckInput>?,
    val returnOrderDetailId: String?
)

fun receivingChannel(carrier: String?): String = carrier?.trim()?.takeIf { it.isNotEmpty() } ?: "Other"

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** 设计 §6.5 请求体。returnType = 客户名；receivingChannel = 包裹承运商，没有就 Other。 */
fun buildUnitRequest(d: UnitDraft, customerName: String, carrier: String?, withReturnOrder: Boolean) =
    MatchAndReceiveRequest(
        unit = ReceivingUnitCreateRequest(
            receivingItemId = d.receivingItemId,
            status = "Received",
            quantity = 1,
            receivingChannel = receivingChannel(carrier),
            returnType = customerName,
            photoPaths = d.photoUrls,
            serialNumber = d.serial.clean(),
            upc = d.upc.clean(),
            ean = d.ean.clean(),
            sku = d.productSku.clean(),
            productId = d.productId,
            condition = d.condition.clean(),
            accessoryChecks = d.accessoryChecks?.takeIf { it.isNotEmpty() }
        ),
        returnOrderDetailId = if (withReturnOrder) d.returnOrderDetailId else null
    )

/**
 * 设计 §6.2「手选产品后的条码处理」：选中的产品在这次 product-match 的候选里 → 保留 UPC / EAN；
 * 不在 → 清掉，只带 productId + sku。
 */
fun codesAfterProductPick(
    pickedProductId: Long,
    barcodeMatches: List<ProductCandidate>,
    upc: String?,
    ean: String?
): Pair<String?, String?> =
    if (barcodeMatches.any { it.productId == pickedProductId }) upc to ean else null to null

/** 产品要求确认配件时才带；只带员工点过的项（全部点完才允许保存，见 [saveBlockers]）。 */
fun accessoryChecks(req: AccessoryRequirement?, answers: Map<String, Boolean>): List<AccessoryCheckInput>? {
    if (req == null || !req.confirmRequired) return null
    return req.accessories.mapNotNull { a -> answers[a.id]?.let { AccessoryCheckInput(a.id, it) } }
}

enum class SaveBlocker {
    NoPackage, MissingCustomer, MissingProduct,
    /** 「没识别到 SN 或 UPC，请补拍产品标签」 */
    MissingCode,
    /** 「条码对不上所选产品，又没有 SN，请补拍产品标签，或到网页端处理」 */
    CodesClearedNoSerial,
    AccessoriesIncomplete,
    PhotoUploadFailed
}

data class DraftCheck(
    val hasPackage: Boolean,
    val customerId: Long?,
    val productId: Long?,
    val serial: String?,
    val upc: String?,
    val ean: String?,
    val codesClearedByPick: Boolean,
    val accessoriesRequired: Boolean,
    val accessoryIds: List<String>,
    val accessoryAnswers: Map<String, Boolean>,
    val photoUploadFailed: Boolean
)

fun saveBlockers(c: DraftCheck): List<SaveBlocker> = buildList {
    if (!c.hasPackage) add(SaveBlocker.NoPackage)
    if (c.customerId == null) add(SaveBlocker.MissingCustomer)
    if (c.productId == null) add(SaveBlocker.MissingProduct)
    if (c.serial.clean() == null && c.upc.clean() == null && c.ean.clean() == null) {
        add(if (c.codesClearedByPick) SaveBlocker.CodesClearedNoSerial else SaveBlocker.MissingCode)
    }
    if (c.accessoriesRequired && c.accessoryIds.any { it !in c.accessoryAnswers }) add(SaveBlocker.AccessoriesIncomplete)
    if (c.photoUploadFailed) add(SaveBlocker.PhotoUploadFailed)
}
