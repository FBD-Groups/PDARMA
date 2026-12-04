package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitRow
import com.pda.app.data.repository.ReceivingEntryRepository
import java.time.LocalDateTime

sealed interface SerialCheck {
    /** 「这个 SN 已经在本包裹里（HH:mm 录入），是刚才超时那次存上的吗？」 */
    data class SameSerialFound(val unit: UnitRow) : SerialCheck
    /** 没存上：回 ③ 提示「上次没存上，请重新保存」。 */
    data object NotFound : SerialCheck
    data object QueryFailed : SerialCheck
}

data class RecentUnits(val recent: List<UnitRow>, val knownIds: Set<String>)

sealed interface ResaveOutcome {
    data class Saved(val returnOrderAttached: Boolean) : ResaveOutcome
    /** 出现了打开窗口时没见过的本包裹单件：不保存，刷新列表再问一次。 */
    data class NewUnitAppeared(val unit: UnitRow, val units: RecentUnits) : ResaveOutcome
    /** 重查单件失败：不保存，「查不到单件列表，请重试」。 */
    data object QueryFailed : ResaveOutcome
    /** 又是超时 / 502-504 / 403：仍然不确定，这次请求成为新的「超时的那次」。 */
    data class StillUncertain(val pending: UncertainSave) : ResaveOutcome
    /** 「退货单那一行已经被匹配，上次很可能已经存上了」：按钮「已保存，下一件」（默认）和「不挂退货单保存」。 */
    data class ProbablySaved(val pending: UncertainSave) : ResaveOutcome
    /** 说明不了存没存上：显示后端原文（没有原文时为空串），按钮同上但都不设默认。 */
    data class Neutral(val pending: UncertainSave, val message: String) : ResaveOutcome
    /** 确定的错误：不确定结束，按 §6.6 处理。 */
    data class Failed(val failure: SaveFailure) : ResaveOutcome
}

private val WS = Regex("\\s+")
private fun normSerial(s: String) = s.replace(WS, "").uppercase()

class UncertainSaveVerifier(
    private val warehouseId: Int,
    private val repo: ReceivingEntryRepository
) {
    /** 有 SN：加 serialNumber 查（包含匹配），再按 SN 精确比较（后端重复检查是精确相等）。 */
    suspend fun checkSerial(p: UncertainSave): SerialCheck {
        val raw = p.draft.serial?.trim()?.takeIf { it.isNotEmpty() } ?: return SerialCheck.NotFound
        val key = normSerial(raw)
        val units = PackageUnits.collect(repo, warehouseId, p.tracking, raw, p.draft.receivingItemId)
            ?: return SerialCheck.QueryFailed
        return units.firstOrNull { normSerial(it.serialNumber.orEmpty()) == key }
            ?.let { SerialCheck.SameSerialFound(it) } ?: SerialCheck.NotFound
    }

    /** 没有 SN：本包裹最新 3 条 + 全部单件 ID（「重新保存」按 ID 比较）。失败返回 null。 */
    suspend fun loadUnits(p: UncertainSave): RecentUnits? =
        PackageUnits.collect(repo, warehouseId, p.tracking, null, p.draft.receivingItemId)?.let(::recentOf)

    /**
     * 「重新保存」（withReturnOrder = 超时那次请求有没有带行）和「不挂退货单保存」（withReturnOrder = false）。
     * 先重查单件：出现新 ID 就不保存。
     */
    suspend fun resave(p: UncertainSave, knownIds: Set<String>, withReturnOrder: Boolean): ResaveOutcome {
        val units = PackageUnits.collect(repo, warehouseId, p.tracking, null, p.draft.receivingItemId)
            ?: return ResaveOutcome.QueryFailed
        val fresh = units.filter { it.id !in knownIds }
        if (fresh.isNotEmpty()) {
            return ResaveOutcome.NewUnitAppeared(fresh.maxBy { it.createdAt ?: LocalDateTime.MIN }, recentOf(units))
        }
        val withRo = withReturnOrder && p.draft.returnOrderDetailId != null
        val next = p.copy(lastRequestHadReturnOrder = withRo)
        return when (val r = submitUnit(repo, next, withRo)) {
            SaveResponse.Created -> ResaveOutcome.Saved(withRo)
            SaveResponse.Uncertain -> ResaveOutcome.StillUncertain(next)
            is SaveResponse.Rejected -> when {
                r.code == 403 -> ResaveOutcome.StillUncertain(next)
                r.code == 401 -> ResaveOutcome.Failed(SaveFailure.SessionExpired)
                withRo && r.code == 409 -> when (classifyRoResaveConflict(r.message)) {
                    RoResaveConflict.ProbablySaved -> ResaveOutcome.ProbablySaved(next)
                    RoResaveConflict.NotSaved -> ResaveOutcome.Failed(SaveFailure.Other(r.message.trim()))
                    RoResaveConflict.PackageGone -> ResaveOutcome.Failed(SaveFailure.PackageGone)
                    // 没有后端原文时给空串，界面换成本地化的「说明不了」提示。
                    RoResaveConflict.Neutral -> ResaveOutcome.Neutral(next, if (r.fromServer) r.message.trim() else "")
                }
                else -> ResaveOutcome.Failed(classifySaveFailure(r.code, r.message, r.fromServer))
            }
        }
    }

    private fun recentOf(units: List<UnitRow>) = RecentUnits(
        recent = units.sortedByDescending { it.createdAt ?: LocalDateTime.MIN }.take(3),
        knownIds = units.map { it.id }.toSet()
    )
}
