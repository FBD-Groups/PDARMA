package com.pda.app.ui.receivereport

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.RecentEntry
import com.pda.app.data.api.model.RecentEntryPage
import com.pda.app.data.api.model.StatsGranularity
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.MyStatsRepository
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.data.session.PagePermissions
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.mystats.actorKey
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant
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
        /** 后端明细接口把 pageSize 夹在 1–200，取上限少翻页。 */
        const val PRODUCT_PAGE_SIZE = 200
        /**
         * 数据比这更新就不静默刷新。转屏会重新调用 [onEnter]，而刷新会把已加载的几页收回第一页；
         * 从批次详情返回一般超过这个时间，偶尔没超过、少刷一次也无妨。
         */
        val FRESH_FOR: Duration = Duration.ofSeconds(30)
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
    private var dockLoadedAt: Instant? = null

    // 产品收货已加载的明细；分页都用首页那次的日期窗口，跨天也不会前后页对不上
    private var productJob: Job? = null
    private var productLoadedAt: Instant? = null
    private var productToday: LocalDate? = null
    private var productEntries: List<RecentEntry> = emptyList()
    /** 每天的收货总数（daily-throughput 按天）；请求失败时为 null，表头退回已加载条数。 */
    private var productDayTotals: Map<LocalDate, Int>? = null
    private var productFetched = 0
    private var productTotal = 0
    private var productNextPage = 1
    private var productLastPageEmpty = false

    /** 每次进入本页（含从批次详情返回、转屏）调用：只刷新当前页签。 */
    fun onEnter() = refresh(selectedTab.value)

    /** 切页签：没加载过就加载，已有数据且不新鲜就静默刷新。 */
    fun selectTab(tab: ReportTab) {
        if (tab == selectedTab.value) return
        savedStateHandle[KEY_TAB] = tab
        refresh(tab)
    }

    private fun refresh(tab: ReportTab) = when (tab) {
        ReportTab.Dock -> refreshDock()
        ReportTab.Products -> refreshProducts()
    }

    private fun isFresh(loadedAt: Instant?): Boolean {
        if (loadedAt == null) return false
        val age = Duration.between(loadedAt, clock.instant())
        return !age.isNegative && age < FRESH_FOR
    }

    private fun refreshDock() {
        if (dockJob?.isActive == true) return
        when (_uiState.value) {
            is ReceiveReportUiState.Success, ReceiveReportUiState.Empty ->
                if (!isFresh(dockLoadedAt)) load(showLoading = false)
            ReceiveReportUiState.Loading, is ReceiveReportUiState.Error -> load(showLoading = true)
        }
    }

    /**
     * 码头收货批次。
     * @param showLoading false 时（静默刷新）保留当前列表，避免整页闪 Loading。
     */
    fun load(showLoading: Boolean = true) {
        val wid = warehouseId
        val user = sessionManager.session.value?.user?.username
        if (wid == null || user.isNullOrBlank()) {
            _uiState.value = ReceiveReportUiState.Error(DockError.NoWarehouse)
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
                        dockLoadedAt = clock.instant()
                        val days = buildReceiveReport(result.data, today)
                        _uiState.value = if (days.isEmpty()) ReceiveReportUiState.Empty
                        else ReceiveReportUiState.Success(days)
                    }
                    is NetworkResult.Error -> {
                        Log.w(TAG, "load failed: ${result.code} ${result.message}")
                        // 静默刷新失败时保留旧列表；仅首次/显式加载才盖成 Error
                        if (showLoading || _uiState.value !is ReceiveReportUiState.Success) {
                            _uiState.value = ReceiveReportUiState.Error(DockError.LoadFailed)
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
                    productEntries = mergeProductEntries(productEntries, r.data.items)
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
        // 加载更多进行中也算：这时刷新会把正在追加的页收回第一页
        if (productJob?.isActive == true) return
        when (_productState.value) {
            ProductReceivingUiState.Idle, ProductReceivingUiState.Error -> loadProducts(quiet = false)
            is ProductReceivingUiState.Success, ProductReceivingUiState.Empty ->
                if (!isFresh(productLoadedAt)) loadProducts(quiet = true)
            ProductReceivingUiState.Loading, ProductReceivingUiState.NoPermission -> Unit
        }
    }

    /** 从第一页重新加载（同时取每天总数）；[quiet] 时旧列表先留着，新数据到了再替换。 */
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
            val totals = async { fetchDayTotals(wid, user.userId, today) }
            when (val r = fetchProductPage(wid, user.userId, today, 1)) {
                is NetworkResult.Success -> {
                    productDayTotals = totals.await()
                    productLoadedAt = clock.instant()
                    productToday = today
                    productEntries = mergeProductEntries(emptyList(), r.data.items)
                    productFetched = 0
                    acceptPage(r.data, 1)
                    publishProducts()
                }
                is NetworkResult.Error -> {
                    totals.cancel()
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

    /**
     * 同窗口、同人员 key 的 daily-throughput 按天数据：后端汇总与明细对收货用同一套记录、
     * 同样排除作废，每天的数就是该天明细的总条数。失败返回 null。
     */
    private suspend fun fetchDayTotals(warehouseId: Int, userId: String, today: LocalDate): Map<LocalDate, Int>? =
        when (val r = reportRepo.throughput(
            warehouseId = warehouseId,
            from = today.minusDays(WINDOW_DAYS - 1),
            to = today,
            granularity = StatsGranularity.Day,
            actor = actorKey(userId)
        ).awaitResult()) {
            is NetworkResult.Success -> receivingDayTotals(r.data.trend)
            is NetworkResult.Error -> {
                Log.w(TAG, "day totals failed: ${r.code} ${r.message}; header falls back to loaded count")
                null
            }
            NetworkResult.Loading -> null
        }

    private fun acceptPage(page: RecentEntryPage, pageNumber: Int) {
        productFetched += page.items.size
        productTotal = page.total
        productNextPage = pageNumber + 1
        productLastPageEmpty = page.items.isEmpty()
    }

    private fun publishProducts() {
        val today = productToday ?: return
        val hasMore = productFetched < productTotal && !productLastPageEmpty
        val days = buildProductReport(productEntries, today, productDayTotals, hasMore)
        _productState.value = if (days.isEmpty() && !hasMore) {
            ProductReceivingUiState.Empty
        } else {
            ProductReceivingUiState.Success(days, hasMore)
        }
    }
}
