package com.pda.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pda.app.data.api.model.CustomerRef
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "user_prefs")

/** 持久化：上次用户名 / 密码 / 记住开关 / 选中仓库 id / Dock 录入方式 / 语言 / 产品收货固定客户。 */
interface UserPreferences {
    val lastUsername: Flow<String?>
    val lastPassword: Flow<String?>
    val rememberUsername: Flow<Boolean>
    val selectedWarehouseId: Flow<Int?>
    /** Dock Receiving 上次选择的录入方式（InputMethod 枚举名）。 */
    val dockInputMethod: Flow<String?>
    /** 应用语言（AppLanguage.persistedName）；null 表示尚未选择，默认中文。 */
    val appLanguage: Flow<String?>
    /**
     * 产品收货的固定客户；null = 「全部（自动识别）」。存在设备上，退出登录 / 换人登录都不清空，
     * 只能在设置里改（设置页设计 §2.3）。
     */
    val fixedCustomer: Flow<CustomerRef?>

    /** 登录成功后调用：记住则存用户名与密码，否则清除；同时保存复选框状态。 */
    suspend fun saveLoginCredentials(username: String, password: String, remember: Boolean)
    suspend fun setSelectedWarehouseId(id: Int)
    suspend fun setDockInputMethod(name: String)
    suspend fun setAppLanguage(name: String)
    /** null 表示改回「全部」。 */
    suspend fun setFixedCustomer(customer: CustomerRef?)
}

/** 存储里的两个 key → 固定客户：两个都有才算设了，缺一个按「全部」（设置页设计 §2.3）。 */
internal fun fixedCustomerOf(id: Long?, name: String?): CustomerRef? =
    if (id != null && name != null) CustomerRef(id, name) else null

@Singleton
class DataStoreUserPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) : UserPreferences {
    private companion object {
        val KEY_LAST_USERNAME = stringPreferencesKey("last_username")
        val KEY_LAST_PASSWORD = stringPreferencesKey("last_password")
        val KEY_REMEMBER_USERNAME = booleanPreferencesKey("remember_username")
        val KEY_SELECTED_WAREHOUSE_ID = intPreferencesKey("selected_warehouse_id")
        val KEY_INPUT_METHOD = stringPreferencesKey("dock_input_method")
        val KEY_APP_LANGUAGE = stringPreferencesKey("app_language")
        // 客户 id 在 API 模型里是 Long（CustomerRef.id），这里按 Long 存，免得来回转换。
        val KEY_FIXED_CUSTOMER_ID = longPreferencesKey("fixed_customer_id")
        val KEY_FIXED_CUSTOMER_NAME = stringPreferencesKey("fixed_customer_name")
    }

    override val lastUsername: Flow<String?> =
        context.dataStore.data.map { it[KEY_LAST_USERNAME] }

    override val lastPassword: Flow<String?> =
        context.dataStore.data.map { it[KEY_LAST_PASSWORD] }

    override val rememberUsername: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_REMEMBER_USERNAME] ?: true }

    override val selectedWarehouseId: Flow<Int?> =
        context.dataStore.data.map { it[KEY_SELECTED_WAREHOUSE_ID] }

    override val dockInputMethod: Flow<String?> =
        context.dataStore.data.map { it[KEY_INPUT_METHOD] }

    override val appLanguage: Flow<String?> =
        context.dataStore.data.map { it[KEY_APP_LANGUAGE] }

    override val fixedCustomer: Flow<CustomerRef?> =
        context.dataStore.data.map { prefs -> fixedCustomerOf(prefs[KEY_FIXED_CUSTOMER_ID], prefs[KEY_FIXED_CUSTOMER_NAME]) }

    override suspend fun saveLoginCredentials(username: String, password: String, remember: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_REMEMBER_USERNAME] = remember
            if (remember) {
                prefs[KEY_LAST_USERNAME] = username
                prefs[KEY_LAST_PASSWORD] = password
            } else {
                prefs.remove(KEY_LAST_USERNAME)
                prefs.remove(KEY_LAST_PASSWORD)
            }
        }
    }

    override suspend fun setSelectedWarehouseId(id: Int) {
        context.dataStore.edit { it[KEY_SELECTED_WAREHOUSE_ID] = id }
    }

    override suspend fun setDockInputMethod(name: String) {
        context.dataStore.edit { it[KEY_INPUT_METHOD] = name }
    }

    override suspend fun setAppLanguage(name: String) {
        context.dataStore.edit { it[KEY_APP_LANGUAGE] = name }
    }

    override suspend fun setFixedCustomer(customer: CustomerRef?) {
        context.dataStore.edit { prefs ->
            if (customer == null) {
                prefs.remove(KEY_FIXED_CUSTOMER_ID)
                prefs.remove(KEY_FIXED_CUSTOMER_NAME)
            } else {
                prefs[KEY_FIXED_CUSTOMER_ID] = customer.id
                prefs[KEY_FIXED_CUSTOMER_NAME] = customer.name
            }
        }
    }
}
