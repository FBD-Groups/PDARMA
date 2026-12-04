package com.pda.app.data.api

import com.pda.app.data.api.model.DailyThroughputDto
import com.pda.app.data.api.model.WorkDetailPageDto
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

/** 作业日报（只读，要求 reports 页面权限）。日期用 `yyyy-MM-dd`，按服务器时间算边界。 */
interface ReportApiService {

    /** `actor` 是人员 key `U:{userId}`，后端精确比较。 */
    @GET("api/reports/daily-throughput")
    suspend fun dailyThroughput(
        @Query("warehouseId") warehouseId: Int,
        @Query("dateFrom") dateFrom: String,
        @Query("dateTo") dateTo: String,
        @Query("granularity") granularity: String,
        @Query("actor") actor: String
    ): Response<DailyThroughputDto>

    /** 不传 sortBy 时后端按时间倒序，默认排除作废。 */
    @GET("api/reports/daily-throughput/details")
    suspend fun details(
        @Query("warehouseId") warehouseId: Int,
        @Query("dateFrom") dateFrom: String,
        @Query("dateTo") dateTo: String,
        @Query("stage") stage: String,
        @Query("detailActor") detailActor: String,
        @Query("pageSize") pageSize: Int,
        @Query("page") page: Int
    ): Response<WorkDetailPageDto>
}
