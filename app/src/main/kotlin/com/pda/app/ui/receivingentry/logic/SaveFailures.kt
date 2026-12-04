package com.pda.app.ui.receivingentry.logic

/** 保存失败（确定没存上）的分类，决定提示文字和打开哪个补选（设计 §6.6）。 */
sealed interface SaveFailure {
    data class DuplicateSerial(val message: String) : SaveFailure
    data object NoCustomer : SaveFailure
    data object ProductNotFound : SaveFailure
    data object ProductAmbiguous : SaveFailure
    data object NoProductCode : SaveFailure
    data object AccessoriesUnconfirmed : SaveFailure
    data object PackageGone : SaveFailure
    data object ServerError : SaveFailure
    data object SessionExpired : SaveFailure
    /** 状态码 0：请求没发出去 / 本地异常，没有后端文字。 */
    data object Network : SaveFailure
    data object NoPermission : SaveFailure
    /** 后端错误体里的原文（400 / 409），原样显示（设计 §6.6「其他 400 / 409」）。 */
    data class Other(val message: String) : SaveFailure
}

/** 后端固定文本的开头（英文常量见 ReceivingProductMatcher.cs:26-30）。 */
private object BackendText {
    const val NO_CODE = "UPC/EAN or SKU is required"
    const val NO_CUSTOMER = "The package has no customer"
    const val NOT_FOUND = "No active product in product master data matches"
    const val AMBIGUOUS = "Several products match"
    const val NOT_MATCHED = "The selected product does not match"
    const val ACCESSORIES = "Please confirm every accessory"
    const val VOIDED = "This receiving item has been voided"
    const val ITEM_NOT_FOUND = "Receiving item not found"
    const val RO_LINE_TAKEN = "该明细行已被匹配"
    const val RO_RECEIVED = "退货单当前为 Received"
    const val RO_LINE_RACE = "该明细行刚被他人匹配"
    const val RO_UNIT_RACE = "该收货件刚被他人匹配"
}

fun isDuplicateSerialMessage(message: String): Boolean =
    message.startsWith("SN ") && message.contains("已在本包裹录入")

/** 后端中英文混用；只有中文原文才能直接给员工看，英文的（比如字段超长）按服务器错误提示。 */
private fun hasChinese(m: String) = m.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }

private fun isPackageGone(m: String) = m.startsWith(BackendText.VOIDED) || m.startsWith(BackendText.ITEM_NOT_FOUND)

/**
 * @param fromServer message 是不是后端错误体里的原文。兜底 / 异常文字（可能是英文、异常信息）不给员工看，
 * 按状态码换成中文提示：0 → 网络，403 → 没权限，其他 → 服务器错误。后端原文不含中文时同样按状态码。
 */
fun classifySaveFailure(code: Int, message: String, fromServer: Boolean = true): SaveFailure {
    val m = message.trim()
    return when {
        code == 401 -> SaveFailure.SessionExpired
        isDuplicateSerialMessage(m) -> SaveFailure.DuplicateSerial(m)
        m.startsWith(BackendText.NO_CUSTOMER) -> SaveFailure.NoCustomer
        m.startsWith(BackendText.NOT_FOUND) || m.startsWith(BackendText.NOT_MATCHED) -> SaveFailure.ProductNotFound
        m.startsWith(BackendText.AMBIGUOUS) -> SaveFailure.ProductAmbiguous
        m.startsWith(BackendText.NO_CODE) -> SaveFailure.NoProductCode
        m.startsWith(BackendText.ACCESSORIES) -> SaveFailure.AccessoriesUnconfirmed
        isPackageGone(m) -> SaveFailure.PackageGone
        code == 500 -> SaveFailure.ServerError
        fromServer && hasChinese(m) && (code == 400 || code == 409) -> SaveFailure.Other(m)
        code == 0 -> SaveFailure.Network
        code == 403 -> SaveFailure.NoPermission
        else -> SaveFailure.ServerError
    }
}

/** 核对窗口里「带着同一行重新保存」返回 409 时的三类（设计 §6.5），外加包裹已作废。 */
enum class RoResaveConflict { ProbablySaved, NotSaved, PackageGone, Neutral }

fun classifyRoResaveConflict(message: String): RoResaveConflict {
    val m = message.trim()
    return when {
        m.startsWith(BackendText.RO_LINE_TAKEN) || m.startsWith(BackendText.RO_RECEIVED) -> RoResaveConflict.ProbablySaved
        m.startsWith(BackendText.RO_LINE_RACE) || m.startsWith(BackendText.RO_UNIT_RACE) -> RoResaveConflict.NotSaved
        isPackageGone(m) -> RoResaveConflict.PackageGone
        else -> RoResaveConflict.Neutral
    }
}
