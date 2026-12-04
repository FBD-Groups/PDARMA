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
private val LETTER_OR_DIGIT = Regex("[\\p{L}\\p{N}]")
private val AI_PLACEHOLDERS = setOf("N/A", "NA", "NONE", "NULL", "UNKNOWN", "NOT VISIBLE", "NOT AVAILABLE")

/** AI 读不到时常回「N/A」「Not visible」之类的占位文字：去首尾空白后当没给。 */
internal fun normalizeAiValue(raw: String?): String? {
    val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (v.uppercase() in AI_PLACEHOLDERS || !LETTER_OR_DIGIT.containsMatchIn(v)) return null
    return v
}

/** 按拍摄顺序合并：条码取并集；AI 每个字段取第一张有效值的（先到的不被后到的空值 / 占位值覆盖）。 */
fun resolveProductCodes(photos: List<PhotoRecognition>, tracking: String?): ResolvedCodes {
    val classified = classifyBarcodes(photos.flatMap { it.barcodes }, tracking)
    fun firstAi(pick: (ProductAnalysis) -> String?): String? =
        photos.firstNotNullOfOrNull { p -> p.ai?.let(pick) }

    var upc = classified.upc
    var ean = classified.ean
    val aiUpc = firstAi { it.upcCode?.trim()?.takeIf { v -> v.matches(AI_UPC) } }
    if (upc == null && ean == null && aiUpc != null) {
        if (aiUpc.length == 13) ean = aiUpc else upc = aiUpc
    }
    return ResolvedCodes(
        // SN 和条码候选同一条长度下限（设计 §6.2 第 1 点「少于 6 位的」）。
        serial = pickSerial(firstAi { normalizeAiValue(it.serialNumber)?.takeIf { v -> v.length >= MIN_SERIAL_LENGTH } }, classified.serialCandidates),
        upc = upc,
        ean = ean,
        aiSku = firstAi { normalizeAiValue(it.sku) },
        aiCondition = firstAi { normalizeAiValue(it.condition) }
    )
}

/**
 * 设计 §6.2 第 3 点：AI 给了 SN → 条码里只差大小写 / 空格 / O-0 / I-1 的用条码值，否则用 AI 值；
 * AI 没给 → 条码候选只剩一个才用，多个不猜。
 */
fun pickSerial(aiSerial: String?, candidates: List<String>): String? {
    val ai = normalizeAiValue(aiSerial)
    if (ai != null) return candidates.firstOrNull { looseSerialKey(it) == looseSerialKey(ai) } ?: ai
    return candidates.singleOrNull()
}

internal fun looseSerialKey(s: String): String =
    s.replace(WHITESPACE, "").uppercase().replace('O', '0').replace('I', '1')
