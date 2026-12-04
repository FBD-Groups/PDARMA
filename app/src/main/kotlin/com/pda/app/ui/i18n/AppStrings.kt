package com.pda.app.ui.i18n

/**
 * All user-facing UI strings, centralized for in-app language switching.
 * One implementation per language ([EnglishStrings] / [ChineseStrings] / [SpanishStrings]).
 *
 * Out of scope (NOT translated): server-returned error messages, carrier/condition values
 * ([com.pda.app.ui.dockreceiving.CARRIERS] / CONDITIONS), and any user input (tracking
 * numbers, batch numbers, counts) — those stay digits/English in every language.
 */
interface AppStrings {
    // ── Common ──────────────────────────────────────────────────────────────
    val common_retry: String
    val common_cancel: String
    val common_back: String          // contentDescription
    val common_loading: String
    val common_sessionExpired: String

    /** Shared item count: Dock status bar, Batch Detail header, Receive Report totals. */
    fun itemCount(n: Int): String
    /** Lower-bound item count ("N+") when only part of a day is loaded (Receiving Details). */
    fun itemCountAtLeast(n: Int): String

    // ── Login ───────────────────────────────────────────────────────────────
    val login_subtitle: String
    val login_username: String
    val login_password: String
    val login_showPassword: String   // contentDescription
    val login_hidePassword: String   // contentDescription
    val login_rememberCredentials: String
    val login_loginButton: String
    val login_language: String

    // ── Home ────────────────────────────────────────────────────────────────
    val home_selectWarehouse: String
    val home_switchWarehouse: String // contentDescription
    fun home_greeting(name: String): String
    val home_selectWarehouseFirst: String
    val home_noWarehouses: String
    val home_dockReceive: String
    val home_receiveReport: String
    val home_logout: String          // contentDescription
    val home_settings: String        // contentDescription
    /** 退出登录确认：「确定退出登录？」 */
    val home_logoutConfirmTitle: String
    /** 退出登录确认的确定按钮：「退出」 */
    val home_logoutConfirmOk: String

    // ── Dock Receiving ────────────────────────────────────────────────────────
    val dock_title: String
    fun dock_batchTitle(number: String): String
    val dock_inputMethod: String
    val dock_inputMethodPicture: String
    val dock_inputMethodBarcode: String
    val dock_startBatch: String
    val dock_closeBatch: String
    val dock_close: String
    val dock_confirm: String
    val dock_scanHint: String
    val dock_trackingLabel: String
    val dock_carrier: String
    val dock_customerName: String
    val dock_condition: String
    val dock_barcodeScanning: String
    val dock_barcodeOk: String
    val dock_barcodeNotFound: String
    val dock_uploading: String
    val dock_analyzing: String
    val dock_uploadFailed: String
    val dock_saved: String
    /** 自动入库成功（底部状态）。 */
    val dock_statusSuccess: String
    /** 自动入库/识别失败，提示重拍（底部状态）。 */
    val dock_statusFailure: String
    val dock_needsReview: String     // contentDescription
    val dock_noTracking: String
    val dock_cameraPermission: String
    /** Full close-batch dialog body; each language owns its word order. */
    fun dock_closeBatchPrompt(itemCount: Int, needsReviewCount: Int): String
    val dock_selectWarehouseFirst: String
    val dock_photoProcessingFailed: String
    val dock_trackingNotRecognized: String
    fun dock_batchClosed(number: String): String
    val dock_duplicateTitle: String
    fun dock_duplicateBody(tracking: String): String
    val dock_duplicateConfirm: String
    val dock_receivingAlertTitle: String
    fun dock_receivingAlertDescription(tracking: String): String
    val dock_receivingAlertConfirm: String

    // ── Batch Detail ──────────────────────────────────────────────────────────
    val batch_empty: String
    val batch_noTracking: String
    val batch_needsReview: String
    val batch_void: String
    val batch_voiding: String
    val batch_voidConfirmTitle: String
    fun batch_voidConfirmBody(tracking: String): String

    // ── Receive Report ────────────────────────────────────────────────────────
    val report_title: String
    val report_empty: String
    val report_today: String
    val report_yesterday: String
    fun report_daySummary(batches: Int, items: Int): String
    val report_tabProducts: String
    val report_productEmpty: String
    val report_productNoPermission: String
    val report_loadFailed: String
    val report_loadMore: String
    // ── Receiving Entry ───────────────────────────────────────────────────────
    val home_receivingEntry: String
    val rcv_title: String
    val rcv_stepLabel: String
    val rcv_stepProduct: String
    val rcv_stepConfirm: String
    val rcv_manualTracking: String
    val rcv_trackingInput: String
    val rcv_start: String
    val rcv_hintProduct: String
    val rcv_hintBox: String
    val rcv_categoryProduct: String
    val rcv_categoryBox: String
    val rcv_gallery: String
    val rcv_retryUpload: String      // contentDescription
    fun rcv_photoSummary(total: Int, product: Int, box: Int, max: Int): String
    fun rcv_goConfirm(n: Int): String
    val rcv_discardTitle: String
    val rcv_discardBody: String
    val rcv_discardConfirm: String
    val rcv_statusTracking: String
    val rcv_statusPackage: String
    val rcv_statusReturnOrder: String
    val rcv_statusProduct: String
    val rcv_recognizing: String
    val rcv_notFound: String
    val rcv_queryFailed: String
    val rcv_trackingNotRecognized: String
    val rcv_retakeLabel: String
    fun rcv_packageExisting(date: String, saved: Int): String
    fun rcv_packageCreated(saved: Int): String
    fun rcv_oldPackage(date: String): String
    val rcv_labelPhotoFailed: String
    fun rcv_returnOrderRemaining(number: String, remaining: Int): String
    val rcv_noReturnOrder: String
    val rcv_productAmbiguous: String
    val rcv_customerMissing: String
    val rcv_alertBanner: String
    val rcv_photos: String
    val rcv_recognized: String
    val rcv_fieldTracking: String
    val rcv_fieldPackage: String
    val rcv_fieldCustomer: String
    val rcv_fieldProduct: String
    val rcv_fieldSerial: String
    val rcv_fieldUpc: String
    val rcv_fieldReturnOrder: String
    val rcv_change: String
    fun rcv_packageNth(created: Boolean, nth: Int): String
    fun rcv_returnOrderLine(number: String, line: Int): String
    val rcv_needPick: String
    val rcv_pickCustomer: String
    val rcv_pickProduct: String
    val rcv_condition: String
    val rcv_accessories: String
    val rcv_accessoryPresent: String
    val rcv_accessoryMissing: String
    /** ③「保存」：存这一件，回 ① 换包裹。 */
    val rcv_save: String
    /** ③「下一件」：存这一件，留在同一包裹回 ②（退货单还有件没收时才出现）。 */
    val rcv_nextUnit: String
    val rcv_waitingUploads: String
    val rcv_checkingAlerts: String
    val rcv_saving: String
    /** ③ 固定区：退货单候选还在查，「下一件」「保存」先置灰。 */
    val rcv_loadingReturnOrders: String
    val rcv_blockNoPackage: String
    val rcv_blockNoPhotos: String
    val rcv_blockCustomerProduct: String
    /** 固定客户时客户不用选，只提示产品。 */
    val rcv_blockProduct: String
    val rcv_blockAccessories: String
    val rcv_blockPhotoUpload: String
    val rcv_pickTitle: String
    val rcv_tabCustomer: String
    val rcv_tabProduct: String
    val rcv_searchCustomer: String
    val rcv_searchProduct: String
    val rcv_customerLocked: String
    val rcv_customerChecking: String
    val rcv_customerWillChange: String
    val rcv_productNote: String
    val rcv_selectCustomerFirst: String
    val rcv_ok: String
    val rcv_saved: String
    val rcv_savedReturnOrderMissing: String
    fun rcv_customerConflict(name: String): String
    val rcv_customerChangeBlocked: String
    val rcv_errNoCustomer: String
    val rcv_errProductNotFound: String
    val rcv_errProductAmbiguous: String
    val rcv_errNoCode: String
    val rcv_errAccessories: String
    val rcv_errPackageGone: String
    val rcv_errServer: String
    val rcv_notSavedRetry: String
    fun rcv_duplicateSerial(sn: String): String
    val rcv_alertTitle: String
    val rcv_alertAck: String
    fun rcv_alertOther(serial: String?, rma: String?): String
    val rcv_uncertainTitle: String
    fun rcv_serialAlreadyThere(time: String): String
    /** 核对窗口「是，已保存」：按成功处理，之后去哪按员工点的是「下一件」还是「保存」。 */
    val rcv_yesSaved: String
    val rcv_no: String
    val rcv_recentUnits: String
    val rcv_noUnits: String
    /** 没有 SN 的核对窗口「已保存」：按成功处理，去向同 [rcv_yesSaved]。 */
    val rcv_alreadySaved: String
    val rcv_resave: String
    val rcv_refresh: String
    val rcv_saveWithoutReturnOrder: String
    fun rcv_newUnitAppeared(time: String): String
    val rcv_unitsQueryFailed: String
    val rcv_probablySaved: String
    val rcv_uncertainNoReason: String
    val rcv_backToConfirmLater: String
    val rcv_errNetwork: String
    val rcv_errNoPermission: String
    val rcv_errPackageGoneRelocateFailed: String
    val rcv_customerLockUnknown: String
    val rcv_customersLoadFailed: String
    val rcv_retakeLabelTitle: String
    val rcv_retakeLabelBody: String
    // ── My Receiving ──────────────────────────────────────────────────────────
    val home_todayMine: String
    val stats_title: String
    val stats_today: String
    val stats_week: String
    val stats_month: String
    /** 统计范围说明，如「12/1–12/3 · 仅统计本人录入（CA01）」；[warehouseCode] 为 null 时写「当前仓库」。 */
    fun stats_scopeNote(window: String, warehouseCode: String?): String
    val stats_items: String
    val stats_packages: String
    val stats_customers: String
    val stats_perHour: String
    val stats_byTime: String
    val stats_byCustomer: String
    val stats_recent: String
    val stats_other: String
    val stats_noCustomer: String
    val stats_empty: String
    val stats_noPermission: String
    val stats_loadFailed: String
    val stats_tapBar: String
    fun stats_barValue(label: String, count: Int): String

    // ── 设置（设置页设计 §4） ──
    val settings_title: String
    val settings_fixedCustomer: String
    val settings_customerAll: String
    val settings_searchCustomer: String
    val settings_customerLoadFailed: String
    val settings_language: String
    val settings_fixedCustomerNote: String
    /** 「客户名（代码）」：中文用全角括号，英语 / 西语用半角。 */
    fun settings_customerWithCode(name: String, code: String): String
    /** 存着的固定客户已不在在用客户列表里：「客户名（已停用）」。 */
    fun settings_customerDeactivated(name: String): String
    val settings_noMatchingCustomer: String
    val settings_saveFailed: String
    /** 搜索框清除按钮的 contentDescription。 */
    val settings_clearSearch: String

    // ── 产品收货：固定客户 ──
    fun rcv_fixedCustomerBanner(name: String): String
    val rcv_fixedMismatchTitle: String
    fun rcv_fixedMismatchBody(pkg: String, fixed: String): String
    fun rcv_fixedMismatchYes(fixed: String): String
    val rcv_fixedMismatchNo: String
    val rcv_fixedCustomerLocked: String
    /** 「是，改成 A」时查单件失败：包裹已放弃，回到 ①。 */
    val rcv_fixedCheckFailed: String
    /** 固定客户下保存时发现包裹刚有人收了单件：这件没保存，已退回 ①。 */
    val rcv_fixedCustomerChangeBlocked: String
    /** 固定客户下还没定客户（包裹查询中 / 等员工确认）时 ② ③ 的中性提示，不叫员工去选客户。 */
    val rcv_fixedWaitingPackage: String

    // ── 产品收货：照片查看器 / 大字体 ──
    /** 查看器顶栏「2 / 5 · 产品」。 */
    fun rcv_viewerCounter(index: Int, total: Int, category: String): String
    val rcv_viewerClose: String       // contentDescription
    /** 查看器里还没有照片时的空状态。 */
    val rcv_viewerEmpty: String
    /** 照片读不出来时错误图标的 contentDescription。 */
    val rcv_photoUnreadable: String
    val rcv_rotate: String
    val rcv_delete: String
    val rcv_deletePhotoTitle: String
    val rcv_deletePhotoBody: String
    val rcv_addFromGallery: String
    val rcv_uploading: String
    val rcv_uploadFailedTapRetry: String
    val rcv_rotateFailed: String
    /** ③ 底部按钮行最左边的「重新拍照」，回到 ②。 */
    val rcv_retakePhotos: String
    /** ② 状态面板还没有结果时的中性占位。 */
    val rcv_statusPending: String
    /** ② 状态面板产品行：还没拍产品照。 */
    val rcv_statusWaitingPhoto: String
}
