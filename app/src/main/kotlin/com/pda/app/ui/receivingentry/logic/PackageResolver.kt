package com.pda.app.ui.receivingentry.logic

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CreateItemRequest
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.awaitResult
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.data.repository.ReceivingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

data class LabelInput(
    /** 已经 sanitizeTracking / shortenFedExTracking 清洗过。 */
    val tracking: String,
    /** normalizeCarrier 之后的值，猜不出为空字符串（建包裹时填 Other）。 */
    val carrier: String,
    /**
     * 只有识别到非空 customerId 才算（设计 §6.1 第 1 点）。设了固定客户时由 ViewModel 换成固定客户，
     * 新建包裹的请求就带着它（设置页设计 §3.4）。
     */
    val customer: CustomerRef?,
    /** Barcode / AI / Manual。 */
    val source: String,
    /** 面单照片的上传字节；手动输入 Tracking 时为 null。 */
    val labelPhoto: ByteArray?,
    val labelPhotoName: String
)

enum class LabelPhotoStatus { NoPhoto, Attached, AlreadyAttached, SkippedClosed, SkippedFull, Failed }

sealed interface PackageLookup {
    data class Found(val pkg: PackageRow, val isOld: Boolean, val photo: LabelPhotoStatus) : PackageLookup
    data class Created(val pkg: PackageRow, val photo: LabelPhotoStatus) : PackageLookup
    /** 查询失败或超时：不自动新建（避免重复建包裹），由员工点重试。 */
    data class LookupFailed(val message: String) : PackageLookup
    /** 建批次 / 建包裹失败：重试时会先重新查一次。 */
    data class CreateFailed(val message: String) : PackageLookup
}

/** 照片已满的 400 是纯字符串，开头固定（ReceivingService.cs:1785）。 */
const val PHOTO_FULL_PREFIX = "A receiving item can have at most"

/** 建包裹时批次已被删掉的 400，纯字符串（ReceivingService.cs:1658）。 */
const val BATCH_NOT_FOUND_PREFIX = "Receiving batch not found"

class PackageResolver(
    private val warehouseId: Int,
    private val entryRepo: ReceivingEntryRepository,
    private val dockRepo: ReceivingRepository,
    private val batchStore: PendingBatchStore,
    private val now: () -> LocalDateTime = LocalDateTime::now
) {
    private companion object {
        const val TAG = "PDA/PackageResolver"
    }

    /** 本次进入收货录入自己建的批次；退出时由 ViewModel 交给 PendingBatchCloser 关闭。 */
    var currentBatchId: Int? = null
        private set

    private val batchMutex = Mutex()

    /**
     * 查包裹到建包裹整段串行：建包裹请求发出后不可取消（见 [createPackage]），
     * 取消后马上重扫同一面单的 resolve 要等它结束再查，才查得到刚建的包裹，不再建第二个。
     */
    private val resolveMutex = Mutex()

    /** 本次已经挂过（或确定不用挂）面单照片的包裹。 */
    private val photoHandled = mutableSetOf<Int>()

    /** 建包裹请求里带过面单照片的 Tracking：请求超时但服务器其实建好了，重试查到它时照片已经在上面。 */
    private val photoSentOnCreate = mutableSetOf<String>()

    /** 每次调用都先查（重试也一样），查到复用，确认没有才建。 */
    suspend fun resolve(input: LabelInput): PackageLookup = resolveMutex.withLock {
        val rows = when (val r = entryRepo.findPackages(warehouseId, input.tracking).awaitResult()) {
            is NetworkResult.Success -> r.data
            is NetworkResult.Error -> return@withLock PackageLookup.LookupFailed(r.message)
            NetworkResult.Loading -> return@withLock PackageLookup.LookupFailed("")
        }
        val existing = pickPackage(rows)
        if (existing != null) {
            PackageLookup.Found(existing, isOldPackage(existing.receivedDate, now()), attachLabelPhoto(existing, input))
        } else {
            createPackage(input)
        }
    }

    /** 已有包裹：传 receiving-photos 再挂；只给 Open 的挂；同一包裹本次只挂一次（设计 §6.1 第 3 点）。 */
    private suspend fun attachLabelPhoto(pkg: PackageRow, input: LabelInput): LabelPhotoStatus {
        val bytes = input.labelPhoto ?: return LabelPhotoStatus.NoPhoto
        val id = pkg.receivingItemId
        if (id in photoHandled) return LabelPhotoStatus.AlreadyAttached
        if (input.tracking in photoSentOnCreate) {
            photoHandled += id
            return LabelPhotoStatus.AlreadyAttached
        }
        if (!pkg.status.equals("O", ignoreCase = true)) {
            photoHandled += id
            return LabelPhotoStatus.SkippedClosed
        }
        val url = when (val up = entryRepo.uploadUnitPhoto(bytes, input.labelPhotoName).awaitResult()) {
            is NetworkResult.Success -> up.data
            else -> return LabelPhotoStatus.Failed
        }
        return when (val r = entryRepo.attachPackagePhoto(id, url).awaitResult()) {
            is NetworkResult.Success -> { photoHandled += id; LabelPhotoStatus.Attached }
            is NetworkResult.Error -> when {
                r.code == 409 -> { photoHandled += id; Log.i(TAG, "package $id no longer open, label photo skipped"); LabelPhotoStatus.SkippedClosed }
                r.code == 400 && r.message.startsWith(PHOTO_FULL_PREFIX) -> { photoHandled += id; LabelPhotoStatus.SkippedFull }
                else -> { Log.w(TAG, "attach label photo to $id failed: ${r.code} ${r.message}"); LabelPhotoStatus.Failed }
            }
            NetworkResult.Loading -> LabelPhotoStatus.Failed
        }
    }

    /** 新建包裹：面单照片传 dock 地址，放进建包裹请求的 photoPaths（设计 §6.1 第 2、3 点）。 */
    private suspend fun createPackage(input: LabelInput): PackageLookup {
        val dockUrl = input.labelPhoto?.let { bytes ->
            (dockRepo.uploadPhoto(bytes, input.labelPhotoName).awaitResult() as? NetworkResult.Success)?.data
        }
        val photo = when {
            input.labelPhoto == null -> LabelPhotoStatus.NoPhoto
            dockUrl == null -> LabelPhotoStatus.Failed
            else -> LabelPhotoStatus.Attached
        }
        val carrier = input.carrier.ifBlank { "Other" }
        repeat(2) { attempt ->
            val batchId = when (val b = ensureBatch()) {
                is NetworkResult.Success -> b.data
                is NetworkResult.Error -> return PackageLookup.CreateFailed(b.message)
                NetworkResult.Loading -> return PackageLookup.CreateFailed("")
            }
            val req = CreateItemRequest(
                receivingBatchId = batchId,
                trackingNumber = input.tracking,
                carrier = carrier,
                customerId = input.customer?.id,
                customerName = input.customer?.name,
                photoPaths = dockUrl?.let { listOf(it) },
                source = input.source,
                needsReview = false
            )
            // 请求一旦发出就不可取消：服务器可能已经建好，记账要做完（同 ensureBatch）；
            // 重扫的 resolve 由 resolveMutex 挡着，等这里结束后再查，查得到刚建的包裹。
            val (r, replaceBatch) = withContext(NonCancellable) {
                val marked = dockUrl != null && photoSentOnCreate.add(input.tracking)
                val res = dockRepo.createItem(req).awaitResult()
                // 4xx 是后端明确拒绝，包裹没建，照片也就没挂上；超时 / 断网 / 5xx 结果不确定，保留记号。
                if (marked && res is NetworkResult.Error && res.code in 400..499) photoSentOnCreate -= input.tracking
                val gone = res is NetworkResult.Error && isBatchGone(res) && attempt == 0
                if (gone) {
                    // 批次已不是 Open（比如被网页端关了）或已被删：从列表删掉，换新批次再建。
                    if (currentBatchId == batchId) currentBatchId = null
                    storeSafely("remove batch $batchId") { batchStore.remove(batchId) }
                }
                res to gone
            }
            currentCoroutineContext().ensureActive()
            when (r) {
                is NetworkResult.Success -> return PackageLookup.Created(
                    PackageRow(r.data, input.tracking, carrier, input.customer?.id, input.customer?.name, null, "O", now()),
                    photo
                )
                is NetworkResult.Error -> if (!replaceBatch) return PackageLookup.CreateFailed(r.message)
                NetworkResult.Loading -> return PackageLookup.CreateFailed("")
            }
        }
        return PackageLookup.CreateFailed("")
    }

    /**
     * 同一次进入只建一个批次；建成功就加进待关列表。建包裹失败重试时复用。
     * 建批次请求一旦发出就不可取消（重扫 / 退出时 ViewModel 会取消协程），否则服务器建了批次却没人记得关；
     * 加锁让取消后重新开始的 resolve 等这次结束并复用它，不再建第二个。
     */
    private suspend fun ensureBatch(): NetworkResult<Int> = batchMutex.withLock {
        currentBatchId?.let { return@withLock NetworkResult.Success(it) }
        val result = withContext(NonCancellable) {
            when (val r = dockRepo.createBatch(warehouseId).awaitResult()) {
                is NetworkResult.Success -> {
                    currentBatchId = r.data.batchId
                    storeSafely("add batch ${r.data.batchId}") { batchStore.add(PendingBatch(r.data.batchId, warehouseId)) }
                    NetworkResult.Success(r.data.batchId)
                }
                is NetworkResult.Error -> r
                NetworkResult.Loading -> NetworkResult.Error("")
            }
        }
        // 调用方期间被取消：批次已经记下，到此为止，不再接着建包裹。
        currentCoroutineContext().ensureActive()
        result
    }

    /** 409：批次已不是 Open；400「Receiving batch not found」：批次已被删。两种都换新批次重建一次。 */
    private fun isBatchGone(r: NetworkResult.Error): Boolean =
        r.code == 409 || (r.code == 400 && r.message.trim().startsWith(BATCH_NOT_FOUND_PREFIX))

    /** 待关列表（DataStore）读写失败不影响收货：批次仍由 [currentBatchId] 记着，退出时照样关。 */
    private suspend fun storeSafely(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pending batch store $what failed: ${e.message}", e)
        }
    }
}
