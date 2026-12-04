package com.pda.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

data class PendingBatch(val batchId: Int, val warehouseId: Int)

/** 收货录入自动建的、还没关掉的批次（设计 §6.1 第 6 点）。是列表，新批次不会冲掉旧的。 */
interface PendingBatchStore {
    suspend fun snapshot(): List<PendingBatch>
    suspend fun add(batch: PendingBatch)
    suspend fun remove(batchId: Int)
}

private val Context.receivingEntryStore by preferencesDataStore(name = "receiving_entry_prefs")

@Singleton
class DataStorePendingBatchStore @Inject constructor(
    @ApplicationContext private val context: Context
) : PendingBatchStore {
    private companion object {
        val KEY_PENDING = stringPreferencesKey("pending_batches")
    }

    override suspend fun snapshot(): List<PendingBatch> =
        decodePendingBatches(context.receivingEntryStore.data.first()[KEY_PENDING])

    override suspend fun add(batch: PendingBatch) {
        context.receivingEntryStore.edit { p ->
            val list = decodePendingBatches(p[KEY_PENDING])
            if (list.none { it.batchId == batch.batchId }) p[KEY_PENDING] = encodePendingBatches(list + batch)
        }
    }

    override suspend fun remove(batchId: Int) {
        context.receivingEntryStore.edit { p ->
            p[KEY_PENDING] = encodePendingBatches(decodePendingBatches(p[KEY_PENDING]).filterNot { it.batchId == batchId })
        }
    }
}

internal fun encodePendingBatches(list: List<PendingBatch>): String =
    list.joinToString(",") { "${it.batchId}:${it.warehouseId}" }

internal fun decodePendingBatches(raw: String?): List<PendingBatch> =
    raw.orEmpty().split(',').mapNotNull { part ->
        val bits = part.split(':')
        val id = bits.getOrNull(0)?.toIntOrNull()
        val wh = bits.getOrNull(1)?.toIntOrNull()
        if (bits.size == 2 && id != null && wh != null) PendingBatch(id, wh) else null
    }
