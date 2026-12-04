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

/** Fixed：设置里指定的产品收货固定客户（设置页设计 §3.3）。 */
enum class CustomerSource { Package, Label, ReturnOrder, Operator, Fixed }

data class ChosenCustomer(val customer: CustomerRef, val source: CustomerSource)

/** 设计 §6.1 第 4 点：包裹已有客户 → 面单 AI（非空 id）→ 退货单候选一致的客户。 */
fun resolveInitialCustomer(pkg: CustomerRef?, label: CustomerRef?, agreed: CustomerRef?): ChosenCustomer? = when {
    pkg != null -> ChosenCustomer(pkg, CustomerSource.Package)
    label != null -> ChosenCustomer(label, CustomerSource.Label)
    agreed != null -> ChosenCustomer(agreed, CustomerSource.ReturnOrder)
    else -> null
}

/** 设了固定客户时，查到的包裹客户怎么处理（设置页设计 §3.4）。 */
sealed interface FixedCustomerCheck {
    /** 包裹没有客户或就是固定客户：用固定客户。没有客户的，保存时按现有写回流程写上。 */
    data class Use(val chosen: ChosenCustomer) : FixedCustomerCheck
    /** 包裹客户是别人：问员工要不要改成固定客户。 */
    data class Mismatch(val packageCustomer: CustomerRef) : FixedCustomerCheck
}

/** 面单 AI 和退货单推出来的客户都不参与，只看包裹客户。 */
fun checkFixedCustomer(pkg: CustomerRef?, fixed: CustomerRef): FixedCustomerCheck =
    if (pkg == null || pkg.id == fixed.id) {
        FixedCustomerCheck.Use(ChosenCustomer(fixed, CustomerSource.Fixed))
    } else {
        FixedCustomerCheck.Mismatch(pkg)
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
