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
        // 登录后客户列表一般已经加载好了：非空就算加载过（「已停用」的判断要用）。
        customerDirectory.customers
            .onEach { list -> _uiState.update { it.copy(customers = list, customersLoaded = it.customersLoaded || list.isNotEmpty()) } }
            .launchIn(viewModelScope)
    }

    /** 打开客户选择；列表为空时触发加载（设置页设计 §2.2）。 */
    fun openCustomerPicker() {
        _uiState.update { it.copy(pickerOpen = true, query = "") }
        if (_uiState.value.customers.isEmpty()) loadCustomers()
    }

    /** 关掉选择（含点「已停用」的当前客户那一行：保持不变）。在途的加载照常跑完。 */
    fun closeCustomerPicker() = _uiState.update { it.copy(pickerOpen = false, query = "") }

    fun onQueryChange(query: String) = _uiState.update { it.copy(query = query) }

    /** 「客户列表加载失败」的「重试」。 */
    fun retryCustomers() = loadCustomers()

    /** 成功 / 失败看 [CustomerDirectory.ensureLoaded] 的返回值，不按列表空不空猜：成功拿到空列表不算失败。 */
    private fun loadCustomers() {
        if (_uiState.value.customersLoading) return
        _uiState.update { it.copy(customersLoading = true, customersFailed = false) }
        viewModelScope.launch {
            val ok = try {
                customerDirectory.ensureLoaded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "load customers failed: ${e.message}", e)
                false
            }
            _uiState.update { it.copy(customersLoading = false, customersFailed = !ok, customersLoaded = it.customersLoaded || ok) }
        }
    }

    /** 选中后关闭弹层并保存；写入成功才显示新值，失败保留旧值并提示（设置页设计 §2.2）。null =「全部（自动识别）」。 */
    fun selectCustomer(customer: ActiveCustomer?) {
        val ref = customer?.let { CustomerRef(it.id, it.name) }
        _uiState.update { it.copy(pickerOpen = false, query = "") }
        viewModelScope.launch {
            if (save("fixed customer") { userPreferences.setFixedCustomer(ref) }) {
                _uiState.update { it.copy(fixedCustomer = ref) }
            }
        }
    }

    /** 选中立即生效：MainActivity 监听 appLanguage。写入失败保留旧值并提示。 */
    fun selectLanguage(language: AppLanguage) {
        viewModelScope.launch {
            if (save("language") { userPreferences.setAppLanguage(language.persistedName) }) {
                _uiState.update { it.copy(language = language) }
            }
        }
    }

    /** 「保存失败，请重试」已经显示过。 */
    fun onSaveFailedShown() = _uiState.update { it.copy(saveFailed = false) }

    private suspend fun save(name: String, block: suspend () -> Unit): Boolean =
        try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "save $name failed: ${e.message}", e)
            _uiState.update { it.copy(saveFailed = true) }
            false
        }
}

data class SettingsUiState(
    /** null =「全部（自动识别）」。 */
    val fixedCustomer: CustomerRef? = null,
    val language: AppLanguage = AppLanguage.Chinese,
    val customers: List<ActiveCustomer> = emptyList(),
    val customersLoading: Boolean = false,
    val customersFailed: Boolean = false,
    /** 客户列表确实加载成功过（可能是空列表）。没加载成功之前不判断「已停用」、不显示「没有匹配的客户」。 */
    val customersLoaded: Boolean = false,
    val pickerOpen: Boolean = false,
    val query: String = "",
    /** 写 DataStore 失败，界面提示一次「保存失败，请重试」后调 onSaveFailedShown。 */
    val saveFailed: Boolean = false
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

    /** 存着的固定客户在加载好的在用客户列表里找不到：已停用。选择里置顶显示（打勾），设置行带「已停用」。 */
    val fixedCustomerDeactivated: Boolean
        get() = customersLoaded && fixedCustomer != null && customers.none { it.id == fixedCustomer.id }

    /** 列表加载好了，但没有客户或搜索没有匹配：显示「没有匹配的客户」，不显示加载失败。 */
    val noMatchingCustomers: Boolean
        get() = customersLoaded && !customersLoading && filteredCustomers.isEmpty()
}
