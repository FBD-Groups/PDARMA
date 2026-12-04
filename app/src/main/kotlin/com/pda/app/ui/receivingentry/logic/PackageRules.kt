package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import java.time.LocalDateTime

/** 旧包裹提示天数（设计 §6.1、§11 第 5 条，暂定 30）。 */
const val OLD_PACKAGE_DAYS = 30L

/** 排除作废（V），在 O / C 里取 receivedDate 最新的（设计 §6.1 第 2 点）。 */
fun pickPackage(rows: List<PackageRow>): PackageRow? =
    rows.filterNot { it.status.equals("V", ignoreCase = true) }
        .maxByOrNull { it.receivedDate ?: LocalDateTime.MIN }

fun isOldPackage(receivedDate: LocalDateTime?, now: LocalDateTime): Boolean =
    receivedDate != null && receivedDate.isBefore(now.minusDays(OLD_PACKAGE_DAYS))

enum class CustomerSource { Package, Label, ReturnOrder, Operator }

data class ChosenCustomer(val customer: CustomerRef, val source: CustomerSource)

/** 设计 §6.1 第 4 点：包裹已有客户 → 面单 AI（非空 id）→ 退货单候选一致的客户。 */
fun resolveInitialCustomer(pkg: CustomerRef?, label: CustomerRef?, agreed: CustomerRef?): ChosenCustomer? = when {
    pkg != null -> ChosenCustomer(pkg, CustomerSource.Package)
    label != null -> ChosenCustomer(label, CustomerSource.Label)
    agreed != null -> ChosenCustomer(agreed, CustomerSource.ReturnOrder)
    else -> null
}

sealed interface WriteBackDecision {
    /** 数据库和 PDA 一样，不用写。 */
    data object Keep : WriteBackDecision
    /** 带全部原字段 PUT，只换客户。 */
    data object Write : WriteBackDecision
    /** 数据库已有客户而员工没主动改：改用数据库的客户，停在 ③ 让员工核对产品。 */
    data class UseDb(val customer: CustomerRef) : WriteBackDecision
    data object Missing : WriteBackDecision
}

/** 设计 §6.5 保存顺序第 2 步。 */
fun decideWriteBack(db: CustomerRef?, local: CustomerRef?, operatorChanged: Boolean): WriteBackDecision = when {
    local == null -> if (db == null) WriteBackDecision.Missing else WriteBackDecision.UseDb(db)
    db == null -> WriteBackDecision.Write
    db.id == local.id -> WriteBackDecision.Keep
    operatorChanged -> WriteBackDecision.Write
    else -> WriteBackDecision.UseDb(db)
}
