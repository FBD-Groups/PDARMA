package com.pda.app.ui.receivereport

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.RecentEntryPage
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.MyStatsRepository
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.data.session.PagePermissions
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.mystats.actorKey
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class ReceiveReportViewModel @Inject constructor(
    private val repo: ReceivingRepository,
    private val reportRepo: MyStatsRepository,
    private val sessionManager: SessionManager,
    private val clock: Clock,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "PDA/ReceiveReportViewModel"
        private const val WINDOW_DAYS = 3L
        private const val KEY_TAB = "receiveReport.tab"
        /** 后端明细接口 pageSize 上限。 */
        const val PRODUCT_PAGE_SIZE = 100
    }

    private val warehouseId: Int? =
        savedStateHandle.get<String>("warehouseId")?.toIntOrNull()

    /** 放在 SavedStateHandle 里：转屏、进程被回收后回来都停在原页签。 */
    val selectedTab: StateFlow<ReportTab> = savedStateHandle.getStateFlow(KEY_TAB, ReportTab.Dock)

    private val _uiState = MutableStateFlow<ReceiveReportUiState>(ReceiveReportUiState.Loading)
    val uiState: StateFlow<ReceiveReportUiState> = _uiState.asStateFlow()

    private val _productState = MutableStateFlow<ProductReceivingUiState>(ProductReceivingUiState.Idle)
    val productState: StateFlow<ProductReceivingUiState> = _productState.asStateFlow()

    private var dockJob: Job? = null
    private var dockRequested = false

    // 产品收货已加载的明细；分页都用首页那次的日期窗口，跨天也不会前后页对不上
    private var productJob: Job? = null
    private var productToday: LocalDate? = null
    private var productEntries: List<RecentEntry> = emptyList()
    private var productFetched = 0
    private var productTotal = 0
    private var productNextPage = 1
    private var productLastPageEmpty = false

    /** 每次进入本页（含从批次详情返回）调用：只刷新当前页签，已有数据时静默刷新。 */
    fun onEnter() {
        when (selectedTab.value) {
            ReportTab.Dock -> {
                val keep = _uiState.value is ReceiveReportUiState.Success || _uiState.value is ReceiveReportUiState.Empty
                load(showLoading = !keep)
            }
            ReportTab.Products -> refreshProducts()
        }
    }

    /** 切页签；第一次切到某页签时才加载它。 */
    fun selectTab(tab: ReportTab) {
        if (tab == selectedTab.value) return
        savedStateHandle[KEY_TAB] = tab
        when (tab) {
            ReportTab.Dock -> if (!dockRequested) load(showLoading = true)
            ReportTab.Products -> if (_productState.value is ProductReceivingUiState.Idle) loadProducts(quiet = false)
        }
    }

    /**
     * 码头收货批次。
     * @param showLoading false 时（从详情返回）保留当前列表，避免整页闪 Loading。
     */
    fun load(showLoading: Boolean = true) {
        dockRequested = true
        val wid = warehouseId
        val user = sessionManager.session.value?.user?.username
        if (wid == null || user.isNullOrBlank()) {
            _uiState.value = ReceiveReportUiState.Error("Select a warehouse first")
            return
        }
        val today = LocalDate.now(clock)
        val since = today.minusDays(WINDOW_DAYS).toString() // yyyy-MM-dd, filters StartTime
        dockJob?.cancel()
        dockJob = repo.getReceivedBatches(wid, user, since)
            .onEach { result ->
                when (result) {
                    is NetworkResult.Loading -> {
                        if (showLoading) _uiState.value = ReceiveReportUiState.Loading
                    }
                    is NetworkResult.Success -> {
                        val days = buildReceiveReport(result.data, today)
                        _uiState.value = if (days.isEmpty()) ReceiveReportUiState.Empty
                        else ReceiveReportUiState.Success(days)
                    }
                    is NetworkResult.Error -> {
                        Log.w(TAG, "load failed: ${result.message}")
                        // 静默刷新失败时保留旧列表；仅首次/显式加载才盖成 Error
                        if (showLoading || _uiState.value !is ReceiveReportUiState.Success) {
                            _uiState.value = ReceiveReportUiState.Error(result.message)
                        }
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    fun retryProducts() = loadProducts(quiet = false)

    /** 「加载更多」：取下一页追加到末尾。正在加载时不重复发请求。 */
    fun loadMoreProducts() {
        val state = _productState.value as? ProductReceivingUiState.Success ?: return
        if (!state.hasMore || productJob?.isActive == true) return
        val user = sessionManager.session.value?.user ?: return
        val wid = warehouseId ?: return
        val today = productToday ?: return
        val page = productNextPage
        _productState.value = state.copy(loadingMore = true, loadMoreFailed = false)
        productJob = viewModelScope.launch {
            when (val r = fetchProductPage(wid, user.userId, today, page)) {
                is NetworkResult.Success -> {
                    // 两页之间有新录入时，按时间倒序的分页会把上一页末尾挤到下一页，去掉重复的
                    productEntries = (productEntries + r.data.items).distinct()
                    acceptPage(r.data, page)
                    publishProducts()
                }
                is NetworkResult.Error -> {
                    Log.w(TAG, "load more products page $page failed: ${r.code} ${r.message}")
                    val current = _productState.value
                    _productState.value = when {
                        r.code == 403 -> ProductReceivingUiState.NoPermission
                        current is ProductReceivingUiState.Success -> current.copy(loadingMore = false, loadMoreFailed = true)
                        else -> current
                    }
                }
                NetworkResult.Loading -> Unit
            }
        }
    }

    private fun refreshProducts() {
        if (productJob?.isActive == true) return
        when (_productState.value) {
            ProductReceivingUiState.Idle, ProductReceivingUiState.Error -> loadProducts(quiet = false)
            is ProductReceivingUiState.Success, ProductReceivingUiState.Empty -> loadProducts(quiet = true)
            ProductReceivingUiState.Loading, ProductReceivingUiState.NoPermission -> Unit
        }
    }

    /** 从第一页重新加载；[quiet] 时旧列表先留着，新数据到了再替换。 */
    private fun loadProducts(quiet: Boolean) {
        val user = sessionManager.session.value?.user
        if (user == null || !PagePermissions.canViewReports(user)) {
            _productState.value = ProductReceivingUiState.NoPermission
            return
        }
        val wid = warehouseId
        if (wid == null) {
            Log.w(TAG, "loadProducts: missing warehouseId")
            _productState.value = ProductReceivingUiState.Error
            return
        }
        val today = LocalDate.now(clock)
        productJob?.cancel()
        if (!quiet) _productState.value = ProductReceivingUiState.Loading
        productJob = viewModelScope.launch {
            when (val r = fetchProductPage(wid, user.userId, today, 1)) {
                is NetworkResult.Success -> {
                    productToday = today
                    productEntries = r.data.items
                    productFetched = 0
                    acceptPage(r.data, 1)
                    publishProducts()
                }
                is NetworkResult.Error -> {
                    Log.w(TAG, "loadProducts (quiet=$quiet) failed: ${r.code} ${r.message}")
                    val current = _productState.value
                    val keepOld = quiet && productToday == today &&
                        (current is ProductReceivingUiState.Success || current == ProductReceivingUiState.Empty)
                    _productState.value = when {
                        r.code == 403 -> ProductReceivingUiState.NoPermission
                        // 静默刷新失败：同一天的旧列表留着；跨天了旧的「今天/昨天」就不对了
                        keepOld -> current
                        else -> ProductReceivingUiState.Error
                    }
                }
                NetworkResult.Loading -> Unit
            }
        }
    }

    private suspend fun fetchProductPage(
        warehouseId: Int,
        userId: String,
        today: LocalDate,
        page: Int
    ): NetworkResult<RecentEntryPage> = reportRepo.receivingDetails(
        warehouseId = warehouseId,
        from = today.minusDays(WINDOW_DAYS - 1),
        to = today,
        actor = actorKey(userId),
        pageSize = PRODUCT_PAGE_SIZE,
        page = page
    ).awaitResult()

    private fun acceptPage(page: RecentEntryPage, pageNumber: Int) {
        productFetched += page.items.size
        productTotal = page.total
        productNextPage = pageNumber + 1
        productLastPageEmpty = page.items.isEmpty()
    }

    private fun publishProducts() {
        val today = productToday ?: return
        val days = buildProductReport(productEntries, today)
        val hasMore = productFetched < productTotal && !productLastPageEmpty
        _productState.value = if (days.isEmpty() && !hasMore) {
            ProductReceivingUiState.Empty
        } else {
            ProductReceivingUiState.Success(days, hasMore)
        }
    }
}
