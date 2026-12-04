package com.pda.app.ui.home

import com.pda.app.data.api.model.WarehouseDto
import java.time.LocalDate

data class HomeUiState(
    val userFullName: String = "",
    val warehouseState: WarehouseState = WarehouseState.Loading,
    val selectedWarehouse: WarehouseDto? = null,
    /** 同时有 receiving 和 dock-receiving 页面权限（设计 §8）。 */
    val canUseReceivingEntry: Boolean = false,
    /** 「今日我的收货」卡片；没有 reports 权限时 Hidden，首页不显示（设计 §8）。 */
    val today: TodayStats = TodayStats.Hidden
)

sealed interface WarehouseState {
    data object Loading : WarehouseState
    data class Success(val warehouses: List<WarehouseDto>) : WarehouseState
    data class Error(val message: String) : WarehouseState
}

sealed interface TodayStats {
    data object Hidden : TodayStats
    data object Loading : TodayStats
    data object Failed : TodayStats
    /** [date]：这组数字是哪天的；刷新失败时只有同一天的旧数字才留着。 */
    data class Ready(val date: LocalDate, val receiving: Int, val dock: Int, val itemsPerHour: Double?) : TodayStats
}
