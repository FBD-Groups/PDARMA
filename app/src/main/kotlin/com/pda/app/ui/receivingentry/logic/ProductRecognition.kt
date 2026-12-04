package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.ProductAnalysis

/** 一张产品类照片的识别结果。外箱类照片不做产品识别（设计 §6.2 第 4 点），不进这个列表。 */
data class PhotoRecognition(
    val barcodes: List<ScannedBarcode> = emptyList(),
    val ai: ProductAnalysis? = null
)

data class ResolvedCodes(
    val serial: String?,
    val upc: String?,
    val ean: String?,
    /** 只在没有确定产品时用来查 product-match；产品确定后保存发产品资料的 SKU（设计 §6.2）。 */
    val aiSku: String?,
    val aiCondition: String?
)

private val AI_UPC = Regex("^\\d{12,13}$")
private val WHITESPACE = Regex("\\s+")

/** 按拍摄顺序合并：条码取并集；AI 每个字段取第一张有值的（先到的不被后到的空值覆盖）。 */
fun resolveProductCodes(photos: List<PhotoRecognition>, tracking: String?): ResolvedCodes {
    val classified = classifyBarcodes(photos.flatMap { it.barcodes }, tracking)
    fun firstAi(pick: (ProductAnalysis) -> String?): String? =
        photos.firstNotNullOfOrNull { p -> p.ai?.let(pick)?.trim()?.takeIf { it.isNotEmpty() } }

    var upc = classified.upc
    var ean = classified.ean
    val aiUpc = firstAi { it.upcCode }?.takeIf { it.matches(AI_UPC) }
    if (upc == null && ean == null && aiUpc != null) {
        if (aiUpc.length == 13) ean = aiUpc else upc = aiUpc
    }
    return ResolvedCodes(
        serial = pickSerial(firstAi { it.serialNumber }, classified.serialCandidates),
        upc = upc,
        ean = ean,
        aiSku = firstAi { it.sku },
        aiCondition = firstAi { it.condition }
    )
}

/**
 * 设计 §6.2 第 3 点：AI 给了 SN → 条码里只差大小写 / 空格 / O-0 / I-1 的用条码值，否则用 AI 值；
 * AI 没给 → 条码候选只剩一个才用，多个不猜。
 */
fun pickSerial(aiSerial: String?, candidates: List<String>): String? {
    val ai = aiSerial?.trim()?.takeIf { it.isNotEmpty() }
    if (ai != null) return candidates.firstOrNull { looseSerialKey(it) == looseSerialKey(ai) } ?: ai
    return candidates.singleOrNull()
}

internal fun looseSerialKey(s: String): String =
    s.replace(WHITESPACE, "").uppercase().replace('O', '0').replace('I', '1')
