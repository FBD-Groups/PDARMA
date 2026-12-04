package com.pda.app.ui.receivingentry

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.awaitResult
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.prefs.UserPreferences
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.data.session.PendingBatchCloser
import com.pda.app.ui.dockreceiving.BarcodeDecoder
import com.pda.app.ui.dockreceiving.ImageEncoder
import com.pda.app.ui.dockreceiving.sanitizeTracking
import com.pda.app.ui.dockreceiving.shortenFedExTracking
import com.pda.app.ui.dockreceiving.wasFedExLongBarcode
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.ConfirmedAlert
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.FixedCustomerCheck
import com.pda.app.ui.receivingentry.logic.LabelInput
import com.pda.app.ui.receivingentry.logic.PackageLookup
import com.pda.app.ui.receivingentry.logic.PackageResolver
import com.pda.app.ui.receivingentry.logic.PackageUnits
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.ResaveOutcome
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.SaveCoordinator
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SaveStep
import com.pda.app.ui.receivingentry.logic.SerialCheck
import com.pda.app.ui.receivingentry.logic.UncertainSave
import com.pda.app.ui.receivingentry.logic.UncertainSaveVerifier
import com.pda.app.ui.receivingentry.logic.UnitDraft
import com.pda.app.ui.receivingentry.logic.UnitPresence
import com.pda.app.ui.receivingentry.logic.agreedCandidateCustomer
import com.pda.app.ui.receivingentry.logic.candidatesForFixedCustomer
import com.pda.app.ui.receivingentry.logic.checkFixedCustomer
import com.pda.app.ui.receivingentry.logic.codesAfterProductPick
import com.pda.app.ui.receivingentry.logic.markLineUsed
import com.pda.app.ui.receivingentry.logic.mergeLabelRecognition
import com.pda.app.ui.receivingentry.logic.preselectCondition
import com.pda.app.ui.receivingentry.logic.resolveInitialCustomer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * 收货录入整个流程（① 面单 → ② 产品 → ③ 确认 → ③a 补选）共用一个 ViewModel，按包裹保持状态。
 * 后台查询全部静默失败（设计 §4「不打断员工」），结果只反映在状态面板上。
 */
@HiltViewModel
class ReceivingEntryViewModel @Inject constructor(
    private val entryRepo: ReceivingEntryRepository,
    private val dockRepo: ReceivingRepository,
    private val customerDirectory: CustomerDirectory,
    private val encoder: ImageEncoder,
    private val trackingDecoder: BarcodeDecoder,
    private val productScanner: ProductBarcodeScanner,
    batchStore: PendingBatchStore,
    private val batchCloser: PendingBatchCloser,
    private val userPreferences: UserPreferences,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "PDA/ReceivingEntryViewModel"
        /** 每件最多 10 张（后端单件照片上限，设计 §4 ②）。 */
        const val MAX_PHOTOS = 10
        private val WHITESPACE = Regex("\\s+")
    }

    val warehouseId: Int = requireNotNull(savedStateHandle.get<String>("warehouseId")?.toIntOrNull()) { "warehouseId missing" }

    private val resolver = PackageResolver(warehouseId, entryRepo, dockRepo, batchStore)
    private val coordinator = SaveCoordinator(warehouseId, entryRepo)
    private val verifier = UncertainSaveVerifier(warehouseId, entryRepo)

    private val _uiState = MutableStateFlow(ReceivingEntryUiState())
    val uiState: StateFlow<ReceivingEntryUiState> = _uiState.asStateFlow()

    /** Channel 而不是 SharedFlow：Activity 重建、没人收集时事件先缓冲着，不会丢。 */
    private val _events = Channel<EntryEvent>(Channel.BUFFERED)
    val events: Flow<EntryEvent> = _events.receiveAsFlow()

    /** ③a 客户列表。 */
    val customers: StateFlow<List<ActiveCustomer>> = customerDirectory.customers
    private val _customersLoading = MutableStateFlow(false)
    /** 客户列表加载中；列表为空又不在加载 = 加载失败，③a 显示「重试」。 */
    val customersLoading: StateFlow<Boolean> = _customersLoading.asStateFlow()

    private val rootJob: Job? get() = viewModelScope.coroutineContext[Job]
    private var packageJob: Job = SupervisorJob(rootJob)
    private var unitJob: Job = SupervisorJob(packageJob)

    /** 当前包裹的面单输入：重试查包裹、包裹作废后换包裹时复用。 */
    private var lastLabelInput: LabelInput? = null
    private var photoSeq = 0L
    /** 上一次 product-match 的 [customerId, upc, ean, aiSku]；一样就不再查。 */
    private var lastMatchKey: List<Any?>? = null
    /** 当前这一件点过「知道了」的提醒；保存成功或下一件时清空（设计 §6.7 规则 3）。 */
    private val confirmedAlerts = mutableSetOf<ConfirmedAlert>()
    private var nextAction = NextAction.NextUnit
    private var pending: UncertainSave? = null
    private var knownUnitIds: Set<String> = emptySet()

    /**
     * 换包裹、下一件、放弃这一件时 +1。保存 / 核对 / 退货单刷新开始时记下，结果回来时对不上，
     * 说明它属于已经不在的那一件（或包裹）：只补 acknowledge（已经是服务器上的事），别的都不做。
     */
    private var generation = 0L
    /** 在途的保存 / 核对协程。它没结束之前不能再开一次，重置也不能把 savePhase 改回 Idle。 */
    private var busyJob: Job? = null
    private val busy: Boolean get() = busyJob?.isActive == true

    /** 设置里的产品收货固定客户；[fixedLoad] 完成后才有值。null =「全部（自动识别）」。 */
    private var fixedCustomer: CustomerRef? = null

    /**
     * 固定客户不一致时员工点「是，改成 A」确认过的包裹（receivingItemId）。operatorChanged 只对这个包裹算数：
     * 包裹作废换到别的包裹时不能沿用这次确认，得按新包裹的客户重新判断。
     */
    private var fixedConfirmedFor: Int? = null

    /**
     * 进入时读一次固定客户，本次进入期间不变（设置页设计 §3.2）。查 / 建包裹和面单识别都先等它，
     * 读完之前不会定客户。读失败按「全部」处理。
     */
    private val fixedLoad: Deferred<CustomerRef?>

    init {
        // 进入收货录入时补关上次没关掉的批次（设计 §6.1 第 6 点）；本次还没建批次，不用排除。
        batchCloser.closeAllInBackground()
        fixedLoad = viewModelScope.async {
            val c = try {
                userPreferences.fixedCustomer.first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "read fixed customer failed, falling back to all customers: ${e.message}", e)
                null
            }
            fixedCustomer = c
            _uiState.update { it.copy(fixedCustomer = c) }
            c
        }
        loadCustomers()
    }

    // ───────────────────────── 协程工具 ─────────────────────────

    private fun launchUnder(job: Job, name: String, block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch(job) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$name failed: ${e.message}", e)
            }
        }

    private fun launchForPackage(name: String, block: suspend CoroutineScope.() -> Unit) = launchUnder(packageJob, name, block)
    private fun launchForUnit(name: String, block: suspend CoroutineScope.() -> Unit) = launchUnder(unitJob, name, block)

    /** 失败返回 null（取消照常抛出）。 */
    private suspend fun <T> attempt(name: String, block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$name failed: ${e.message}", e)
            null
        }

    private fun message(m: EntryMessage) = emit(EntryEvent.Message(m))

    private fun emit(e: EntryEvent) {
        _events.trySend(e)
    }

    private fun isStale(gen: Long) = gen != generation

    /**
     * 保存和核对都从这里起：同时只能有一个在途（[busy]），block 拿到起步时的 generation。
     * LAZY 启动：先记下 [busyJob] 再跑，Main.immediate 下同步跑完也不会记错。
     * 在途时这一件 / 包裹被换掉（重置保留了忙碌状态），结束时由这里把 savePhase 放回 Idle。
     */
    private fun launchBusy(name: String, onError: () -> Unit, block: suspend (gen: Long) -> Unit) {
        val gen = generation
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                block(gen)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$name failed: ${e.message}", e)
                if (isStale(gen)) Log.w(TAG, "$name: stale error dropped") else onError()
            } finally {
                if (isStale(gen) && busyJob === coroutineContext[Job]) {
                    busyJob = null
                    _uiState.update { it.copy(savePhase = SavePhase.Idle, dialog = null) }
                }
            }
        }
        busyJob = job
        job.start()
    }

    private fun loadCustomers() {
        if (_customersLoading.value) return
        _customersLoading.value = true
        viewModelScope.launch {
            try {
                attempt("customers") { customerDirectory.ensureLoaded() }
            } finally {
                _customersLoading.value = false
            }
        }
    }

    /** ③a 客户列表加载失败时的「重试」。 */
    fun retryCustomers() = loadCustomers()

    private fun setPhase(p: SavePhase) = _uiState.update { it.copy(savePhase = p) }

    private fun updatePhoto(id: Long, f: (UnitPhoto) -> UnitPhoto) =
        _uiState.update { s -> s.copy(photos = s.photos.map { if (it.id == id) f(it) else it }) }

    private suspend fun activeCustomers(): List<ActiveCustomer> {
        attempt("customers") { customerDirectory.ensureLoaded() }
        return customerDirectory.customers.value
    }

    // ───────────────────────── ① 面单 ─────────────────────────

    /** 拍完面单：界面立刻进 ②，这里在后台识别 → 查 / 建包裹 → 提醒预览 → 退货单（设计 §6.1）。 */
    fun onLabelCaptured(file: File) {
        resetForNewPackage()
        _uiState.update { it.copy(label = LabelState(recognizing = true)) }
        launchForPackage("label") {
            // coroutineScope 等三个读文件的子任务都结束（含被取消时），finally 再删临时文件。
            val (merged, photo) = try {
                coroutineScope {
                    val bytes = async { attempt("prepareForUpload") { encoder.prepareForUpload(file) } }
                    val barcode = async { attempt("decodeTracking") { trackingDecoder.decodeTracking(file) } }
                    val ai = async {
                        attempt("analyzeShipping") {
                            (dockRepo.analyzeShipping(encoder.compress(file).base64).awaitResult() as? NetworkResult.Success)?.data
                        }
                    }
                    // 固定客户时面单识别出的客户不用（设置页设计 §3.3），也就不用为它拉客户列表。
                    val fixed = fixedLoad.await()
                    val result = mergeLabelRecognition(barcode.await(), ai.await(), if (fixed == null) activeCustomers() else emptyList())
                    (if (fixed == null) result else result?.copy(customer = null)) to bytes.await()
                }
            } finally {
                file.delete()
            }
            if (merged == null) {
                _uiState.update { it.copy(label = LabelState(failed = true)) }
                return@launchForPackage
            }
            _uiState.update {
                it.copy(label = LabelState(tracking = merged.tracking, carrier = merged.carrier, customer = merged.customer, source = merged.source))
            }
            startPackage(LabelInput(merged.tracking, merged.carrier, merged.customer, merged.source, photo, file.name))
        }
    }

    /** 手动输入 Tracking（设计 §4 ①）：没有面单照片，source = Manual。清洗不出来（比如被当成内部码）就按原样去空白用。 */
    fun startManual(raw: String) {
        // 和 DockReceivingViewModel.scanItem 同一套清洗，保证两边建出来的 Tracking / 承运商一致。
        val compact = raw.replace(WHITESPACE, "")
        val tracking = shortenFedExTracking(sanitizeTracking(compact).ifBlank { compact })
        if (tracking.isEmpty()) return
        val carrier = if (wasFedExLongBarcode(compact)) "FedEx" else ""
        resetForNewPackage()
        _uiState.update { it.copy(label = LabelState(tracking = tracking, carrier = carrier, source = "Manual")) }
        startPackage(LabelInput(tracking, carrier = carrier, customer = null, source = "Manual", labelPhoto = null, labelPhotoName = ""))
    }

    private fun startPackage(input: LabelInput) {
        lastLabelInput = input
        _uiState.update { it.copy(pkg = PackageState.Looking, returnOrders = ReturnOrderState(loading = true)) }
        launchForPackage("alertPreview") {
            val r = entryRepo.matchAlertFor(input.tracking, null, null).awaitResult()
            _uiState.update { it.copy(alertPreview = (r as? NetworkResult.Success)?.data) }
        }
        loadReturnOrders(input.tracking)
        launchForPackage("package") { resolvePackage(input) }
    }

    /**
     * 取退货单候选（loading → candidates / failed）。查的期间 ③ 不能保存（[save]），免得存出去没挂退货单行。
     * 期间本包裹又存上了一件（保存是查之前就开始的），结果可能比本地标记旧：按失败处理，员工可以再点「重试」。
     */
    private fun loadReturnOrders(tracking: String) {
        val saved = _uiState.value.savedOnPackage
        _uiState.update { it.copy(returnOrders = ReturnOrderState(loading = true)) }
        launchForPackage("returnOrders") {
            val r = attempt("matchCandidates") { entryRepo.matchCandidates(tracking, warehouseId).awaitResult() }
            val fixed = fixedLoad.await()
            val data = (r as? NetworkResult.Success)?.data
            _uiState.update {
                it.copy(
                    returnOrders = if (data != null && it.savedOnPackage == saved) {
                        ReturnOrderState(candidates = candidatesForFixedCustomer(data, fixed))
                    } else {
                        ReturnOrderState(failed = true)
                    }
                )
            }
            refreshCustomer()
        }
    }

    /** ② 退货单行 / ③ 固定区的「重试」：只在候选查询失败时有；保存在途时不重查。 */
    fun retryReturnOrders() {
        val tracking = lastLabelInput?.tracking ?: return
        val s = _uiState.value
        // 和 save() 一样：保存 / 核对窗口进行中都不重查，免得结果落到正在核对的这一件上。
        if (busy || s.savePhase != SavePhase.Idle || s.dialog != null || !s.returnOrders.failed) return
        loadReturnOrders(tracking)
    }

    /** ② 状态面板的「重试」：查询失败 / 建包裹失败时才有。 */
    fun retryPackage() {
        val input = lastLabelInput ?: return
        val pkg = _uiState.value.pkg
        if (pkg !is PackageState.LookupFailed && pkg !is PackageState.CreateFailed) return
        _uiState.update { it.copy(pkg = PackageState.Looking) }
        launchForPackage("package") { resolvePackage(input) }
    }

    private suspend fun resolvePackage(input: LabelInput) = applyPackage(resolvePackageState(input))

    /** 设了固定客户：查不到时新建的包裹直接带固定客户（设置页设计 §3.4）。 */
    private suspend fun resolvePackageState(input: LabelInput): PackageState {
        val fixed = fixedLoad.await()
        val effective = if (fixed != null) input.copy(customer = fixed) else input
        return when (val r = attempt("resolvePackage") { resolver.resolve(effective) }) {
            is PackageLookup.Found -> PackageState.Ready(r.pkg, created = false, isOld = r.isOld, labelPhoto = r.photo)
            is PackageLookup.Created -> PackageState.Ready(r.pkg, created = true, isOld = false, labelPhoto = r.photo)
            is PackageLookup.LookupFailed -> PackageState.LookupFailed(r.message)
            is PackageLookup.CreateFailed -> PackageState.CreateFailed(r.message)
            // 意外异常：不能停在 Looking，给员工一个能点「重试」的状态（重试总是先重新查）。
            null -> PackageState.LookupFailed("")
        }
    }

    private fun applyPackage(next: PackageState) {
        _uiState.update { it.copy(pkg = next) }
        refreshCustomer()
    }

    /**
     * 包裹已有客户 → 面单 AI → 退货单候选一致的客户（设计 §6.1 第 4 点）。员工改过就不再自动换。
     * 设了固定客户：只看包裹客户，没有或一致就用固定客户，是别人就弹确认（设置页设计 §3.4）。
     * 固定客户下「员工改过」只对确认过的那个包裹算数（[fixedConfirmedFor]），换了包裹要重新判断。
     */
    private fun refreshCustomer() {
        val s = _uiState.value
        if (s.pkg is PackageState.Idle || s.pkg is PackageState.Looking) return
        val fixed = fixedCustomer
        val chosen = if (fixed != null) {
            if (s.customerChangedByOperator && s.packageRow?.receivingItemId == fixedConfirmedFor) return
            when (val c = checkFixedCustomer(s.packageCustomer, fixed)) {
                is FixedCustomerCheck.Use -> c.chosen
                is FixedCustomerCheck.Mismatch -> return askFixedMismatch(c.packageCustomer, fixed)
            }
        } else {
            if (s.customerChangedByOperator) return
            resolveInitialCustomer(s.packageCustomer, s.label.customer, agreedCandidateCustomer(s.returnOrders.candidates)) ?: return
        }
        if (chosen.customer.id == s.customer?.customer?.id) {
            // 客户没变：产品留着。之前那次「是」属于别的包裹，这里不再算员工改过。
            if (chosen != s.customer || s.customerChangedByOperator) {
                _uiState.update { it.copy(customer = chosen, customerChangedByOperator = false) }
            }
            return
        }
        applyCustomer(chosen, operatorChanged = false)
    }

    /** 换客户：产品、状况、配件全部按新客户重查（设计 §4 ③a、§6.5 客户冲突）。null = 清掉客户。 */
    private fun applyCustomer(chosen: ChosenCustomer?, operatorChanged: Boolean) {
        lastMatchKey = null
        _uiState.update {
            it.copy(
                customer = chosen,
                customerChangedByOperator = operatorChanged,
                product = ProductState(),
                conditions = emptyList(),
                condition = null,
                conditionTouched = false,
                accessoryAnswers = emptyMap(),
                accessoryError = false,
                pick = it.pick.copy(products = emptyList(), productsLoading = false, productsFailed = false)
            )
        }
        if (chosen == null) return
        loadConditions(chosen.customer.id)
        rematchProduct()
    }

    private fun loadConditions(customerId: Long) = launchForPackage("conditions") {
        val r = entryRepo.conditionOptions(customerId).awaitResult()
        if (_uiState.value.customer?.customer?.id != customerId) return@launchForPackage
        _uiState.update { it.copy(conditions = (r as? NetworkResult.Success)?.data.orEmpty()) }
        preselectConditionIfUntouched()
    }

    // ───────────────────────── 固定客户不一致 ─────────────────────────

    /**
     * 包裹客户 B ≠ 固定客户 A：弹不能关掉的确认（设置页设计 §3.5），弹窗开着时不能保存。
     * 客户和产品都不动：固定客户下客户从来不会是 B（不会按 B 查产品）；保存时冲突、包裹作废换包裹再问时，
     * 当前客户已经是 A，员工在 A 下拍的照片、选的产品点「是」之后要还在。
     */
    private fun askFixedMismatch(packageCustomer: CustomerRef, fixed: CustomerRef) {
        if (_uiState.value.dialog is EntryDialog.FixedCustomerMismatch) return
        _uiState.update { it.copy(dialog = EntryDialog.FixedCustomerMismatch(packageCustomer, fixed)) }
    }

    /**
     * 「是，改成 A」：本次已存过或包裹已有单件就改不了；确定没有单件才把客户换成 A，并记为员工主动改，
     * 保存时按现有流程写回（写回前 [SaveCoordinator] 还会再查一次单件）。查询失败按改不了处理。
     */
    fun confirmFixedCustomer() {
        val s = _uiState.value
        val d = s.dialog as? EntryDialog.FixedCustomerMismatch ?: return
        if (d.checking) return
        val row = s.packageRow ?: return abandonPackage(EntryMessage.FixedCheckFailed)
        if (s.savedOnPackage > 0) return abandonPackage(EntryMessage.FixedCustomerLocked)
        val checking = d.copy(checking = true)
        _uiState.update { it.copy(dialog = checking) }
        val gen = generation
        launchForPackage("fixedCustomerPresence") {
            val p = attempt("presence") {
                PackageUnits.presence(entryRepo, warehouseId, row.trackingNumber, row.receivingItemId)
            } ?: UnitPresence.Unknown
            val now = _uiState.value
            if (isStale(gen) || now.dialog != checking || now.packageRow?.receivingItemId != row.receivingItemId) {
                Log.i(TAG, "fixedCustomerPresence: stale result dropped")
                return@launchForPackage
            }
            when (p) {
                UnitPresence.NoUnits -> {
                    fixedConfirmedFor = row.receivingItemId
                    val chosen = ChosenCustomer(d.fixed, CustomerSource.Fixed)
                    if (now.customer?.customer?.id == d.fixed.id) {
                        // 已经按 A 在收（保存时冲突 / 换包裹后再问）：只标记员工改过，照片和选好的产品都留着。
                        _uiState.update { it.copy(dialog = null, customer = chosen, customerChangedByOperator = true) }
                    } else {
                        _uiState.update { it.copy(dialog = null) }
                        applyCustomer(chosen, operatorChanged = true)
                    }
                }
                UnitPresence.HasUnits -> abandonPackage(EntryMessage.FixedCustomerLocked)
                UnitPresence.Unknown -> abandonPackage(EntryMessage.FixedCheckFailed)
            }
        }
    }

    /** 「不是，不收」：放弃这个包裹回到 ①，等同于换包裹；本次建的批次不受影响。 */
    fun rejectFixedCustomer() {
        val d = _uiState.value.dialog as? EntryDialog.FixedCustomerMismatch ?: return
        if (d.checking) return
        abandonPackage(null)
    }

    private fun abandonPackage(m: EntryMessage?) {
        resetForNewPackage()
        emit(EntryEvent.GoLabel)
        m?.let(::message)
    }

    // ───────────────────────── ② 照片 ─────────────────────────

    fun setCategory(category: PhotoCategory) = _uiState.update { it.copy(category = category) }

    /** 相机或相册来的一张照片：立即后台上传；产品类再做条码 + AI 识别（设计 §6.2）。 */
    fun onPhotoCaptured(file: File) {
        val s = _uiState.value
        // 客户不一致还没确认：不能先拍产品（设置页设计 §3.5）。
        if (s.photos.size >= MAX_PHOTOS || s.awaitingFixedConfirm) {
            file.delete()
            return
        }
        val photo = UnitPhoto(id = ++photoSeq, file = file, category = s.category)
        _uiState.update { it.copy(photos = it.photos + photo) }
        upload(photo)
        if (photo.category == PhotoCategory.Product) recognize(photo)
    }

    /** 上传 [photo] 这一版的文件；结果回来时照片已经换了版本（重传 / 旋转过）就丢掉。 */
    private fun upload(photo: UnitPhoto) = launchForUnit("upload") {
        val url = attempt("upload") {
            val bytes = encoder.prepareForUpload(photo.file)
            (entryRepo.uploadUnitPhoto(bytes, photo.file.name).awaitResult() as? NetworkResult.Success)?.data
        }
        val current = _uiState.value.photos.firstOrNull { it.id == photo.id }
        if (current != null && current.revision != photo.revision) Log.i(TAG, "upload: stale result for photo ${photo.id} dropped")
        updatePhoto(photo.id) { it.withUploadResult(photo.revision, url) }
    }

    /** 点失败的照片重传。 */
    fun retryUpload(id: Long) {
        if (_uiState.value.photos.none { it.id == id && it.upload is UploadState.Failed }) return
        updatePhoto(id) { it.copy(upload = UploadState.Uploading, revision = it.revision + 1) }
        _uiState.value.photos.firstOrNull { it.id == id }?.let(::upload)
    }

    /**
     * 查看器里的「旋转」：顺时针转 90° 写成新文件（[ImageEncoder.rotate90]，无损、保留原分辨率），删掉旧文件，
     * 再按同一条路重新上传，保存时用新 URL。转到一半离开这一件 / 退出时删掉写出的新文件。
     * 识别结果不重跑：条码和 AI 读到的东西和方向无关。上传中 / 识别中 / 保存中不转（[UnitPhoto.canRotate]）。
     */
    fun rotatePhoto(id: Long) {
        val s = _uiState.value
        if (s.savePhase != SavePhase.Idle) return
        val photo = s.photos.firstOrNull { it.id == id }?.takeIf { it.canRotate } ?: return
        val previous = photo.upload
        val rev = photo.revision + 1
        // 先标成上传中：转的这段时间里不能再转、不能重传，保存也会等它。
        updatePhoto(id) { it.copy(upload = UploadState.Uploading, revision = rev) }
        // 新文件名：界面按路径缓存的图会刷新；上传用的文件名也跟着换。
        val target = File(photo.file.absoluteFile.parentFile, "rotated_${id}_${System.nanoTime()}.jpg")
        launchForUnit("rotate") {
            val ok = try {
                attempt("rotate90") { encoder.rotate90(photo.file, target); true } == true
            } catch (e: CancellationException) {
                // 转到一半这一件被放弃 / 退出收货录入：已经写出来的新文件没人用了。
                target.delete()
                throw e
            }
            val current = _uiState.value.photos.firstOrNull { it.id == id }
            if (!ok || current == null || current.revision != rev) target.delete()
            if (current == null || current.revision != rev) {
                // 转的时候照片被删了：新文件没人用。
                Log.i(TAG, "rotate: photo $id gone, result dropped")
                return@launchForUnit
            }
            if (!ok) {
                // 提示交给查看器自己显示：全局 Snackbar 压在全屏查看器下面看不见。
                _uiState.update { s ->
                    s.copy(
                        photos = s.photos.map { if (it.id == id) it.copy(upload = previous) else it },
                        photoNotice = PhotoNotice.RotateFailed
                    )
                }
                return@launchForUnit
            }
            updatePhoto(id) { it.copy(file = target) }
            photo.file.delete()
            _uiState.value.photos.firstOrNull { it.id == id }?.let(::upload)
        }
    }

    /** 查看器显示过（或关掉了）照片操作的提示。 */
    fun clearPhotoNotice() = _uiState.update { it.copy(photoNotice = null) }

    private fun recognize(photo: UnitPhoto) = launchForUnit("recognize") {
        val codes = async { attempt("scanAll") { productScanner.scanAll(photo.file) }.orEmpty() }
        val ai = async {
            attempt("analyzeProduct") {
                (entryRepo.analyzeProduct(encoder.compress(photo.file).base64).awaitResult() as? NetworkResult.Success)?.data
            }
        }
        val rec = PhotoRecognition(codes.await(), ai.await())
        updatePhoto(photo.id) { it.copy(recognition = rec, recognizing = false) }
        rematchProduct()
        preselectConditionIfUntouched()
    }

    /** 删照片：它的识别结果一起没了，条码重新合并、产品重新查。 */
    fun deletePhoto(id: Long) {
        // 保存在途时照片列表不能变（③ 的查看器里删除按钮也是禁用的）。
        if (_uiState.value.savePhase != SavePhase.Idle) return
        val photo = _uiState.value.photos.firstOrNull { it.id == id } ?: return
        _uiState.update { s -> s.copy(photos = s.photos.filterNot { it.id == id }) }
        photo.file.delete()
        rematchProduct()
        // 在 ③ 删光了照片：回 ② 接着拍（没有照片不能保存，见 SaveBlocker.NoPhotos）。在 ② 上这个导航什么也不做。
        if (_uiState.value.photos.isEmpty()) emit(EntryEvent.GoProduct)
    }

    /** ② 返回键确认「放弃这一件」。 */
    fun discardUnit() = resetUnit()

    // ───────────────────────── 产品 / 状况 / 配件 ─────────────────────────

    /** 有客户、员工没手选时，按 [customerId, upc, ean, aiSku] 查 product-match；唯一一个就自动选（设计 §6.2）。 */
    private fun rematchProduct() {
        val s = _uiState.value
        val customerId = s.customer?.customer?.id ?: return
        if (s.product.pickedManually) return
        val upc = s.upc
        val ean = s.ean
        val aiSku = s.codes.aiSku
        val key = listOf(customerId, upc, ean, aiSku)
        if (key == lastMatchKey) return
        lastMatchKey = key
        if (upc == null && ean == null && aiSku == null) {
            _uiState.update { it.copy(product = ProductState(), accessoryAnswers = emptyMap(), accessoryError = false) }
            return
        }
        _uiState.update { it.copy(product = it.product.copy(matching = true, matchFailed = false)) }
        launchForUnit("productMatch") {
            val r = entryRepo.matchProducts(customerId, upc, ean, aiSku).awaitResult()
            if (lastMatchKey != key || _uiState.value.product.pickedManually) return@launchForUnit
            if (r is NetworkResult.Success) {
                val unique = r.data.singleOrNull()
                val before = _uiState.value.product
                val sameProduct = unique != null && unique.productId == before.selected?.productId
                _uiState.update {
                    it.copy(
                        product = ProductState(
                            matches = r.data,
                            selected = unique,
                            accessories = if (sameProduct) before.accessories else null
                        ),
                        accessoryAnswers = if (sameProduct) it.accessoryAnswers else emptyMap()
                    )
                }
                if (unique != null && !sameProduct) loadAccessories(unique)
            } else {
                lastMatchKey = null   // 下次条码变化或新照片时再查
                _uiState.update { it.copy(product = it.product.copy(matching = false, matchFailed = true)) }
            }
        }
    }

    private fun loadAccessories(p: ProductCandidate) {
        _uiState.update {
            it.copy(product = it.product.copy(accessories = null, accessoriesLoading = true), accessoryAnswers = emptyMap(), accessoryError = false)
        }
        launchForUnit("accessories") {
            val r = entryRepo.requiredAccessories(p.productId, p.sku).awaitResult()
            if (_uiState.value.product.selected?.productId != p.productId) return@launchForUnit
            _uiState.update { it.copy(product = it.product.copy(accessories = (r as? NetworkResult.Success)?.data, accessoriesLoading = false)) }
        }
    }

    /** AI 状况映射到现有选项；员工点过就不再覆盖（设计 §6.4）。 */
    private fun preselectConditionIfUntouched() {
        val s = _uiState.value
        if (s.conditionTouched) return
        val pick = preselectCondition(s.codes.aiCondition, s.conditions) ?: return
        if (pick != s.condition) _uiState.update { it.copy(condition = pick) }
    }

    fun selectCondition(name: String) = _uiState.update { it.copy(condition = name, conditionTouched = true) }

    fun answerAccessory(id: String, present: Boolean) = _uiState.update {
        val answers = it.accessoryAnswers + (id to present)
        val ids = it.product.accessories?.accessories.orEmpty().map { a -> a.id }
        it.copy(accessoryAnswers = answers, accessoryError = it.accessoryError && ids.any { a -> a !in answers })
    }

    // ───────────────────────── ③a 补选 ─────────────────────────

    /** 打开 ③a：判断客户能不能改；在产品标签就加载产品列表。固定客户时没有客户标签，直接进产品。 */
    fun openPick(tab: PickTab) {
        if (fixedCustomer != null) {
            onPickTab(PickTab.Product)
            return
        }
        checkCustomerLock()
        onPickTab(tab)
    }

    fun onPickTab(tab: PickTab) {
        if (tab == PickTab.Product) loadProductOptions()
    }

    /** ③a 客户标签「无法确认」时的「重试」。 */
    fun retryCustomerLock() = checkCustomerLock()

    /**
     * 设计 §4 ③a「判断方法」：本次已存过 → 禁止；否则逐页查单件，确定没有才允许，查询失败按禁止。
     * 挂在这一件的 job 上；结果回来时锁还得是 Checking、包裹没换、本包裹还没存过，否则丢弃。
     */
    private fun checkCustomerLock() {
        val s = _uiState.value
        val row = s.packageRow
        when {
            s.pick.customerLock == CustomerLock.Checking -> return
            s.savedOnPackage > 0 -> setLock(CustomerLock.Locked)
            row == null -> setLock(CustomerLock.Allowed)
            else -> {
                setLock(CustomerLock.Checking)
                launchForUnit("customerLock") {
                    val p = attempt("presence") {
                        PackageUnits.presence(entryRepo, warehouseId, row.trackingNumber, row.receivingItemId)
                    } ?: UnitPresence.Unknown
                    val now = _uiState.value
                    if (now.pick.customerLock != CustomerLock.Checking || now.packageRow?.receivingItemId != row.receivingItemId) {
                        Log.i(TAG, "customerLock: stale result dropped")
                        return@launchForUnit
                    }
                    setLock(if (p == UnitPresence.NoUnits && now.savedOnPackage == 0) CustomerLock.Allowed else CustomerLock.Locked)
                }
            }
        }
    }

    private fun setLock(lock: CustomerLock) = _uiState.update { it.copy(pick = it.pick.copy(customerLock = lock)) }

    private fun loadProductOptions() {
        val s = _uiState.value
        val customerId = s.customer?.customer?.id ?: return
        if (s.pick.productsLoading || s.pick.products.isNotEmpty()) return
        _uiState.update { it.copy(pick = it.pick.copy(productsLoading = true, productsFailed = false)) }
        launchForPackage("productOptions") {
            val r = attempt("productOptions") { entryRepo.productOptions(customerId).awaitResult() }
            if (_uiState.value.customer?.customer?.id != customerId) return@launchForPackage
            val list = (r as? NetworkResult.Success)?.data
            _uiState.update { it.copy(pick = it.pick.copy(productsLoading = false, products = list.orEmpty(), productsFailed = list == null)) }
        }
    }

    /** 选客户：只在允许改时生效；保存时写回包裹（设计 §6.5 第 2 步）。 */
    fun pickCustomer(c: ActiveCustomer) {
        val s = _uiState.value
        if (fixedCustomer != null || s.pick.customerLock != CustomerLock.Allowed || c.id == s.customer?.customer?.id) return
        applyCustomer(ChosenCustomer(CustomerRef(c.id, c.name), CustomerSource.Operator), operatorChanged = true)
    }

    /** 手选产品：在这次条码候选里保留 UPC / EAN，不在就清掉（设计 §6.2）。 */
    fun pickProduct(p: ProductCandidate) {
        val s = _uiState.value
        if (s.customer == null) return
        val (upc, ean) = codesAfterProductPick(p.productId, s.product.matches, s.codes.upc, s.codes.ean)
        val cleared = (s.codes.upc != null || s.codes.ean != null) && upc == null && ean == null
        _uiState.update { it.copy(product = it.product.copy(selected = p, pickedManually = true, codesCleared = cleared, matching = false)) }
        loadAccessories(p)
    }

    // ───────────────────────── ③ 保存 ─────────────────────────

    fun save(next: NextAction) {
        val s = _uiState.value
        // 退货单候选还在查：不存（③ 上按钮也是灰的），查完才知道这一件挂哪一行。
        if (busy || s.savePhase != SavePhase.Idle || s.dialog != null || s.returnOrders.loading) return
        nextAction = next
        launchBusy("save", onError = {
            setPhase(SavePhase.Idle)
            message(EntryMessage.ErrServer)
        }) { gen -> runSave(gen) }
    }

    /** 设计 §6.5 保存顺序：等上传 → 拦截项 → （协调器）客户写回 → 提醒 → 提交。 */
    private suspend fun runSave(gen: Long) {
        if (_uiState.value.photos.any { it.upload is UploadState.Uploading }) {
            setPhase(SavePhase.WaitingUploads)
            _uiState.first { s -> s.photos.none { it.upload is UploadState.Uploading } }
            // 等上传期间这一件被重置（照片清空也会让上面的等待结束）：别拿新一件的状态去存。
            if (isStale(gen)) return
        }
        val s = _uiState.value
        val draft = s.toDraft()
        if (s.blockers.isNotEmpty() || draft == null) {
            _uiState.update { it.copy(savePhase = SavePhase.Idle, accessoryError = SaveBlocker.AccessoriesIncomplete in s.blockers) }
            return
        }
        setPhase(SavePhase.Checking)
        val step = coordinator.save(draft, confirmedAlerts.toSet(), s.savedOnPackage > 0) {
            if (!isStale(gen)) setPhase(SavePhase.Saving)
        }
        handleStep(step, draft, gen)
    }

    private fun handleStep(step: SaveStep, draft: UnitDraft, gen: Long) {
        if (isStale(gen)) {
            // 这一件 / 包裹已经换了：结果不能落到现在这一件上。只补 acknowledge（存上时后端已经标了 Received）。
            (step as? SaveStep.Saved)?.ackAlertId?.let { dockRepo.acknowledgeAlertBestEffort(it) }
            Log.w(TAG, "stale save result dropped: ${step::class.simpleName}")
            return
        }
        when (step) {
            is SaveStep.Saved -> {
                val line = draft.returnOrderDetailId
                onSaved(step.ackAlertId, usedLine = line.takeIf { step.returnOrderAttached }, returnOrderMissing = line != null && !step.returnOrderAttached)
            }
            is SaveStep.CustomerConflict -> {
                setPhase(SavePhase.Idle)
                _uiState.update { it.copy(pkg = it.pkg.withCustomer(step.customer)) }
                val fixed = fixedCustomer
                if (fixed != null && step.customer.id != fixed.id) {
                    // 固定客户下不能改用别人的客户：和查到包裹时一样问员工（设置页设计 §3.5）。
                    askFixedMismatch(step.customer, fixed)
                    return
                }
                applyCustomer(ChosenCustomer(step.customer, CustomerSource.Package), operatorChanged = false)
                message(EntryMessage.CustomerConflict(step.customer.name))
            }
            is SaveStep.CustomerChangeBlocked -> {
                if (fixedCustomer != null) {
                    // 改不回固定客户，也不能退回数据库里别人的客户：提示这件没保存，按「不收」处理（设置页设计 §3.5）。
                    abandonPackage(EntryMessage.FixedCustomerChangeBlocked)
                    return
                }
                _uiState.update { it.copy(savePhase = SavePhase.Idle, pick = it.pick.copy(customerLock = CustomerLock.Locked)) }
                // 员工选的客户留着只会每次保存都被拦：退回数据库里的客户（和客户冲突一样），没有就清掉。
                val db = step.dbCustomer
                if (db != null) _uiState.update { it.copy(pkg = it.pkg.withCustomer(db)) }
                applyCustomer(db?.let { ChosenCustomer(it, CustomerSource.Package) }, operatorChanged = false)
                message(EntryMessage.CustomerChangeBlocked)
            }
            is SaveStep.ConfirmAlerts ->
                _uiState.update { it.copy(savePhase = SavePhase.Idle, dialog = EntryDialog.Alerts(step.prompts)) }
            is SaveStep.Failed -> {
                setPhase(SavePhase.Idle)
                handleFailure(step.failure)
            }
            is SaveStep.Uncertain -> startVerification(step.pending)
            is SaveStep.Error -> {
                // 原文可能是英文或异常信息（比如 UnknownHostException），只记日志，界面按状态码显示中文提示。
                Log.w(TAG, "save step error: ${step.code} ${step.message}")
                setPhase(SavePhase.Idle)
                when (step.code) {
                    null, 0 -> message(EntryMessage.ErrNetwork)   // 没拿到响应：断网 / 超时
                    401 -> Unit                                   // AuthInterceptor 已经 expire()，会跳回登录页
                    403 -> message(EntryMessage.ErrNoPermission)
                    else -> message(EntryMessage.ErrServer)
                }
            }
        }
    }

    /**
     * 保存成功（含核对后按「已保存」处理的）：acknowledge 提醒、计数 +1、本地标掉用过的退货单行；
     * 下一件时再后台刷新退货单候选，刷新失败保留本地标记（设计 §6.3、§6.5）。
     */
    private fun onSaved(ackAlertId: String?, usedLine: String?, returnOrderMissing: Boolean) {
        ackAlertId?.let { dockRepo.acknowledgeAlertBestEffort(it) }
        _uiState.update { s ->
            s.copy(
                savedOnPackage = s.savedOnPackage + 1,
                returnOrders = if (usedLine != null) s.returnOrders.copy(candidates = markLineUsed(s.returnOrders.candidates, usedLine)) else s.returnOrders,
                savePhase = SavePhase.Idle,
                dialog = null
            )
        }
        message(if (returnOrderMissing) EntryMessage.SavedReturnOrderMissing else EntryMessage.Saved)
        val tracking = _uiState.value.packageRow?.trackingNumber
        val refresh = nextAction == NextAction.NextUnit
        finishUnit()
        if (refresh && tracking != null) refreshReturnOrders(tracking)
    }

    /** 下一件开始后刷新退货单候选。期间又存了一件或换了件 / 包裹，结果就是旧的：丢掉，免得把后来匹配上的行又标回未用。 */
    private fun refreshReturnOrders(tracking: String) {
        val gen = generation
        val saved = _uiState.value.savedOnPackage
        launchForPackage("refreshReturnOrders") {
            val r = entryRepo.matchCandidates(tracking, warehouseId).awaitResult()
            if (isStale(gen) || _uiState.value.savedOnPackage != saved) {
                Log.i(TAG, "refreshReturnOrders: stale result dropped")
                return@launchForPackage
            }
            if (r is NetworkResult.Success) {
                _uiState.update { it.copy(returnOrders = ReturnOrderState(candidates = candidatesForFixedCustomer(r.data, fixedCustomer))) }
            }
        }
    }

    private fun finishUnit() {
        pending = null
        knownUnitIds = emptySet()
        when (nextAction) {
            NextAction.NextUnit -> {
                resetUnit()
                emit(EntryEvent.GoProduct)
            }
            NextAction.NextPackage -> {
                resetForNewPackage()
                emit(EntryEvent.GoLabel)
            }
        }
    }

    /** 设计 §6.6：确定没存上的错误 → 提示，需要时打开补选。 */
    private fun handleFailure(f: SaveFailure) {
        when (f) {
            is SaveFailure.DuplicateSerial -> message(EntryMessage.DuplicateSerial(_uiState.value.serial.orEmpty()))
            // 固定客户下不会缺客户；万一出现按服务器错误提示，不打开客户标签（设置页设计 §3.6）。
            SaveFailure.NoCustomer ->
                if (fixedCustomer != null) message(EntryMessage.ErrServer) else openPickFor(PickTab.Customer, EntryMessage.ErrNoCustomer)
            SaveFailure.ProductNotFound -> openPickFor(PickTab.Product, EntryMessage.ErrProductNotFound)
            SaveFailure.ProductAmbiguous -> openPickFor(PickTab.Product, EntryMessage.ErrProductAmbiguous)
            SaveFailure.NoProductCode -> openPickFor(PickTab.Product, EntryMessage.ErrNoCode)
            SaveFailure.AccessoriesUnconfirmed -> {
                _uiState.value.product.selected?.let(::loadAccessories)
                _uiState.update { it.copy(accessoryError = true) }
                message(EntryMessage.ErrAccessories)
            }
            SaveFailure.PackageGone -> relocatePackage()
            SaveFailure.ServerError -> message(EntryMessage.ErrServer)
            SaveFailure.Network -> message(EntryMessage.ErrNetwork)
            SaveFailure.NoPermission -> message(EntryMessage.ErrNoPermission)
            SaveFailure.SessionExpired -> Unit // AuthInterceptor 已经 expire()，MainActivity 会跳回登录页
            // Other 只装后端错误体里的 400 / 409 原文（见 classifySaveFailure），可以原样显示。
            is SaveFailure.Other -> message(EntryMessage.Text(f.message))
        }
    }

    private fun openPickFor(tab: PickTab, m: EntryMessage) {
        message(m)
        openPick(tab)
        emit(EntryEvent.OpenPick(tab))
    }

    /**
     * 包裹已作废 / 不存在：按原 Tracking 重新找或建（不再挂面单照片），本包裹计数清零；员工改过的客户保留（设计 §6.6）。
     * 固定客户下例外：「是，改成 A」只对原包裹算数，换上新包裹前清掉，按新包裹的客户重新判断（是 B 就再问）。
     * 「已换到新包裹」只在真的换上了才提示。期间这一件 / 包裹被换掉，结果丢弃。
     */
    private fun relocatePackage() {
        val input = lastLabelInput ?: return
        val gen = generation
        _uiState.update { it.copy(pkg = PackageState.Looking, savedOnPackage = 0, pick = it.pick.copy(customerLock = CustomerLock.Unknown)) }
        launchForPackage("relocate") {
            val next = resolvePackageState(input.copy(labelPhoto = null))
            if (isStale(gen)) {
                Log.i(TAG, "relocate: stale result dropped")
                return@launchForPackage
            }
            if (fixedCustomer != null) {
                fixedConfirmedFor = null
                _uiState.update { it.copy(customerChangedByOperator = false) }
            }
            applyPackage(next)
            message(if (next is PackageState.Ready) EntryMessage.PackageGoneSwitched else EntryMessage.PackageGoneRelocateFailed)
        }
    }

    /** 提醒弹窗「知道了」：按身份记下，重新走保存（设计 §6.7 规则 3）。 */
    fun acknowledgeAlerts() {
        val d = _uiState.value.dialog as? EntryDialog.Alerts ?: return
        d.prompts.forEach { confirmedAlerts += ConfirmedAlert(it.alert.id, it.role) }
        _uiState.update { it.copy(dialog = null) }
        save(nextAction)
    }

    fun dismissAlerts() {
        if (_uiState.value.dialog is EntryDialog.Alerts) _uiState.update { it.copy(dialog = null) }
    }

    // ───────────────────────── 结果不确定 ─────────────────────────

    private fun launchVerify(block: suspend (gen: Long) -> Unit) = launchBusy("verify", onError = {
        pending?.let { p ->
            showDialog(if (p.draft.serial.isNullOrBlank()) EntryDialog.NoSerial(null, UncertainHint.QueryFailed) else EntryDialog.SerialQueryFailed)
        }
    }, block)

    private fun showDialog(d: EntryDialog) = _uiState.update { it.copy(savePhase = SavePhase.Verifying, dialog = d) }

    private fun startVerification(p: UncertainSave) {
        pending = p
        setPhase(SavePhase.Verifying)
        launchVerify { gen -> if (p.draft.serial.isNullOrBlank()) showNoSerial(p, UncertainHint.None, gen) else checkSerial(p, gen) }
    }

    private suspend fun checkSerial(p: UncertainSave, gen: Long) {
        val r = verifier.checkSerial(p)
        if (isStale(gen)) {
            Log.w(TAG, "stale serial check dropped: ${r::class.simpleName}")
            return
        }
        when (r) {
            is SerialCheck.SameSerialFound -> showDialog(EntryDialog.SerialFound(r.unit))
            SerialCheck.NotFound -> endUncertain(EntryMessage.NotSavedRetry)
            SerialCheck.QueryFailed -> showDialog(EntryDialog.SerialQueryFailed)
        }
    }

    private suspend fun showNoSerial(p: UncertainSave, hint: UncertainHint, gen: Long) {
        val units = verifier.loadUnits(p)
        if (isStale(gen)) {
            Log.w(TAG, "stale unit list dropped")
            return
        }
        if (units != null) knownUnitIds = units.knownIds
        showDialog(EntryDialog.NoSerial(units, if (units == null) UncertainHint.QueryFailed else hint))
    }

    private fun endUncertain(m: EntryMessage?) {
        pending = null
        knownUnitIds = emptySet()
        _uiState.update { it.copy(savePhase = SavePhase.Idle, dialog = null) }
        m?.let(::message)
    }

    /** 「这个 SN 已经在本包裹里…是刚才那次存上的吗？」是 → 按已保存；不是 → 就是 SN 重复。 */
    fun answerSerialFound(sameUnit: Boolean) {
        val p = pending ?: return
        if (_uiState.value.dialog !is EntryDialog.SerialFound) return
        if (sameUnit) onSavedAfterUncertain(p) else endUncertain(EntryMessage.DuplicateSerial(p.draft.serial.orEmpty()))
    }

    fun retrySerialCheck() {
        val p = pending ?: return
        if (busy) return
        _uiState.update { it.copy(dialog = null) }
        launchVerify { gen -> checkSerial(p, gen) }
    }

    /**
     * 「SN 查询失败」窗口的「回 ③ 稍后重新保存」：结束不确定、回 ③。只在有 SN 这条路上有：
     * 如果上次其实存上了，再保存会被后端的 SN 重复检查拦下，不会多存一件。
     */
    fun leaveSerialCheck() {
        if (pending == null || busy || _uiState.value.dialog != EntryDialog.SerialQueryFailed) return
        endUncertain(null)
    }

    fun refreshUncertain() {
        val p = pending ?: return
        if (busy) return
        launchVerify { gen -> showNoSerial(p, UncertainHint.None, gen) }
    }

    /** 核对窗口的「已保存」：按成功处理，去向按当初点的 [nextAction]。重新保存在途时不能点（结果还没回来）。 */
    fun confirmUncertainSaved() {
        val p = pending ?: return
        if (_uiState.value.savePhase == SavePhase.Saving) return
        onSavedAfterUncertain(p)
    }

    private fun onSavedAfterUncertain(p: UncertainSave) =
        onSaved(p.ackAlertId, usedLine = p.draft.returnOrderDetailId.takeIf { p.lastRequestHadReturnOrder }, returnOrderMissing = false)

    /** @param withReturnOrder null = 「重新保存」（按超时那次带没带行）；false = 「不挂退货单保存」。 */
    fun resaveUncertain(withReturnOrder: Boolean?) {
        val p = pending ?: return
        if (busy || _uiState.value.savePhase == SavePhase.Saving) return
        val withRo = withReturnOrder ?: p.lastRequestHadReturnOrder
        val shownUnits = (_uiState.value.dialog as? EntryDialog.NoSerial)?.units
        setPhase(SavePhase.Saving)
        launchVerify { gen ->
            val r = verifier.resave(p, knownUnitIds, withRo)
            if (isStale(gen)) {
                if (r is ResaveOutcome.Saved) p.ackAlertId?.let { dockRepo.acknowledgeAlertBestEffort(it) }
                Log.w(TAG, "stale resave result dropped: ${r::class.simpleName}")
                return@launchVerify
            }
            when (r) {
                is ResaveOutcome.Saved -> {
                    val line = p.draft.returnOrderDetailId
                    onSaved(p.ackAlertId, usedLine = line.takeIf { r.returnOrderAttached }, returnOrderMissing = line != null && !r.returnOrderAttached)
                }
                is ResaveOutcome.NewUnitAppeared -> {
                    knownUnitIds = r.units.knownIds
                    showDialog(EntryDialog.NoSerial(r.units, UncertainHint.NewUnitAppeared(r.unit.createdAt)))
                }
                ResaveOutcome.QueryFailed -> showDialog(EntryDialog.NoSerial(shownUnits, UncertainHint.QueryFailed))
                is ResaveOutcome.StillUncertain -> {
                    pending = r.pending
                    showNoSerial(r.pending, UncertainHint.None, gen)
                }
                is ResaveOutcome.ProbablySaved -> {
                    pending = r.pending
                    showDialog(EntryDialog.NoSerial(shownUnits, UncertainHint.ProbablySaved))
                }
                is ResaveOutcome.Neutral -> {
                    pending = r.pending
                    showDialog(EntryDialog.NoSerial(shownUnits, UncertainHint.Neutral(r.message)))
                }
                is ResaveOutcome.Failed -> {
                    endUncertain(null)
                    handleFailure(r.failure)
                }
            }
        }
    }

    // ───────────────────────── 重置 / 退出 ─────────────────────────

    /**
     * 下一件：清照片和单件状态，保留包裹、客户、状况选项、退货单。
     * 保存 / 核对还在途时 savePhase 保持忙碌（不能马上再存一件），等那个协程结束时由 [launchBusy] 放回 Idle。
     */
    private fun resetUnit() {
        generation++
        unitJob.cancel()
        unitJob = SupervisorJob(packageJob)
        lastMatchKey = null
        confirmedAlerts.clear()
        pending = null
        knownUnitIds = emptySet()
        val keepBusy = busy
        val files = _uiState.value.photos.map { it.file }
        _uiState.update {
            it.copy(
                photos = emptyList(),
                category = PhotoCategory.Product,
                product = ProductState(),
                condition = null,
                conditionTouched = false,
                accessoryAnswers = emptyMap(),
                accessoryError = false,
                photoNotice = null,
                savePhase = if (keepBusy) it.savePhase else SavePhase.Idle,
                dialog = null,
                pick = it.pick.copy(customerLock = CustomerLock.Unknown)
            )
        }
        files.forEach { it.delete() }
    }

    /** 换包裹：取消所有包裹级查询，状态回到初始（本包裹计数清零）。在途保存的忙碌状态同 [resetUnit]。 */
    private fun resetForNewPackage() {
        generation++
        packageJob.cancel()
        packageJob = SupervisorJob(rootJob)
        unitJob = SupervisorJob(packageJob)
        lastLabelInput = null
        lastMatchKey = null
        fixedConfirmedFor = null
        confirmedAlerts.clear()
        pending = null
        knownUnitIds = emptySet()
        val phase = if (busy) _uiState.value.savePhase else SavePhase.Idle
        val files = _uiState.value.photos.map { it.file }
        _uiState.value = ReceivingEntryUiState(fixedCustomer = fixedCustomer, savePhase = phase)
        files.forEach { it.delete() }
    }

    /** 退出收货录入：关本次建的批次（挂在 PendingBatchCloser 的进程级 scope 上，设计 §6.1 第 6 点）。 */
    override fun onCleared() {
        resolver.currentBatchId?.let { batchCloser.closeInBackground(it) }
        _uiState.value.photos.forEach { it.file.delete() }
    }
}
