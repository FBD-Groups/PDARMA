package com.pda.app.ui.mystats

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.session.PagePermissions
import com.pda.app.data.session.SessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class MyStatsViewModel @Inject constructor(
    private val loader: MyStatsLoader,
    private val sessionManager: SessionManager,
    private val clock: Clock,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private companion object {
        const val TAG = "PDA/MyStatsViewModel"
    }

    private val warehouseId: Int? = savedStateHandle.get<String>("warehouseId")?.toIntOrNull()

    private val _uiState = MutableStateFlow(
        MyStatsUiState(
            // 首页进来时会话里就是这个仓库；对不上（不该发生）就不显示代码
            warehouseCode = sessionManager.session.value?.selectedWarehouse
                ?.takeIf { it.id == warehouseId }
                ?.warehouseCode
        )
    )
    val uiState: StateFlow<MyStatsUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        load(quiet = false)
    }

    /** 换档重新加载；再点当前档等同 [refresh]。 */
    fun selectRange(range: StatsRange) {
        if (range == _uiState.value.range) {
            refresh()
            return
        }
        _uiState.update { it.copy(range = range) }
        load(quiet = false)
    }

    fun retry() = load(quiet = false)

    /**
     * 回到前台（ON_RESUME）或再点当前档时调用。已有数据就静默刷新：旧数据照常显示，
     * 新数据到了再替换；上次失败就重新加载。正在加载时不重复发请求。
     */
    fun refresh() {
        if (loadJob?.isActive == true) return
        when (_uiState.value.content) {
            is StatsContent.Ready -> load(quiet = true)
            StatsContent.Error -> load(quiet = false)
            StatsContent.Loading, StatsContent.NoPermission -> Unit
        }
    }

    private fun load(quiet: Boolean) {
        val user = sessionManager.session.value?.user
        if (user == null || !PagePermissions.canViewReports(user)) {
            _uiState.update { it.copy(content = StatsContent.NoPermission, refreshing = false) }
            return
        }
        val range = _uiState.value.range
        val today = LocalDate.now(clock)
        val window = dateWindow(range, today)
        _uiState.update { it.copy(window = window) }
        val wid = warehouseId
        if (wid == null) {
            Log.w(TAG, "load: missing warehouseId")
            _uiState.update { it.copy(content = StatsContent.Error, refreshing = false) }
            return
        }
        // 换档时取消上一档，慢的旧请求不会盖掉新档的数据
        loadJob?.cancel()
        _uiState.update {
            if (quiet) it.copy(refreshing = true) else it.copy(content = StatsContent.Loading, refreshing = false)
        }
        loadJob = viewModelScope.launch {
            val result = loader.load(wid, user.userId, range, today)
            _uiState.update { s ->
                val content = when (result) {
                    is NetworkResult.Success -> StatsContent.Ready(result.data)
                    is NetworkResult.Error -> {
                        Log.w(TAG, "load $range (quiet=$quiet) failed: ${result.code} ${result.message}")
                        when {
                            result.code == 403 -> StatsContent.NoPermission
                            // 静默刷新失败：同一日期范围的旧数据留着，不打断查看；跨天了旧数据就不对了
                            quiet && s.content is StatsContent.Ready && s.content.stats.window == window -> s.content
                            else -> StatsContent.Error
                        }
                    }
                    NetworkResult.Loading -> s.content
                }
                s.copy(content = content, refreshing = false)
            }
        }
    }
}
