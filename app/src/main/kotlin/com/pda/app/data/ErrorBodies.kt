package com.pda.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.Response

/**
 * 后端错误体有两种：`Results.Conflict("文字")` 这类序列化成一个 JSON 字符串（大部分接口），
 * 照片 URL 校验返回 `{ "error": "…" }`。两种都解析；不是 JSON 的纯文本原样返回；HTML（网关页）返回 null。
 */
object ErrorBodies {
    private const val MAX_LEN = 300

    fun parse(raw: String?): String? {
        val body = raw?.trim().orEmpty()
        if (body.isEmpty() || body.startsWith("<")) return null
        val element = runCatching { Json.parseToJsonElement(body) }.getOrNull()
            ?: return body.take(MAX_LEN)
        return when (element) {
            is JsonPrimitive -> if (element.isString) element.content.trim().ifEmpty { null } else null
            is JsonObject -> (element["error"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
            else -> null
        }
    }
}

/** 错误体里后端给的原文；没有（空、HTML 网关页、读失败）返回 null。错误体只能读一次。 */
fun serverErrorText(resp: Response<*>): String? =
    runCatching { ErrorBodies.parse(resp.errorBody()?.string()) }.getOrNull()

/** 统一的 HTTP 错误 → `NetworkResult.Error`：优先后端原文，没有就按状态码给兜底文字。保留状态码。 */
fun errorResultFrom(resp: Response<*>, fallback: String): NetworkResult.Error {
    val server = serverErrorText(resp)
    val message = server ?: when (resp.code()) {
        401 -> "Session expired, please sign in again"
        403 -> "No permission, contact your administrator"
        else -> "$fallback (${resp.code()})"
    }
    return NetworkResult.Error(message, resp.code())
}
