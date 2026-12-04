package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.customerRef
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

sealed interface SaveStep {
    /** returnOrderAttached：真正存上的那次请求带了退货单行。false 且草稿有行 → 提示「退货单没挂上」。 */
    data class Saved(val returnOrderAttached: Boolean, val ackAlertId: String?) : SaveStep
    /** 包裹客户已是别人：改用它，按它重新查产品 / 状况 / 配件，停在 ③。 */
    data class CustomerConflict(val customer: CustomerRef) : SaveStep
    /** 「这个包裹刚有人收了货，改客户请到网页端」。dbCustomer：刚读到的包裹客户，ViewModel 退回用它。 */
    data class CustomerChangeBlocked(val dbCustomer: CustomerRef?) : SaveStep
    data class ConfirmAlerts(val prompts: List<AlertPrompt>) : SaveStep
    data class Failed(val failure: SaveFailure) : SaveStep
    /** 结果不确定，进核对窗口（[UncertainSaveVerifier]）。 */
    data class Uncertain(val pending: UncertainSave) : SaveStep
    /** 读 / 写包裹失败等，保存还没发出去。 */
    data class Error(val message: String, val code: Int? = null) : SaveStep
}

/** 「结果不确定」的上下文。lastRequestHadReturnOrder：超时的那次请求本身有没有带退货单行（设计 §6.5）。 */
data class UncertainSave(
    val draft: UnitDraft,
    val customerName: String,
    val carrier: String?,
    /** 数据库里的包裹 Tracking，核对窗口按它查单件。 */
    val tracking: String,
    val lastRequestHadReturnOrder: Boolean,
    val ackAlertId: String?
)

/** 发一次保存请求，返回三类结果之一。 */
internal suspend fun submitUnit(repo: ReceivingEntryRepository, ctx: UncertainSave, withReturnOrder: Boolean): SaveResponse {
    val req = buildUnitRequest(ctx.draft, ctx.customerName, ctx.carrier, withReturnOrder && ctx.draft.returnOrderDetailId != null)
    return (repo.matchAndReceive(req).awaitResult() as? NetworkResult.Success)?.data
        ?: SaveResponse.Rejected(0, "Save failed", fromServer = false)
}

class SaveCoordinator(
    private val warehouseId: Int,
    private val repo: ReceivingEntryRepository,
    private val retryDelayMs: Long = UNCERTAIN_RETRY_DELAY_MS
) {
    companion object {
        /** 有 SN 时等 3 秒再自动重试一次，让可能还在执行的原请求先结束（设计 §6.5）。 */
        const val UNCERTAIN_RETRY_DELAY_MS = 3_000L
    }

    /**
     * @param confirmed 当前这一件已经点过「知道了」的提醒（id + 身份）。
     * @param savedOnPackageThisSession 本次在这个包裹上保存成功过（含按「已保存」处理的）。
     * @param onSubmitting 提醒检查通过、即将发保存请求时回调：③ 按钮行上方的进度行从「检查收货提醒…」换成「保存中…」（设计 §6.7 规则 2）。
     */
    suspend fun save(
        draft: UnitDraft,
        confirmed: Set<ConfirmedAlert>,
        savedOnPackageThisSession: Boolean,
        onSubmitting: () -> Unit = {}
    ): SaveStep {
        // 草稿没有客户也照样读包裹：数据库已有客户时改用它（设计 §6.5 第 2 步），两边都没有才算缺客户。
        val draftCustomer = draft.customer
        var pkg = when (val r = repo.getPackage(draft.receivingItemId).awaitResult()) {
            is NetworkResult.Success -> r.data
            is NetworkResult.Error ->
                return if (r.code == 404) SaveStep.Failed(SaveFailure.PackageGone) else SaveStep.Error(r.message, r.code)
            NetworkResult.Loading -> return SaveStep.Error("")
        }
        // 包裹已作废：任何写回之前就停下，交给 ViewModel 换包裹。
        if (pkg.status.equals("V", ignoreCase = true)) return SaveStep.Failed(SaveFailure.PackageGone)
        // decideWriteBack 只在草稿有客户时给出 Keep / Write，下面两条分支里它一定非空。
        val local = when (val d = decideWriteBack(pkg.customerRef(), draftCustomer, draft.customerChangedByOperator)) {
            WriteBackDecision.Keep -> checkNotNull(draftCustomer)
            WriteBackDecision.Missing -> return SaveStep.Failed(SaveFailure.NoCustomer)
            is WriteBackDecision.UseDb -> return SaveStep.CustomerConflict(d.customer)
            WriteBackDecision.Write -> {
                val target = checkNotNull(draftCustomer)
                if (draft.customerChangedByOperator) {
                    // 打开 ③a 和点保存之间可能有别的手机存了一件（设计 §6.5 第 2 步）。
                    val t = pkg.trackingNumber?.takeIf { it.isNotBlank() } ?: draft.tracking
                    if (savedOnPackageThisSession ||
                        PackageUnits.presence(repo, warehouseId, t, draft.receivingItemId) != UnitPresence.NoUnits
                    ) return SaveStep.CustomerChangeBlocked(pkg.customerRef())
                }
                (repo.updatePackageCustomer(pkg, target).awaitResult() as? NetworkResult.Error)
                    ?.let { return SaveStep.Error(it.message, it.code) }
                // PUT 没有并发控制：写完再读一次，被别人改了就改用读到的（设计 §6.5）。
                pkg = when (val again = repo.getPackage(draft.receivingItemId).awaitResult()) {
                    is NetworkResult.Success -> again.data
                    is NetworkResult.Error -> return SaveStep.Error(again.message, again.code)
                    NetworkResult.Loading -> return SaveStep.Error("")
                }
                val now = pkg.customerRef()
                if (now?.id != target.id) {
                    return if (now != null) SaveStep.CustomerConflict(now) else SaveStep.Error("Customer write-back failed")
                }
                target
            }
        }

        val tracking = pkg.trackingNumber?.takeIf { it.isNotBlank() } ?: draft.tracking
        val customerName = pkg.customerName?.takeIf { it.isNotBlank() } ?: local.name
        val ackId = when (val a = checkAlerts(tracking, draft.serial, pkg.rmaNumber, confirmed)) {
            is AlertDecision.Confirm -> return SaveStep.ConfirmAlerts(a.prompts)
            is AlertDecision.Proceed -> a.ackId
        }

        onSubmitting()
        val withRo = draft.returnOrderDetailId != null
        val ctx = UncertainSave(draft, customerName, pkg.carrier, tracking, withRo, ackId)
        return when (val r = submitUnit(repo, ctx, withRo)) {
            SaveResponse.Created -> SaveStep.Saved(withRo, ackId)
            SaveResponse.Uncertain -> handleUncertain(ctx)
            is SaveResponse.Rejected -> afterRejected(ctx, r, withRo, allowAutoRetry = true)
        }
    }

    /** 精确查询（缺的传占位值）和宽查询并行，都结束后再判定（设计 §6.7 规则 2）。 */
    private suspend fun checkAlerts(tracking: String, serial: String?, rma: String?, confirmed: Set<ConfirmedAlert>): AlertDecision =
        coroutineScope {
            val sn = serial?.trim()?.takeIf { it.isNotEmpty() }
            val rmaN = rma?.trim()?.takeIf { it.isNotEmpty() }
            val exact = async { repo.matchAlertFor(tracking, sn ?: ALERT_NONE_PLACEHOLDER, rmaN ?: ALERT_NONE_PLACEHOLDER).awaitResult() }
            val wide = async { repo.matchAlertFor(tracking, sn, rmaN).awaitResult() }
            decideAlerts(exact.await(), wide.await(), confirmed)
        }

    /**
     * §6.3：带了退货单行的保存返回 400 / 409 → 去掉行再存一次。
     * allowAutoRetry = false 表示已经走过一次「不确定 → 自动重试」，这里再遇到不确定直接进核对窗口，不形成循环。
     */
    private suspend fun afterRejected(ctx: UncertainSave, r: SaveResponse.Rejected, hadRo: Boolean, allowAutoRetry: Boolean): SaveStep {
        if (hadRo && (r.code == 400 || r.code == 409)) {
            val stripped = ctx.copy(lastRequestHadReturnOrder = false)
            return when (val second = submitUnit(repo, stripped, withReturnOrder = false)) {
                SaveResponse.Created -> SaveStep.Saved(false, ctx.ackAlertId)
                SaveResponse.Uncertain -> if (allowAutoRetry) handleUncertain(stripped) else SaveStep.Uncertain(stripped)
                is SaveResponse.Rejected -> SaveStep.Failed(classifySaveFailure(second.code, second.message, second.fromServer))
            }
        }
        return SaveStep.Failed(classifySaveFailure(r.code, r.message, r.fromServer))
    }

    /**
     * §6.5「保存结果不确定」：有 SN 等 3 秒原样重试一次；SN 重复 / 再次不确定 / 403 → 核对窗口；
     * 401 → 会话过期；其他错误说明原请求没存上，不确定结束，恢复 §6.3。没有 SN 直接进核对窗口。
     */
    private suspend fun handleUncertain(ctx: UncertainSave): SaveStep {
        if (ctx.draft.serial.isNullOrBlank()) return SaveStep.Uncertain(ctx)
        delay(retryDelayMs)
        return when (val r = submitUnit(repo, ctx, ctx.lastRequestHadReturnOrder)) {
            SaveResponse.Created -> SaveStep.Saved(ctx.lastRequestHadReturnOrder, ctx.ackAlertId)
            SaveResponse.Uncertain -> SaveStep.Uncertain(ctx)
            is SaveResponse.Rejected -> when {
                r.code == 401 -> SaveStep.Failed(SaveFailure.SessionExpired)
                r.code == 403 || isDuplicateSerialMessage(r.message.trim()) -> SaveStep.Uncertain(ctx)
                else -> afterRejected(ctx, r, ctx.lastRequestHadReturnOrder, allowAutoRetry = false)
            }
        }
    }
}
