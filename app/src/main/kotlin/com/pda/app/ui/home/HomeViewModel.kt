package com.pda.app.ui.home

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.WarehouseDto
import com.pda.app.data.prefs.UserPreferences
import com.pda.app.data.repository.WarehouseRepository
import com.pda.app.data.session.PagePermissions
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.mystats.MyStatsLoader
import com.pda.app.ui.mystats.StatsRange
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val warehouseRepository: WarehouseRepository,
    private val userPreferences: UserPreferences,
    private val statsLoader: MyStatsLoader,
    private val clock: Clock
) : ViewModel() {

    private companion object {
        const val TAG = "PDA/HomeViewModel"
    }

    private val canViewReports = PagePermissions.canViewReports(sessionManager.session.value?.user)

    /** 接口回过 403：本次登录里不再请求，卡片保持隐藏（设计 §8）。 */
    private var reportsDenied = false

    private val _uiState = MutableStateFlow(
        HomeUiState(
            userFullName = sessionManager.session.value?.user?.fullName ?: "",
            canUseReceivingEntry = PagePermissions.canUseReceivingEntry(sessionManager.session.value?.user),
            today = if (canViewReports) TodayStats.Loading else TodayStats.Hidden
        )
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var todayJob: Job? = null

    init {
        loadWarehouses()
    }

    fun loadWarehouses() {
        warehouseRepository.getWarehouses()
            .onEach { result ->
                when (result) {
                    is NetworkResult.Loading ->
                        _uiState.update { it.copy(warehouseState = WarehouseState.Loading) }
                    is NetworkResult.Success -> {
                        val list = result.data
                        val selected = resolveSelected(list)
                        selected?.let { sessionManager.selectWarehouse(it) }
                        _uiState.update {
                            it.copy(
                                warehouseState = WarehouseState.Success(list),
                                selectedWarehouse = selected,
                                // 没有仓库就没法统计，卡片不显示，免得一直转圈
                                today = if (selected == null) TodayStats.Hidden else it.today
                            )
                        }
                        refreshToday()
                    }
                    is NetworkResult.Error ->
                        _uiState.update {
                            it.copy(
                                warehouseState = WarehouseState.Error(result.message),
                                today = if (it.selectedWarehouse == null) TodayStats.Hidden else it.today
                            )
                        }
                }
            }
            .launchIn(viewModelScope)
    }

    /** 优先用 DataStore 记住的仓库（仍在列表中），否则取首个启用仓库。 */
    private suspend fun resolveSelected(list: List<WarehouseDto>): WarehouseDto? {
        if (list.isEmpty()) return null
        val savedId = userPreferences.selectedWarehouseId.first()
        return list.firstOrNull { it.id == savedId }
            ?: list.firstOrNull { it.isActive }
            ?: list.first()
    }

    fun selectWarehouse(warehouse: WarehouseDto) {
        Log.i(TAG, "selectWarehouse: ${warehouse.warehouseCode}")
        sessionManager.selectWarehouse(warehouse)
        // 换仓库：旧仓库的数字不能留着，先显示加载中
        _uiState.update {
            it.copy(
                selectedWarehouse = warehouse,
                today = if (canViewReports && !reportsDenied) TodayStats.Loading else TodayStats.Hidden
            )
        }
        viewModelScope.launch { userPreferences.setSelectedWarehouseId(warehouse.id) }
        refreshToday()
    }

    /**
     * 刷新「今日我的收货」卡片（设计 §7：复用今日档的数据，不取最近录入）。
     * 首页每次回到前台都会调用；已有数字时静默刷新，失败时只保留同一天的旧数字；
     * 403 表示没有报表权限，卡片隐藏。
     */
    fun refreshToday() {
        if (!canViewReports || reportsDenied) return
        val warehouse = _uiState.value.selectedWarehouse ?: return
        val userId = sessionManager.session.value?.user?.userId ?: return
        todayJob?.cancel()
        if (_uiState.value.today !is TodayStats.Ready) {
            _uiState.update { it.copy(today = TodayStats.Loading) }
        }
        val today = LocalDate.now(clock)
        todayJob = viewModelScope.launch {
            val result = statsLoader.load(warehouse.id, userId, StatsRange.Today, today, withRecent = false)
            _uiState.update { s ->
                s.copy(
                    today = when (result) {
                        is NetworkResult.Success ->
                            TodayStats.Ready(today, result.data.receiving, result.data.dock, result.data.itemsPerHour)
                        is NetworkResult.Error -> {
                            Log.w(TAG, "refreshToday failed: ${result.code} ${result.message}")
                            when {
                                result.code == 403 -> {
                                    reportsDenied = true
                                    TodayStats.Hidden
                                }
                                // 同一天的旧数字留着；跨天了旧数字就不是「今日」了
                                s.today is TodayStats.Ready && s.today.date == today -> s.today
                                else -> TodayStats.Failed
                            }
                        }
                        NetworkResult.Loading -> s.today
                    }
                )
            }
        }
    }

    fun logout() {
        Log.i(TAG, "logout")
        sessionManager.clear()
    }
}
