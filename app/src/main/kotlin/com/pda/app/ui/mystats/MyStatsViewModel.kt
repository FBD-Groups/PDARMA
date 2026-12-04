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

    private val _uiState = MutableStateFlow(MyStatsUiState())
    val uiState: StateFlow<MyStatsUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        load()
    }

    fun selectRange(range: StatsRange) {
        val current = _uiState.value
        if (range == current.range && current.content !is StatsContent.Error) return
        _uiState.update { it.copy(range = range) }
        load()
    }

    fun retry() = load()

    private fun load() {
        val user = sessionManager.session.value?.user
        if (user == null || !PagePermissions.canViewReports(user)) {
            _uiState.update { it.copy(content = StatsContent.NoPermission) }
            return
        }
        val wid = warehouseId
        if (wid == null) {
            Log.w(TAG, "load: missing warehouseId")
            _uiState.update { it.copy(content = StatsContent.Error) }
            return
        }
        val range = _uiState.value.range
        // 换档时取消上一档，慢的旧请求不会盖掉新档的数据
        loadJob?.cancel()
        _uiState.update { it.copy(content = StatsContent.Loading) }
        loadJob = viewModelScope.launch {
            val result = loader.load(wid, user.userId, range, LocalDate.now(clock))
            val content = when (result) {
                is NetworkResult.Success -> StatsContent.Ready(result.data)
                is NetworkResult.Error -> {
                    Log.w(TAG, "load $range failed: ${result.code} ${result.message}")
                    if (result.code == 403) StatsContent.NoPermission else StatsContent.Error
                }
                NetworkResult.Loading -> StatsContent.Loading
            }
            _uiState.update { it.copy(content = content) }
        }
    }
}
