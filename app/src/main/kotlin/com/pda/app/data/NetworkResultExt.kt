package com.pda.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** 仓库的 Flow 都是 Loading → 一个终结结果；协调器里只关心终结结果。 */
suspend fun <T> Flow<NetworkResult<T>>.awaitResult(): NetworkResult<T> =
    first { it !is NetworkResult.Loading }
