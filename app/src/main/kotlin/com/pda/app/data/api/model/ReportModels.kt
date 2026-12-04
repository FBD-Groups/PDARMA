package com.pda.app.data.api.model

import android.util.Log
import com.pda.app.data.ServerTime
import kotlinx.serialization.Serializable
import java.time.LocalDateTime

private const val TAG = "PDA/ReportModels"

/** 后端 WorkStages 的环节名，也是 counts 字典的 key（大小写原样）。 */
const val STAGE_DOCK = "Dock"
const val STAGE_RECEIVING = "Receiving"

/** 报表时间粒度，值就是 `granularity` 查询参数。 */
enum class StatsGranularity(val query: String) { Hour("hour"), Day("day") }

// ── DTO（只声明 PDA 用到的字段，其余靠 ignoreUnknownKeys 忽略）──────────────────

@Serializable
data class StageSummaryDto(val stage: String = "", val current: Int = 0)

@Serializable
data class TrendPointDto(val bucket: String = "", val counts: Map<String, Int> = emptyMap())

@Serializable
data class CustomerRowDto(
    val customerId: Long? = null,
    val customer: String? = null,
    val customerCode: String? = null,
    val counts: Map<String, Int> = emptyMap()
)

@Serializable
data class DailyThroughputDto(
    val granularity: String = "day",
    val summary: List<StageSummaryDto> = emptyList(),
    val trend: List<TrendPointDto> = emptyList(),
    val customers: List<CustomerRowDto> = emptyList()
)

@Serializable
data class WorkDetailRowDto(
    val at: String = "",
    val stage: String = "",
    /** 单元标签号（ReceivingUnitDetail.LabelSerialNumber，后端唯一索引），可能为空。 */
    val label: String? = null,
    val serialNumber: String? = null,
    val trackingNumber: String? = null,
    val sku: String? = null,
    val customer: String? = null
)

@Serializable
data class WorkDetailPageDto(val total: Int = 0, val items: List<WorkDetailRowDto> = emptyList())

// ── 领域模型 ─────────────────────────────────────────────────────────────────

data class TrendBucket(val start: LocalDateTime, val receiving: Int)

data class CustomerCount(val customerId: Long?, val name: String?, val code: String?, val receiving: Int)

/** 一次 daily-throughput 请求里 PDA 关心的部分：只看 Receiving / Dock。 */
data class Throughput(
    val receiving: Int,
    val dock: Int,
    val trend: List<TrendBucket>,
    val customers: List<CustomerCount>
)

/**
 * 一条收货明细。trackingNumber / label 在末尾带默认值，「我的收货」原有的构造调用不受影响。
 * label 是单元标签号（后端唯一），收货明细页用它去重、做列表 key。
 */
data class RecentEntry(
    val at: LocalDateTime?,
    val sku: String?,
    val serialNumber: String?,
    val customer: String?,
    val trackingNumber: String? = null,
    val label: String? = null
)

/** 明细接口的一页：total 是后端按筛选条件算的总条数，用来判断还有没有下一页。 */
data class RecentEntryPage(val total: Int, val items: List<RecentEntry>)

private fun String?.clean(): String? = this?.trim()?.ifEmpty { null }

fun DailyThroughputDto.toThroughput(): Throughput = Throughput(
    receiving = summary.firstOrNull { it.stage == STAGE_RECEIVING }?.current ?: 0,
    dock = summary.firstOrNull { it.stage == STAGE_DOCK }?.current ?: 0,
    trend = trend.mapNotNull { p ->
        val start = ServerTime.parse(p.bucket)
        if (start == null) {
            Log.w(TAG, "toThroughput: skipping trend bucket with unparsable time '${p.bucket}'")
            null
        } else {
            TrendBucket(start, p.counts[STAGE_RECEIVING] ?: 0)
        }
    },
    customers = customers.map {
        CustomerCount(it.customerId, it.customer.clean(), it.customerCode.clean(), it.counts[STAGE_RECEIVING] ?: 0)
    }
)

fun WorkDetailRowDto.toRecentEntry(): RecentEntry =
    RecentEntry(ServerTime.parse(at), sku.clean(), serialNumber.clean(), customer.clean(), trackingNumber.clean(), label.clean())

fun WorkDetailPageDto.toRecentEntryPage(): RecentEntryPage = RecentEntryPage(total, items.map { it.toRecentEntry() })
