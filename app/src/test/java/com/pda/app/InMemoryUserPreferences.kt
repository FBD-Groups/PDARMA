package com.pda.app

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.prefs.UserPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** 内存版 UserPreferences：设置页、产品收货的测试共用。只有语言和固定客户会变。 */
class InMemoryUserPreferences(
    fixedCustomer: CustomerRef? = null,
    appLanguage: String? = null
) : UserPreferences {
    val fixed = MutableStateFlow(fixedCustomer)
    val language = MutableStateFlow(appLanguage)
    /** 每次 setFixedCustomer 的参数，按顺序。 */
    val fixedWrites = mutableListOf<CustomerRef?>()
    /** 不为 null 时，读固定客户会抛出它（模拟 DataStore 读失败）。 */
    var fixedReadError: Exception? = null
    /** 不为 null 时，读固定客户会挂起到它 complete（模拟 DataStore 读得慢）。 */
    var fixedReadGate: CompletableDeferred<Unit>? = null
    /** 不为 null 时，setFixedCustomer / setAppLanguage 会抛出它（模拟 DataStore 写失败），值不变。 */
    var writeError: Exception? = null

    override val lastUsername: Flow<String?> = MutableStateFlow(null)
    override val lastPassword: Flow<String?> = MutableStateFlow(null)
    override val rememberUsername: Flow<Boolean> = MutableStateFlow(true)
    override val selectedWarehouseId: Flow<Int?> = MutableStateFlow(null)
    override val dockInputMethod: Flow<String?> = MutableStateFlow(null)
    override val appLanguage: Flow<String?> = language
    override val fixedCustomer: Flow<CustomerRef?> = flow {
        fixedReadGate?.await()
        fixedReadError?.let { throw it }
        emitAll(fixed)
    }

    override suspend fun saveLoginCredentials(username: String, password: String, remember: Boolean) {}
    override suspend fun setSelectedWarehouseId(id: Int) {}
    override suspend fun setDockInputMethod(name: String) {}
    override suspend fun setAppLanguage(name: String) {
        writeError?.let { throw it }
        language.value = name
    }
    override suspend fun setFixedCustomer(customer: CustomerRef?) {
        writeError?.let { throw it }
        fixedWrites += customer
        fixed.value = customer
    }
}
