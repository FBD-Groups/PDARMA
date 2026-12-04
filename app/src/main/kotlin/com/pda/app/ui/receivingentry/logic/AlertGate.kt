package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ReceivingAlertInfo

/**
 * 精确查询里缺的 SN / RMA 传这个不可能出现的值：查询接口对传了的字段是「等于它或规则为空」，
 * 这样只剩「规则为空」的提醒，和后端保存时自动流转的条件一致（设计 §6.7）。
 */
const val ALERT_NONE_PLACEHOLDER = "__PDA_NONE__"

enum class AlertRole {
    /** C：后端这次保存会关掉的那条；确认后保存成功要 acknowledge。 */
    Closes,
    /** W：绑定了别的 SN / RMA，本次保存不会关它；确认后照样记下（同一件重试不再弹），但永远不 acknowledge。 */
    Other
}

data class AlertPrompt(val alert: ReceivingAlertInfo, val role: AlertRole)

data class ConfirmedAlert(val id: String, val role: AlertRole)

sealed interface AlertDecision {
    data class Proceed(val ackId: String?) : AlertDecision
    /** 只列还没以同样身份确认过的提醒。 */
    data class Confirm(val prompts: List<AlertPrompt>) : AlertDecision
}

/** 查询失败当作没有提醒（规则 5）；精确查询失败时 W 照样显示但不 acknowledge。 */
fun decideAlerts(
    exact: NetworkResult<ReceivingAlertInfo?>,
    wide: NetworkResult<ReceivingAlertInfo?>,
    confirmed: Set<ConfirmedAlert>
): AlertDecision {
    val c = (exact as? NetworkResult.Success)?.data
    val w = (wide as? NetworkResult.Success)?.data?.takeIf { it.id != c?.id }
    val prompts = listOfNotNull(
        c?.let { AlertPrompt(it, AlertRole.Closes) },
        w?.let { AlertPrompt(it, AlertRole.Other) }
    )
    val pending = prompts.filterNot { ConfirmedAlert(it.alert.id, it.role) in confirmed }
    return if (pending.isEmpty()) AlertDecision.Proceed(c?.id) else AlertDecision.Confirm(pending)
}
