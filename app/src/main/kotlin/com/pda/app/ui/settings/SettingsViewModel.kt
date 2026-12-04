package com.pda.app.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.prefs.UserPreferences
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.ui.i18n.AppLanguage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 设置页：产品收货固定客户 + 语言（设置页设计 §2）。 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val userPreferences: UserPreferences,
    private val customerDirectory: CustomerDirectory
) : ViewModel() {

    private companion object {
        const val TAG = "PDA/SettingsViewModel"
    }

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        userPreferences.fixedCustomer
            .onEach { c -> _uiState.update { it.copy(fixedCustomer = c) } }
            .catch { e -> Log.w(TAG, "read fixed customer failed: ${e.message}", e) }
            .launchIn(viewModelScope)
        userPreferences.appLanguage
            .onEach { name -> _uiState.update { it.copy(language = AppLanguage.fromName(name)) } }
            .catch { e -> Log.w(TAG, "read language failed: ${e.message}", e) }
            .launchIn(viewModelScope)
        customerDirectory.customers
            .onEach { list -> _uiState.update { it.copy(customers = list) } }
            .launchIn(viewModelScope)
    }

    /** 打开客户选择；列表为空时触发加载（设置页设计 §2.2）。 */
    fun openCustomerPicker() {
        _uiState.update { it.copy(pickerOpen = true, query = "") }
        if (_uiState.value.customers.isEmpty()) loadCustomers()
    }

    fun closeCustomerPicker() = _uiState.update { it.copy(pickerOpen = false, query = "") }

    fun onQueryChange(query: String) = _uiState.update { it.copy(query = query) }

    /** 「客户列表加载失败」的「重试」。 */
    fun retryCustomers() = loadCustomers()

    private fun loadCustomers() {
        if (_uiState.value.customersLoading) return
        _uiState.update { it.copy(customersLoading = true, customersFailed = false) }
        viewModelScope.launch {
            try {
                customerDirectory.ensureLoaded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "load customers failed: ${e.message}", e)
            }
            // ensureLoaded 失败时不抛异常，只是列表仍为空。
            val empty = customerDirectory.customers.value.isEmpty()
            _uiState.update { it.copy(customersLoading = false, customersFailed = empty) }
        }
    }

    /** 选中后马上保存并关闭弹层。null =「全部（自动识别）」。 */
    fun selectCustomer(customer: ActiveCustomer?) {
        val ref = customer?.let { CustomerRef(it.id, it.name) }
        _uiState.update { it.copy(pickerOpen = false, query = "", fixedCustomer = ref) }
        viewModelScope.launch {
            try {
                userPreferences.setFixedCustomer(ref)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "save fixed customer failed: ${e.message}", e)
            }
        }
    }

    /** 选中立即生效：MainActivity 监听 appLanguage。 */
    fun selectLanguage(language: AppLanguage) {
        viewModelScope.launch {
            try {
                userPreferences.setAppLanguage(language.persistedName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "save language failed: ${e.message}", e)
            }
        }
    }
}

data class SettingsUiState(
    /** null =「全部（自动识别）」。 */
    val fixedCustomer: CustomerRef? = null,
    val language: AppLanguage = AppLanguage.Chinese,
    val customers: List<ActiveCustomer> = emptyList(),
    val customersLoading: Boolean = false,
    val customersFailed: Boolean = false,
    val pickerOpen: Boolean = false,
    val query: String = ""
) {
    /** 按名称、代码模糊匹配，忽略大小写。 */
    val filteredCustomers: List<ActiveCustomer>
        get() = query.trim().let { q ->
            if (q.isEmpty()) customers
            else customers.filter { it.name.contains(q, ignoreCase = true) || it.code.contains(q, ignoreCase = true) }
        }

    /** 当前固定客户的代码：存储里只有 id 和名称，从客户列表里找。 */
    val fixedCustomerCode: String?
        get() = fixedCustomer?.let { f -> customers.firstOrNull { it.id == f.id }?.code }
}
