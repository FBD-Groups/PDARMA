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
         * 产品收货数据比这更新就不静默刷新（转屏会重新调用 [onEnter]，免得白发请求）；切页签两边都按这个算。
         * 码头收货从批次详情返回总是刷新：刚作废的包裹要马上反映到批次和件数上。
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
    private var productTotal = 0
    /** 下一页页码；已加载的页数 = productNextPage - 1。 */
    private var productNextPage = 1
    private var productLastPageEmpty = false

    // 每天的收货总数（daily-throughput 按天）单独请求，不挡首页明细。
    // 每次从第一页加载记一个代号，晚到的旧总数（代号对不上）直接丢掉。
    private var totalsJob: Job? = null
    private var productLoadGen = 0
    /** 已显示的明细属于哪次加载。 */
    private var productShownGen = 0
    /** 已到的总数属于哪次加载；值为 null 表示请求失败。 */
    private var totalsGen = 0
    private var totalsValue: Map<LocalDate, Int>? = null
    /** 表头用的每天总数；没有（还没到或失败）时表头退回已加载条数 /「N+」。 */
    private var productDayTotals: Map<LocalDate, Int>? = null

    /** 每次进入本页（含从批次详情返回、转屏）调用：只刷新当前页签。 */
    fun onEnter() = when (selectedTab.value) {
        ReportTab.Dock -> reloadDock()
        ReportTab.Products -> refreshProducts()
    }

    /** 切页签：没加载过就加载，已有数据且不新鲜就静默刷新。 */
    fun selectTab(tab: ReportTab) {
        if (tab == selectedTab.value) return
        savedStateHandle[KEY_TAB] = tab
        when (tab) {
            ReportTab.Dock -> if (dockJob?.isActive != true && !(hasDockData() && isFresh(dockLoadedAt))) reloadDock()
            ReportTab.Products -> refreshProducts()
        }
    }

    private fun isFresh(loadedAt: Instant?): Boolean {
        if (loadedAt == null) return false
        val age = Duration.between(loadedAt, clock.instant())
        return !age.isNegative && age < FRESH_FOR
    }

    private fun hasDockData(): Boolean =
        _uiState.value is ReceiveReportUiState.Success || _uiState.value == ReceiveReportUiState.Empty

    /** 码头收货没有分页、key 稳定，重新加载不丢东西：已有列表时静默刷新。 */
    private fun reloadDock() = load(showLoading = !hasDockData())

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
        // 加载更多进行中也算：等它结束，免得两个请求同时改已加载的页
        if (productJob?.isActive == true) return
        when (_productState.value) {
            ProductReceivingUiState.Idle, ProductReceivingUiState.Error -> loadProducts(quiet = false)
            is ProductReceivingUiState.Success, ProductReceivingUiState.Empty ->
                if (!isFresh(productLoadedAt)) loadProducts(quiet = true)
            ProductReceivingUiState.Loading, ProductReceivingUiState.NoPermission -> Unit
        }
    }

    /**
     * 取第一页（每天总数另行请求，不挡明细）。
     * [quiet] 时旧列表先留着；新的第一页能安全并进已加载的几页时就合并（见 [mergeFreshFirstPage]），
     * 转屏、返回都不会把已加载的页收回去。
     */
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
        val gen = ++productLoadGen
        productJob?.cancel()
        totalsJob?.cancel()
        if (!quiet) _productState.value = ProductReceivingUiState.Loading
        totalsJob = viewModelScope.launch {
            val totals = fetchDayTotals(wid, user.userId, today)
            if (gen != productLoadGen) return@launch
            totalsGen = gen
            totalsValue = totals
            if (productShownGen == gen) applyTotals(totals)
        }
        productJob = viewModelScope.launch {
            when (val r = fetchProductPage(wid, user.userId, today, 1)) {
                is NetworkResult.Success -> {
                    if (gen != productLoadGen) return@launch
                    val sameDay = productToday == today
                    val merged = quiet && sameDay && mergeFreshFirstPage(r.data)
                    if (!merged) {
                        productEntries = mergeProductEntries(emptyList(), r.data.items)
                        productNextPage = 1
                        acceptPage(r.data, 1)
                    }
                    productToday = today
                    productLoadedAt = clock.instant()
                    productShownGen = gen
                    // 这次的总数先到了就用；还没到时，同一天的静默刷新先沿用旧总数（表头不闪），
                    // 否则先按已加载条数 /「N+」显示，到了再更新表头
                    productDayTotals = when {
                        totalsGen == gen -> totalsValue
                        quiet && sameDay -> productDayTotals
                        else -> null
                    }
                    publishProducts()
                }
                is NetworkResult.Error -> {
                    Log.w(TAG, "loadProducts (quiet=$quiet) failed: ${r.code} ${r.message}")
                    totalsJob?.cancel()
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

    /**
     * 静默刷新时把新的第一页并进已加载的明细，保留后面几页和下一页页码。
     * 只在能确认「上次以来只多了新录入」时合并：新第一页里没见过的条数 = total 的增量，
     * 且新第一页与旧明细有重叠。这时旧的每一行仍在、只是整体后移了 added 位，
     * 下一页会与已加载的重叠 added 条（去重），不会漏行。
     * 有作废/删改（total 对不上）或新录入超过一页（没有重叠，中间会断）时返回 false，由调用方整页替换。
     */
    private fun mergeFreshFirstPage(fresh: RecentEntryPage): Boolean {
        val loadedPages = productNextPage - 1
        if (loadedPages <= 1 || productEntries.isEmpty()) return false
        val seen = productEntries.map { it.label ?: it }.toHashSet()
        val added = fresh.items.count { (it.label ?: it) !in seen }
        if (added >= fresh.items.size || fresh.total != productTotal + added) return false
        // 新的放前面：同一单元以新数据为准
        productEntries = mergeProductEntries(fresh.items, productEntries)
        productTotal = fresh.total
        return true
    }

    /** 总数到了：只换表头，保留「加载更多」进行中/失败的状态。 */
    private fun applyTotals(totals: Map<LocalDate, Int>?) {
        productDayTotals = totals
        val current = _productState.value as? ProductReceivingUiState.Success ?: return
        val today = productToday ?: return
        _productState.value = current.copy(days = buildProductReport(productEntries, today, totals, current.hasMore))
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
        productTotal = page.total
        productNextPage = pageNumber + 1
        productLastPageEmpty = page.items.isEmpty()
    }

    /** 已加载的页覆盖了前 (页数 × pageSize) 条；按页数算而不是按收到的条数，页间有重叠也不会提前判成没有更多。 */
    private fun hasMoreProducts(): Boolean =
        (productNextPage - 1) * PRODUCT_PAGE_SIZE < productTotal && !productLastPageEmpty

    private fun publishProducts() {
        val today = productToday ?: return
        val hasMore = hasMoreProducts()
        val days = buildProductReport(productEntries, today, productDayTotals, hasMore)
        _productState.value = if (days.isEmpty() && !hasMore) {
            ProductReceivingUiState.Empty
        } else {
            ProductReceivingUiState.Success(days, hasMore)
        }
    }
}
