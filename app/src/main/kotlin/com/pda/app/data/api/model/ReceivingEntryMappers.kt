package com.pda.app.data.api.model

import android.util.Log
import com.pda.app.data.ServerTime

private const val TAG = "PDA/ReceivingEntryMappers"

/** 单件 Condition 列最长 32（设计 §6.4，`RmaDbContext.cs:679`）。 */
const val CONDITION_MAX_LENGTH = 32

fun ReceivingItemRowDto.toPackageRow(): PackageRow? {
    val id = receivingItemId ?: return null
    return PackageRow(
        receivingItemId = id,
        trackingNumber = trackingNumber.orEmpty(),
        carrier = carrier,
        customerId = customerId,
        customerName = customerName,
        rmaNumber = rmaNumber,
        status = status.orEmpty(),
        receivedDate = ServerTime.parse(receivedDate)
    )
}

fun ReceivingUnitRowDto.toUnitRow() =
    UnitRow(receivingUnitDetailId, receivingItemId, serialNumber, sku, ServerTime.parse(createdAt))

fun ReceivingUnitPage.toUnitPage() = UnitPage(items.map { it.toUnitRow() }, total)

fun ProductMatchDto.toCandidate() = ProductCandidate(productId, sku, productName)

fun ProductOptionDto.toCandidate() = ProductCandidate(productId, sku, productName)

fun RequiredAccessoriesResponse.toRequirement() = AccessoryRequirement(
    confirmRequired = confirmRequired && accessories.isNotEmpty(),
    accessories = accessories.map { Accessory(it.id, it.name) }
)

fun ProductAnalyzeResponse.toAnalysis() = ProductAnalysis(serialNumber, upcCode, sku, condition)

fun ReturnOrderCandidateDto.toCandidate() = ReturnOrderCandidate(
    id = returnOrderId,
    number = returnOrderNumber,
    customerId = customerId,
    customerName = customerName,
    lines = details.map {
        ReturnOrderLine(it.returnOrderDetailId, it.sku, it.serialNumber, it.matchStatus, it.matchedReceivingUnitDetailId)
    }
)

/** id 和 instruction 都非空才算命中（沿用码头收货 matchAlert 的判定）。 */
fun ReceivingAlertDto.toAlertInfo(): ReceivingAlertInfo? {
    val text = instruction
    return if (id.isNotBlank() && !text.isNullOrBlank()) ReceivingAlertInfo(id, text, serialNumber, rmaNumber) else null
}

fun ReceivingItemDetailDto.customerRef(): CustomerRef? = customerId?.let { CustomerRef(it, customerName.orEmpty()) }

/** 全量覆盖：读到的字段原样带回，只换客户（设计 §5「改包裹客户」）。 */
fun ReceivingItemDetailDto.toCustomerUpdate(customer: CustomerRef) = ReceivingItemUpdateRequest(
    carrier = carrier,
    trackingNumber = trackingNumber,
    rmaNumber = rmaNumber,
    palletNumber = palletNumber,
    customerId = customer.id,
    customerName = customer.name,
    condition = condition,
    weight = weight,
    needsReview = needsReview,
    workOrderNumber = workOrderNumber
)

/** 只留 typeCode == conditionTypeCode 的项；name 超过 32 字符的不显示并记日志（设计 §6.4）。 */
fun ReceivingFormResponse.toConditionOptions(): List<ConditionOption> {
    val code = conditionTypeCode?.takeIf { it.isNotBlank() } ?: return emptyList()
    return values
        .filter { it.typeCode == code && it.name.isNotBlank() }
        .filter { v ->
            val ok = v.name.length <= CONDITION_MAX_LENGTH
            if (!ok) Log.w(TAG, "condition option longer than $CONDITION_MAX_LENGTH, hidden: ${v.name}")
            ok
        }
        .map { ConditionOption(it.name, it.nameZh) }
}
