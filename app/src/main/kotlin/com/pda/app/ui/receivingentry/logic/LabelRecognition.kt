package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.ui.dockreceiving.normalizeCarrier
import com.pda.app.ui.dockreceiving.resolveCustomerFromAnalyze
import com.pda.app.ui.dockreceiving.sanitizeTracking
import com.pda.app.ui.dockreceiving.wasFedExLongBarcode

data class LabelResult(
    val tracking: String,
    /** 猜不出为空字符串，建包裹时填 Other。 */
    val carrier: String,
    val customer: CustomerRef?,
    /** Barcode / AI（建包裹请求的 source）。 */
    val source: String
)

/**
 * 照搬 DockReceivingViewModel.runAnalyze 的合并规则。返回 null 表示没识别到 Tracking（② 显示「请重拍或手动输入」）。
 * @param barcodeTracking BarcodeDecoder.decodeTracking 的结果（已经挑过、清洗过）。
 * @param ai `/api/analyze`（mode shipping）结果；失败传 null。
 */
fun mergeLabelRecognition(
    barcodeTracking: String?,
    ai: ShippingAnalysis?,
    customers: List<ActiveCustomer>
): LabelResult? {
    val barcode = barcodeTracking?.let { sanitizeTracking(it) }?.takeIf { it.isNotBlank() }
    val aiTracking = sanitizeTracking(ai?.trackingNumber)
    val fromBarcode = aiTracking.isBlank() && barcode != null
    val tracking = aiTracking.ifBlank { barcode ?: return null }
    val carrier = normalizeCarrier(ai?.carrier).ifBlank {
        when {
            wasFedExLongBarcode(ai?.trackingNumber) -> "FedEx"
            fromBarcode && wasFedExLongBarcode(barcodeTracking) -> "FedEx"
            else -> ""
        }
    }
    val (id, name) = resolveCustomerFromAnalyze(ai?.customerCode, ai?.customerName, customers)
    return LabelResult(
        tracking = tracking,
        carrier = carrier,
        customer = id?.let { CustomerRef(it, name) },
        source = if (fromBarcode) "Barcode" else "AI"
    )
}
