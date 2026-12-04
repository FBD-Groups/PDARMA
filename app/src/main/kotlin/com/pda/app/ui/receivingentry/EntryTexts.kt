package com.pda.app.ui.receivingentry

import com.pda.app.ui.i18n.AppStrings
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
private val MMDD = DateTimeFormatter.ofPattern("MM-dd")

fun LocalDateTime?.hhmm(): String = this?.format(HHMM) ?: "--:--"
fun LocalDateTime?.mmdd(): String = this?.format(MMDD) ?: "--"

fun PhotoNotice.text(s: AppStrings): String = when (this) {
    PhotoNotice.RotateFailed -> s.rcv_rotateFailed
}

fun EntryMessage.text(s: AppStrings): String = when (this) {
    EntryMessage.Saved -> s.rcv_saved
    EntryMessage.SavedReturnOrderMissing -> s.rcv_savedReturnOrderMissing
    is EntryMessage.CustomerConflict -> s.rcv_customerConflict(name)
    EntryMessage.CustomerChangeBlocked -> s.rcv_customerChangeBlocked
    EntryMessage.ErrNoCustomer -> s.rcv_errNoCustomer
    EntryMessage.ErrProductNotFound -> s.rcv_errProductNotFound
    EntryMessage.ErrProductAmbiguous -> s.rcv_errProductAmbiguous
    EntryMessage.ErrNoCode -> s.rcv_errNoCode
    EntryMessage.ErrAccessories -> s.rcv_errAccessories
    EntryMessage.PackageGoneSwitched -> s.rcv_errPackageGone
    EntryMessage.PackageGoneRelocateFailed -> s.rcv_errPackageGoneRelocateFailed
    EntryMessage.ErrServer -> s.rcv_errServer
    EntryMessage.ErrNetwork -> s.rcv_errNetwork
    EntryMessage.ErrNoPermission -> s.rcv_errNoPermission
    EntryMessage.NotSavedRetry -> s.rcv_notSavedRetry
    is EntryMessage.DuplicateSerial -> s.rcv_duplicateSerial(serial)
    EntryMessage.FixedCustomerLocked -> s.rcv_fixedCustomerLocked
    EntryMessage.FixedCheckFailed -> s.rcv_fixedCheckFailed
    EntryMessage.FixedCustomerChangeBlocked -> s.rcv_fixedCustomerChangeBlocked
    is EntryMessage.Text -> value
}

/** [fixedCustomer] 为 true 时客户不由员工选：缺客户只可能是包裹还没到，缺产品只提示产品。 */
fun SaveBlocker.text(s: AppStrings, fixedCustomer: Boolean = false): String = when (this) {
    SaveBlocker.NoPackage -> s.rcv_blockNoPackage
    SaveBlocker.NoPhotos -> s.rcv_blockNoPhotos
    SaveBlocker.MissingCustomer -> if (fixedCustomer) s.rcv_fixedWaitingPackage else s.rcv_blockCustomerProduct
    SaveBlocker.MissingProduct -> if (fixedCustomer) s.rcv_blockProduct else s.rcv_blockCustomerProduct
    SaveBlocker.AccessoriesIncomplete -> s.rcv_blockAccessories
    SaveBlocker.PhotoUploadFailed -> s.rcv_blockPhotoUpload
}
