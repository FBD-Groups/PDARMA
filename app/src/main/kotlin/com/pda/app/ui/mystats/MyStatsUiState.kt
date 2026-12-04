package com.pda.app.ui.mystats

sealed interface StatsContent {
    data object Loading : StatsContent
    /** 没有 reports 页面权限（进页面前判断，或接口返回 403）。 */
    data object NoPermission : StatsContent
    data object Error : StatsContent
    data class Ready(val stats: MyStats) : StatsContent
}

data class MyStatsUiState(
    val range: StatsRange = StatsRange.Today,
    val content: StatsContent = StatsContent.Loading,
    /** 当前档的日期范围，加载中也能显示。 */
    val window: DateWindow? = null,
    /** 当前仓库代码（来自首页选中的仓库）；拿不到时界面显示「当前仓库」。 */
    val warehouseCode: String? = null,
    /** 已有数据时的静默刷新：旧数据照常显示，新数据到了再替换。 */
    val refreshing: Boolean = false
)
