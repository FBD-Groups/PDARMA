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
    val content: StatsContent = StatsContent.Loading
)
