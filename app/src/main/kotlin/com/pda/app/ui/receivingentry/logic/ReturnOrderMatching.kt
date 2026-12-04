package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine

const val UNMATCHED = "Unmatched"
private const val UNKNOWN_SKU = "UNKNOWN"
private val WS = Regex("\\s+")

private fun normSn(s: String?) = (s ?: "").replace(WS, "").uppercase()
private fun normSku(s: String?) = (s ?: "").trim().lowercase()
private fun isUnknownSku(s: String?) = (s ?: "").trim().uppercase() == UNKNOWN_SKU

/**
 * 设了固定客户 A 时，退货单候选只保留客户是 A 或没有客户的（设置页设计 §3.7）：
 * 自动匹配不看客户，后端也不查，别人的退货单行不能挂到按 A 收的单件上。[fixed] 为 null（「全部」）时原样返回。
 */
fun candidatesForFixedCustomer(candidates: List<ReturnOrderCandidate>, fixed: CustomerRef?): List<ReturnOrderCandidate> =
    if (fixed == null) candidates else candidates.filter { it.customerId == null || it.customerId == fixed.id }

/** 逐行照搬网页 findAutoMatchDetail：SN 行精确比 SN；无 SN 行要本件有 SKU，精确 SKU 优先于 UNKNOWN 通配。 */
fun findAutoMatchLine(candidates: List<ReturnOrderCandidate>, sn: String?, sku: String?): ReturnOrderLine? {
    val snN = normSn(sn)
    val skuN = normSku(sku)
    var exact: ReturnOrderLine? = null
    var wildcard: ReturnOrderLine? = null
    for (c in candidates) for (d in c.lines) {
        if (d.matchStatus != UNMATCHED) continue
        if (!d.serialNumber.isNullOrEmpty()) {
            if (normSn(d.serialNumber) == snN) return d
        } else if (skuN.isEmpty()) {
            continue
        } else if (isUnknownSku(d.sku)) {
            if (wildcard == null) wildcard = d
        } else if (normSku(d.sku) == skuN) {
            if (exact == null) exact = d
        }
    }
    return exact ?: wildcard
}

/** 保存成功后重新取候选失败时的退路：本地把用掉的行标成已匹配（设计 §6.5「按成功处理」）。 */
fun markLineUsed(candidates: List<ReturnOrderCandidate>, detailId: String): List<ReturnOrderCandidate> =
    candidates.map { c ->
        c.copy(lines = c.lines.map { if (it.detailId == detailId) it.copy(matchStatus = "Matched") else it })
    }

/** ② 的「还差 N 件」。 */
fun unmatchedLineCount(candidates: List<ReturnOrderCandidate>): Int =
    candidates.sumOf { c -> c.lines.count { it.matchStatus == UNMATCHED } }

/** 网页 agreedCandidateCustomer：所有带客户名的候选名称一致（忽略大小写）才取；PDA 另要求 id 非空。 */
fun agreedCandidateCustomer(candidates: List<ReturnOrderCandidate>): CustomerRef? {
    val named = candidates.mapNotNull { c ->
        val name = c.customerName?.trim().orEmpty()
        if (name.isEmpty()) null else c.customerId to name
    }
    if (named.isEmpty()) return null
    val first = named.first()
    if (!named.all { it.second.equals(first.second, ignoreCase = true) }) return null
    val id = first.first ?: return null
    return CustomerRef(id, first.second)
}

/** ③「退货单（单号 · 第几行）」的显示用。 */
fun lineLabel(candidates: List<ReturnOrderCandidate>, detailId: String): Pair<String, Int>? {
    for (c in candidates) {
        val idx = c.lines.indexOfFirst { it.detailId == detailId }
        if (idx >= 0) return c.number to idx + 1
    }
    return null
}
