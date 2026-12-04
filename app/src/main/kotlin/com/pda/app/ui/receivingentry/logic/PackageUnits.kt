package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.UnitRow
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository

enum class UnitPresence { HasUnits, NoUnits, Unknown }

/** 按包裹找单件：接口按 trackingNumber 包含匹配，本地按 receivingItemId 过滤，翻页按返回的 total。 */
object PackageUnits {
    /** 安全上限：5000 条还没翻完就按「查不完」处理。 */
    const val MAX_PAGES = 50

    private suspend fun page(repo: ReceivingEntryRepository, warehouseId: Int, tracking: String, serial: String?, page: Int): UnitPage? =
        (repo.searchUnits(warehouseId, tracking, serial, page).awaitResult() as? NetworkResult.Success)?.data

    private fun isLast(data: UnitPage, page: Int) =
        data.items.isEmpty() || page * ReceivingEntryRepository.UNIT_PAGE_SIZE >= data.total

    /** 找到一条就停（HasUnits）；翻完都没有才 NoUnits；失败或超过上限 Unknown（改客户时按禁止处理）。 */
    suspend fun presence(repo: ReceivingEntryRepository, warehouseId: Int, tracking: String, receivingItemId: Int): UnitPresence {
        for (p in 1..MAX_PAGES) {
            val data = page(repo, warehouseId, tracking, null, p) ?: return UnitPresence.Unknown
            if (data.items.any { it.receivingItemId == receivingItemId }) return UnitPresence.HasUnits
            if (isLast(data, p)) return UnitPresence.NoUnits
        }
        return UnitPresence.Unknown
    }

    /** 本包裹的全部单件（可加 serial 过滤）；失败或超过上限返回 null。 */
    suspend fun collect(
        repo: ReceivingEntryRepository,
        warehouseId: Int,
        tracking: String,
        serial: String?,
        receivingItemId: Int
    ): List<UnitRow>? {
        val out = mutableListOf<UnitRow>()
        for (p in 1..MAX_PAGES) {
            val data = page(repo, warehouseId, tracking, serial, p) ?: return null
            out += data.items.filter { it.receivingItemId == receivingItemId }
            if (isLast(data, p)) return out
        }
        return null
    }
}
