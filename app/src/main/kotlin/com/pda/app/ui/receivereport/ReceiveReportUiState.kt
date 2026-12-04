package com.pda.app.ui.receivereport

/** 收货明细页顶部的两个页签。 */
enum class ReportTab { Dock, Products }

/** 码头收货页签。 */
sealed interface ReceiveReportUiState {
    data object Loading : ReceiveReportUiState
    data object Empty : ReceiveReportUiState
    data class Success(val days: List<ReceiveReportDay>) : ReceiveReportUiState
    data class Error(val message: String) : ReceiveReportUiState
}

/** 产品收货页签。错误不带文字：界面只显示本地化的固定提示。 */
sealed interface ProductReceivingUiState {
    /** 还没切到过这个页签，没发请求。 */
    data object Idle : ProductReceivingUiState
    data object Loading : ProductReceivingUiState
    data object NoPermission : ProductReceivingUiState
    data object Empty : ProductReceivingUiState
    data object Error : ProductReceivingUiState
    data class Success(
        val days: List<ProductReceivingDay>,
        val hasMore: Boolean,
        val loadingMore: Boolean = false,
        val loadMoreFailed: Boolean = false
    ) : ProductReceivingUiState
}
