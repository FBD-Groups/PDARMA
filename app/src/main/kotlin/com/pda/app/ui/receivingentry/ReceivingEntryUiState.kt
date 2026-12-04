package com.pda.app.ui.receivingentry

import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.UnitRow
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.DraftCheck
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.RecentUnits
import com.pda.app.ui.receivingentry.logic.ResolvedCodes
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.UnitDraft
import com.pda.app.ui.receivingentry.logic.accessoryChecks
import com.pda.app.ui.receivingentry.logic.findAutoMatchLine
import com.pda.app.ui.receivingentry.logic.resolveProductCodes
import com.pda.app.ui.receivingentry.logic.saveBlockers
import com.pda.app.ui.receivingentry.logic.unmatchedLineCount
import java.io.File
import java.time.LocalDateTime

/** 只在 PDA 本地用来计数和显示，后端只存 URL 列表（设计 §6.5 末尾）。 */
enum class PhotoCategory { Product, Box }

/** 照片查看器里显示的一次性提示（放在状态里，由查看器显示后清掉；全局 Snackbar 在全屏查看器下面看不见）。 */
enum class PhotoNotice {
    /** 旋转失败（读不了 / 写不了图），照片保持原样。 */
    RotateFailed
}

sealed interface UploadState {
    data object Uploading : UploadState
    data class Uploaded(val url: String) : UploadState
    data object Failed : UploadState
}

/** 这一件的一张照片。识别结果跟着照片走：删掉照片，它的识别结果也一起没了。 */
data class UnitPhoto(
    val id: Long,
    val file: File,
    val category: PhotoCategory,
    val upload: UploadState = UploadState.Uploading,
    /** 产品类照片的识别结果；识别完成前为 null。外箱类不做产品识别，永远 null（设计 §6.2 第 4 点）。 */
    val recognition: PhotoRecognition? = null,
    val recognizing: Boolean = category == PhotoCategory.Product,
    /**
     * 每发起一次上传（重传、旋转后重传）+1。上传结果只落在发起它的那一版上，
     * 旧请求晚回来的结果不能盖掉新的（见 [withUploadResult]）。
     */
    val revision: Int = 0
) {
    /** 上传中不能转（转完要重传，结果会互相覆盖）；识别中也不转，识别还在读这个文件。 */
    val canRotate: Boolean get() = upload !is UploadState.Uploading && !recognizing
}

/** 把 [revision] 那一版的上传结果落到照片上；照片已经换过版本时原样返回（丢掉过期结果）。 */
fun UnitPhoto.withUploadResult(revision: Int, url: String?): UnitPhoto =
    if (this.revision != revision) this
    else copy(upload = if (url != null) UploadState.Uploaded(url) else UploadState.Failed)

data class LabelState(
    val recognizing: Boolean = false,
    val tracking: String? = null,
    val carrier: String = "",
    /** 面单 AI 识别到、并且对上了客户列表的客户（非空 id）。 */
    val customer: CustomerRef? = null,
    val source: String = "AI",
    /** 条码和 AI 都没给出 Tracking。 */
    val failed: Boolean = false
)

sealed interface PackageState {
    data object Idle : PackageState
    data object Looking : PackageState
    data class Ready(val pkg: PackageRow, val created: Boolean, val isOld: Boolean, val labelPhoto: LabelPhotoStatus) : PackageState
    /** 查询失败或超时：不自动新建，② 显示「重试」（设计 §6.1）。 */
    data class LookupFailed(val message: String) : PackageState
    data class CreateFailed(val message: String) : PackageState
}

fun PackageState.withCustomer(c: CustomerRef): PackageState =
    if (this is PackageState.Ready) copy(pkg = pkg.copy(customerId = c.id, customerName = c.name)) else this

data class ReturnOrderState(
    val loading: Boolean = false,
    val failed: Boolean = false,
    val candidates: List<ReturnOrderCandidate> = emptyList()
)

data class ProductState(
    val matching: Boolean = false,
    val matchFailed: Boolean = false,
    /** 最近一次 product-match 的候选；手选时用来判断条码保留还是清掉（设计 §6.2）。 */
    val matches: List<ProductCandidate> = emptyList(),
    val selected: ProductCandidate? = null,
    val pickedManually: Boolean = false,
    /** 手选的产品不在条码候选里，UPC / EAN 被清掉。 */
    val codesCleared: Boolean = false,
    val accessories: AccessoryRequirement? = null,
    val accessoriesLoading: Boolean = false
)

/** ③a 客户标签能不能改（设计 §4 ③a「判断方法」）。 */
enum class CustomerLock { Unknown, Checking, Allowed, Locked }

data class PickState(
    val customerLock: CustomerLock = CustomerLock.Unknown,
    val products: List<ProductCandidate> = emptyList(),
    val productsLoading: Boolean = false,
    val productsFailed: Boolean = false
)

enum class SavePhase { Idle, WaitingUploads, Checking, Saving, Verifying }

enum class NextAction { NextUnit, NextPackage }

enum class PickTab { Customer, Product }

/** 核对窗口（没有 SN）里列表上方的提示。 */
sealed interface UncertainHint {
    data object None : UncertainHint
    data class NewUnitAppeared(val time: LocalDateTime?) : UncertainHint
    data object QueryFailed : UncertainHint
    /** 「退货单那一行已经被匹配，上次很可能已经存上了」：按钮「已保存」（默认）和「不挂退货单保存」。 */
    data object ProbablySaved : UncertainHint
    /** 其他退货单 409：显示后端原文（为空时显示本地化的「说明不了」），两个按钮都不设默认。 */
    data class Neutral(val message: String) : UncertainHint
}

sealed interface EntryDialog {
    data class Alerts(val prompts: List<AlertPrompt>) : EntryDialog
    data class SerialFound(val unit: UnitRow) : EntryDialog
    data object SerialQueryFailed : EntryDialog
    /** units 为 null 表示单件列表没查到。 */
    data class NoSerial(val units: RecentUnits?, val hint: UncertainHint) : EntryDialog
    /**
     * 设了固定客户，查到的包裹却是别的客户（设置页设计 §3.5）。不能点外面关掉。
     * checking：点了「是，改成 A」，正在查包裹有没有单件，两个按钮都不能点。
     */
    data class FixedCustomerMismatch(val packageCustomer: CustomerRef, val fixed: CustomerRef, val checking: Boolean = false) : EntryDialog
}

/** 一次性提示（Snackbar）。文字在界面层按语言取，见 ReceivingEntryComponents.kt 的 text()。 */
sealed interface EntryMessage {
    data object Saved : EntryMessage
    data object SavedReturnOrderMissing : EntryMessage
    data class CustomerConflict(val name: String) : EntryMessage
    data object CustomerChangeBlocked : EntryMessage
    data object ErrNoCustomer : EntryMessage
    data object ErrProductNotFound : EntryMessage
    data object ErrProductAmbiguous : EntryMessage
    data object ErrNoCode : EntryMessage
    data object ErrAccessories : EntryMessage
    data object PackageGoneSwitched : EntryMessage
    /** 包裹已作废，按原 Tracking 重新找 / 建包裹也失败了。 */
    data object PackageGoneRelocateFailed : EntryMessage
    data object ErrServer : EntryMessage
    data object ErrNetwork : EntryMessage
    data object ErrNoPermission : EntryMessage
    data object NotSavedRetry : EntryMessage
    data class DuplicateSerial(val serial: String) : EntryMessage
    /** 固定客户不一致、员工点「是」，但包裹已有单件。 */
    data object FixedCustomerLocked : EntryMessage
    /** 固定客户不一致、员工点「是」，查单件失败：包裹已放弃，回到 ①。 */
    data object FixedCheckFailed : EntryMessage
    /** 固定客户下保存时发现包裹刚有人收了单件、客户改不了：这件没保存，已退回 ①。 */
    data object FixedCustomerChangeBlocked : EntryMessage
    /** 只放后端错误体里的原文（后端本身是中文的提示，或者没法归类的 400 / 409）；兜底 / 异常文字不能放这里。 */
    data class Text(val value: String) : EntryMessage
}

sealed interface EntryEvent {
    /** 保存成功，下一件：回到 ②。 */
    data object GoProduct : EntryEvent
    /** 保存成功，换包裹：回到 ①。 */
    data object GoLabel : EntryEvent
    data class OpenPick(val tab: PickTab) : EntryEvent
    data class Message(val message: EntryMessage) : EntryEvent
}

data class ReceivingEntryUiState(
    /** 设置里的产品收货固定客户，进入时读一次，本次进入期间不变；null =「全部（自动识别）」。换包裹也保留。 */
    val fixedCustomer: CustomerRef? = null,
    val label: LabelState = LabelState(),
    val pkg: PackageState = PackageState.Idle,
    /** 横幅预览：只按 Tracking 查，没有「知道了」、不 acknowledge（设计 §6.7 规则 1）。 */
    val alertPreview: ReceivingAlertInfo? = null,
    val returnOrders: ReturnOrderState = ReturnOrderState(),
    val customer: ChosenCustomer? = null,
    val customerChangedByOperator: Boolean = false,
    /** 本次在这个包裹上保存成功的件数，纯本地计数，换包裹清零（设计 §6.1 第 5 点）。 */
    val savedOnPackage: Int = 0,
    val photos: List<UnitPhoto> = emptyList(),
    val category: PhotoCategory = PhotoCategory.Product,
    val product: ProductState = ProductState(),
    val conditions: List<ConditionOption> = emptyList(),
    /** 选中选项的 name（提交用 name，设计 §6.4）。 */
    val condition: String? = null,
    /** 员工点过状况就不再按 AI 预选覆盖。 */
    val conditionTouched: Boolean = false,
    val accessoryAnswers: Map<String, Boolean> = emptyMap(),
    /** 配件没点完就保存，或后端说配件未确认：配件区标红。 */
    val accessoryError: Boolean = false,
    val savePhase: SavePhase = SavePhase.Idle,
    val dialog: EntryDialog? = null,
    val pick: PickState = PickState(),
    val photoNotice: PhotoNotice? = null
) {
    val packageRow: PackageRow? get() = (pkg as? PackageState.Ready)?.pkg
    /** ③a 提供的页签：固定客户时客户不能改，只剩产品（设置页设计 §3.6）。 */
    val pickTabs: List<PickTab> get() = if (fixedCustomer != null) listOf(PickTab.Product) else PickTab.entries
    /** 客户不一致的确认窗口开着：② 不能拍产品。 */
    val awaitingFixedConfirm: Boolean get() = dialog is EntryDialog.FixedCustomerMismatch
    val packageCustomer: CustomerRef? get() = packageRow?.let { p -> p.customerId?.let { CustomerRef(it, p.customerName.orEmpty()) } }
    val codes: ResolvedCodes get() = resolveProductCodes(photos.mapNotNull { it.recognition }, label.tracking)
    val serial: String? get() = codes.serial
    val upc: String? get() = if (product.codesCleared) null else codes.upc
    val ean: String? get() = if (product.codesCleared) null else codes.ean
    val productPhotos: Int get() = photos.count { it.category == PhotoCategory.Product }
    val boxPhotos: Int get() = photos.size - productPhotos
    val recognizingPhotos: Boolean get() = photos.any { it.recognizing }
    val returnOrderLine: ReturnOrderLine? get() = findAutoMatchLine(returnOrders.candidates, serial, product.selected?.sku)
    val unmatchedLines: Int get() = unmatchedLineCount(returnOrders.candidates)
    /**
     * ③ 的「下一件」只在识别出退货单、而且这一件存完后退货单还有没收的件时出现：
     * 所有候选退货单的行加起来至少 2 行，扣掉这一件要挂的那行后还剩没匹配的行。否则只有「保存」（存完换包裹）：
     * 没有退货单的包裹一次进来收一件（设计 §4 ③）。候选还在查、或者查失败时为 false（③ 另有提示和「重试」）。
     */
    val hasMoreOnReturnOrder: Boolean
        get() {
            val totalLines = returnOrders.candidates.sumOf { it.lines.size }
            val remaining = unmatchedLines - (if (returnOrderLine != null) 1 else 0)
            return totalLines >= 2 && remaining >= 1
        }
    val blockers: List<SaveBlocker>
        get() = saveBlockers(
            DraftCheck(
                hasPackage = packageRow != null,
                hasPhotos = photos.isNotEmpty(),
                customerId = customer?.customer?.id,
                productId = product.selected?.productId,
                accessoriesRequired = product.accessories?.confirmRequired == true,
                accessoryIds = product.accessories?.accessories.orEmpty().map { it.id },
                accessoryAnswers = accessoryAnswers,
                photoUploadFailed = photos.any { it.upload is UploadState.Failed }
            )
        )
}

/** 点保存时组装草稿。没有包裹返回 null（保存拦截项里已有 NoPackage）。 */
fun ReceivingEntryUiState.toDraft(): UnitDraft? {
    val row = packageRow ?: return null
    return UnitDraft(
        receivingItemId = row.receivingItemId,
        tracking = row.trackingNumber,
        customer = customer?.customer,
        customerChangedByOperator = customerChangedByOperator,
        serial = serial,
        upc = upc,
        ean = ean,
        productId = product.selected?.productId,
        productSku = product.selected?.sku,
        condition = condition,
        photoUrls = photos.mapNotNull { (it.upload as? UploadState.Uploaded)?.url },
        accessoryChecks = accessoryChecks(product.accessories, accessoryAnswers),
        returnOrderDetailId = returnOrderLine?.detailId
    )
}
