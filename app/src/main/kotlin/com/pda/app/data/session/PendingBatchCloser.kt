package com.pda.app.data.session

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.awaitResult
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.di.DefaultDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 关闭收货录入自动建的批次。退出收货录入时关本次的；登录成功后、进入收货录入时补关列表里的。
 * 自持进程级 scope：ViewModel.onCleared() 之后 viewModelScope 已取消，关批请求要挂在这里才能发完。
 */
@Singleton
class PendingBatchCloser @Inject constructor(
    private val store: PendingBatchStore,
    private val receivingRepo: ReceivingRepository,
    @DefaultDispatcher dispatcher: CoroutineDispatcher
) {
    private companion object {
        const val TAG = "PDA/PendingBatchCloser"
    }

    /** 兜底：后台关批出任何异常都只记日志，不能让进程崩溃。 */
    private val scope = CoroutineScope(
        SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, e -> Log.w(TAG, "background close failed: ${e.message}", e) }
    )

    /**
     * 成功、409（已经不是 Open）、404（批次不存在）都从列表删掉；其他失败保留，等下次补关。
     * 列表（DataStore）读写异常只记日志：批次留在列表里，下次补关时再处理。
     */
    suspend fun closeOne(batchId: Int) {
        try {
            when (val r = receivingRepo.closeBatch(batchId).awaitResult()) {
                is NetworkResult.Success -> store.remove(batchId)
                is NetworkResult.Error ->
                    if (r.code == 409 || r.code == 404) store.remove(batchId)
                    else Log.w(TAG, "close batch $batchId failed, kept for retry: ${r.message}")
                NetworkResult.Loading -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "close batch $batchId failed: ${e.message}", e)
        }
    }

    /** 先取快照，只关快照里的，并排除本次正在用的批次（设计 §6.1 第 6 点「补关」）。 */
    suspend fun closeAll(excludeBatchId: Int?) {
        val batches = try {
            store.snapshot()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "read pending batches failed: ${e.message}", e)
            return
        }
        batches.filter { it.batchId != excludeBatchId }.forEach { closeOne(it.batchId) }
    }

    fun closeAllInBackground(excludeBatchId: Int? = null) {
        scope.launch { closeAll(excludeBatchId) }
    }

    fun closeInBackground(batchId: Int) {
        scope.launch { closeOne(batchId) }
    }
}
