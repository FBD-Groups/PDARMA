package com.pda.app.receivingentry

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pda.app.InMemoryUserPreferences
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.CustomerApiService
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.repository.CustomerRepository
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.data.session.PendingBatchCloser
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.dockreceiving.BarcodeDecoder
import com.pda.app.ui.dockreceiving.CompressedImage
import com.pda.app.ui.dockreceiving.ImageEncoder
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.ProductBarcodeScanner
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import java.io.File
import java.time.LocalDateTime

const val TRACKING = "1Z999AA10123456784"
const val UPC = "012345678905"
val PECRON = CustomerRef(7, "Pecron")
val SEGWAY = CustomerRef(8, "Segway")
val ACTIVE_CUSTOMERS = listOf(ActiveCustomer(7, "UF00106", "Pecron"), ActiveCustomer(8, "UF00088", "Segway"))
val CONDITIONS = listOf(ConditionOption("New", "全新"), ConditionOption("Warning", "轻微"), ConditionOption("Damaged", "损坏"))
val A1 = ProductCandidate(11, "A1", "E1500")
val B2 = ProductCandidate(12, "B2", "E3600")

fun pkgRow(id: Int = 3, customer: CustomerRef? = PECRON, status: String = "O") =
    PackageRow(id, TRACKING, "UPS", customer?.id, customer?.name, null, status, LocalDateTime.now().minusDays(1))

fun detail(id: Int = 3, customer: CustomerRef? = PECRON) =
    NetworkResult.Success(ReceivingItemDetailDto(id, carrier = "UPS", trackingNumber = TRACKING, customerId = customer?.id, customerName = customer?.name))

fun roWithLine(sku: String = "A1", customer: CustomerRef = PECRON) =
    ReturnOrderCandidate("r1", "RO-1", customer.id, customer.name, listOf(ReturnOrderLine("d1", sku, null, "Unmatched", null)))

fun upcCode(v: String = UPC) = ScannedBarcode(v, BarcodeKind.UPC_A)
fun snCode(v: String) = ScannedBarcode(v, BarcodeKind.CODE_128)

class FakeEncoder : ImageEncoder {
    /** 每次 rotate90 的输入文件。 */
    val rotated = mutableListOf<File>()
    /** rotate90 写出的目标文件（先写好，再挂起 / 失败，模拟写完之后被取消或出错）。 */
    val rotatedOutputs = mutableListOf<File>()
    /** 不为 null 时，rotate90 写完目标文件后会挂起到它 complete。 */
    var rotateGate: CompletableDeferred<Unit>? = null
    /** 为 true 时 rotate90 写完目标文件后抛异常（模拟 EXIF / 编码失败）。 */
    var rotateFails = false
    override suspend fun prepareForUpload(file: File): ByteArray = byteArrayOf(1, 2)
    override suspend fun compress(file: File): CompressedImage = CompressedImage(byteArrayOf(1), "b64")
    override suspend fun rotate90(source: File, target: File) {
        rotated += source
        target.writeBytes(byteArrayOf(2))
        target.deleteOnExit()
        rotatedOutputs += target
        rotateGate?.await()
        if (rotateFails) throw IllegalStateException("cannot write exif")
    }
}

class FakeTrackingDecoder : BarcodeDecoder {
    var tracking: String? = null
    /** 不为 null 时，识别会挂起到它 complete。 */
    var gate: CompletableDeferred<Unit>? = null
    override suspend fun decodeTracking(file: File): String? { gate?.await(); return tracking }
}

class FakeProductScanner : ProductBarcodeScanner {
    /** 每拍一张产品照取一组；取完返回空。 */
    val results = ArrayDeque<List<ScannedBarcode>>()
    var calls = 0
    override suspend fun scanAll(file: File): List<ScannedBarcode> { calls++; return results.removeFirstOrNull().orEmpty() }
}

class FakeCustomers : CustomerRepository(throwingProxy<CustomerApiService>()) {
    var list = ACTIVE_CUSTOMERS
    override fun getActiveCustomers(): Flow<NetworkResult<List<ActiveCustomer>>> = result(NetworkResult.Success(list))
}

/**
 * 搭一个收货录入 ViewModel：仓库 9，默认查到 Pecron 的已有包裹（id 3，O），客户 Pecron 有三个状况选项。
 * [fixedCustomer]：设置里的产品收货固定客户，null =「全部」。
 */
class EntryHarness(dispatcher: CoroutineDispatcher, fixedCustomer: CustomerRef? = null) {
    val prefs = InMemoryUserPreferences(fixedCustomer)
    val entry = FakeEntryRepo().apply {
        packagesResult = NetworkResult.Success(listOf(pkgRow()))
        conditionsResult = NetworkResult.Success(CONDITIONS)
    }
    val dock = FakeDockRepo()
    val store = InMemoryPendingBatchStore()
    val encoder = FakeEncoder()
    val decoder = FakeTrackingDecoder()
    val scanner = FakeProductScanner()
    private val session = SessionManager().apply {
        start("t", UserInfoDto(userId = "u1", username = "kim", email = "kim@example.com", fullName = "Kim"))
    }
    val directory = CustomerDirectory(FakeCustomers(), session, dispatcher)
    val closer = PendingBatchCloser(store, dock, dispatcher)

    fun vm() = ReceivingEntryViewModel(
        entry, dock, directory, encoder, decoder, scanner, store, closer, prefs,
        SavedStateHandle(mapOf("warehouseId" to "9"))
    )

    /** 放进 ViewModelStore 构造，测试里 store.clear() 就会触发 onCleared()。 */
    fun vmIn(store: ViewModelStore): ReceivingEntryViewModel =
        ViewModelProvider(store, viewModelFactory { initializer { vm() } })[ReceivingEntryViewModel::class.java]

    fun tempJpg(): File = File.createTempFile("pda", ".jpg").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
}

/** 手动输入 Tracking 开始，等后台查询全部结束。 */
fun TestScope.readyVm(h: EntryHarness): ReceivingEntryViewModel {
    val vm = h.vm()
    vm.startManual(TRACKING)
    advanceUntilIdle()
    return vm
}

/** 拍一张照片（当前类别），条码由 scanner 给；等上传、识别、查产品结束。返回照片文件。 */
fun TestScope.shoot(h: EntryHarness, vm: ReceivingEntryViewModel, vararg codes: ScannedBarcode): File {
    h.scanner.results += codes.toList()
    val f = h.tempJpg()
    vm.onPhotoCaptured(f)
    advanceUntilIdle()
    return f
}

fun TestScope.collectEvents(vm: ReceivingEntryViewModel): MutableList<EntryEvent> {
    val list = mutableListOf<EntryEvent>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { list += it } }
    return list
}
