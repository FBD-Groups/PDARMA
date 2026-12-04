package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import java.lang.reflect.Proxy

/** 跟 NetworkModule.provideJson() 保持一致。 */
val entryTestJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

/** 任何方法一调用就抛异常的接口实现：给只用到少数方法的 fake 仓库当构造参数。 */
inline fun <reified T : Any> throwingProxy(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
        when (m.name) {
            "toString" -> "throwingProxy<${T::class.java.simpleName}>"
            "hashCode" -> 0
            "equals" -> false
            else -> throw UnsupportedOperationException("unused: ${m.name}")
        }
    } as T

fun <T> result(r: NetworkResult<T>): Flow<NetworkResult<T>> = flowOf(NetworkResult.Loading, r)
