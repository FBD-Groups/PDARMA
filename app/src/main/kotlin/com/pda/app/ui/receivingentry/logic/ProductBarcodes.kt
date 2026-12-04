package com.pda.app.ui.receivingentry.logic

/** 与 ML Kit 无关的条码格式；ML Kit 的格式常量在 MlKitBarcodeDecoder 里转换过来。 */
enum class BarcodeKind {
    UPC_A, UPC_E, EAN_13, EAN_8,
    CODE_128, CODE_39, CODE_93, ITF, CODABAR,
    QR_CODE, DATA_MATRIX, PDF417, AZTEC, OTHER
}

data class ScannedBarcode(val value: String, val kind: BarcodeKind)

data class ClassifiedBarcodes(val upc: String?, val ean: String?, val serialCandidates: List<String>)

private val LINEAR_KINDS = setOf(BarcodeKind.CODE_128, BarcodeKind.CODE_39, BarcodeKind.CODE_93, BarcodeKind.ITF, BarcodeKind.CODABAR)
internal const val MIN_SERIAL_LENGTH = 6
private val DIGITS = Regex("^\\d+$")

/**
 * 设计 §6.2：UPC-A → upc；UPC-E 展开成 UPC-A → upc；EAN-13 / EAN-8 → ean。
 * SN 候选只看一维码，排除网址、GS1 串、少于 6 位、和本件 UPC / EAN / 包裹 Tracking 相同的值。
 */
fun classifyBarcodes(codes: List<ScannedBarcode>, tracking: String?): ClassifiedBarcodes {
    fun firstDigits(kind: BarcodeKind) =
        codes.firstOrNull { it.kind == kind && it.value.trim().matches(DIGITS) }?.value?.trim()

    val upc = firstDigits(BarcodeKind.UPC_A)
        ?: codes.asSequence().filter { it.kind == BarcodeKind.UPC_E }.mapNotNull { expandUpcE(it.value.trim()) }.firstOrNull()
    val ean = firstDigits(BarcodeKind.EAN_13) ?: firstDigits(BarcodeKind.EAN_8)
    val excluded = listOfNotNull(upc, ean, tracking?.trim()?.takeIf { it.isNotEmpty() })
        .map { it.uppercase() }.toSet()
    val serials = codes.asSequence()
        .filter { it.kind in LINEAR_KINDS }
        .map { it.value.trim() }
        .filter { it.length >= MIN_SERIAL_LENGTH }
        .filterNot { it.uppercase() in excluded }
        .filterNot { looksLikeUrl(it) || looksLikeGs1(it) }
        .distinct()
        .toList()
    return ClassifiedBarcodes(upc, ean, serials)
}

internal fun looksLikeUrl(v: String) = v.contains("://") || v.startsWith("www.", ignoreCase = true)

internal fun looksLikeGs1(v: String) = v.startsWith("]C1") || v.contains('\u001D')

/**
 * UPC-E → 12 位 UPC-A。ML Kit 实际返回几位没核实（设计 §11 第 6 条），按长度兼容：
 * 12 位原样；8 位（数制位 + 6 位 + 校验位）展开后校验位必须一致；7 位首位是 0/1 才当「数制位 + 6 位」；6 位数制位按 0。
 */
fun expandUpcE(raw: String): String? {
    if (!raw.matches(DIGITS)) return null
    return when (raw.length) {
        12 -> raw
        8 -> {
            val ns = raw[0]
            if (ns != '0' && ns != '1') return null
            val full = withCheckDigit(expandBody(ns, raw.substring(1, 7)))
            if (full.last() == raw.last()) full else null
        }
        7 -> {
            val ns = raw[0]
            if (ns != '0' && ns != '1') return null
            withCheckDigit(expandBody(ns, raw.substring(1)))
        }
        6 -> withCheckDigit(expandBody('0', raw))
        else -> null
    }
}

/** 数制位 + 中间 6 位 → UPC-A 前 11 位（标准展开规则，按第 6 位分四种）。 */
private fun expandBody(ns: Char, d: String): String = when (d[5]) {
    '0', '1', '2' -> "$ns${d[0]}${d[1]}${d[5]}0000${d[2]}${d[3]}${d[4]}"
    '3' -> "$ns${d[0]}${d[1]}${d[2]}00000${d[3]}${d[4]}"
    '4' -> "$ns${d[0]}${d[1]}${d[2]}${d[3]}00000${d[4]}"
    else -> "$ns${d[0]}${d[1]}${d[2]}${d[3]}${d[4]}0000${d[5]}"
}

private fun withCheckDigit(body11: String): String {
    var sum = 0
    body11.forEachIndexed { i, c -> sum += (c - '0') * (if (i % 2 == 0) 3 else 1) }
    return body11 + ('0' + (10 - sum % 10) % 10)
}
