# 收货录入 ① 数据层与核心逻辑 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把收货录入要用的接口、DTO、纯规则和三个流程协调器（找/建包裹、保存、保存结果不确定时核对）做成可单测的 Kotlin 代码，不含任何界面。

**Architecture:** 新增 `ReceivingEntryApiService` + `ReceivingEntryRepository`（沿用 `Flow<NetworkResult<T>>` + `flowOn(IO)`）。纯规则放 `ui/receivingentry/logic/`（无 Android 依赖、全部单测）。三个协调器 `PackageResolver` / `SaveCoordinator` / `UncertainSaveVerifier` 是普通类，由第 ② 份计划里的 ViewModel 构造持有，用 fake 仓库单测。

**Tech Stack:** Kotlin 2.0、Retrofit 2.11 + OkHttp 4.12、kotlinx.serialization 1.7.3、DataStore 1.1.1、Hilt（KSP）、JUnit4 + kotlinx-coroutines-test + MockWebServer。

**设计依据:** `docs/superpowers/specs/2026-12-03-pda-receiving-entry-design.md`（下称「设计」）。每个任务标了对应章节。

**本计划之后:** `2026-12-03-receiving-entry-2-viewmodel-ui.md`（ViewModel、四个页面、导航、首页入口），`2026-12-03-my-receiving-stats.md`（我的收货）。

---

## 与设计文档的两处有意偏差

1. 设计 §9 写的是「在 `ReceivingApiService` 里补方法、另建 `ReturnOrderApiService` / `InspectionApiService`」。这里把收货录入要用的新接口**全部放进一个新接口 `ReceivingEntryApiService`**。理由：`ReceivingApiService` 已经有 4 个测试文件手写了它的 fake（`ReceivingRepositoryTest`、`DockReceivingViewModelTest`、`BatchDetailViewModelTest`、`MatchReceivingAlertSerializationTest`），往里加方法就要改这 4 个 fake；新接口不影响码头收货。建批次、建包裹、传 dock 照片、关批次仍走现有 `ReceivingApiService` / `ReceivingRepository`。
2. 设计 §6.5「核对窗口」里提到可以先调一次 `match-candidates` 做正向确认（「可以先取一次」）。这是可选优化，本期不做：查不到时本来就要带着这一行重存，让后端判断。

## 运行测试的命令

本工程测试用 Debug 变体跑（`test` 是聚合任务，不认 `--tests`）：

```powershell
.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ErrorBodiesTest"
```

全部单测：

```powershell
.\gradlew.bat testDebugUnitTest
```

## 文件结构

新建（main，`app/src/main/kotlin/com/pda/app/` 下）：

| 文件 | 职责 |
|---|---|
| `data/ErrorBodies.kt` | 错误体解析（JSON 字符串 / `{ error }` / 纯文本）+ `errorResultFrom` |
| `data/ServerTime.kt` | 解析后端 `yyyy-MM-dd HH:mm:ss` / ISO 时间 |
| `data/NetworkResultExt.kt` | `Flow<NetworkResult<T>>.awaitResult()` |
| `data/api/ReceivingEntryApiService.kt` | 收货录入新接口 |
| `data/api/model/ReceivingEntryModels.kt` | 新 DTO + 领域模型 |
| `data/api/model/ReceivingEntryMappers.kt` | DTO → 领域模型 |
| `data/repository/ReceivingEntryRepository.kt` | 新仓库 |
| `data/prefs/PendingBatchStore.kt` | 待关批次列表（DataStore） |
| `data/session/PendingBatchCloser.kt` | 关批 / 补关 |
| `data/session/PagePermissions.kt` | 页面权限判断（含 Admin） |
| `di/ReceivingEntryModule.kt` | 绑定 `PendingBatchStore` |
| `ui/receivingentry/logic/ProductBarcodes.kt` | 条码分类、UPC-E 展开 |
| `ui/receivingentry/logic/ProductRecognition.kt` | 多张照片的识别结果合并、SN 选择 |
| `ui/receivingentry/logic/ReturnOrderMatching.kt` | 照搬网页 `findAutoMatchDetail` 等 |
| `ui/receivingentry/logic/ConditionPreselect.kt` | AI condition → 选项 |
| `ui/receivingentry/logic/SaveFailures.kt` | 保存错误分类 |
| `ui/receivingentry/logic/PackageRules.kt` | 选包裹、旧包裹、客户来源、客户写回决策 |
| `ui/receivingentry/logic/DraftRules.kt` | `UnitDraft`、保存拦截项、手选产品后的条码、请求体组装 |
| `ui/receivingentry/logic/AlertGate.kt` | 收货提醒 C / W 判定 |
| `ui/receivingentry/logic/PackageUnits.kt` | 按包裹翻页查单件 |
| `ui/receivingentry/logic/PackageResolver.kt` | 面单 → 包裹（§6.1） |
| `ui/receivingentry/logic/SaveCoordinator.kt` | 保存顺序 + 退货单重试 + 不确定时自动重试（§6.3 / §6.5） |
| `ui/receivingentry/logic/UncertainSaveVerifier.kt` | 核对窗口（§6.5） |

修改：

| 文件 | 改动 |
|---|---|
| `data/api/model/ReceivingModels.kt` | `CreateItemRequest.source` 去掉默认值；`ReceivingItemRowDto`、`ReceivingAlertDto` 补可空字段 |
| `data/repository/ReceivingRepository.kt` | `errorFrom` 改用 `errorResultFrom` |
| `di/NetworkModule.kt` | 提供 `ReceivingEntryApiService` |
| `app/src/test/java/com/pda/app/ReceivingRepositoryTest.kt` | 构造 `CreateItemRequest` 时补 `source` |

新建（test，`app/src/test/java/com/pda/app/receivingentry/` 下）：`TestSupport.kt` 和每个任务对应的 `*Test.kt`。

---

### Task 1: 错误体解析（两种格式）

设计 §6.6：后端大部分接口的错误体是一个 JSON 字符串，只有照片 URL 校验返回 `{ "error": "…" }`。现有 `ReceivingRepository.errorFrom` 只认后者。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/ErrorBodies.kt`
- Modify: `app/src/main/kotlin/com/pda/app/data/repository/ReceivingRepository.kt:307-319`
- Test: `app/src/test/java/com/pda/app/receivingentry/ErrorBodiesTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.ErrorBodies
import com.pda.app.data.errorResultFrom
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Response

class ErrorBodiesTest {

    @Test
    fun `json string body is unwrapped`() {
        assertEquals("SN A1 已在本包裹录入,请去编辑该单元。", ErrorBodies.parse("\"SN A1 已在本包裹录入,请去编辑该单元。\""))
    }

    @Test
    fun `error object body is unwrapped`() {
        assertEquals("bad url", ErrorBodies.parse("""{"error":"bad url"}"""))
    }

    @Test
    fun `plain text body is returned as is`() {
        assertEquals("Expected multipart/form-data.", ErrorBodies.parse("Expected multipart/form-data."))
    }

    @Test
    fun `blank html and non string json give null`() {
        assertNull(ErrorBodies.parse(""))
        assertNull(ErrorBodies.parse("   "))
        assertNull(ErrorBodies.parse("<html>502</html>"))
        assertNull(ErrorBodies.parse("""{"title":"x"}"""))
        assertNull(ErrorBodies.parse("123"))
    }

    @Test
    fun `errorResultFrom keeps server text and code`() {
        val resp = Response.error<Unit>(409, "\"This receiving item has been voided; units cannot be added.\"".toResponseBody("application/json".toMediaType()))
        val err = errorResultFrom(resp, "Save failed")
        assertEquals("This receiving item has been voided; units cannot be added.", err.message)
        assertEquals(409, err.code)
    }

    @Test
    fun `errorResultFrom falls back by status`() {
        fun empty(code: Int) = Response.error<Unit>(code, "".toResponseBody("application/json".toMediaType()))
        assertEquals("Session expired, please sign in again", errorResultFrom(empty(401), "x").message)
        assertEquals("No permission, contact your administrator", errorResultFrom(empty(403), "x").message)
        assertEquals("Save failed (500)", errorResultFrom(empty(500), "Save failed").message)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ErrorBodiesTest"`
Expected: 编译失败，`Unresolved reference: ErrorBodies`。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/data/ErrorBodies.kt`：

```kotlin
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

/** 统一的 HTTP 错误 → `NetworkResult.Error`：优先后端原文，没有就按状态码给兜底文字。保留状态码。 */
fun errorResultFrom(resp: Response<*>, fallback: String): NetworkResult.Error {
    val server = runCatching { ErrorBodies.parse(resp.errorBody()?.string()) }.getOrNull()
    val message = server ?: when (resp.code()) {
        401 -> "Session expired, please sign in again"
        403 -> "No permission, contact your administrator"
        else -> "$fallback (${resp.code()})"
    }
    return NetworkResult.Error(message, resp.code())
}
```

把 `ReceivingRepository.kt` 末尾的 `errorFrom` 整个替换成：

```kotlin
    private fun errorFrom(resp: Response<*>, fallback: String): NetworkResult.Error =
        com.pda.app.data.errorResultFrom(resp, fallback)
```

然后删掉 `ReceivingRepository.kt` 顶部不再使用的两个 import：`kotlinx.serialization.json.jsonObject`、`kotlinx.serialization.json.jsonPrimitive`。

- [ ] **Step 4: 跑新测试和码头收货原有测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ErrorBodiesTest" --tests "com.pda.app.ReceivingRepositoryTest"`
Expected: 全部 PASS（码头收货原来按 `{ error }` 断言的用例行为不变）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/ErrorBodies.kt app/src/main/kotlin/com/pda/app/data/repository/ReceivingRepository.kt app/src/test/java/com/pda/app/receivingentry/ErrorBodiesTest.kt
git commit -m "feat(receiving-entry): parse both plain-string and {error} error bodies" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: `CreateItemRequest.source` 默认值导致 "AI" 发不出去

设计 §6.5「序列化」：共享 `Json` 没开 `encodeDefaults`，字段值等于声明的默认值就不发。`source = "AI"` 恰好等于默认值，所以码头收货 AI 识别的包裹 `source` 一直没发出去。

**Files:**
- Modify: `app/src/main/kotlin/com/pda/app/data/api/model/ReceivingModels.kt:28`
- Modify: `app/src/test/java/com/pda/app/ReceivingRepositoryTest.kt:239`
- Test: `app/src/test/java/com/pda/app/receivingentry/CreateItemRequestSerializationTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.CreateItemRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateItemRequestSerializationTest {
    /** 跟 NetworkModule.provideJson() 一致：没有 encodeDefaults。 */
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @Test
    fun `source AI is actually encoded`() {
        val body = json.encodeToString(CreateItemRequest(receivingBatchId = 1, source = "AI"))
        assertTrue(body, body.contains("\"source\":\"AI\""))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.CreateItemRequestSerializationTest"`
Expected: FAIL，断言失败（输出的 JSON 里没有 `source`）。

- [ ] **Step 3: 去掉默认值**

`ReceivingModels.kt` 第 28 行：

```kotlin
    val source: String,
```

`ReceivingRepositoryTest.kt` 第 239 行改成：

```kotlin
        val req = CreateItemRequest(receivingBatchId = 42, photoPaths = listOf("/p.jpg"), customerName = "Eco", source = "AI")
```

（`DockReceivingViewModel.kt:416` 和 `:585` 已经显式传了 `source`，不用改。）

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.CreateItemRequestSerializationTest" --tests "com.pda.app.ReceivingRepositoryTest" --tests "com.pda.app.DockReceivingViewModelTest"`
Expected: 全部 PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/api/model/ReceivingModels.kt app/src/test/java/com/pda/app/ReceivingRepositoryTest.kt app/src/test/java/com/pda/app/receivingentry/CreateItemRequestSerializationTest.kt
git commit -m "fix(dock): always encode CreateItemRequest.source" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: DTO、领域模型、映射

设计 §5、§9。字段名对照后端 record（`ReceivingService.cs:27-195`、`ReceivingProductMatcher.cs:7-16`、`InspectionAccessoryCheck.cs:10-19`、`InspectionService.cs:1289-1294`、`ReturnOrderService.cs:39-55`）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/ServerTime.kt`
- Create: `app/src/main/kotlin/com/pda/app/data/api/model/ReceivingEntryModels.kt`
- Create: `app/src/main/kotlin/com/pda/app/data/api/model/ReceivingEntryMappers.kt`
- Modify: `app/src/main/kotlin/com/pda/app/data/api/model/ReceivingModels.kt:62-66`（`ReceivingItemRowDto`）、`:81-87`（`ReceivingAlertDto`）
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryModelsTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.ServerTime
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ReceivingAlertDto
import com.pda.app.data.api.model.ReceivingFormResponse
import com.pda.app.data.api.model.ReceivingFormValueDto
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReceivingItemRowDto
import com.pda.app.data.api.model.ReceivingUnitCreateRequest
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.customerRef
import com.pda.app.data.api.model.toAlertInfo
import com.pda.app.data.api.model.toConditionOptions
import com.pda.app.data.api.model.toCustomerUpdate
import com.pda.app.data.api.model.toPackageRow
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ReceivingEntryModelsTest {

    private fun unit() = ReceivingUnitCreateRequest(
        receivingItemId = 5, status = "Received", quantity = 1,
        receivingChannel = "Other", returnType = "Pecron", photoPaths = emptyList()
    )

    @Test
    fun `status and quantity are always encoded`() {
        val body = entryTestJson.encodeToString(MatchAndReceiveRequest(unit()))
        assertTrue(body, body.contains("\"status\":\"Received\""))
        assertTrue(body, body.contains("\"quantity\":1"))
        assertTrue(body, body.contains("\"photoPaths\":[]"))
        assertFalse(body, body.contains("returnOrderDetailId"))
        assertFalse(body, body.contains("serialNumber"))
    }

    @Test
    fun `package row parses new nullable fields`() {
        val dto = entryTestJson.decodeFromString(
            ReceivingItemRowDto.serializer(),
            """{"receivingItemId":9,"trackingNumber":"1Z1","customerId":7,"customerName":"Pecron","rmaNumber":"R1","status":"C","receivedDate":"2026-11-02 08:30:00","extra":1}"""
        )
        val row = dto.toPackageRow()!!
        assertEquals(9, row.receivingItemId)
        assertEquals(7L, row.customerId)
        assertEquals("C", row.status)
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 30), row.receivedDate)
    }

    @Test
    fun `server time accepts space T fraction and Z`() {
        val expected = LocalDateTime.of(2026, 12, 3, 9, 5, 7)
        assertEquals(expected, ServerTime.parse("2026-12-03 09:05:07"))
        assertEquals(expected, ServerTime.parse("2026-12-03T09:05:07"))
        assertEquals(expected.withNano(120_000_000), ServerTime.parse("2026-12-03T09:05:07.12Z"))
        assertNull(ServerTime.parse("garbage"))
        assertNull(ServerTime.parse(null))
    }

    @Test
    fun `customer update copies every field and only swaps customer`() {
        val d = ReceivingItemDetailDto(
            receivingItemId = 1, carrier = "UPS", trackingNumber = "1Z", rmaNumber = "R9", workOrderNumber = "W1",
            palletNumber = "P1", customerId = null, customerName = null, condition = "Good", weight = 2.5, needsReview = true
        )
        val req = d.toCustomerUpdate(CustomerRef(7, "Pecron"))
        assertEquals("UPS", req.carrier); assertEquals("1Z", req.trackingNumber); assertEquals("R9", req.rmaNumber)
        assertEquals("W1", req.workOrderNumber); assertEquals("P1", req.palletNumber); assertEquals("Good", req.condition)
        assertEquals(2.5, req.weight!!, 0.0); assertEquals(true, req.needsReview)
        assertEquals(7L, req.customerId); assertEquals("Pecron", req.customerName)
        assertNull(d.customerRef())
        val body = entryTestJson.encodeToString(req.copy(rmaNumber = null))
        assertTrue("full overwrite must send explicit nulls: $body", body.contains("\"rmaNumber\":null"))
    }

    @Test
    fun `condition options keep only the condition type and hide names over 32 chars`() {
        val form = ReceivingFormResponse(
            conditionTypeCode = "COND",
            values = listOf(
                ReceivingFormValueDto(typeCode = "COND", name = "Good", nameZh = "良好"),
                ReceivingFormValueDto(typeCode = "PKG", name = "Sealed"),
                ReceivingFormValueDto(typeCode = "COND", name = "x".repeat(33)),
                ReceivingFormValueDto(typeCode = "COND", name = "Damaged", nameZh = null)
            )
        )
        val options = form.toConditionOptions()
        assertEquals(listOf("Good", "Damaged"), options.map { it.name })
        assertEquals("良好", options[0].label(chinese = true))
        assertEquals("Good", options[0].label(chinese = false))
        assertEquals("Damaged", options[1].label(chinese = true))
        assertTrue(ReceivingFormResponse(conditionTypeCode = null).toConditionOptions().isEmpty())
    }

    @Test
    fun `alert needs id and instruction`() {
        assertNull(ReceivingAlertDto(id = "", instruction = "x").toAlertInfo())
        assertNull(ReceivingAlertDto(id = "a", instruction = " ").toAlertInfo())
        val info = ReceivingAlertDto(id = "a", instruction = "hold", serialNumber = "S1", rmaNumber = "").toAlertInfo()!!
        assertEquals("S1", info.serialNumber)
    }
}
```

同时新建测试公共文件 `app/src/test/java/com/pda/app/receivingentry/TestSupport.kt`（后面的任务会往里加 fake，这里先放最基础的部分）：

```kotlin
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
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryModelsTest"`
Expected: 编译失败（`ReceivingUnitCreateRequest` 等不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/data/ServerTime.kt`：

```kotlin
package com.pda.app.data

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField

/** 后端 LocalDateTimeJsonConverter 输出 "yyyy-MM-dd HH:mm:ss"；同时兼容 ISO 的 'T'、小数秒、末尾 Z。按服务器本地时间理解（设计 §6.5 / §7：本期按同时区处理）。 */
object ServerTime {
    private val FORMAT: DateTimeFormatter = DateTimeFormatterBuilder()
        .appendPattern("yyyy-MM-dd")
        .optionalStart().appendLiteral(' ').optionalEnd()
        .optionalStart().appendLiteral('T').optionalEnd()
        .appendPattern("HH:mm:ss")
        .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
        .toFormatter()

    fun parse(raw: String?): LocalDateTime? {
        val s = raw?.trim()?.removeSuffix("Z")?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { LocalDateTime.parse(s, FORMAT) }.getOrNull()
    }
}
```

`app/src/main/kotlin/com/pda/app/data/api/model/ReceivingEntryModels.kt`：

```kotlin
package com.pda.app.data.api.model

import kotlinx.serialization.Serializable
import java.time.LocalDateTime

// ───────────── DTO：包裹 ─────────────

/** GET /api/receiving-items/{id}（后端 ReceivingItemDetail）。 */
@Serializable
data class ReceivingItemDetailDto(
    val receivingItemId: Int,
    val receivingBatchId: Int = 0,
    val warehouseId: Int? = null,
    val carrier: String? = null,
    val trackingNumber: String? = null,
    val rmaNumber: String? = null,
    val workOrderNumber: String? = null,
    val palletNumber: String? = null,
    val customerId: Long? = null,
    val customerName: String? = null,
    val status: String = "",
    val needsReview: Boolean = false,
    val condition: String? = null,
    val weight: Double? = null,
    val photoUrls: List<String> = emptyList()
)

/** PUT /api/receiving-items/{id}：全量覆盖。字段故意都不给默认值，null 也会显式发出去，调用方必须逐个带回。 */
@Serializable
data class ReceivingItemUpdateRequest(
    val carrier: String?,
    val trackingNumber: String?,
    val rmaNumber: String?,
    val palletNumber: String?,
    val customerId: Long?,
    val customerName: String?,
    val condition: String?,
    val weight: Double?,
    val needsReview: Boolean?,
    val workOrderNumber: String?
)

/** POST /api/receiving-items/{id}/photos 的请求体。 */
@Serializable
data class PhotoUrlsRequest(val urls: List<String>)

// ───────────── DTO：单件 ─────────────

/** GET /api/receiving-unit-details/search 的行（后端 ReceivingUnitRow，只取用得到的字段）。 */
@Serializable
data class ReceivingUnitRowDto(
    val receivingUnitDetailId: String = "",
    val receivingItemId: Int = 0,
    val trackingNumber: String? = null,
    val serialNumber: String? = null,
    val sku: String? = null,
    val createdAt: String? = null
)

@Serializable
data class ReceivingUnitPage(
    val items: List<ReceivingUnitRowDto> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val size: Int = 20
)

// ───────────── DTO：产品 / 配件 / 初检 / AI ─────────────

@Serializable
data class ProductMatchResponse(val matchedBy: String? = null, val products: List<ProductMatchDto> = emptyList())

@Serializable
data class ProductMatchDto(
    val productId: Long,
    val sku: String = "",
    val productName: String = "",
    val upc: String? = null,
    val ean: String? = null
)

@Serializable
data class ProductOptionDto(val productId: Long, val sku: String = "", val productName: String = "")

@Serializable
data class RequiredAccessoriesResponse(
    val productId: Long? = null,
    val productSku: String? = null,
    val accessories: List<RequiredAccessoryDto> = emptyList(),
    val confirmRequired: Boolean = true
)

@Serializable
data class RequiredAccessoryDto(val id: String, val code: String? = null, val name: String = "")

@Serializable
data class ReceivingFormResponse(
    val conditionTypeCode: String? = null,
    val values: List<ReceivingFormValueDto> = emptyList()
)

@Serializable
data class ReceivingFormValueDto(
    val typeCode: String = "",
    val id: String = "",
    val name: String = "",
    val nameZh: String? = null,
    val displayOrder: Int = 0
)

/** POST /api/analyze mode=product 的响应（后端 GeminiAnalyzeService 输出的 camelCase 扁平对象）。 */
@Serializable
data class ProductAnalyzeResponse(
    val serialNumber: String? = null,
    val upcCode: String? = null,
    val sku: String? = null,
    val condition: String? = null
)

// ───────────── DTO：退货单 / 保存 ─────────────

@Serializable
data class ReturnOrderCandidateDto(
    val returnOrderId: String = "",
    val returnOrderNumber: String = "",
    val status: String = "",
    val customerId: Long? = null,
    val customerName: String? = null,
    val details: List<ReturnOrderCandidateDetailDto> = emptyList()
)

@Serializable
data class ReturnOrderCandidateDetailDto(
    val returnOrderDetailId: String = "",
    val sku: String? = null,
    val serialNumber: String? = null,
    val matchStatus: String = "",
    val matchedReceivingUnitDetailId: String? = null
)

/**
 * match-and-receive 的 unit。共享 Json 没开 encodeDefaults，所以必须发出去的字段
 * （status / quantity / receivingChannel / returnType / photoPaths）都**不给默认值**（设计 §6.5「序列化」）。
 */
@Serializable
data class ReceivingUnitCreateRequest(
    val receivingItemId: Int,
    val status: String,
    val quantity: Int,
    val receivingChannel: String,
    val returnType: String,
    val photoPaths: List<String>,
    val serialNumber: String? = null,
    val upc: String? = null,
    val ean: String? = null,
    val sku: String? = null,
    val productId: Long? = null,
    val condition: String? = null,
    val accessoryChecks: List<AccessoryCheckInput>? = null
)

@Serializable
data class AccessoryCheckInput(val accessoryId: String, val present: Boolean)

@Serializable
data class MatchAndReceiveRequest(
    val unit: ReceivingUnitCreateRequest,
    val returnOrderDetailId: String? = null
)

// ───────────── 领域模型（给 ViewModel / 逻辑用，不带网络冗余字段） ─────────────

data class CustomerRef(val id: Long, val name: String)

data class PackageRow(
    val receivingItemId: Int,
    val trackingNumber: String,
    val carrier: String?,
    val customerId: Long?,
    val customerName: String?,
    val rmaNumber: String?,
    val status: String,
    val receivedDate: LocalDateTime?
)

data class UnitRow(
    val id: String,
    val receivingItemId: Int,
    val serialNumber: String?,
    val sku: String?,
    val createdAt: LocalDateTime?
)

data class UnitPage(val items: List<UnitRow>, val total: Int)

data class ProductCandidate(val productId: Long, val sku: String, val productName: String)

data class Accessory(val id: String, val name: String)

/** confirmRequired 已经合并了「accessories 为空」：为 false 时不显示配件区、不带 accessoryChecks。 */
data class AccessoryRequirement(val confirmRequired: Boolean, val accessories: List<Accessory>)

data class ProductAnalysis(
    val serialNumber: String?,
    val upcCode: String?,
    val sku: String?,
    val condition: String?
)

data class ConditionOption(val name: String, val nameZh: String?) {
    /** 中文界面显示 nameZh，没有就显示 name；提交永远用 name（设计 §6.4）。 */
    fun label(chinese: Boolean): String = if (chinese) nameZh?.takeIf { it.isNotBlank() } ?: name else name
}

data class ReturnOrderLine(
    val detailId: String,
    val sku: String?,
    val serialNumber: String?,
    val matchStatus: String,
    val matchedUnitId: String?
)

data class ReturnOrderCandidate(
    val id: String,
    val number: String,
    val customerId: Long?,
    val customerName: String?,
    val lines: List<ReturnOrderLine>
)

data class ReceivingAlertInfo(
    val id: String,
    val instruction: String,
    val serialNumber: String?,
    val rmaNumber: String?
)

/** match-and-receive 的结果分三类：设计 §6.5「超时、断网、502 / 503 / 504」都算不确定。 */
sealed interface SaveResponse {
    data object Created : SaveResponse
    data class Rejected(val code: Int, val message: String) : SaveResponse
    data object Uncertain : SaveResponse
}
```

`app/src/main/kotlin/com/pda/app/data/api/model/ReceivingEntryMappers.kt`：

```kotlin
package com.pda.app.data.api.model

import android.util.Log
import com.pda.app.data.ServerTime

private const val TAG = "PDA/ReceivingEntryMappers"

/** 单件 Condition 列最长 32（设计 §6.4，`RmaDbContext.cs:679`）。 */
const val CONDITION_MAX_LENGTH = 32

fun ReceivingItemRowDto.toPackageRow(): PackageRow? {
    val id = receivingItemId ?: return null
    return PackageRow(
        receivingItemId = id,
        trackingNumber = trackingNumber.orEmpty(),
        carrier = carrier,
        customerId = customerId,
        customerName = customerName,
        rmaNumber = rmaNumber,
        status = status.orEmpty(),
        receivedDate = ServerTime.parse(receivedDate)
    )
}

fun ReceivingUnitRowDto.toUnitRow() =
    UnitRow(receivingUnitDetailId, receivingItemId, serialNumber, sku, ServerTime.parse(createdAt))

fun ReceivingUnitPage.toUnitPage() = UnitPage(items.map { it.toUnitRow() }, total)

fun ProductMatchDto.toCandidate() = ProductCandidate(productId, sku, productName)

fun ProductOptionDto.toCandidate() = ProductCandidate(productId, sku, productName)

fun RequiredAccessoriesResponse.toRequirement() = AccessoryRequirement(
    confirmRequired = confirmRequired && accessories.isNotEmpty(),
    accessories = accessories.map { Accessory(it.id, it.name) }
)

fun ProductAnalyzeResponse.toAnalysis() = ProductAnalysis(serialNumber, upcCode, sku, condition)

fun ReturnOrderCandidateDto.toCandidate() = ReturnOrderCandidate(
    id = returnOrderId,
    number = returnOrderNumber,
    customerId = customerId,
    customerName = customerName,
    lines = details.map {
        ReturnOrderLine(it.returnOrderDetailId, it.sku, it.serialNumber, it.matchStatus, it.matchedReceivingUnitDetailId)
    }
)

/** id 和 instruction 都非空才算命中（沿用码头收货 matchAlert 的判定）。 */
fun ReceivingAlertDto.toAlertInfo(): ReceivingAlertInfo? {
    val text = instruction
    return if (id.isNotBlank() && !text.isNullOrBlank()) ReceivingAlertInfo(id, text, serialNumber, rmaNumber) else null
}

fun ReceivingItemDetailDto.customerRef(): CustomerRef? = customerId?.let { CustomerRef(it, customerName.orEmpty()) }

/** 全量覆盖：读到的字段原样带回，只换客户（设计 §5「改包裹客户」）。 */
fun ReceivingItemDetailDto.toCustomerUpdate(customer: CustomerRef) = ReceivingItemUpdateRequest(
    carrier = carrier,
    trackingNumber = trackingNumber,
    rmaNumber = rmaNumber,
    palletNumber = palletNumber,
    customerId = customer.id,
    customerName = customer.name,
    condition = condition,
    weight = weight,
    needsReview = needsReview,
    workOrderNumber = workOrderNumber
)

/** 只留 typeCode == conditionTypeCode 的项；name 超过 32 字符的不显示并记日志（设计 §6.4）。 */
fun ReceivingFormResponse.toConditionOptions(): List<ConditionOption> {
    val code = conditionTypeCode?.takeIf { it.isNotBlank() } ?: return emptyList()
    return values
        .filter { it.typeCode == code && it.name.isNotBlank() }
        .filter { v ->
            val ok = v.name.length <= CONDITION_MAX_LENGTH
            if (!ok) Log.w(TAG, "condition option longer than $CONDITION_MAX_LENGTH, hidden: ${v.name}")
            ok
        }
        .map { ConditionOption(it.name, it.nameZh) }
}
```

`ReceivingModels.kt`：把 `ReceivingItemRowDto`（62-66 行）整个替换成：

```kotlin
@Serializable
data class ReceivingItemRowDto(
    val receivingItemId: Int? = null,
    val trackingNumber: String? = null,
    // 以下为收货录入新加（设计 §9），码头查重只用上面两个字段，不受影响。
    val carrier: String? = null,
    val customerId: Long? = null,
    val customerName: String? = null,
    val rmaNumber: String? = null,
    val status: String? = null,
    val receivedDate: String? = null
)
```

把 `ReceivingAlertDto`（81-87 行）整个替换成：

```kotlin
@Serializable
data class ReceivingAlertDto(
    val id: String,
    val trackingNumber: String? = null,
    val instruction: String? = null,
    val status: String? = null,
    // 收货录入用来判断宽查询的结果是不是本件（设计 §6.7）。
    val serialNumber: String? = null,
    val rmaNumber: String? = null
)
```

（替换前先看一眼这两段原来的 KDoc，保留在新定义上方。）

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryModelsTest" --tests "com.pda.app.ReceivingRepositoryTest"`
Expected: 全部 PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/ServerTime.kt app/src/main/kotlin/com/pda/app/data/api/model/ReceivingEntryModels.kt app/src/main/kotlin/com/pda/app/data/api/model/ReceivingEntryMappers.kt app/src/main/kotlin/com/pda/app/data/api/model/ReceivingModels.kt app/src/test/java/com/pda/app/receivingentry/ReceivingEntryModelsTest.kt app/src/test/java/com/pda/app/receivingentry/TestSupport.kt
git commit -m "feat(receiving-entry): DTOs, domain models and mappers" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: `ReceivingEntryApiService` + DI + `awaitResult`

设计 §5 表格。可空的 `@Query` 参数传 null 时 Retrofit 不发这个参数。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/api/ReceivingEntryApiService.kt`
- Create: `app/src/main/kotlin/com/pda/app/data/NetworkResultExt.kt`
- Modify: `app/src/main/kotlin/com/pda/app/di/NetworkModule.kt`（末尾加 provider）
- Test: `app/src/test/java/com/pda/app/receivingentry/AwaitResultTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.awaitResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AwaitResultTest {
    @Test
    fun `skips Loading and returns the terminal result`() = runTest {
        assertEquals(NetworkResult.Success(3), result(NetworkResult.Success(3)).awaitResult())
        assertEquals(NetworkResult.Error("x", 409), result<Int>(NetworkResult.Error("x", 409)).awaitResult())
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.AwaitResultTest"`
Expected: 编译失败（`awaitResult` 不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/data/NetworkResultExt.kt`：

```kotlin
package com.pda.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** 仓库的 Flow 都是 Loading → 一个终结结果；协调器里只关心终结结果。 */
suspend fun <T> Flow<NetworkResult<T>>.awaitResult(): NetworkResult<T> =
    first { it !is NetworkResult.Loading }
```

`app/src/main/kotlin/com/pda/app/data/api/ReceivingEntryApiService.kt`：

```kotlin
package com.pda.app.data.api

import com.pda.app.data.api.model.AnalyzeRequest
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.PhotoUrlsRequest
import com.pda.app.data.api.model.ProductAnalyzeResponse
import com.pda.app.data.api.model.ProductMatchResponse
import com.pda.app.data.api.model.ProductOptionDto
import com.pda.app.data.api.model.ReceivingFormResponse
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReceivingItemSearchPage
import com.pda.app.data.api.model.ReceivingItemUpdateRequest
import com.pda.app.data.api.model.ReceivingUnitPage
import com.pda.app.data.api.model.RequiredAccessoriesResponse
import com.pda.app.data.api.model.ReturnOrderCandidateDto
import com.pda.app.data.api.model.UploadPhotosResponse
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 收货录入（单件收货）用到的接口。和码头收货共用的建批次 / 建包裹 / dock 照片 / 关批次
 * 仍在 [ReceivingApiService]，这里不重复。
 */
interface ReceivingEntryApiService {

    /** 精确运单号找包裹：不传 status、不限日期，本地排除作废（设计 §6.1）。 */
    @GET("api/receiving-items/search")
    suspend fun searchPackages(
        @Query("warehouseId") warehouseId: Int,
        @Query("trackingNumberExact") trackingNumberExact: String,
        @Query("page") page: Int = 1,
        @Query("pageSize") pageSize: Int = 100
    ): Response<ReceivingItemSearchPage>

    @GET("api/receiving-items/{id}")
    suspend fun getPackage(@Path("id") id: Int): Response<ReceivingItemDetailDto>

    @PUT("api/receiving-items/{id}")
    suspend fun updatePackage(@Path("id") id: Int, @Body req: ReceivingItemUpdateRequest): Response<ResponseBody>

    /** 单件照片和「挂到已有包裹」的面单照片都传这里；字段名 files。 */
    @Multipart
    @POST("api/receiving-photos")
    suspend fun uploadReceivingPhoto(@Part file: MultipartBody.Part): Response<UploadPhotosResponse>

    @POST("api/receiving-items/{id}/photos")
    suspend fun attachPackagePhotos(@Path("id") id: Int, @Body req: PhotoUrlsRequest): Response<ResponseBody>

    /** trackingNumber / serialNumber 都是包含匹配，调用方按 receivingItemId 本地过滤。 */
    @GET("api/receiving-unit-details/search")
    suspend fun searchUnits(
        @Query("warehouseId") warehouseId: Int,
        @Query("trackingNumber") trackingNumber: String,
        @Query("serialNumber") serialNumber: String?,
        @Query("page") page: Int,
        @Query("pageSize") pageSize: Int = 100
    ): Response<ReceivingUnitPage>

    @GET("api/receiving-unit-details/product-match")
    suspend fun productMatch(
        @Query("customerId") customerId: Long,
        @Query("upc") upc: String?,
        @Query("ean") ean: String?,
        @Query("sku") sku: String?
    ): Response<ProductMatchResponse>

    @GET("api/receiving-unit-details/product-options")
    suspend fun productOptions(@Query("customerId") customerId: Long): Response<List<ProductOptionDto>>

    @GET("api/receiving-unit-details/required-accessories")
    suspend fun requiredAccessories(
        @Query("productId") productId: Long,
        @Query("sku") sku: String?
    ): Response<RequiredAccessoriesResponse>

    @GET("api/initial-inspection-options/receiving-form")
    suspend fun receivingForm(@Query("customerId") customerId: Long): Response<ReceivingFormResponse>

    /** mode = "product"。和码头收货的 analyze 同一个地址，只是响应结构不同。 */
    @POST("api/analyze")
    suspend fun analyzeProduct(@Body req: AnalyzeRequest): Response<ProductAnalyzeResponse>

    /**
     * 未命中时 body 是字面量 `null`，所以返回原始 [ResponseBody] 自己解码
     * （原因见 [ReceivingApiService.matchReceivingAlert] 的说明）。null 参数不发。
     */
    @GET("api/receiving-alerts/match")
    suspend fun matchAlert(
        @Query("trackingNumber") trackingNumber: String,
        @Query("serialNumber") serialNumber: String?,
        @Query("rmaNumber") rmaNumber: String?
    ): Response<ResponseBody>

    @GET("api/return-orders/match-candidates")
    suspend fun matchCandidates(
        @Query("tracking") tracking: String,
        @Query("warehouseId") warehouseId: Int
    ): Response<List<ReturnOrderCandidateDto>>

    @POST("api/return-orders/match-and-receive")
    suspend fun matchAndReceive(@Body req: MatchAndReceiveRequest): Response<ResponseBody>
}
```

`NetworkModule.kt`：顶部加 `import com.pda.app.data.api.ReceivingEntryApiService`，在 `provideReceivingApiService` 后面加：

```kotlin
    @Provides
    @Singleton
    fun provideReceivingEntryApiService(retrofit: Retrofit): ReceivingEntryApiService =
        retrofit.create(ReceivingEntryApiService::class.java)
```

- [ ] **Step 4: 跑测试并编译**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.AwaitResultTest"`
Expected: PASS。

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL（Hilt 图里多了一个 provider）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/NetworkResultExt.kt app/src/main/kotlin/com/pda/app/data/api/ReceivingEntryApiService.kt app/src/main/kotlin/com/pda/app/di/NetworkModule.kt app/src/test/java/com/pda/app/receivingentry/AwaitResultTest.kt
git commit -m "feat(receiving-entry): ReceivingEntryApiService and DI" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: 条码分类与 UPC-E 展开

设计 §6.2 第 1 点。纯函数，不依赖 ML Kit（ML Kit 格式到 `BarcodeKind` 的转换在第 ② 份计划里做）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ProductBarcodes.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ProductBarcodesTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import com.pda.app.ui.receivingentry.logic.classifyBarcodes
import com.pda.app.ui.receivingentry.logic.expandUpcE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductBarcodesTest {

    @Test
    fun `upc-e 8 digits expands and the check digit must match`() {
        assertEquals("042100005264", expandUpcE("04252614"))
        assertEquals("012345000065", expandUpcE("01234565"))
        assertNull(expandUpcE("04252615"))
        assertNull(expandUpcE("24252614"))
    }

    @Test
    fun `upc-e 7 digits only when first digit is 0 or 1`() {
        assertEquals("042100005264", expandUpcE("0425261"))
        assertNull(expandUpcE("4252614"))
    }

    @Test
    fun `upc-e 6 digits uses number system 0 for every last-digit rule`() {
        assertEquals("042100005264", expandUpcE("425261")) // 末位 0-2
        assertEquals("012300000451", expandUpcE("123453")) // 末位 3
        assertEquals("012340000015", expandUpcE("123414")) // 末位 4
        assertEquals("012345000065", expandUpcE("123456")) // 末位 5-9
    }

    @Test
    fun `upc-e 12 digits passes through, other lengths and non digits drop`() {
        assertEquals("042100005264", expandUpcE("042100005264"))
        assertNull(expandUpcE("12345"))
        assertNull(expandUpcE("04252A14"))
    }

    @Test
    fun `formats are routed to upc ean and serial candidates`() {
        val c = classifyBarcodes(
            listOf(
                ScannedBarcode("012345678905", BarcodeKind.UPC_A),
                ScannedBarcode("4006381333931", BarcodeKind.EAN_13),
                ScannedBarcode("SN12345678", BarcodeKind.CODE_128),
                ScannedBarcode("https://x.co/1", BarcodeKind.QR_CODE)
            ),
            tracking = "1Z999"
        )
        assertEquals("012345678905", c.upc)
        assertEquals("4006381333931", c.ean)
        assertEquals(listOf("SN12345678"), c.serialCandidates)
    }

    @Test
    fun `upc-e becomes upc and ean-8 becomes ean`() {
        assertEquals("042100005264", classifyBarcodes(listOf(ScannedBarcode("04252614", BarcodeKind.UPC_E)), null).upc)
        assertEquals("96385074", classifyBarcodes(listOf(ScannedBarcode("96385074", BarcodeKind.EAN_8)), null).ean)
    }

    @Test
    fun `serial candidates drop 2d, url, gs1, short and values equal to upc ean or tracking`() {
        val c = classifyBarcodes(
            listOf(
                ScannedBarcode("012345678905", BarcodeKind.UPC_A),
                ScannedBarcode("012345678905", BarcodeKind.CODE_128),
                ScannedBarcode("1Z999AA10123456784", BarcodeKind.CODE_128),
                ScannedBarcode("www.example.com/p", BarcodeKind.CODE_128),
                ScannedBarcode("]C10100012345678905", BarcodeKind.CODE_128),
                ScannedBarcode("AB\u001D123456", BarcodeKind.CODE_128),
                ScannedBarcode("12345", BarcodeKind.CODE_39),
                ScannedBarcode("SNDATAMATRIX1", BarcodeKind.DATA_MATRIX),
                ScannedBarcode("PN-778899", BarcodeKind.CODE_39),
                ScannedBarcode("sn778899x", BarcodeKind.ITF),
                ScannedBarcode("PN-778899", BarcodeKind.CODE_93)
            ),
            tracking = "1z999aa10123456784"
        )
        assertEquals(listOf("PN-778899", "sn778899x"), c.serialCandidates)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ProductBarcodesTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

/** 与 ML Kit 无关的条码格式；ML Kit 的格式常量在 MlKitBarcodeDecoder 里转换过来。 */
enum class BarcodeKind {
    UPC_A, UPC_E, EAN_13, EAN_8,
    CODE_128, CODE_39, CODE_93, ITF, CODABAR,
    QR_CODE, DATA_MATRIX, PDF417, AZTEC, OTHER
}

data class ScannedBarcode(val value: String, val kind: BarcodeKind)

data class ClassifiedBarcodes(val upc: String?, val ean: String?, val serialCandidates: List<String>)

private val LINEAR_KINDS = setOf(BarcodeKind.CODE_128, BarcodeKind.CODE_39, BarcodeKind.CODE_93, BarcodeKind.ITF, BarcodeKind.CODABAR)
private const val MIN_SERIAL_LENGTH = 6
private val DIGITS = Regex("^\\d+$")

/**
 * 设计 §6.2：UPC-A → upc；UPC-E 展开成 UPC-A → upc；EAN-13 / EAN-8 → ean。
 * SN 候选只看一维码，排除网址、GS1 串、少于 6 位、和本件 UPC / EAN / 包裹 Tracking 相同的值。
 */
fun classifyBarcodes(codes: List<ScannedBarcode>, tracking: String?): ClassifiedBarcodes {
    fun firstDigits(kind: BarcodeKind) =
        codes.firstOrNull { it.kind == kind && it.value.trim().matches(DIGITS) }?.value?.trim()

    val upc = firstDigits(BarcodeKind.UPC_A)
        ?: codes.asSequence().filter { it.kind == BarcodeKind.UPC_E }.mapNotNull { expandUpcE(it.value.trim()) }.firstOrNull()
    val ean = firstDigits(BarcodeKind.EAN_13) ?: firstDigits(BarcodeKind.EAN_8)
    val excluded = listOfNotNull(upc, ean, tracking?.trim()?.takeIf { it.isNotEmpty() })
        .map { it.uppercase() }.toSet()
    val serials = codes.asSequence()
        .filter { it.kind in LINEAR_KINDS }
        .map { it.value.trim() }
        .filter { it.length >= MIN_SERIAL_LENGTH }
        .filterNot { it.uppercase() in excluded }
        .filterNot { looksLikeUrl(it) || looksLikeGs1(it) }
        .distinct()
        .toList()
    return ClassifiedBarcodes(upc, ean, serials)
}

internal fun looksLikeUrl(v: String) = v.contains("://") || v.startsWith("www.", ignoreCase = true)

internal fun looksLikeGs1(v: String) = v.startsWith("]C1") || v.contains('\u001D')

/**
 * UPC-E → 12 位 UPC-A。ML Kit 实际返回几位没核实（设计 §11 第 6 条），按长度兼容：
 * 12 位原样；8 位（数制位 + 6 位 + 校验位）展开后校验位必须一致；7 位首位是 0/1 才当「数制位 + 6 位」；6 位数制位按 0。
 */
fun expandUpcE(raw: String): String? {
    if (!raw.matches(DIGITS)) return null
    return when (raw.length) {
        12 -> raw
        8 -> {
            val ns = raw[0]
            if (ns != '0' && ns != '1') return null
            val full = withCheckDigit(expandBody(ns, raw.substring(1, 7)))
            if (full.last() == raw.last()) full else null
        }
        7 -> {
            val ns = raw[0]
            if (ns != '0' && ns != '1') return null
            withCheckDigit(expandBody(ns, raw.substring(1)))
        }
        6 -> withCheckDigit(expandBody('0', raw))
        else -> null
    }
}

/** 数制位 + 中间 6 位 → UPC-A 前 11 位（标准展开规则，按第 6 位分四种）。 */
private fun expandBody(ns: Char, d: String): String = when (d[5]) {
    '0', '1', '2' -> "$ns${d[0]}${d[1]}${d[5]}0000${d[2]}${d[3]}${d[4]}"
    '3' -> "$ns${d[0]}${d[1]}${d[2]}00000${d[3]}${d[4]}"
    '4' -> "$ns${d[0]}${d[1]}${d[2]}${d[3]}00000${d[4]}"
    else -> "$ns${d[0]}${d[1]}${d[2]}${d[3]}${d[4]}0000${d[5]}"
}

private fun withCheckDigit(body11: String): String {
    var sum = 0
    body11.forEachIndexed { i, c -> sum += (c - '0') * (if (i % 2 == 0) 3 else 1) }
    return body11 + ('0' + (10 - sum % 10) % 10)
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ProductBarcodesTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ProductBarcodes.kt app/src/test/java/com/pda/app/receivingentry/ProductBarcodesTest.kt
git commit -m "feat(receiving-entry): barcode classification and UPC-E expansion" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: 多张产品照片的识别结果合并、SN 选择

设计 §6.2 第 2-4 点。按照片保存识别结果（删一张照片就把它的结果一起去掉），每次重新合并。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ProductRecognition.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ProductRecognitionTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import com.pda.app.ui.receivingentry.logic.pickSerial
import com.pda.app.ui.receivingentry.logic.resolveProductCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductRecognitionTest {

    private fun ai(sn: String? = null, upc: String? = null, sku: String? = null, cond: String? = null) =
        ProductAnalysis(sn, upc, sku, cond)

    @Test
    fun `barcode corrects the ai serial for case spaces and O-0 I-1`() {
        assertEquals("SN0011", pickSerial("sn O0I1", listOf("PN-123456", "SN0011")))
    }

    @Test
    fun `ai serial wins when no barcode is close`() {
        assertEquals("ABC12345", pickSerial("ABC12345", listOf("PN-123456", "MODEL-99")))
    }

    @Test
    fun `without ai serial only a single candidate is used`() {
        assertEquals("SN778899", pickSerial(null, listOf("SN778899")))
        assertNull(pickSerial(" ", listOf("SN778899", "PN-123456")))
        assertNull(pickSerial(null, emptyList()))
    }

    @Test
    fun `first non blank ai value wins across photos and barcodes beat ai upc`() {
        val photos = listOf(
            PhotoRecognition(ai = ai(sn = null, upc = "111111111111", sku = "A1-BLK")),
            PhotoRecognition(
                barcodes = listOf(ScannedBarcode("012345678905", BarcodeKind.UPC_A)),
                ai = ai(sn = "XYZ98765", sku = "IGNORED", cond = "Damage")
            )
        )
        val r = resolveProductCodes(photos, tracking = "1Z")
        assertEquals("XYZ98765", r.serial)
        assertEquals("012345678905", r.upc)
        assertNull(r.ean)
        assertEquals("A1-BLK", r.aiSku)
        assertEquals("Damage", r.aiCondition)
    }

    @Test
    fun `ai upc is used only when no barcode upc or ean, 13 digits go to ean`() {
        assertEquals("042100005264", resolveProductCodes(listOf(PhotoRecognition(ai = ai(upc = "042100005264"))), null).upc)
        val r = resolveProductCodes(listOf(PhotoRecognition(ai = ai(upc = "4006381333931"))), null)
        assertEquals("4006381333931", r.ean)
        assertNull(r.upc)
        assertNull(resolveProductCodes(listOf(PhotoRecognition(ai = ai(upc = "N/A"))), null).upc)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ProductRecognitionTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.ProductAnalysis

/** 一张产品类照片的识别结果。外箱类照片不做产品识别（设计 §6.2 第 4 点），不进这个列表。 */
data class PhotoRecognition(
    val barcodes: List<ScannedBarcode> = emptyList(),
    val ai: ProductAnalysis? = null
)

data class ResolvedCodes(
    val serial: String?,
    val upc: String?,
    val ean: String?,
    /** 只在没有确定产品时用来查 product-match；产品确定后保存发产品资料的 SKU（设计 §6.2）。 */
    val aiSku: String?,
    val aiCondition: String?
)

private val AI_UPC = Regex("^\\d{12,13}$")
private val WHITESPACE = Regex("\\s+")

/** 按拍摄顺序合并：条码取并集；AI 每个字段取第一张有值的（先到的不被后到的空值覆盖）。 */
fun resolveProductCodes(photos: List<PhotoRecognition>, tracking: String?): ResolvedCodes {
    val classified = classifyBarcodes(photos.flatMap { it.barcodes }, tracking)
    fun firstAi(pick: (ProductAnalysis) -> String?): String? =
        photos.firstNotNullOfOrNull { p -> p.ai?.let(pick)?.trim()?.takeIf { it.isNotEmpty() } }

    var upc = classified.upc
    var ean = classified.ean
    val aiUpc = firstAi { it.upcCode }?.takeIf { it.matches(AI_UPC) }
    if (upc == null && ean == null && aiUpc != null) {
        if (aiUpc.length == 13) ean = aiUpc else upc = aiUpc
    }
    return ResolvedCodes(
        serial = pickSerial(firstAi { it.serialNumber }, classified.serialCandidates),
        upc = upc,
        ean = ean,
        aiSku = firstAi { it.sku },
        aiCondition = firstAi { it.condition }
    )
}

/**
 * 设计 §6.2 第 3 点：AI 给了 SN → 条码里只差大小写 / 空格 / O-0 / I-1 的用条码值，否则用 AI 值；
 * AI 没给 → 条码候选只剩一个才用，多个不猜。
 */
fun pickSerial(aiSerial: String?, candidates: List<String>): String? {
    val ai = aiSerial?.trim()?.takeIf { it.isNotEmpty() }
    if (ai != null) return candidates.firstOrNull { looseSerialKey(it) == looseSerialKey(ai) } ?: ai
    return candidates.singleOrNull()
}

internal fun looseSerialKey(s: String): String =
    s.replace(WHITESPACE, "").uppercase().replace('O', '0').replace('I', '1')
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ProductRecognitionTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ProductRecognition.kt app/src/test/java/com/pda/app/receivingentry/ProductRecognitionTest.kt
git commit -m "feat(receiving-entry): merge per-photo recognition and pick serial" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: 退货单自动匹配（照搬网页）

设计 §6.3。规则照搬 `rma-frontend/client/src/lib/returnOrder.ts` 的 `findAutoMatchDetail`（89-113 行）和 `drawerUtils.ts` 的 `agreedCandidateCustomer`（73-88 行），另外 PDA 要求客户 id 非空才算（设计 §6.1 第 1 点）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ReturnOrderMatching.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ReturnOrderMatchingTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.ui.receivingentry.logic.agreedCandidateCustomer
import com.pda.app.ui.receivingentry.logic.findAutoMatchLine
import com.pda.app.ui.receivingentry.logic.lineLabel
import com.pda.app.ui.receivingentry.logic.markLineUsed
import com.pda.app.ui.receivingentry.logic.unmatchedLineCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReturnOrderMatchingTest {

    private fun line(id: String, sku: String? = null, sn: String? = null, status: String = "Unmatched") =
        ReturnOrderLine(id, sku, sn, status, null)

    private fun order(vararg lines: ReturnOrderLine, customerId: Long? = 7, name: String? = "Pecron") =
        ReturnOrderCandidate("ro", "RO-1", customerId, name, lines.toList())

    @Test
    fun `serial line wins even after a sku line`() {
        val c = listOf(order(line("a", sku = "A1"), line("b", sn = "sn 001")))
        assertEquals("b", findAutoMatchLine(c, sn = "SN001", sku = "A1")?.detailId)
    }

    @Test
    fun `exact sku beats an earlier UNKNOWN wildcard`() {
        val c = listOf(order(line("w", sku = "unknown"), line("e", sku = " a1 ")))
        assertEquals("e", findAutoMatchLine(c, sn = null, sku = "A1")?.detailId)
        assertEquals("w", findAutoMatchLine(c, sn = null, sku = "B2")?.detailId)
    }

    @Test
    fun `unit without sku never takes sku or wildcard lines`() {
        val c = listOf(order(line("w", sku = "UNKNOWN"), line("e", sku = "A1")))
        assertNull(findAutoMatchLine(c, sn = "X1", sku = null))
    }

    @Test
    fun `serial line with a different serial is skipped, matched lines ignored`() {
        val c = listOf(order(line("s", sn = "OTHER"), line("m", sku = "A1", status = "Matched")))
        assertNull(findAutoMatchLine(c, sn = "SN1", sku = "A1"))
    }

    @Test
    fun `marking a line used moves the next unit to the next wildcard`() {
        var c = listOf(order(line("w1", sku = "UNKNOWN"), line("w2", sku = "UNKNOWN")))
        assertEquals(2, unmatchedLineCount(c))
        c = markLineUsed(c, "w1")
        assertEquals("w2", findAutoMatchLine(c, sn = null, sku = "A1")?.detailId)
        assertEquals(1, unmatchedLineCount(c))
    }

    @Test
    fun `agreed customer needs same name and an id`() {
        assertEquals(CustomerRef(7, "Pecron"), agreedCandidateCustomer(listOf(order(), order(name = "pecron"))))
        assertNull(agreedCandidateCustomer(listOf(order(), order(customerId = 8, name = "Segway"))))
        assertNull(agreedCandidateCustomer(listOf(order(customerId = null))))
        assertNull(agreedCandidateCustomer(emptyList()))
    }

    @Test
    fun `line label gives order number and 1-based line index`() {
        val c = listOf(order(line("a"), line("b")))
        assertEquals("RO-1" to 2, lineLabel(c, "b"))
        assertNull(lineLabel(c, "zz"))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReturnOrderMatchingTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine

const val UNMATCHED = "Unmatched"
private const val UNKNOWN_SKU = "UNKNOWN"
private val WS = Regex("\\s+")

private fun normSn(s: String?) = (s ?: "").replace(WS, "").uppercase()
private fun normSku(s: String?) = (s ?: "").trim().lowercase()
private fun isUnknownSku(s: String?) = (s ?: "").trim().uppercase() == UNKNOWN_SKU

/** 逐行照搬网页 findAutoMatchDetail：SN 行精确比 SN；无 SN 行要本件有 SKU，精确 SKU 优先于 UNKNOWN 通配。 */
fun findAutoMatchLine(candidates: List<ReturnOrderCandidate>, sn: String?, sku: String?): ReturnOrderLine? {
    val snN = normSn(sn)
    val skuN = normSku(sku)
    var exact: ReturnOrderLine? = null
    var wildcard: ReturnOrderLine? = null
    for (c in candidates) for (d in c.lines) {
        if (d.matchStatus != UNMATCHED) continue
        if (!d.serialNumber.isNullOrEmpty()) {
            if (normSn(d.serialNumber) == snN) return d
        } else if (skuN.isEmpty()) {
            continue
        } else if (isUnknownSku(d.sku)) {
            if (wildcard == null) wildcard = d
        } else if (normSku(d.sku) == skuN) {
            if (exact == null) exact = d
        }
    }
    return exact ?: wildcard
}

/** 保存成功后重新取候选失败时的退路：本地把用掉的行标成已匹配（设计 §6.5「按成功处理」）。 */
fun markLineUsed(candidates: List<ReturnOrderCandidate>, detailId: String): List<ReturnOrderCandidate> =
    candidates.map { c ->
        c.copy(lines = c.lines.map { if (it.detailId == detailId) it.copy(matchStatus = "Matched") else it })
    }

/** ② 的「还差 N 件」。 */
fun unmatchedLineCount(candidates: List<ReturnOrderCandidate>): Int =
    candidates.sumOf { c -> c.lines.count { it.matchStatus == UNMATCHED } }

/** 网页 agreedCandidateCustomer：所有带客户名的候选名称一致（忽略大小写）才取；PDA 另要求 id 非空。 */
fun agreedCandidateCustomer(candidates: List<ReturnOrderCandidate>): CustomerRef? {
    val named = candidates.mapNotNull { c ->
        val name = c.customerName?.trim().orEmpty()
        if (name.isEmpty()) null else c.customerId to name
    }
    if (named.isEmpty()) return null
    val first = named.first()
    if (!named.all { it.second.equals(first.second, ignoreCase = true) }) return null
    val id = first.first ?: return null
    return CustomerRef(id, first.second)
}

/** ③「退货单（单号 · 第几行）」的显示用。 */
fun lineLabel(candidates: List<ReturnOrderCandidate>, detailId: String): Pair<String, Int>? {
    for (c in candidates) {
        val idx = c.lines.indexOfFirst { it.detailId == detailId }
        if (idx >= 0) return c.number to idx + 1
    }
    return null
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReturnOrderMatchingTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ReturnOrderMatching.kt app/src/test/java/com/pda/app/receivingentry/ReturnOrderMatchingTest.kt
git commit -m "feat(receiving-entry): return-order auto-match rules from web" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: AI condition → 状况选项

设计 §6.4。映射表照搬网页 `drawerUtils.ts:101-106` 的 `CONDITION_FROM_AI_CANDIDATES`。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ConditionPreselect.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ConditionPreselectTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.ConditionOption
import com.pda.app.ui.receivingentry.logic.preselectCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConditionPreselectTest {
    private val options = listOf(ConditionOption("New", "全新"), ConditionOption("Warning", "轻微"), ConditionOption("Damaged", "损坏"))

    @Test
    fun `maps ai verdict to an existing option name`() {
        assertEquals("Damaged", preselectCondition("Damage", options))
        assertEquals("Warning", preselectCondition(" fair ", options))
        assertEquals("New", preselectCondition("NEW", options))
    }

    @Test
    fun `no mapping or no matching option gives null`() {
        assertNull(preselectCondition("Good", options))
        assertNull(preselectCondition("Excellent", options))
        assertNull(preselectCondition(null, options))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ConditionPreselectTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.ConditionOption

/** 照搬网页 CONDITION_FROM_AI_CANDIDATES：AI 判定 → 可能的选项 name（小写）。 */
val CONDITION_FROM_AI_CANDIDATES: Map<String, List<String>> = mapOf(
    "new" to listOf("new"),
    "good" to listOf("good"),
    "fair" to listOf("fair", "warning"),
    "damage" to listOf("damaged", "damage", "defective", "broken")
)

/** 找到对应选项才预选，不自动造新值（设计 §6.4）。 */
fun preselectCondition(aiCondition: String?, options: List<ConditionOption>): String? {
    val key = aiCondition?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val candidates = CONDITION_FROM_AI_CANDIDATES[key] ?: return null
    return options.firstOrNull { it.name.trim().lowercase() in candidates }?.name
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ConditionPreselectTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/ConditionPreselect.kt app/src/test/java/com/pda/app/receivingentry/ConditionPreselectTest.kt
git commit -m "feat(receiving-entry): preselect condition from AI verdict" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: 保存错误分类

设计 §6.6 表格 + §6.5 核对窗口里 409 的三类。文本来源：`ReceivingProductMatcher.cs:26-30`、`ReceivingService.cs:1258/1260/1267`、`InspectionAccessoryCheck.cs:86`、`ReturnOrderService.cs:780/788/1011/1016`。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/SaveFailures.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/SaveFailuresTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.ui.receivingentry.logic.RoResaveConflict
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.classifyRoResaveConflict
import com.pda.app.ui.receivingentry.logic.classifySaveFailure
import com.pda.app.ui.receivingentry.logic.isDuplicateSerialMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveFailuresTest {

    @Test
    fun `backend texts map to failures`() {
        val dup = "SN A1 已在本包裹录入,请去编辑该单元。"
        assertEquals(SaveFailure.DuplicateSerial(dup), classifySaveFailure(409, dup))
        assertTrue(isDuplicateSerialMessage(dup))
        assertEquals(SaveFailure.NoCustomer, classifySaveFailure(400, "The package has no customer. Pick the package customer before receiving units."))
        assertEquals(SaveFailure.ProductNotFound, classifySaveFailure(400, "No active product in product master data matches this UPC/EAN or SKU for this customer. Add the product in product master data first."))
        assertEquals(SaveFailure.ProductNotFound, classifySaveFailure(400, "The selected product does not match this UPC/EAN or SKU for this customer."))
        assertEquals(SaveFailure.ProductAmbiguous, classifySaveFailure(400, "Several products match this UPC/EAN or SKU. Pick the product."))
        assertEquals(SaveFailure.NoProductCode, classifySaveFailure(400, "UPC/EAN or SKU is required to match a product in product master data."))
        assertEquals(SaveFailure.AccessoriesUnconfirmed, classifySaveFailure(400, "Please confirm every accessory (present or missing): Cable."))
        assertEquals(SaveFailure.PackageGone, classifySaveFailure(409, "This receiving item has been voided; units cannot be added."))
        assertEquals(SaveFailure.PackageGone, classifySaveFailure(400, "Receiving item not found. Re-query Tracking No., or refresh the page (stored id may be stale after DB reset)."))
        assertEquals(SaveFailure.ServerError, classifySaveFailure(500, "Save failed (500)"))
        assertEquals(SaveFailure.SessionExpired, classifySaveFailure(401, "whatever"))
        assertEquals(SaveFailure.Other("明细行 SKU 与收货件 SKU 不一致，无法匹配。"), classifySaveFailure(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。"))
    }

    @Test
    fun `return order 409 texts split into three groups`() {
        assertEquals(RoResaveConflict.ProbablySaved, classifyRoResaveConflict("该明细行已被匹配，请刷新后重新选择。"))
        assertEquals(RoResaveConflict.ProbablySaved, classifyRoResaveConflict("退货单当前为 Received，只有已确认或收货中的退货单可以匹配。"))
        assertEquals(RoResaveConflict.NotSaved, classifyRoResaveConflict("该明细行刚被他人匹配，请刷新后重新选择。"))
        assertEquals(RoResaveConflict.NotSaved, classifyRoResaveConflict("该收货件刚被他人匹配，请刷新后重新选择。"))
        assertEquals(RoResaveConflict.PackageGone, classifyRoResaveConflict("This receiving item has been voided; units cannot be added."))
        assertEquals(RoResaveConflict.Neutral, classifyRoResaveConflict("退货单已结单，禁止匹配。"))
        assertEquals(RoResaveConflict.Neutral, classifyRoResaveConflict("退货单当前为 Draft，只有已确认或收货中的退货单可以匹配。"))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.SaveFailuresTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

/** 保存失败（确定没存上）的分类，决定提示文字和打开哪个补选（设计 §6.6）。 */
sealed interface SaveFailure {
    data class DuplicateSerial(val message: String) : SaveFailure
    data object NoCustomer : SaveFailure
    data object ProductNotFound : SaveFailure
    data object ProductAmbiguous : SaveFailure
    data object NoProductCode : SaveFailure
    data object AccessoriesUnconfirmed : SaveFailure
    data object PackageGone : SaveFailure
    data object ServerError : SaveFailure
    data object SessionExpired : SaveFailure
    data class Other(val message: String) : SaveFailure
}

/** 后端固定文本的开头（英文常量见 ReceivingProductMatcher.cs:26-30）。 */
private object BackendText {
    const val NO_CODE = "UPC/EAN or SKU is required"
    const val NO_CUSTOMER = "The package has no customer"
    const val NOT_FOUND = "No active product in product master data matches"
    const val AMBIGUOUS = "Several products match"
    const val NOT_MATCHED = "The selected product does not match"
    const val ACCESSORIES = "Please confirm every accessory"
    const val VOIDED = "This receiving item has been voided"
    const val ITEM_NOT_FOUND = "Receiving item not found"
    const val RO_LINE_TAKEN = "该明细行已被匹配"
    const val RO_RECEIVED = "退货单当前为 Received"
    const val RO_LINE_RACE = "该明细行刚被他人匹配"
    const val RO_UNIT_RACE = "该收货件刚被他人匹配"
}

fun isDuplicateSerialMessage(message: String): Boolean =
    message.startsWith("SN ") && message.contains("已在本包裹录入")

private fun isPackageGone(m: String) = m.startsWith(BackendText.VOIDED) || m.startsWith(BackendText.ITEM_NOT_FOUND)

fun classifySaveFailure(code: Int, message: String): SaveFailure {
    val m = message.trim()
    return when {
        code == 401 -> SaveFailure.SessionExpired
        isDuplicateSerialMessage(m) -> SaveFailure.DuplicateSerial(m)
        m.startsWith(BackendText.NO_CUSTOMER) -> SaveFailure.NoCustomer
        m.startsWith(BackendText.NOT_FOUND) || m.startsWith(BackendText.NOT_MATCHED) -> SaveFailure.ProductNotFound
        m.startsWith(BackendText.AMBIGUOUS) -> SaveFailure.ProductAmbiguous
        m.startsWith(BackendText.NO_CODE) -> SaveFailure.NoProductCode
        m.startsWith(BackendText.ACCESSORIES) -> SaveFailure.AccessoriesUnconfirmed
        isPackageGone(m) -> SaveFailure.PackageGone
        code == 500 -> SaveFailure.ServerError
        else -> SaveFailure.Other(m)
    }
}

/** 核对窗口里「带着同一行重新保存」返回 409 时的三类（设计 §6.5），外加包裹已作废。 */
enum class RoResaveConflict { ProbablySaved, NotSaved, PackageGone, Neutral }

fun classifyRoResaveConflict(message: String): RoResaveConflict {
    val m = message.trim()
    return when {
        m.startsWith(BackendText.RO_LINE_TAKEN) || m.startsWith(BackendText.RO_RECEIVED) -> RoResaveConflict.ProbablySaved
        m.startsWith(BackendText.RO_LINE_RACE) || m.startsWith(BackendText.RO_UNIT_RACE) -> RoResaveConflict.NotSaved
        isPackageGone(m) -> RoResaveConflict.PackageGone
        else -> RoResaveConflict.Neutral
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.SaveFailuresTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/SaveFailures.kt app/src/test/java/com/pda/app/receivingentry/SaveFailuresTest.kt
git commit -m "feat(receiving-entry): classify save errors by backend text" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 10: 包裹与客户规则

设计 §6.1 第 2、4 点，§6.5 第 2 步。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/PackageRules.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/PackageRulesTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.WriteBackDecision
import com.pda.app.ui.receivingentry.logic.decideWriteBack
import com.pda.app.ui.receivingentry.logic.isOldPackage
import com.pda.app.ui.receivingentry.logic.pickPackage
import com.pda.app.ui.receivingentry.logic.resolveInitialCustomer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PackageRulesTest {
    private val t0 = LocalDateTime.of(2026, 12, 3, 10, 0)
    private fun row(id: Int, status: String, daysAgo: Long) =
        PackageRow(id, "1Z", null, null, null, null, status, t0.minusDays(daysAgo))

    @Test
    fun `voided packages are dropped and the newest of O or C wins`() {
        assertEquals(2, pickPackage(listOf(row(1, "O", 5), row(2, "C", 1), row(3, "V", 0)))?.receivingItemId)
        assertEquals(1, pickPackage(listOf(row(1, "O", 40), row(3, "v", 0)))?.receivingItemId)
        assertNull(pickPackage(listOf(row(3, "V", 0))))
        assertNull(pickPackage(emptyList()))
    }

    @Test
    fun `packages older than 30 days are flagged`() {
        assertTrue(isOldPackage(t0.minusDays(31), t0))
        assertFalse(isOldPackage(t0.minusDays(30), t0))
        assertFalse(isOldPackage(null, t0))
    }

    @Test
    fun `customer priority is package then label then return order`() {
        val pkg = CustomerRef(1, "P"); val label = CustomerRef(2, "L"); val ro = CustomerRef(3, "R")
        assertEquals(CustomerSource.Package, resolveInitialCustomer(pkg, label, ro)?.source)
        assertEquals(label, resolveInitialCustomer(null, label, ro)?.customer)
        assertEquals(CustomerSource.ReturnOrder, resolveInitialCustomer(null, null, ro)?.source)
        assertNull(resolveInitialCustomer(null, null, null))
    }

    @Test
    fun `write back decision`() {
        val a = CustomerRef(1, "A"); val b = CustomerRef(2, "B")
        assertEquals(WriteBackDecision.Write, decideWriteBack(db = null, local = a, operatorChanged = false))
        assertEquals(WriteBackDecision.Keep, decideWriteBack(db = a, local = a, operatorChanged = true))
        assertEquals(WriteBackDecision.UseDb(a), decideWriteBack(db = a, local = b, operatorChanged = false))
        assertEquals(WriteBackDecision.Write, decideWriteBack(db = a, local = b, operatorChanged = true))
        assertEquals(WriteBackDecision.UseDb(a), decideWriteBack(db = a, local = null, operatorChanged = false))
        assertEquals(WriteBackDecision.Missing, decideWriteBack(db = null, local = null, operatorChanged = false))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PackageRulesTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import java.time.LocalDateTime

/** 旧包裹提示天数（设计 §6.1、§11 第 5 条，暂定 30）。 */
const val OLD_PACKAGE_DAYS = 30L

/** 排除作废（V），在 O / C 里取 receivedDate 最新的（设计 §6.1 第 2 点）。 */
fun pickPackage(rows: List<PackageRow>): PackageRow? =
    rows.filterNot { it.status.equals("V", ignoreCase = true) }
        .maxByOrNull { it.receivedDate ?: LocalDateTime.MIN }

fun isOldPackage(receivedDate: LocalDateTime?, now: LocalDateTime): Boolean =
    receivedDate != null && receivedDate.isBefore(now.minusDays(OLD_PACKAGE_DAYS))

enum class CustomerSource { Package, Label, ReturnOrder, Operator }

data class ChosenCustomer(val customer: CustomerRef, val source: CustomerSource)

/** 设计 §6.1 第 4 点：包裹已有客户 → 面单 AI（非空 id）→ 退货单候选一致的客户。 */
fun resolveInitialCustomer(pkg: CustomerRef?, label: CustomerRef?, agreed: CustomerRef?): ChosenCustomer? = when {
    pkg != null -> ChosenCustomer(pkg, CustomerSource.Package)
    label != null -> ChosenCustomer(label, CustomerSource.Label)
    agreed != null -> ChosenCustomer(agreed, CustomerSource.ReturnOrder)
    else -> null
}

sealed interface WriteBackDecision {
    /** 数据库和 PDA 一样，不用写。 */
    data object Keep : WriteBackDecision
    /** 带全部原字段 PUT，只换客户。 */
    data object Write : WriteBackDecision
    /** 数据库已有客户而员工没主动改：改用数据库的客户，停在 ③ 让员工核对产品。 */
    data class UseDb(val customer: CustomerRef) : WriteBackDecision
    data object Missing : WriteBackDecision
}

/** 设计 §6.5 保存顺序第 2 步。 */
fun decideWriteBack(db: CustomerRef?, local: CustomerRef?, operatorChanged: Boolean): WriteBackDecision = when {
    local == null -> if (db == null) WriteBackDecision.Missing else WriteBackDecision.UseDb(db)
    db == null -> WriteBackDecision.Write
    db.id == local.id -> WriteBackDecision.Keep
    operatorChanged -> WriteBackDecision.Write
    else -> WriteBackDecision.UseDb(db)
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PackageRulesTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/PackageRules.kt app/src/test/java/com/pda/app/receivingentry/PackageRulesTest.kt
git commit -m "feat(receiving-entry): package pick, old-package flag, customer write-back rules" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 11: 单件草稿、保存拦截项、请求体组装

设计 §4 ③（SN 和 UPC / EAN 至少一个）、§6.2（手选产品后的条码、发产品资料 SKU）、§6.5（请求体）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/DraftRules.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/DraftRulesTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryCheckInput
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.ui.receivingentry.logic.DraftCheck
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.UnitDraft
import com.pda.app.ui.receivingentry.logic.accessoryChecks
import com.pda.app.ui.receivingentry.logic.buildUnitRequest
import com.pda.app.ui.receivingentry.logic.codesAfterProductPick
import com.pda.app.ui.receivingentry.logic.saveBlockers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftRulesTest {

    private fun draft() = UnitDraft(
        receivingItemId = 5, tracking = "1Z", customer = CustomerRef(7, "Pecron"), customerChangedByOperator = false,
        serial = " SN1 ", upc = "012345678905", ean = null, productId = 11, productSku = "A1",
        condition = "Damaged", photoUrls = listOf("/api/receiving-photos/a.jpg"),
        accessoryChecks = emptyList(), returnOrderDetailId = "rod-1"
    )

    @Test
    fun `request uses product sku, customer as returnType, carrier fallback Other`() {
        val req = buildUnitRequest(draft(), customerName = "Pecron", carrier = " ", withReturnOrder = true)
        assertEquals("Received", req.unit.status)
        assertEquals(1, req.unit.quantity)
        assertEquals("Other", req.unit.receivingChannel)
        assertEquals("Pecron", req.unit.returnType)
        assertEquals("SN1", req.unit.serialNumber)
        assertEquals("A1", req.unit.sku)
        assertEquals(11L, req.unit.productId)
        assertNull(req.unit.accessoryChecks)
        assertEquals("rod-1", req.returnOrderDetailId)
        assertEquals("UPS", buildUnitRequest(draft(), "Pecron", "UPS", withReturnOrder = false).unit.receivingChannel)
        assertNull(buildUnitRequest(draft(), "Pecron", "UPS", withReturnOrder = false).returnOrderDetailId)
    }

    @Test
    fun `manual pick keeps codes only when the product is among barcode matches`() {
        val matches = listOf(ProductCandidate(11, "A1", "a"), ProductCandidate(12, "A2", "b"))
        assertEquals("U" to "E", codesAfterProductPick(12, matches, "U", "E"))
        assertEquals(null to null, codesAfterProductPick(99, matches, "U", "E"))
        assertEquals(null to null, codesAfterProductPick(11, emptyList(), "U", null))
    }

    @Test
    fun `accessory checks only when confirmation is required`() {
        val req = AccessoryRequirement(true, listOf(Accessory("a1", "Cable"), Accessory("a2", "Manual")))
        assertEquals(listOf(AccessoryCheckInput("a1", true), AccessoryCheckInput("a2", false)), accessoryChecks(req, mapOf("a1" to true, "a2" to false)))
        assertNull(accessoryChecks(AccessoryRequirement(false, emptyList()), emptyMap()))
        assertNull(accessoryChecks(null, emptyMap()))
    }

    @Test
    fun `save blockers`() {
        val ok = DraftCheck(
            hasPackage = true, customerId = 7, productId = 11, serial = "SN1", upc = null, ean = null,
            codesClearedByPick = false, accessoryIds = listOf("a1"), accessoryAnswers = mapOf("a1" to true),
            accessoriesRequired = true, photoUploadFailed = false
        )
        assertTrue(saveBlockers(ok).isEmpty())
        assertEquals(listOf(SaveBlocker.NoPackage), saveBlockers(ok.copy(hasPackage = false)))
        assertEquals(listOf(SaveBlocker.MissingCustomer, SaveBlocker.MissingProduct), saveBlockers(ok.copy(customerId = null, productId = null)))
        assertEquals(listOf(SaveBlocker.MissingCode), saveBlockers(ok.copy(serial = " ")))
        assertEquals(listOf(SaveBlocker.CodesClearedNoSerial), saveBlockers(ok.copy(serial = null, codesClearedByPick = true)))
        assertTrue(saveBlockers(ok.copy(serial = null, ean = "96385074")).isEmpty())
        assertEquals(listOf(SaveBlocker.AccessoriesIncomplete), saveBlockers(ok.copy(accessoryAnswers = emptyMap())))
        assertTrue(saveBlockers(ok.copy(accessoryAnswers = emptyMap(), accessoriesRequired = false)).isEmpty())
        assertEquals(listOf(SaveBlocker.PhotoUploadFailed), saveBlockers(ok.copy(photoUploadFailed = true)))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.DraftRulesTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.AccessoryCheckInput
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingUnitCreateRequest

/** 保存一件需要的全部本地信息。由 ViewModel 在点保存时组装。 */
data class UnitDraft(
    val receivingItemId: Int,
    /** ① 时的包裹 Tracking；保存时以数据库里读到的为准（设计 §6.7 规则 2）。 */
    val tracking: String,
    val customer: CustomerRef?,
    /** 员工在 ③a 主动改过客户（只有包裹上没有单件时才允许）。 */
    val customerChangedByOperator: Boolean,
    val serial: String?,
    val upc: String?,
    val ean: String?,
    val productId: Long?,
    /** 产品资料的 SKU，不是 AI 读到的（设计 §6.2）。 */
    val productSku: String?,
    val condition: String?,
    val photoUrls: List<String>,
    val accessoryChecks: List<AccessoryCheckInput>?,
    val returnOrderDetailId: String?
)

fun receivingChannel(carrier: String?): String = carrier?.trim()?.takeIf { it.isNotEmpty() } ?: "Other"

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** 设计 §6.5 请求体。returnType = 客户名；receivingChannel = 包裹承运商，没有就 Other。 */
fun buildUnitRequest(d: UnitDraft, customerName: String, carrier: String?, withReturnOrder: Boolean) =
    MatchAndReceiveRequest(
        unit = ReceivingUnitCreateRequest(
            receivingItemId = d.receivingItemId,
            status = "Received",
            quantity = 1,
            receivingChannel = receivingChannel(carrier),
            returnType = customerName,
            photoPaths = d.photoUrls,
            serialNumber = d.serial.clean(),
            upc = d.upc.clean(),
            ean = d.ean.clean(),
            sku = d.productSku.clean(),
            productId = d.productId,
            condition = d.condition.clean(),
            accessoryChecks = d.accessoryChecks?.takeIf { it.isNotEmpty() }
        ),
        returnOrderDetailId = if (withReturnOrder) d.returnOrderDetailId else null
    )

/**
 * 设计 §6.2「手选产品后的条码处理」：选中的产品在这次 product-match 的候选里 → 保留 UPC / EAN；
 * 不在 → 清掉，只带 productId + sku。
 */
fun codesAfterProductPick(
    pickedProductId: Long,
    barcodeMatches: List<ProductCandidate>,
    upc: String?,
    ean: String?
): Pair<String?, String?> =
    if (barcodeMatches.any { it.productId == pickedProductId }) upc to ean else null to null

/** 产品要求确认配件时才带；只带员工点过的项（全部点完才允许保存，见 [saveBlockers]）。 */
fun accessoryChecks(req: AccessoryRequirement?, answers: Map<String, Boolean>): List<AccessoryCheckInput>? {
    if (req == null || !req.confirmRequired) return null
    return req.accessories.mapNotNull { a -> answers[a.id]?.let { AccessoryCheckInput(a.id, it) } }
}

enum class SaveBlocker {
    NoPackage, MissingCustomer, MissingProduct,
    /** 「没识别到 SN 或 UPC，请补拍产品标签」 */
    MissingCode,
    /** 「条码对不上所选产品，又没有 SN，请补拍产品标签，或到网页端处理」 */
    CodesClearedNoSerial,
    AccessoriesIncomplete,
    PhotoUploadFailed
}

data class DraftCheck(
    val hasPackage: Boolean,
    val customerId: Long?,
    val productId: Long?,
    val serial: String?,
    val upc: String?,
    val ean: String?,
    val codesClearedByPick: Boolean,
    val accessoriesRequired: Boolean,
    val accessoryIds: List<String>,
    val accessoryAnswers: Map<String, Boolean>,
    val photoUploadFailed: Boolean
)

fun saveBlockers(c: DraftCheck): List<SaveBlocker> = buildList {
    if (!c.hasPackage) add(SaveBlocker.NoPackage)
    if (c.customerId == null) add(SaveBlocker.MissingCustomer)
    if (c.productId == null) add(SaveBlocker.MissingProduct)
    if (c.serial.clean() == null && c.upc.clean() == null && c.ean.clean() == null) {
        add(if (c.codesClearedByPick) SaveBlocker.CodesClearedNoSerial else SaveBlocker.MissingCode)
    }
    if (c.accessoriesRequired && c.accessoryIds.any { it !in c.accessoryAnswers }) add(SaveBlocker.AccessoriesIncomplete)
    if (c.photoUploadFailed) add(SaveBlocker.PhotoUploadFailed)
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.DraftRulesTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/DraftRules.kt app/src/test/java/com/pda/app/receivingentry/DraftRulesTest.kt
git commit -m "feat(receiving-entry): unit draft, save blockers and request builder" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 12: 收货提醒 C / W 判定

设计 §6.7 规则 2、5。精确查询结果 C = 后端这次保存会关的那条；宽查询结果 W 只提醒。员工确认过的按（id, 身份）记住，只对当前这一件有效。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/AlertGate.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/AlertGateTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.ui.receivingentry.logic.AlertDecision
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import com.pda.app.ui.receivingentry.logic.ConfirmedAlert
import com.pda.app.ui.receivingentry.logic.decideAlerts
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertGateTest {
    private val g = ReceivingAlertInfo("G", "通用处置", null, null)
    private val s = ReceivingAlertInfo("S", "SN-B 处置", "SN-B", null)
    private fun ok(a: ReceivingAlertInfo?) = NetworkResult.Success(a)
    private val fail = NetworkResult.Error("timeout")

    @Test
    fun `nothing found proceeds without ack`() {
        assertEquals(AlertDecision.Proceed(null), decideAlerts(ok(null), ok(null), emptySet()))
    }

    @Test
    fun `same alert in both queries is shown once as C`() {
        assertEquals(AlertDecision.Confirm(listOf(AlertPrompt(g, AlertRole.Closes))), decideAlerts(ok(g), ok(g), emptySet()))
    }

    @Test
    fun `different W is shown after C`() {
        assertEquals(
            AlertDecision.Confirm(listOf(AlertPrompt(g, AlertRole.Closes), AlertPrompt(s, AlertRole.Other))),
            decideAlerts(ok(g), ok(s), emptySet())
        )
    }

    @Test
    fun `confirmed with the same role is not shown again and C is acked`() {
        val confirmed = setOf(ConfirmedAlert("G", AlertRole.Closes), ConfirmedAlert("S", AlertRole.Other))
        assertEquals(AlertDecision.Proceed("G"), decideAlerts(ok(g), ok(s), confirmed))
    }

    @Test
    fun `role change shows again`() {
        val confirmed = setOf(ConfirmedAlert("S", AlertRole.Other))
        assertEquals(AlertDecision.Confirm(listOf(AlertPrompt(s, AlertRole.Closes))), decideAlerts(ok(s), ok(s), confirmed))
    }

    @Test
    fun `exact query failure shows W only and acks nothing`() {
        assertEquals(AlertDecision.Confirm(listOf(AlertPrompt(s, AlertRole.Other))), decideAlerts(fail, ok(s), emptySet()))
        assertEquals(AlertDecision.Proceed(null), decideAlerts(fail, ok(s), setOf(ConfirmedAlert("S", AlertRole.Other))))
        assertEquals(AlertDecision.Proceed(null), decideAlerts(fail, fail, emptySet()))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.AlertGateTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ReceivingAlertInfo

/**
 * 精确查询里缺的 SN / RMA 传这个不可能出现的值：查询接口对传了的字段是「等于它或规则为空」，
 * 这样只剩「规则为空」的提醒，和后端保存时自动流转的条件一致（设计 §6.7）。
 */
const val ALERT_NONE_PLACEHOLDER = "__PDA_NONE__"

enum class AlertRole {
    /** C：后端这次保存会关掉的那条；确认后保存成功要 acknowledge。 */
    Closes,
    /** W：绑定了别的 SN / RMA，本次保存不会关它；只提醒，不记、不 acknowledge。 */
    Other
}

data class AlertPrompt(val alert: ReceivingAlertInfo, val role: AlertRole)

data class ConfirmedAlert(val id: String, val role: AlertRole)

sealed interface AlertDecision {
    data class Proceed(val ackId: String?) : AlertDecision
    /** 只列还没以同样身份确认过的提醒。 */
    data class Confirm(val prompts: List<AlertPrompt>) : AlertDecision
}

/** 查询失败当作没有提醒（规则 5）；精确查询失败时 W 照样显示但不 acknowledge。 */
fun decideAlerts(
    exact: NetworkResult<ReceivingAlertInfo?>,
    wide: NetworkResult<ReceivingAlertInfo?>,
    confirmed: Set<ConfirmedAlert>
): AlertDecision {
    val c = (exact as? NetworkResult.Success)?.data
    val w = (wide as? NetworkResult.Success)?.data?.takeIf { it.id != c?.id }
    val prompts = listOfNotNull(
        c?.let { AlertPrompt(it, AlertRole.Closes) },
        w?.let { AlertPrompt(it, AlertRole.Other) }
    )
    val pending = prompts.filterNot { ConfirmedAlert(it.alert.id, it.role) in confirmed }
    return if (pending.isEmpty()) AlertDecision.Proceed(c?.id) else AlertDecision.Confirm(pending)
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.AlertGateTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/AlertGate.kt app/src/test/java/com/pda/app/receivingentry/AlertGateTest.kt
git commit -m "feat(receiving-entry): receiving alert C/W decision" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 13: 页面权限（含 Admin）

设计 §8。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/session/PagePermissions.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/PagePermissionsTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.session.PagePermissions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePermissionsTest {
    private fun user(roles: List<String>? = null, pages: List<String>? = null) =
        UserInfoDto(userId = "u1", username = "kyle", email = "", fullName = "", roles = roles, allowedPages = pages)

    @Test
    fun `receiving entry needs both receiving and dock-receiving`() {
        assertTrue(PagePermissions.canUseReceivingEntry(user(pages = listOf("receiving", "Dock-Receiving"))))
        assertFalse(PagePermissions.canUseReceivingEntry(user(pages = listOf("receiving"))))
        assertFalse(PagePermissions.canUseReceivingEntry(user()))
        assertFalse(PagePermissions.canUseReceivingEntry(null))
    }

    @Test
    fun `admin role counts as every page`() {
        assertTrue(PagePermissions.canUseReceivingEntry(user(roles = listOf("admin"), pages = emptyList())))
        assertTrue(PagePermissions.canViewReports(user(roles = listOf("Admin"))))
    }

    @Test
    fun `reports checked through allowedPages`() {
        assertTrue(PagePermissions.canViewReports(user(pages = listOf("reports"))))
        assertFalse(PagePermissions.canViewReports(user(pages = listOf("receiving"))))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PagePermissionsTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.data.session

import com.pda.app.data.api.model.UserInfoDto

/**
 * 登录返回的 allowedPages 判断页面权限。后端对 Admin 角色跳过页面权限检查（PagePermissionHandler.cs:36-38），
 * 但 allowedPages 可能一行都没有，所以 roles 含 Admin 时当作全部页面（设计 §8）。
 */
object PagePermissions {
    const val RECEIVING = "receiving"
    const val DOCK_RECEIVING = "dock-receiving"
    const val REPORTS = "reports"

    fun has(user: UserInfoDto?, page: String): Boolean {
        if (user == null) return false
        if (user.roles.orEmpty().any { it.equals("Admin", ignoreCase = true) }) return true
        return user.allowedPages.orEmpty().any { it.equals(page, ignoreCase = true) }
    }

    /** 两个都要：只有 receiving 时扫到没包裹的运单，建包裹会 403（设计 §8）。 */
    fun canUseReceivingEntry(user: UserInfoDto?): Boolean = has(user, RECEIVING) && has(user, DOCK_RECEIVING)

    fun canViewReports(user: UserInfoDto?): Boolean = has(user, REPORTS)
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PagePermissionsTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/session/PagePermissions.kt app/src/test/java/com/pda/app/receivingentry/PagePermissionsTest.kt
git commit -m "feat(receiving-entry): page permissions with Admin fallback" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 14: `ReceivingEntryRepository`（包裹、照片、单件、产品、初检、AI、退货单）

设计 §5。全部方法 `open`，方便协调器测试里用 fake 子类。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/repository/ReceivingEntryRepository.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryRepositoryTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingEntryApiService
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

fun entryApiFor(server: MockWebServer, readTimeoutSeconds: Long = 5): ReceivingEntryApiService =
    Retrofit.Builder()
        .baseUrl(server.url("/"))
        .client(OkHttpClient.Builder().readTimeout(readTimeoutSeconds, TimeUnit.SECONDS).build())
        .addConverterFactory(entryTestJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ReceivingEntryApiService::class.java)

fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body).setHeader("Content-Type", "application/json")

class ReceivingEntryRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: ReceivingEntryRepository

    @Before fun setUp() { server = MockWebServer(); server.start(); repo = ReceivingEntryRepository(entryApiFor(server), entryTestJson) }
    @After fun tearDown() { server.shutdown() }

    @Test
    fun `findPackages sends exact tracking and warehouse without status and maps rows`() = runTest {
        server.enqueue(json(200, """{"items":[{"receivingItemId":3,"trackingNumber":"1Z","status":"C","customerId":7,"receivedDate":"2026-12-01 10:00:00"}],"total":1,"page":1,"size":100}"""))
        val r = repo.findPackages(9, "1Z") .awaitResult() as NetworkResult.Success
        assertEquals(3, r.data.single().receivingItemId)
        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/receiving-items/search", url.encodedPath)
        assertEquals("9", url.queryParameter("warehouseId"))
        assertEquals("1Z", url.queryParameter("trackingNumberExact"))
        assertEquals("100", url.queryParameter("pageSize"))
        assertFalse(url.queryParameterNames.contains("status"))
        assertFalse(url.queryParameterNames.contains("receivedDateFrom"))
    }

    @Test
    fun `http errors keep code and server text`() = runTest {
        server.enqueue(json(400, "\"A receiving item can have at most 10 photos.\""))
        val r = repo.attachPackagePhoto(3, "/api/receiving-photos/a.jpg").awaitResult() as NetworkResult.Error
        assertEquals(400, r.code)
        assertEquals("A receiving item can have at most 10 photos.", r.message)
        val req = server.takeRequest()
        assertEquals("/api/receiving-items/3/photos", req.path)
        assertEquals("""{"urls":["/api/receiving-photos/a.jpg"]}""", req.body.readUtf8())
    }

    @Test
    fun `uploadUnitPhoto posts multipart files to receiving-photos`() = runTest {
        server.enqueue(json(200, """{"urls":["/api/receiving-photos/x.jpg"]}"""))
        val r = repo.uploadUnitPhoto(byteArrayOf(1, 2), "p.jpg").awaitResult() as NetworkResult.Success
        assertEquals("/api/receiving-photos/x.jpg", r.data)
        val req = server.takeRequest()
        assertEquals("/api/receiving-photos", req.path)
        assertTrue(req.body.readUtf8().contains("name=\"files\"; filename=\"p.jpg\""))
        server.enqueue(json(200, """{"urls":[]}"""))
        assertTrue(repo.uploadUnitPhoto(byteArrayOf(1), "p.jpg").awaitResult() is NetworkResult.Error)
    }

    @Test
    fun `searchUnits only sends serialNumber when given`() = runTest {
        server.enqueue(json(200, """{"items":[{"receivingUnitDetailId":"u1","receivingItemId":3,"serialNumber":"S1","createdAt":"2026-12-03 09:00:00"}],"total":1}"""))
        server.enqueue(json(200, """{"items":[],"total":0}"""))
        val page = (repo.searchUnits(9, "1Z", null, 1).awaitResult() as NetworkResult.Success).data
        assertEquals("u1", page.items.single().id)
        repo.searchUnits(9, "1Z", "S1", 2).awaitResult()
        val first = server.takeRequest().requestUrl!!
        val second = server.takeRequest().requestUrl!!
        assertFalse(first.queryParameterNames.contains("serialNumber"))
        assertEquals("100", first.queryParameter("pageSize"))
        assertEquals("S1", second.queryParameter("serialNumber"))
        assertEquals("2", second.queryParameter("page"))
    }

    @Test
    fun `updatePackageCustomer PUTs every field`() = runTest {
        server.enqueue(json(200, """{"receivingItemId":3}"""))
        val pkg = ReceivingItemDetailDto(receivingItemId = 3, carrier = "UPS", trackingNumber = "1Z", rmaNumber = "R1", palletNumber = null, weight = 1.5)
        assertTrue(repo.updatePackageCustomer(pkg, CustomerRef(7, "Pecron")).awaitResult() is NetworkResult.Success)
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        val body = req.body.readUtf8()
        listOf("\"carrier\":\"UPS\"", "\"rmaNumber\":\"R1\"", "\"palletNumber\":null", "\"customerId\":7", "\"customerName\":\"Pecron\"", "\"weight\":1.5")
            .forEach { assertTrue("$it in $body", body.contains(it)) }
    }

    @Test
    fun `product endpoints, form and analyze map to domain`() = runTest {
        server.enqueue(json(200, """{"matchedBy":"barcode","products":[{"productId":11,"sku":"A1","productName":"E1500","upc":"0123","models":[]}]}"""))
        server.enqueue(json(200, """[{"productId":12,"sku":"A2","productName":"E3600"}]"""))
        server.enqueue(json(200, """{"productId":11,"productSku":"A1","accessories":[{"id":"g1","code":"C","name":"Cable"}],"confirmRequired":true}"""))
        server.enqueue(json(200, """{"conditionTypeCode":"C","types":[],"values":[{"typeCode":"C","id":"v","name":"Good","nameZh":"良好","displayOrder":1,"customerId":null}]}"""))
        server.enqueue(json(200, """{"serialNumber":"SN1","upcCode":null,"sku":"A1-BLK","condition":"Good","packagingCondition":"open"}"""))
        server.enqueue(json(200, """[{"returnOrderId":"r","returnOrderNumber":"RO-1","sourceType":"x","status":"Confirmed","customerId":7,"customerName":"Pecron","details":[{"returnOrderDetailId":"d","sku":"A1","serialNumber":null,"matchStatus":"Unmatched","matchedReceivingUnitDetailId":null,"labelSerialNumber":null}]}]"""))

        assertEquals(11L, (repo.matchProducts(7, "0123", null, null).awaitResult() as NetworkResult.Success).data.single().productId)
        assertEquals("A2", (repo.productOptions(7).awaitResult() as NetworkResult.Success).data.single().sku)
        val acc = (repo.requiredAccessories(11, "A1").awaitResult() as NetworkResult.Success).data
        assertTrue(acc.confirmRequired); assertEquals("Cable", acc.accessories.single().name)
        assertEquals("良好", (repo.conditionOptions(7).awaitResult() as NetworkResult.Success).data.single().label(true))
        assertEquals("SN1", (repo.analyzeProduct("B64").awaitResult() as NetworkResult.Success).data.serialNumber)
        assertEquals("d", (repo.matchCandidates("1Z", 9).awaitResult() as NetworkResult.Success).data.single().lines.single().detailId)

        val match = server.takeRequest().requestUrl!!
        assertEquals("0123", match.queryParameter("upc")); assertFalse(match.queryParameterNames.contains("ean"))
        server.takeRequest(); server.takeRequest(); server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains("\"mode\":\"product\""))
        val cands = server.takeRequest().requestUrl!!
        assertEquals("1Z", cands.queryParameter("tracking")); assertEquals("9", cands.queryParameter("warehouseId"))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryRepositoryTest"`
Expected: 编译失败（`ReceivingEntryRepository` 不存在）。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.data.repository

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.ReceivingEntryApiService
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.AnalyzeRequest
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.PhotoUrlsRequest
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.toAnalysis
import com.pda.app.data.api.model.toCandidate
import com.pda.app.data.api.model.toConditionOptions
import com.pda.app.data.api.model.toCustomerUpdate
import com.pda.app.data.api.model.toPackageRow
import com.pda.app.data.api.model.toRequirement
import com.pda.app.data.api.model.toUnitPage
import com.pda.app.data.errorResultFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
open class ReceivingEntryRepository @Inject constructor(
    private val api: ReceivingEntryApiService,
    /** 共享单例；matchAlertFor 要用它手动解码可空 DTO。 */
    private val json: Json
) {
    companion object {
        private const val TAG = "PDA/ReceivingEntryRepository"
        private const val NETWORK_FAIL = "Network error, please check your connection"
        /** 单件搜索接口一页最多 100 条（ReceivingService.cs:1165）。 */
        const val UNIT_PAGE_SIZE = 100
    }

    /** 通用：Loading → 成功映射 / HTTP 错误（保留状态码和后端原文）/ 异常。 */
    private fun <T, R> call(
        name: String,
        fallback: String,
        block: suspend () -> Response<T>,
        map: (T) -> R
    ): Flow<NetworkResult<R>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<R> = try {
            val resp = block()
            val body = resp.body()
            if (resp.isSuccessful && body != null) NetworkResult.Success(map(body)) else errorResultFrom(resp, fallback)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$name: ${e.message}", e)
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    /** 不关心响应体的写操作（PUT、挂照片）。 */
    private fun callNoBody(
        name: String,
        fallback: String,
        block: suspend () -> Response<ResponseBody>
    ): Flow<NetworkResult<Unit>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<Unit> = try {
            val resp = block()
            if (resp.isSuccessful) {
                resp.body()?.close()
                NetworkResult.Success(Unit)
            } else errorResultFrom(resp, fallback)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$name: ${e.message}", e)
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    open fun findPackages(warehouseId: Int, tracking: String): Flow<NetworkResult<List<PackageRow>>> =
        call("findPackages", "Package lookup failed", { api.searchPackages(warehouseId, tracking) }) { page ->
            page.items.mapNotNull { it.toPackageRow() }
        }

    open fun getPackage(id: Int): Flow<NetworkResult<ReceivingItemDetailDto>> =
        call("getPackage", "Failed to load package", { api.getPackage(id) }) { it }

    open fun updatePackageCustomer(pkg: ReceivingItemDetailDto, customer: CustomerRef): Flow<NetworkResult<Unit>> =
        callNoBody("updatePackageCustomer", "Failed to update package") {
            api.updatePackage(pkg.receivingItemId, pkg.toCustomerUpdate(customer))
        }

    open fun uploadUnitPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<String> = try {
            val part = MultipartBody.Part.createFormData("files", filename, bytes.toRequestBody("image/jpeg".toMediaType()))
            val resp = api.uploadReceivingPhoto(part)
            val url = resp.body()?.urls?.firstOrNull()
            when {
                !resp.isSuccessful -> errorResultFrom(resp, "Photo upload failed")
                url.isNullOrBlank() -> NetworkResult.Error("Photo upload failed: no URL returned")
                else -> NetworkResult.Success(url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "uploadUnitPhoto: ${e.message}", e)
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    open fun attachPackagePhoto(id: Int, url: String): Flow<NetworkResult<Unit>> =
        callNoBody("attachPackagePhoto", "Failed to attach photo") {
            api.attachPackagePhotos(id, PhotoUrlsRequest(listOf(url)))
        }

    open fun searchUnits(warehouseId: Int, tracking: String, serial: String?, page: Int): Flow<NetworkResult<UnitPage>> =
        call("searchUnits", "Failed to load units", { api.searchUnits(warehouseId, tracking, serial, page, UNIT_PAGE_SIZE) }) {
            it.toUnitPage()
        }

    open fun matchProducts(customerId: Long, upc: String?, ean: String?, sku: String?): Flow<NetworkResult<List<ProductCandidate>>> =
        call("matchProducts", "Product match failed", { api.productMatch(customerId, upc, ean, sku) }) { r ->
            r.products.map { it.toCandidate() }
        }

    open fun productOptions(customerId: Long): Flow<NetworkResult<List<ProductCandidate>>> =
        call("productOptions", "Failed to load products", { api.productOptions(customerId) }) { list ->
            list.map { it.toCandidate() }
        }

    open fun requiredAccessories(productId: Long, sku: String?): Flow<NetworkResult<AccessoryRequirement>> =
        call("requiredAccessories", "Failed to load accessories", { api.requiredAccessories(productId, sku) }) {
            it.toRequirement()
        }

    open fun conditionOptions(customerId: Long): Flow<NetworkResult<List<ConditionOption>>> =
        call("conditionOptions", "Failed to load conditions", { api.receivingForm(customerId) }) {
            it.toConditionOptions()
        }

    open fun analyzeProduct(base64: String): Flow<NetworkResult<ProductAnalysis>> =
        call("analyzeProduct", "AI analysis failed", { api.analyzeProduct(AnalyzeRequest(mode = "product", photos = listOf(base64))) }) {
            it.toAnalysis()
        }

    open fun matchCandidates(tracking: String, warehouseId: Int): Flow<NetworkResult<List<ReturnOrderCandidate>>> =
        call("matchCandidates", "Failed to load return orders", { api.matchCandidates(tracking, warehouseId) }) { list ->
            list.map { it.toCandidate() }
        }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryRepositoryTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/repository/ReceivingEntryRepository.kt app/src/test/java/com/pda/app/receivingentry/ReceivingEntryRepositoryTest.kt
git commit -m "feat(receiving-entry): repository for packages, photos, units, products" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 15: 仓库：收货提醒查询（区分失败）和保存（三类结果）

设计 §6.7（新查询方法要区分「没有提醒」和「查询失败」，要有一条测试锁住带占位值的请求）、§6.5（超时、断网、502/503/504 = 不确定；验收看实际发出的 JSON）。

**Files:**
- Modify: `app/src/main/kotlin/com/pda/app/data/repository/ReceivingEntryRepository.kt`（类末尾加两个方法）
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntrySaveAndAlertTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ReceivingUnitCreateRequest
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReceivingEntrySaveAndAlertTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: ReceivingEntryRepository

    @Before fun setUp() { server = MockWebServer(); server.start(); repo = ReceivingEntryRepository(entryApiFor(server, readTimeoutSeconds = 1), entryTestJson) }
    @After fun tearDown() { server.shutdown() }

    private fun req(ro: String? = "rod-1") = MatchAndReceiveRequest(
        ReceivingUnitCreateRequest(5, "Received", 1, "UPS", "Pecron", listOf("/api/receiving-photos/a.jpg"), serialNumber = "SN1"),
        returnOrderDetailId = ro
    )

    @Test
    fun `exact alert query sends placeholders for missing serial and rma`() = runTest {
        server.enqueue(json(200, "null"))
        repo.matchAlertFor("1Z", ALERT_NONE_PLACEHOLDER, ALERT_NONE_PLACEHOLDER).awaitResult()
        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/receiving-alerts/match", url.encodedPath)
        assertEquals("1Z", url.queryParameter("trackingNumber"))
        assertEquals("__PDA_NONE__", url.queryParameter("serialNumber"))
        assertEquals("__PDA_NONE__", url.queryParameter("rmaNumber"))
    }

    @Test
    fun `wide alert query omits null params`() = runTest {
        server.enqueue(json(200, "null"))
        repo.matchAlertFor("1Z", null, "R1").awaitResult()
        val url = server.takeRequest().requestUrl!!
        assertFalse(url.queryParameterNames.contains("serialNumber"))
        assertEquals("R1", url.queryParameter("rmaNumber"))
    }

    @Test
    fun `alert query separates no alert, hit and failure`() = runTest {
        server.enqueue(json(200, "null"))
        server.enqueue(json(200, """{"id":"a1","trackingNumber":"1Z","serialNumber":"SN-B","rmaNumber":"","instruction":"hold","status":"Active"}"""))
        server.enqueue(json(500, "\"boom\""))
        assertNull((repo.matchAlertFor("1Z", null, null).awaitResult() as NetworkResult.Success).data)
        val hit = (repo.matchAlertFor("1Z", null, null).awaitResult() as NetworkResult.Success).data!!
        assertEquals("SN-B", hit.serialNumber)
        assertTrue(repo.matchAlertFor("1Z", null, null).awaitResult() is NetworkResult.Error)
    }

    @Test
    fun `save sends status and quantity and returns Created on 201`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))
        assertEquals(SaveResponse.Created, (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        val body = server.takeRequest().body.readUtf8()
        listOf("\"status\":\"Received\"", "\"quantity\":1", "\"returnType\":\"Pecron\"", "\"receivingChannel\":\"UPS\"", "\"returnOrderDetailId\":\"rod-1\"")
            .forEach { assertTrue("$it in $body", body.contains(it)) }
    }

    @Test
    fun `save classifies rejected and uncertain outcomes`() = runTest {
        server.enqueue(json(409, "\"SN SN1 已在本包裹录入,请去编辑该单元。\""))
        server.enqueue(json(504, ""))
        server.enqueue(json(500, ""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertEquals(SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。"), (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        assertEquals(SaveResponse.Uncertain, (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        assertEquals(SaveResponse.Rejected(500, "Save failed (500)"), (repo.matchAndReceive(req()).awaitResult() as NetworkResult.Success).data)
        assertEquals(SaveResponse.Uncertain, (repo.matchAndReceive(req(ro = null)).awaitResult() as NetworkResult.Success).data)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntrySaveAndAlertTest"`
Expected: 编译失败（`matchAlertFor` / `matchAndReceive` 不存在）。

- [ ] **Step 3: 实现**

在 `ReceivingEntryRepository.kt` 顶部补 import：

```kotlin
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.ReceivingAlertDto
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.toAlertInfo
import kotlinx.serialization.decodeFromString
import java.io.IOException
```

`companion object` 里加：

```kotlin
        /** 网关错误时请求可能已经到了后端，和超时一样算结果不确定（设计 §6.5）。 */
        private val UNCERTAIN_HTTP = setOf(502, 503, 504)
```

类末尾加：

```kotlin
    /**
     * 收货提醒查询。和码头收货的 [ReceivingRepository.matchAlert] 不同：带 SN / RMA，
     * 并且**查询失败返回 Error**，`Success(null)` 只表示确实没有提醒（设计 §6.7 规则 5 要分开）。
     * 精确查询由调用方把缺的字段传成 [com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER]。
     */
    open fun matchAlertFor(tracking: String, serial: String?, rma: String?): Flow<NetworkResult<ReceivingAlertInfo?>> = flow {
        emit(NetworkResult.Loading)
        val result: NetworkResult<ReceivingAlertInfo?> = try {
            val resp = api.matchAlert(tracking, serial, rma)
            if (resp.isSuccessful) {
                val text = resp.body()?.string()
                // 未命中是字面量 null：必须用可空 serializer 手动解码（见 ReceivingApiService.matchReceivingAlert 的说明）。
                val dto = if (text.isNullOrBlank()) null else json.decodeFromString<ReceivingAlertDto?>(text)
                NetworkResult.Success(dto?.toAlertInfo())
            } else errorResultFrom(resp, "Alert check failed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "matchAlertFor: ${e.message}")
            NetworkResult.Error(e.message ?: NETWORK_FAIL)
        }
        emit(result)
    }.flowOn(Dispatchers.IO)

    /**
     * 保存单件。永远 emit `Success(SaveResponse)`：201 = Created；IOException（超时、断网）或 502/503/504 = Uncertain；
     * 其他 HTTP 错误 = Rejected(状态码, 后端原文)。非 IO 异常（比如序列化）按确定失败 Rejected(0, …) 处理。
     */
    open fun matchAndReceive(req: MatchAndReceiveRequest): Flow<NetworkResult<SaveResponse>> = flow {
        emit(NetworkResult.Loading)
        val outcome: SaveResponse = try {
            val resp = api.matchAndReceive(req)
            when {
                resp.isSuccessful -> { resp.body()?.close(); SaveResponse.Created }
                resp.code() in UNCERTAIN_HTTP -> SaveResponse.Uncertain
                else -> SaveResponse.Rejected(resp.code(), errorResultFrom(resp, "Save failed").message)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "matchAndReceive uncertain: ${e.message}")
            SaveResponse.Uncertain
        } catch (e: Exception) {
            Log.e(TAG, "matchAndReceive: ${e.message}", e)
            SaveResponse.Rejected(0, e.message ?: NETWORK_FAIL)
        }
        emit(NetworkResult.Success(outcome))
    }.flowOn(Dispatchers.IO)
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntrySaveAndAlertTest"`
Expected: PASS（超时用例会真实等约 1 秒）。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/repository/ReceivingEntryRepository.kt app/src/test/java/com/pda/app/receivingentry/ReceivingEntrySaveAndAlertTest.kt
git commit -m "feat(receiving-entry): alert query with failure, save with uncertain outcome" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 16: 待关批次列表 + 关批 / 补关

设计 §6.1 第 6 点。DataStore 存列表（`批次ID:仓库ID,…`）；关批成功 / 409 / 404 删掉，其他失败保留；补关取快照并排除当前批次。`PendingBatchCloser` 自己持有一个进程级 scope，ViewModel 被清掉之后关批请求也能发完（和 `ReceivingRepository.bestEffortScope` 同理）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/data/prefs/PendingBatchStore.kt`
- Create: `app/src/main/kotlin/com/pda/app/data/session/PendingBatchCloser.kt`
- Create: `app/src/main/kotlin/com/pda/app/di/ReceivingEntryModule.kt`
- Modify: `app/src/test/java/com/pda/app/receivingentry/TestSupport.kt`（加 fake）
- Test: `app/src/test/java/com/pda/app/receivingentry/PendingBatchCloserTest.kt`

- [ ] **Step 1: 在 TestSupport.kt 末尾加 fake，再写失败的测试**

`TestSupport.kt` 顶部补 import：

```kotlin
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.CreateItemRequest
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingRepository
```

末尾加：

```kotlin
class InMemoryPendingBatchStore(initial: List<PendingBatch> = emptyList()) : PendingBatchStore {
    val items = initial.toMutableList()
    override suspend fun snapshot(): List<PendingBatch> = items.toList()
    override suspend fun add(batch: PendingBatch) { if (items.none { it.batchId == batch.batchId }) items += batch }
    override suspend fun remove(batchId: Int) { items.removeAll { it.batchId == batchId } }
}

/** 码头收货仓库的 fake：建批次 / 建包裹 / dock 照片 / 关批次。 */
class FakeDockRepo : ReceivingRepository(throwingProxy(), entryTestJson) {
    val batchResults = ArrayDeque<NetworkResult<BatchInfo>>()
    var batchCalls = 0
    val createItemResults = ArrayDeque<NetworkResult<Int>>()
    val createItemRequests = mutableListOf<CreateItemRequest>()
    var dockUploadResult: NetworkResult<String> = NetworkResult.Success("/api/dock-receiving-photos/l.jpg")
    var dockUploads = 0
    val closeResults = mutableMapOf<Int, NetworkResult<Unit>>()
    val closed = mutableListOf<Int>()

    override fun createBatch(warehouseId: Int): Flow<NetworkResult<BatchInfo>> { batchCalls++; return result(batchResults.removeFirst()) }
    override fun createItem(req: CreateItemRequest): Flow<NetworkResult<Int>> { createItemRequests += req; return result(createItemResults.removeFirst()) }
    override fun uploadPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> { dockUploads++; return result(dockUploadResult) }
    override fun closeBatch(batchId: Int): Flow<NetworkResult<Unit>> { closed += batchId; return result(closeResults[batchId] ?: NetworkResult.Success(Unit)) }
}
```

`app/src/test/java/com/pda/app/receivingentry/PendingBatchCloserTest.kt`：

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.data.prefs.decodePendingBatches
import com.pda.app.data.prefs.encodePendingBatches
import com.pda.app.data.session.PendingBatchCloser
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PendingBatchCloserTest {

    @Test
    fun `encode and decode survive junk`() {
        val list = listOf(PendingBatch(1, 9), PendingBatch(22, 3))
        assertEquals(list, decodePendingBatches(encodePendingBatches(list)))
        assertEquals(listOf(PendingBatch(5, 1)), decodePendingBatches("5:1,bad,7:x,"))
        assertEquals(emptyList<PendingBatch>(), decodePendingBatches(null))
    }

    @Test
    fun `close success 409 and 404 remove, other failures keep`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9), PendingBatch(2, 9), PendingBatch(3, 9), PendingBatch(4, 9)))
        val dock = FakeDockRepo().apply {
            closeResults[2] = NetworkResult.Error("closed", 409)
            closeResults[3] = NetworkResult.Error("gone", 404)
            closeResults[4] = NetworkResult.Error("offline")
        }
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeAll(excludeBatchId = null)
        assertEquals(listOf(1, 2, 3, 4), dock.closed)
        assertEquals(listOf(PendingBatch(4, 9)), store.items)
    }

    @Test
    fun `closeAll uses a snapshot and skips the current batch`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9), PendingBatch(7, 9)))
        val dock = FakeDockRepo()
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeAll(excludeBatchId = 7)
        assertEquals(listOf(1), dock.closed)
        assertEquals(listOf(PendingBatch(7, 9)), store.items)
    }

    @Test
    fun `background close runs on the closer scope`() = runTest {
        val store = InMemoryPendingBatchStore(listOf(PendingBatch(1, 9)))
        val dock = FakeDockRepo()
        val closer = PendingBatchCloser(store, dock, StandardTestDispatcher(testScheduler))
        closer.closeInBackground(1)
        advanceUntilIdle()
        assertEquals(listOf(1), dock.closed)
        assertEquals(emptyList<PendingBatch>(), store.items)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PendingBatchCloserTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/data/prefs/PendingBatchStore.kt`：

```kotlin
package com.pda.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

data class PendingBatch(val batchId: Int, val warehouseId: Int)

/** 收货录入自动建的、还没关掉的批次（设计 §6.1 第 6 点）。是列表，新批次不会冲掉旧的。 */
interface PendingBatchStore {
    suspend fun snapshot(): List<PendingBatch>
    suspend fun add(batch: PendingBatch)
    suspend fun remove(batchId: Int)
}

private val Context.receivingEntryStore by preferencesDataStore(name = "receiving_entry_prefs")

@Singleton
class DataStorePendingBatchStore @Inject constructor(
    @ApplicationContext private val context: Context
) : PendingBatchStore {
    private companion object {
        val KEY_PENDING = stringPreferencesKey("pending_batches")
    }

    override suspend fun snapshot(): List<PendingBatch> =
        decodePendingBatches(context.receivingEntryStore.data.first()[KEY_PENDING])

    override suspend fun add(batch: PendingBatch) {
        context.receivingEntryStore.edit { p ->
            val list = decodePendingBatches(p[KEY_PENDING])
            if (list.none { it.batchId == batch.batchId }) p[KEY_PENDING] = encodePendingBatches(list + batch)
        }
    }

    override suspend fun remove(batchId: Int) {
        context.receivingEntryStore.edit { p ->
            p[KEY_PENDING] = encodePendingBatches(decodePendingBatches(p[KEY_PENDING]).filterNot { it.batchId == batchId })
        }
    }
}

internal fun encodePendingBatches(list: List<PendingBatch>): String =
    list.joinToString(",") { "${it.batchId}:${it.warehouseId}" }

internal fun decodePendingBatches(raw: String?): List<PendingBatch> =
    raw.orEmpty().split(',').mapNotNull { part ->
        val bits = part.split(':')
        val id = bits.getOrNull(0)?.toIntOrNull()
        val wh = bits.getOrNull(1)?.toIntOrNull()
        if (bits.size == 2 && id != null && wh != null) PendingBatch(id, wh) else null
    }
```

`app/src/main/kotlin/com/pda/app/data/session/PendingBatchCloser.kt`：

```kotlin
package com.pda.app.data.session

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.awaitResult
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.di.DefaultDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 关闭收货录入自动建的批次。退出收货录入时关本次的；登录成功后、进入收货录入时补关列表里的。
 * 自持进程级 scope：ViewModel.onCleared() 之后 viewModelScope 已取消，关批请求要挂在这里才能发完。
 */
@Singleton
class PendingBatchCloser @Inject constructor(
    private val store: PendingBatchStore,
    private val receivingRepo: ReceivingRepository,
    @DefaultDispatcher dispatcher: CoroutineDispatcher
) {
    private companion object {
        const val TAG = "PDA/PendingBatchCloser"
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** 成功、409（已经不是 Open）、404（批次不存在）都从列表删掉；其他失败保留，等下次补关。 */
    suspend fun closeOne(batchId: Int) {
        when (val r = receivingRepo.closeBatch(batchId).awaitResult()) {
            is NetworkResult.Success -> store.remove(batchId)
            is NetworkResult.Error ->
                if (r.code == 409 || r.code == 404) store.remove(batchId)
                else Log.w(TAG, "close batch $batchId failed, kept for retry: ${r.message}")
            NetworkResult.Loading -> Unit
        }
    }

    /** 先取快照，只关快照里的，并排除本次正在用的批次（设计 §6.1 第 6 点「补关」）。 */
    suspend fun closeAll(excludeBatchId: Int?) {
        store.snapshot().filter { it.batchId != excludeBatchId }.forEach { closeOne(it.batchId) }
    }

    fun closeAllInBackground(excludeBatchId: Int? = null) {
        scope.launch { closeAll(excludeBatchId) }
    }

    fun closeInBackground(batchId: Int) {
        scope.launch { closeOne(batchId) }
    }
}
```

`app/src/main/kotlin/com/pda/app/di/ReceivingEntryModule.kt`：

```kotlin
package com.pda.app.di

import com.pda.app.data.prefs.DataStorePendingBatchStore
import com.pda.app.data.prefs.PendingBatchStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ReceivingEntryModule {
    @Binds
    @Singleton
    abstract fun bindPendingBatchStore(impl: DataStorePendingBatchStore): PendingBatchStore
}
```

- [ ] **Step 4: 跑测试并编译**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PendingBatchCloserTest"`
Expected: PASS。

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/data/prefs/PendingBatchStore.kt app/src/main/kotlin/com/pda/app/data/session/PendingBatchCloser.kt app/src/main/kotlin/com/pda/app/di/ReceivingEntryModule.kt app/src/test/java/com/pda/app/receivingentry/TestSupport.kt app/src/test/java/com/pda/app/receivingentry/PendingBatchCloserTest.kt
git commit -m "feat(receiving-entry): pending batch list and closer" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 17: 按包裹翻页查单件

设计 §4 ③a「判断方法」、§6.5「核对窗口」。`trackingNumber` 是包含匹配，一页最多 100 条，本地按 `receivingItemId` 过滤。安全上限 50 页，超过按「查不完」处理（改客户时等同禁止）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/PackageUnits.kt`
- Modify: `app/src/test/java/com/pda/app/receivingentry/TestSupport.kt`（加 `FakeEntryRepo`）
- Test: `app/src/test/java/com/pda/app/receivingentry/PackageUnitsTest.kt`

- [ ] **Step 1: 在 TestSupport.kt 加 `FakeEntryRepo`，再写失败的测试**

`TestSupport.kt` 顶部补 import：

```kotlin
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.MatchAndReceiveRequest
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.UnitRow
import com.pda.app.data.repository.ReceivingEntryRepository
```

末尾加：

```kotlin
/** 收货录入仓库的 fake：每个用到的方法一个可替换的结果 + 调用记录。 */
class FakeEntryRepo : ReceivingEntryRepository(throwingProxy(), entryTestJson) {
    var packagesResult: NetworkResult<List<PackageRow>> = NetworkResult.Success(emptyList())
    var findCalls = 0
    val packageDetails = ArrayDeque<NetworkResult<ReceivingItemDetailDto>>()
    val customerUpdates = mutableListOf<CustomerRef>()
    var updateResult: NetworkResult<Unit> = NetworkResult.Success(Unit)
    var unitUploadResult: NetworkResult<String> = NetworkResult.Success("/api/receiving-photos/l.jpg")
    var unitUploads = 0
    var attachResult: NetworkResult<Unit> = NetworkResult.Success(Unit)
    val attached = mutableListOf<Pair<Int, String>>()
    var unitPages: (serial: String?, page: Int) -> NetworkResult<UnitPage> = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
    val unitQueries = mutableListOf<Pair<String?, Int>>()
    var alertFor: (serial: String?, rma: String?) -> NetworkResult<ReceivingAlertInfo?> = { _, _ -> NetworkResult.Success(null) }
    val alertQueries = mutableListOf<Triple<String, String?, String?>>()
    val saveResults = ArrayDeque<SaveResponse>()
    val saveRequests = mutableListOf<MatchAndReceiveRequest>()

    override fun findPackages(warehouseId: Int, tracking: String): Flow<NetworkResult<List<PackageRow>>> { findCalls++; return result(packagesResult) }
    override fun getPackage(id: Int): Flow<NetworkResult<ReceivingItemDetailDto>> = result(packageDetails.removeFirst())
    override fun updatePackageCustomer(pkg: ReceivingItemDetailDto, customer: CustomerRef): Flow<NetworkResult<Unit>> { customerUpdates += customer; return result(updateResult) }
    override fun uploadUnitPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> { unitUploads++; return result(unitUploadResult) }
    override fun attachPackagePhoto(id: Int, url: String): Flow<NetworkResult<Unit>> { attached += id to url; return result(attachResult) }
    override fun searchUnits(warehouseId: Int, tracking: String, serial: String?, page: Int): Flow<NetworkResult<UnitPage>> { unitQueries += serial to page; return result(unitPages(serial, page)) }
    override fun matchAlertFor(tracking: String, serial: String?, rma: String?): Flow<NetworkResult<ReceivingAlertInfo?>> { alertQueries += Triple(tracking, serial, rma); return result(alertFor(serial, rma)) }
    override fun matchAndReceive(req: MatchAndReceiveRequest): Flow<NetworkResult<SaveResponse>> { saveRequests += req; return result(NetworkResult.Success(saveResults.removeFirst())) }
}

fun unit(id: String, itemId: Int, sn: String? = null, minute: Int = 0) =
    UnitRow(id, itemId, sn, "SKU", java.time.LocalDateTime.of(2026, 12, 3, 9, minute))
```

`app/src/test/java/com/pda/app/receivingentry/PackageUnitsTest.kt`：

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.logic.PackageUnits
import com.pda.app.ui.receivingentry.logic.UnitPresence
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageUnitsTest {

    /** 150 条别的包裹的单件，第 2 页才出现本包裹（id 3）的一条。 */
    private fun mixedPages(serial: String?, page: Int) = NetworkResult.Success(
        when (page) {
            1 -> UnitPage(List(100) { unit("x$it", 99) }, total = 151)
            else -> UnitPage(List(50) { unit("y$it", 98) } + unit("mine", 3), total = 151)
        }
    )

    @Test
    fun `presence pages until it finds one unit of the package and stops`() = runTest {
        val repo = FakeEntryRepo().apply { unitPages = ::mixedPages }
        assertEquals(UnitPresence.HasUnits, PackageUnits.presence(repo, 9, "1Z", 3))
        assertEquals(listOf<Pair<String?, Int>>(null to 1, null to 2), repo.unitQueries)
    }

    @Test
    fun `presence is NoUnits only after every page`() = runTest {
        val repo = FakeEntryRepo().apply {
            unitPages = { _, page -> NetworkResult.Success(if (page == 1) UnitPage(List(100) { unit("x$it", 99) }, 120) else UnitPage(List(20) { unit("y$it", 99) }, 120)) }
        }
        assertEquals(UnitPresence.NoUnits, PackageUnits.presence(repo, 9, "1Z", 3))
        assertEquals(2, repo.unitQueries.size)
    }

    @Test
    fun `presence query failure is Unknown`() = runTest {
        val repo = FakeEntryRepo().apply { unitPages = { _, _ -> NetworkResult.Error("offline") } }
        assertEquals(UnitPresence.Unknown, PackageUnits.presence(repo, 9, "1Z", 3))
    }

    @Test
    fun `collect returns only this package across pages, null on failure`() = runTest {
        val repo = FakeEntryRepo().apply { unitPages = ::mixedPages }
        assertEquals(listOf("mine"), PackageUnits.collect(repo, 9, "1Z", "SN1", 3)!!.map { it.id })
        assertEquals("SN1", repo.unitQueries.first().first)
        repo.unitPages = { _, page -> if (page == 1) mixedPages(null, 1) else NetworkResult.Error("x") }
        assertNull(PackageUnits.collect(repo, 9, "1Z", null, 3))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PackageUnitsTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.UnitPage
import com.pda.app.data.api.model.UnitRow
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository

enum class UnitPresence { HasUnits, NoUnits, Unknown }

/** 按包裹找单件：接口按 trackingNumber 包含匹配，本地按 receivingItemId 过滤，翻页按返回的 total。 */
object PackageUnits {
    /** 安全上限：5000 条还没翻完就按「查不完」处理。 */
    const val MAX_PAGES = 50

    private suspend fun page(repo: ReceivingEntryRepository, warehouseId: Int, tracking: String, serial: String?, page: Int): UnitPage? =
        (repo.searchUnits(warehouseId, tracking, serial, page).awaitResult() as? NetworkResult.Success)?.data

    private fun isLast(data: UnitPage, page: Int) =
        data.items.isEmpty() || page * ReceivingEntryRepository.UNIT_PAGE_SIZE >= data.total

    /** 找到一条就停（HasUnits）；翻完都没有才 NoUnits；失败或超过上限 Unknown（改客户时按禁止处理）。 */
    suspend fun presence(repo: ReceivingEntryRepository, warehouseId: Int, tracking: String, receivingItemId: Int): UnitPresence {
        for (p in 1..MAX_PAGES) {
            val data = page(repo, warehouseId, tracking, null, p) ?: return UnitPresence.Unknown
            if (data.items.any { it.receivingItemId == receivingItemId }) return UnitPresence.HasUnits
            if (isLast(data, p)) return UnitPresence.NoUnits
        }
        return UnitPresence.Unknown
    }

    /** 本包裹的全部单件（可加 serial 过滤）；失败或超过上限返回 null。 */
    suspend fun collect(
        repo: ReceivingEntryRepository,
        warehouseId: Int,
        tracking: String,
        serial: String?,
        receivingItemId: Int
    ): List<UnitRow>? {
        val out = mutableListOf<UnitRow>()
        for (p in 1..MAX_PAGES) {
            val data = page(repo, warehouseId, tracking, serial, p) ?: return null
            out += data.items.filter { it.receivingItemId == receivingItemId }
            if (isLast(data, p)) return out
        }
        return null
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PackageUnitsTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/PackageUnits.kt app/src/test/java/com/pda/app/receivingentry/TestSupport.kt app/src/test/java/com/pda/app/receivingentry/PackageUnitsTest.kt
git commit -m "feat(receiving-entry): page through package units" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 18: `PackageResolver`（面单 → 包裹）

设计 §6.1 第 2、3、6 点。由 ViewModel 每次进入收货录入构造一个（持有本次批次 ID 和「已挂过面单照片的包裹」集合）。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/PackageResolver.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/PackageResolverTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.ui.receivingentry.logic.LabelInput
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import com.pda.app.ui.receivingentry.logic.PackageLookup
import com.pda.app.ui.receivingentry.logic.PackageResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PackageResolverTest {
    private val now = LocalDateTime.of(2026, 12, 3, 10, 0)
    private val entry = FakeEntryRepo()
    private val dock = FakeDockRepo()
    private val store = InMemoryPendingBatchStore()
    private val resolver = PackageResolver(9, entry, dock, store) { now }

    private fun input(photo: Boolean = true, customer: CustomerRef? = CustomerRef(7, "Pecron"), source: String = "Barcode") =
        LabelInput("1Z", carrier = "", customer = customer, source = source, labelPhoto = if (photo) byteArrayOf(1) else null, labelPhotoName = "l.jpg")

    private fun row(id: Int, status: String, daysAgo: Long = 1) =
        PackageRow(id, "1Z", "UPS", null, null, null, status, now.minusDays(daysAgo))

    @Test
    fun `existing open package gets the label photo once via receiving-photos`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "O")))
        val first = resolver.resolve(input()) as PackageLookup.Found
        assertEquals(LabelPhotoStatus.Attached, first.photo)
        assertEquals(listOf(3 to "/api/receiving-photos/l.jpg"), entry.attached)
        val second = resolver.resolve(input()) as PackageLookup.Found
        assertEquals(LabelPhotoStatus.AlreadyAttached, second.photo)
        assertEquals(1, entry.unitUploads)
        assertEquals(0, dock.dockUploads)
        assertEquals(0, dock.batchCalls)
    }

    @Test
    fun `closed package is reused but the photo is not attached`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "C")))
        assertEquals(LabelPhotoStatus.SkippedClosed, (resolver.resolve(input()) as PackageLookup.Found).photo)
        assertEquals(0, entry.unitUploads)
    }

    @Test
    fun `attach 409 and photo-full 400 are skipped silently, other 400 fails`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "O")))
        entry.attachResult = NetworkResult.Error("closed", 409)
        assertEquals(LabelPhotoStatus.SkippedClosed, (resolver.resolve(input()) as PackageLookup.Found).photo)

        val r2 = PackageResolver(9, entry, dock, store) { now }
        entry.attachResult = NetworkResult.Error("A receiving item can have at most 10 photos.", 400)
        assertEquals(LabelPhotoStatus.SkippedFull, (r2.resolve(input()) as PackageLookup.Found).photo)

        val r3 = PackageResolver(9, entry, dock, store) { now }
        entry.attachResult = NetworkResult.Error("Invalid photo url", 400)
        assertEquals(LabelPhotoStatus.Failed, (r3.resolve(input()) as PackageLookup.Found).photo)
    }

    @Test
    fun `package older than 30 days is flagged`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(3, "C", daysAgo = 45)))
        assertTrue((resolver.resolve(input()) as PackageLookup.Found).isOld)
    }

    @Test
    fun `lookup failure never creates`() = runTest {
        entry.packagesResult = NetworkResult.Error("timeout")
        assertTrue(resolver.resolve(input()) is PackageLookup.LookupFailed)
        assertEquals(0, dock.batchCalls)
        assertTrue(dock.createItemRequests.isEmpty())
    }

    @Test
    fun `not found creates one batch for the session with dock photo, customer and source`() = runTest {
        entry.packagesResult = NetworkResult.Success(listOf(row(1, "V")))
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Success(77)
        dock.createItemResults += NetworkResult.Success(78)

        val created = resolver.resolve(input()) as PackageLookup.Created
        assertEquals(77, created.pkg.receivingItemId)
        assertEquals(LabelPhotoStatus.Attached, created.photo)
        val req = dock.createItemRequests.single()
        assertEquals(50, req.receivingBatchId)
        assertEquals("Other", req.carrier)
        assertEquals(7L, req.customerId)
        assertEquals("Pecron", req.customerName)
        assertEquals(listOf("/api/dock-receiving-photos/l.jpg"), req.photoPaths)
        assertEquals("Barcode", req.source)
        assertEquals(listOf(PendingBatch(50, 9)), store.items)

        resolver.resolve(input(photo = false, customer = null, source = "Manual"))
        assertEquals(1, dock.batchCalls)
        assertEquals(50, dock.createItemRequests[1].receivingBatchId)
        assertEquals(null, dock.createItemRequests[1].photoPaths)
        assertEquals("Manual", dock.createItemRequests[1].source)
    }

    @Test
    fun `create 409 drops the batch and retries on a new one`() = runTest {
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.batchResults += NetworkResult.Success(BatchInfo(51, "B-51"))
        dock.createItemResults += NetworkResult.Error("batch closed", 409)
        dock.createItemResults += NetworkResult.Success(77)
        assertTrue(resolver.resolve(input()) is PackageLookup.Created)
        assertEquals(listOf(50, 51), dock.createItemRequests.map { it.receivingBatchId })
        assertEquals(listOf(PendingBatch(51, 9)), store.items)
        assertEquals(51, resolver.currentBatchId)
    }

    @Test
    fun `create failure keeps the batch and the retry searches again first`() = runTest {
        dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        dock.createItemResults += NetworkResult.Error("timeout")
        assertTrue(resolver.resolve(input()) is PackageLookup.CreateFailed)
        entry.packagesResult = NetworkResult.Success(listOf(row(77, "O")))
        val retry = resolver.resolve(input())
        assertTrue(retry is PackageLookup.Found)
        assertEquals(2, entry.findCalls)
        assertEquals(1, dock.batchCalls)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PackageResolverTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import android.util.Log
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CreateItemRequest
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.awaitResult
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.data.repository.ReceivingRepository
import java.time.LocalDateTime

data class LabelInput(
    /** 已经 sanitizeTracking / shortenFedExTracking 清洗过。 */
    val tracking: String,
    /** normalizeCarrier 之后的值，猜不出为空字符串（建包裹时填 Other）。 */
    val carrier: String,
    /** 只有识别到非空 customerId 才算（设计 §6.1 第 1 点）。 */
    val customer: CustomerRef?,
    /** Barcode / AI / Manual。 */
    val source: String,
    /** 面单照片的上传字节；手动输入 Tracking 时为 null。 */
    val labelPhoto: ByteArray?,
    val labelPhotoName: String
)

enum class LabelPhotoStatus { NoPhoto, Attached, AlreadyAttached, SkippedClosed, SkippedFull, Failed }

sealed interface PackageLookup {
    data class Found(val pkg: PackageRow, val isOld: Boolean, val photo: LabelPhotoStatus) : PackageLookup
    data class Created(val pkg: PackageRow, val photo: LabelPhotoStatus) : PackageLookup
    /** 查询失败或超时：不自动新建（避免重复建包裹），由员工点重试。 */
    data class LookupFailed(val message: String) : PackageLookup
    /** 建批次 / 建包裹失败：重试时会先重新查一次。 */
    data class CreateFailed(val message: String) : PackageLookup
}

/** 照片已满的 400 是纯字符串，开头固定（ReceivingService.cs:1785）。 */
const val PHOTO_FULL_PREFIX = "A receiving item can have at most"

class PackageResolver(
    private val warehouseId: Int,
    private val entryRepo: ReceivingEntryRepository,
    private val dockRepo: ReceivingRepository,
    private val batchStore: PendingBatchStore,
    private val now: () -> LocalDateTime = LocalDateTime::now
) {
    private companion object {
        const val TAG = "PDA/PackageResolver"
    }

    /** 本次进入收货录入自己建的批次；退出时由 ViewModel 交给 PendingBatchCloser 关闭。 */
    var currentBatchId: Int? = null
        private set

    /** 本次已经挂过（或确定不用挂）面单照片的包裹。 */
    private val photoHandled = mutableSetOf<Int>()

    /** 每次调用都先查（重试也一样），查到复用，确认没有才建。 */
    suspend fun resolve(input: LabelInput): PackageLookup {
        val rows = when (val r = entryRepo.findPackages(warehouseId, input.tracking).awaitResult()) {
            is NetworkResult.Success -> r.data
            is NetworkResult.Error -> return PackageLookup.LookupFailed(r.message)
            NetworkResult.Loading -> return PackageLookup.LookupFailed("")
        }
        val existing = pickPackage(rows)
        return if (existing != null) {
            PackageLookup.Found(existing, isOldPackage(existing.receivedDate, now()), attachLabelPhoto(existing, input))
        } else {
            createPackage(input)
        }
    }

    /** 已有包裹：传 receiving-photos 再挂；只给 Open 的挂；同一包裹本次只挂一次（设计 §6.1 第 3 点）。 */
    private suspend fun attachLabelPhoto(pkg: PackageRow, input: LabelInput): LabelPhotoStatus {
        val bytes = input.labelPhoto ?: return LabelPhotoStatus.NoPhoto
        val id = pkg.receivingItemId
        if (id in photoHandled) return LabelPhotoStatus.AlreadyAttached
        if (!pkg.status.equals("O", ignoreCase = true)) {
            photoHandled += id
            return LabelPhotoStatus.SkippedClosed
        }
        val url = when (val up = entryRepo.uploadUnitPhoto(bytes, input.labelPhotoName).awaitResult()) {
            is NetworkResult.Success -> up.data
            else -> return LabelPhotoStatus.Failed
        }
        return when (val r = entryRepo.attachPackagePhoto(id, url).awaitResult()) {
            is NetworkResult.Success -> { photoHandled += id; LabelPhotoStatus.Attached }
            is NetworkResult.Error -> when {
                r.code == 409 -> { photoHandled += id; Log.i(TAG, "package $id no longer open, label photo skipped"); LabelPhotoStatus.SkippedClosed }
                r.code == 400 && r.message.startsWith(PHOTO_FULL_PREFIX) -> { photoHandled += id; LabelPhotoStatus.SkippedFull }
                else -> { Log.w(TAG, "attach label photo to $id failed: ${r.code} ${r.message}"); LabelPhotoStatus.Failed }
            }
            NetworkResult.Loading -> LabelPhotoStatus.Failed
        }
    }

    /** 新建包裹：面单照片传 dock 地址，放进建包裹请求的 photoPaths（设计 §6.1 第 2、3 点）。 */
    private suspend fun createPackage(input: LabelInput): PackageLookup {
        val dockUrl = input.labelPhoto?.let { bytes ->
            (dockRepo.uploadPhoto(bytes, input.labelPhotoName).awaitResult() as? NetworkResult.Success)?.data
        }
        val photo = when {
            input.labelPhoto == null -> LabelPhotoStatus.NoPhoto
            dockUrl == null -> LabelPhotoStatus.Failed
            else -> LabelPhotoStatus.Attached
        }
        val carrier = input.carrier.ifBlank { "Other" }
        repeat(2) { attempt ->
            val batchId = when (val b = ensureBatch()) {
                is NetworkResult.Success -> b.data
                is NetworkResult.Error -> return PackageLookup.CreateFailed(b.message)
                NetworkResult.Loading -> return PackageLookup.CreateFailed("")
            }
            val req = CreateItemRequest(
                receivingBatchId = batchId,
                trackingNumber = input.tracking,
                carrier = carrier,
                customerId = input.customer?.id,
                customerName = input.customer?.name,
                photoPaths = dockUrl?.let { listOf(it) },
                source = input.source,
                needsReview = false
            )
            when (val r = dockRepo.createItem(req).awaitResult()) {
                is NetworkResult.Success -> return PackageLookup.Created(
                    PackageRow(r.data, input.tracking, carrier, input.customer?.id, input.customer?.name, null, "O", now()),
                    photo
                )
                is NetworkResult.Error ->
                    if (r.code == 409 && attempt == 0) {
                        // 批次已不是 Open（比如被网页端关了）：从列表删掉，换新批次再建。
                        batchStore.remove(batchId)
                        currentBatchId = null
                    } else {
                        return PackageLookup.CreateFailed(r.message)
                    }
                NetworkResult.Loading -> return PackageLookup.CreateFailed("")
            }
        }
        return PackageLookup.CreateFailed("")
    }

    /** 同一次进入只建一个批次；建成功就加进待关列表。建包裹失败重试时复用。 */
    private suspend fun ensureBatch(): NetworkResult<Int> {
        currentBatchId?.let { return NetworkResult.Success(it) }
        return when (val r = dockRepo.createBatch(warehouseId).awaitResult()) {
            is NetworkResult.Success -> {
                currentBatchId = r.data.batchId
                batchStore.add(PendingBatch(r.data.batchId, warehouseId))
                NetworkResult.Success(r.data.batchId)
            }
            is NetworkResult.Error -> r
            NetworkResult.Loading -> NetworkResult.Error("")
        }
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.PackageResolverTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/PackageResolver.kt app/src/test/java/com/pda/app/receivingentry/PackageResolverTest.kt
git commit -m "feat(receiving-entry): resolve package from label with batch reuse and photo routing" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 19: `SaveCoordinator`：客户写回、收货提醒、退货单重试

设计 §6.5 保存顺序第 2-4 步、§6.3「带了 returnOrderDetailId 的保存返回 400 / 409 就去掉重存一次」、§6.7 规则 2。第 1 步「等上传完成」由 ViewModel 做，传进来的 `photoUrls` 已经是最终结果。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/SaveCoordinator.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/SaveCoordinatorTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import com.pda.app.ui.receivingentry.logic.ConfirmedAlert
import com.pda.app.ui.receivingentry.logic.SaveCoordinator
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SaveStep
import com.pda.app.ui.receivingentry.logic.UnitDraft
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveCoordinatorTest {
    private val repo = FakeEntryRepo()
    private val coordinator = SaveCoordinator(9, repo, retryDelayMs = 3_000)
    private val pecron = CustomerRef(7, "Pecron")

    private fun draft(customer: CustomerRef? = pecron, changed: Boolean = false, ro: String? = "rod-1", sn: String? = "SN1") = UnitDraft(
        receivingItemId = 3, tracking = "1Z-OLD", customer = customer, customerChangedByOperator = changed,
        serial = sn, upc = "012345678905", ean = null, productId = 11, productSku = "A1", condition = null,
        photoUrls = listOf("/api/receiving-photos/a.jpg"), accessoryChecks = null, returnOrderDetailId = ro
    )

    private fun pkg(customer: CustomerRef? = pecron, tracking: String = "1Z", rma: String? = "R1") =
        NetworkResult.Success(ReceivingItemDetailDto(3, carrier = "UPS", trackingNumber = tracking, rmaNumber = rma, customerId = customer?.id, customerName = customer?.name))

    @Test
    fun `db without customer gets a full PUT then re-read and saves with db tracking`() = runTest {
        repo.packageDetails += pkg(customer = null)
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Created
        val step = coordinator.save(draft(), emptySet(), savedOnPackageThisSession = false)
        assertEquals(SaveStep.Saved(returnOrderAttached = true, ackAlertId = null), step)
        assertEquals(listOf(pecron), repo.customerUpdates)
        val unit = repo.saveRequests.single().unit
        assertEquals("Pecron", unit.returnType)
        assertEquals("UPS", unit.receivingChannel)
        assertTrue(repo.alertQueries.all { it.first == "1Z" })
    }

    @Test
    fun `db with another customer and no operator change stops with conflict`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerConflict(CustomerRef(8, "Segway")), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `operator change is blocked when this session already saved on the package`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerChangeBlocked, coordinator.save(draft(changed = true), emptySet(), savedOnPackageThisSession = true))
        assertTrue(repo.unitQueries.isEmpty())
    }

    @Test
    fun `operator change rechecks units before PUT`() = runTest {
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        repo.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u", 3)), 1)) }
        assertEquals(SaveStep.CustomerChangeBlocked, coordinator.save(draft(changed = true), emptySet(), false))
        assertTrue(repo.customerUpdates.isEmpty())

        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        repo.packageDetails += pkg()
        repo.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        repo.saveResults += SaveResponse.Created
        assertTrue(coordinator.save(draft(changed = true), emptySet(), false) is SaveStep.Saved)
        assertEquals(listOf(pecron), repo.customerUpdates)
    }

    @Test
    fun `someone else wins the PUT race`() = runTest {
        repo.packageDetails += pkg(customer = null)
        repo.packageDetails += pkg(customer = CustomerRef(8, "Segway"))
        assertEquals(SaveStep.CustomerConflict(CustomerRef(8, "Segway")), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `alert queries use db rma, placeholders only on the exact one`() = runTest {
        repo.packageDetails += pkg(rma = null)
        repo.saveResults += SaveResponse.Created
        coordinator.save(draft(sn = null), emptySet(), false)
        assertTrue(repo.alertQueries.contains(Triple("1Z", ALERT_NONE_PLACEHOLDER, ALERT_NONE_PLACEHOLDER)))
        assertTrue(repo.alertQueries.contains(Triple("1Z", null, null)))
    }

    @Test
    fun `alert must be confirmed, then save acks C`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold", null, null)
        repo.alertFor = { _, _ -> NetworkResult.Success(c) }
        repo.packageDetails += pkg()
        assertEquals(SaveStep.ConfirmAlerts(listOf(AlertPrompt(c, AlertRole.Closes))), coordinator.save(draft(), emptySet(), false))
        assertTrue(repo.saveRequests.isEmpty())

        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(true, "C1"), coordinator.save(draft(), setOf(ConfirmedAlert("C1", AlertRole.Closes)), false))
    }

    @Test
    fun `400 or 409 with return order retries once without it`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(409, "该收货件刚被他人匹配，请刷新后重新选择。")
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(returnOrderAttached = false, ackAlertId = null), coordinator.save(draft(), emptySet(), false))
        assertEquals("rod-1", repo.saveRequests[0].returnOrderDetailId)
        assertNull(repo.saveRequests[1].returnOrderDetailId)
    }

    @Test
    fun `retry without return order that still fails is classified`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。")
        repo.saveResults += SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。")
        assertEquals(SaveStep.Failed(SaveFailure.DuplicateSerial("SN SN1 已在本包裹录入,请去编辑该单元。")), coordinator.save(draft(), emptySet(), false))
        assertEquals(2, repo.saveRequests.size)
    }

    @Test
    fun `no return order means no retry, 500 maps to ServerError`() = runTest {
        repo.packageDetails += pkg()
        repo.saveResults += SaveResponse.Rejected(500, "Save failed (500)")
        assertEquals(SaveStep.Failed(SaveFailure.ServerError), coordinator.save(draft(ro = null), emptySet(), false))
        assertEquals(1, repo.saveRequests.size)
    }

    @Test
    fun `package load failure is an error`() = runTest {
        repo.packageDetails += NetworkResult.Error("offline")
        assertEquals(SaveStep.Error("offline"), coordinator.save(draft(), emptySet(), false))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.SaveCoordinatorTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.customerRef
import com.pda.app.data.awaitResult
import com.pda.app.data.repository.ReceivingEntryRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

sealed interface SaveStep {
    /** returnOrderAttached：真正存上的那次请求带了退货单行。false 且草稿有行 → 提示「退货单没挂上」。 */
    data class Saved(val returnOrderAttached: Boolean, val ackAlertId: String?) : SaveStep
    /** 包裹客户已是别人：改用它，按它重新查产品 / 状况 / 配件，停在 ③。 */
    data class CustomerConflict(val customer: CustomerRef) : SaveStep
    /** 「这个包裹刚有人收了货，改客户请到网页端」。 */
    data object CustomerChangeBlocked : SaveStep
    data class ConfirmAlerts(val prompts: List<AlertPrompt>) : SaveStep
    data class Failed(val failure: SaveFailure) : SaveStep
    /** 结果不确定，进核对窗口（[UncertainSaveVerifier]）。 */
    data class Uncertain(val pending: UncertainSave) : SaveStep
    /** 读 / 写包裹失败等，保存还没发出去。 */
    data class Error(val message: String) : SaveStep
}

/** 「结果不确定」的上下文。lastRequestHadReturnOrder：超时的那次请求本身有没有带退货单行（设计 §6.5）。 */
data class UncertainSave(
    val draft: UnitDraft,
    val customerName: String,
    val carrier: String?,
    /** 数据库里的包裹 Tracking，核对窗口按它查单件。 */
    val tracking: String,
    val lastRequestHadReturnOrder: Boolean,
    val ackAlertId: String?
)

/** 发一次保存请求，返回三类结果之一。 */
internal suspend fun submitUnit(repo: ReceivingEntryRepository, ctx: UncertainSave, withReturnOrder: Boolean): SaveResponse {
    val req = buildUnitRequest(ctx.draft, ctx.customerName, ctx.carrier, withReturnOrder && ctx.draft.returnOrderDetailId != null)
    return (repo.matchAndReceive(req).awaitResult() as? NetworkResult.Success)?.data
        ?: SaveResponse.Rejected(0, "Save failed")
}

class SaveCoordinator(
    private val warehouseId: Int,
    private val repo: ReceivingEntryRepository,
    private val retryDelayMs: Long = UNCERTAIN_RETRY_DELAY_MS
) {
    companion object {
        /** 有 SN 时等 3 秒再自动重试一次，让可能还在执行的原请求先结束（设计 §6.5）。 */
        const val UNCERTAIN_RETRY_DELAY_MS = 3_000L
    }

    /**
     * @param confirmed 当前这一件已经点过「知道了」的提醒（id + 身份）。
     * @param savedOnPackageThisSession 本次在这个包裹上保存成功过（含按「已保存」处理的）。
     * @param onSubmitting 提醒检查通过、即将发保存请求时回调：界面把按钮文字从「检查收货提醒…」换成「保存中…」（设计 §6.7 规则 2）。
     */
    suspend fun save(
        draft: UnitDraft,
        confirmed: Set<ConfirmedAlert>,
        savedOnPackageThisSession: Boolean,
        onSubmitting: () -> Unit = {}
    ): SaveStep {
        val local = draft.customer ?: return SaveStep.Failed(SaveFailure.NoCustomer)
        var pkg = when (val r = repo.getPackage(draft.receivingItemId).awaitResult()) {
            is NetworkResult.Success -> r.data
            is NetworkResult.Error -> return SaveStep.Error(r.message)
            NetworkResult.Loading -> return SaveStep.Error("")
        }
        when (val d = decideWriteBack(pkg.customerRef(), local, draft.customerChangedByOperator)) {
            WriteBackDecision.Keep -> Unit
            WriteBackDecision.Missing -> return SaveStep.Failed(SaveFailure.NoCustomer)
            is WriteBackDecision.UseDb -> return SaveStep.CustomerConflict(d.customer)
            WriteBackDecision.Write -> {
                if (draft.customerChangedByOperator) {
                    // 打开 ③a 和点保存之间可能有别的手机存了一件（设计 §6.5 第 2 步）。
                    val t = pkg.trackingNumber?.takeIf { it.isNotBlank() } ?: draft.tracking
                    if (savedOnPackageThisSession ||
                        PackageUnits.presence(repo, warehouseId, t, draft.receivingItemId) != UnitPresence.NoUnits
                    ) return SaveStep.CustomerChangeBlocked
                }
                (repo.updatePackageCustomer(pkg, local).awaitResult() as? NetworkResult.Error)
                    ?.let { return SaveStep.Error(it.message) }
                // PUT 没有并发控制：写完再读一次，被别人改了就改用读到的（设计 §6.5）。
                pkg = when (val again = repo.getPackage(draft.receivingItemId).awaitResult()) {
                    is NetworkResult.Success -> again.data
                    is NetworkResult.Error -> return SaveStep.Error(again.message)
                    NetworkResult.Loading -> return SaveStep.Error("")
                }
                val now = pkg.customerRef()
                if (now?.id != local.id) {
                    return if (now != null) SaveStep.CustomerConflict(now) else SaveStep.Error("Customer write-back failed")
                }
            }
        }

        val tracking = pkg.trackingNumber?.takeIf { it.isNotBlank() } ?: draft.tracking
        val customerName = pkg.customerName?.takeIf { it.isNotBlank() } ?: local.name
        val ackId = when (val a = checkAlerts(tracking, draft.serial, pkg.rmaNumber, confirmed)) {
            is AlertDecision.Confirm -> return SaveStep.ConfirmAlerts(a.prompts)
            is AlertDecision.Proceed -> a.ackId
        }

        onSubmitting()
        val withRo = draft.returnOrderDetailId != null
        val ctx = UncertainSave(draft, customerName, pkg.carrier, tracking, withRo, ackId)
        return when (val r = submitUnit(repo, ctx, withRo)) {
            SaveResponse.Created -> SaveStep.Saved(withRo, ackId)
            SaveResponse.Uncertain -> handleUncertain(ctx)
            is SaveResponse.Rejected -> afterRejected(ctx, r, withRo, allowAutoRetry = true)
        }
    }

    /** 精确查询（缺的传占位值）和宽查询并行，都结束后再判定（设计 §6.7 规则 2）。 */
    private suspend fun checkAlerts(tracking: String, serial: String?, rma: String?, confirmed: Set<ConfirmedAlert>): AlertDecision =
        coroutineScope {
            val sn = serial?.trim()?.takeIf { it.isNotEmpty() }
            val rmaN = rma?.trim()?.takeIf { it.isNotEmpty() }
            val exact = async { repo.matchAlertFor(tracking, sn ?: ALERT_NONE_PLACEHOLDER, rmaN ?: ALERT_NONE_PLACEHOLDER).awaitResult() }
            val wide = async { repo.matchAlertFor(tracking, sn, rmaN).awaitResult() }
            decideAlerts(exact.await(), wide.await(), confirmed)
        }

    /**
     * §6.3：带了退货单行的保存返回 400 / 409 → 去掉行再存一次。
     * allowAutoRetry = false 表示已经走过一次「不确定 → 自动重试」，这里再遇到不确定直接进核对窗口，不形成循环。
     */
    private suspend fun afterRejected(ctx: UncertainSave, r: SaveResponse.Rejected, hadRo: Boolean, allowAutoRetry: Boolean): SaveStep {
        if (hadRo && (r.code == 400 || r.code == 409)) {
            val stripped = ctx.copy(lastRequestHadReturnOrder = false)
            return when (val second = submitUnit(repo, stripped, withReturnOrder = false)) {
                SaveResponse.Created -> SaveStep.Saved(false, ctx.ackAlertId)
                SaveResponse.Uncertain -> if (allowAutoRetry) handleUncertain(stripped) else SaveStep.Uncertain(stripped)
                is SaveResponse.Rejected -> SaveStep.Failed(classifySaveFailure(second.code, second.message))
            }
        }
        return SaveStep.Failed(classifySaveFailure(r.code, r.message))
    }

    /**
     * §6.5「保存结果不确定」：有 SN 等 3 秒原样重试一次；SN 重复 / 再次不确定 / 403 → 核对窗口；
     * 401 → 会话过期；其他错误说明原请求没存上，不确定结束，恢复 §6.3。没有 SN 直接进核对窗口。
     */
    private suspend fun handleUncertain(ctx: UncertainSave): SaveStep {
        if (ctx.draft.serial.isNullOrBlank()) return SaveStep.Uncertain(ctx)
        delay(retryDelayMs)
        return when (val r = submitUnit(repo, ctx, ctx.lastRequestHadReturnOrder)) {
            SaveResponse.Created -> SaveStep.Saved(ctx.lastRequestHadReturnOrder, ctx.ackAlertId)
            SaveResponse.Uncertain -> SaveStep.Uncertain(ctx)
            is SaveResponse.Rejected -> when {
                r.code == 401 -> SaveStep.Failed(SaveFailure.SessionExpired)
                r.code == 403 || isDuplicateSerialMessage(r.message) -> SaveStep.Uncertain(ctx)
                else -> afterRejected(ctx, r, ctx.lastRequestHadReturnOrder, allowAutoRetry = false)
            }
        }
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.SaveCoordinatorTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/SaveCoordinator.kt app/src/test/java/com/pda/app/receivingentry/SaveCoordinatorTest.kt
git commit -m "feat(receiving-entry): save coordinator with customer write-back, alerts, RO retry" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 20: `SaveCoordinator`：结果不确定时的自动重试（测试补全）

Task 19 已经实现了 `handleUncertain`，这一步只补测试，锁住设计 §6.5 的每条分支（含「不循环」）。

**Files:**
- Test: `app/src/test/java/com/pda/app/receivingentry/SaveCoordinatorUncertainTest.kt`

- [ ] **Step 1: 写测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.ui.receivingentry.logic.SaveCoordinator
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SaveStep
import com.pda.app.ui.receivingentry.logic.UnitDraft
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveCoordinatorUncertainTest {
    private val repo = FakeEntryRepo().apply {
        repeat(3) { packageDetails += NetworkResult.Success(ReceivingItemDetailDto(3, trackingNumber = "1Z", customerId = 7, customerName = "Pecron")) }
    }
    private val coordinator = SaveCoordinator(9, repo, retryDelayMs = 3_000)

    private fun draft(sn: String? = "SN1", ro: String? = "rod-1") = UnitDraft(
        3, "1Z", CustomerRef(7, "Pecron"), false, sn, null, null, 11, "A1", null,
        listOf("/a.jpg"), null, ro
    )

    private val dup = SaveResponse.Rejected(409, "SN SN1 已在本包裹录入,请去编辑该单元。")

    @Test
    fun `serial unit waits 3s and retries once with the same return order line`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(true, null), coordinator.save(draft(), emptySet(), false))
        assertTrue(currentTime >= 3_000)
        assertEquals(listOf("rod-1", "rod-1"), repo.saveRequests.map { it.returnOrderDetailId })
    }

    @Test
    fun `duplicate serial, second uncertain or 403 after retry open the check window`() = runTest {
        for (second in listOf(dup, SaveResponse.Uncertain, SaveResponse.Rejected(403, "No permission"))) {
            val r = FakeEntryRepo().apply {
                packageDetails += NetworkResult.Success(ReceivingItemDetailDto(3, trackingNumber = "1Z", customerId = 7, customerName = "Pecron"))
                saveResults += SaveResponse.Uncertain
                saveResults += second
            }
            val step = SaveCoordinator(9, r).save(draft(), emptySet(), false)
            assertTrue("$second -> $step", step is SaveStep.Uncertain)
            assertTrue((step as SaveStep.Uncertain).pending.lastRequestHadReturnOrder)
            assertEquals(2, r.saveRequests.size)
        }
    }

    @Test
    fun `401 on the retry is session expired`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Rejected(401, "Session expired")
        assertEquals(SaveStep.Failed(SaveFailure.SessionExpired), coordinator.save(draft(), emptySet(), false))
    }

    @Test
    fun `other error ends uncertainty and resumes the return order strip retry`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Rejected(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。")
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(false, null), coordinator.save(draft(), emptySet(), false))
        assertNull(repo.saveRequests[2].returnOrderDetailId)
    }

    @Test
    fun `uncertain again after resuming goes straight to the window, no loop`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Rejected(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。")
        repo.saveResults += SaveResponse.Uncertain
        val step = coordinator.save(draft(), emptySet(), false) as SaveStep.Uncertain
        assertFalse(step.pending.lastRequestHadReturnOrder)
        assertEquals(3, repo.saveRequests.size)
    }

    @Test
    fun `uncertain on the stripped retry auto-retries once without the line`() = runTest {
        repo.saveResults += SaveResponse.Rejected(409, "该收货件刚被他人匹配，请刷新后重新选择。")
        repo.saveResults += SaveResponse.Uncertain
        repo.saveResults += SaveResponse.Created
        assertEquals(SaveStep.Saved(false, null), coordinator.save(draft(), emptySet(), false))
        assertNull(repo.saveRequests[2].returnOrderDetailId)
    }

    @Test
    fun `no serial never auto-retries`() = runTest {
        repo.saveResults += SaveResponse.Uncertain
        val step = coordinator.save(draft(sn = null), emptySet(), false)
        assertTrue(step is SaveStep.Uncertain)
        assertEquals(1, repo.saveRequests.size)
        assertEquals(0L, currentTime)
    }
}
```

- [ ] **Step 2: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.SaveCoordinatorUncertainTest"`
Expected: PASS（Task 19 的实现已经覆盖）。如果有失败，按设计 §6.5 修 `handleUncertain` / `afterRejected`，不要改测试。

- [ ] **Step 3: Commit**

```powershell
git add app/src/test/java/com/pda/app/receivingentry/SaveCoordinatorUncertainTest.kt
git commit -m "test(receiving-entry): lock uncertain-save auto retry branches" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 21: `UncertainSaveVerifier`（核对窗口）

设计 §6.5「核对窗口」。有 SN：按 SN 精确比较本包裹单件。没有 SN：列最新 3 条；「重新保存」先重查、按单件 ID 比较、多出单件就不存；带不带退货单只看超时那次请求；409 按文字分三类。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/UncertainSaveVerifier.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/UncertainSaveVerifierTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.logic.ResaveOutcome
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SerialCheck
import com.pda.app.ui.receivingentry.logic.UncertainSave
import com.pda.app.ui.receivingentry.logic.UncertainSaveVerifier
import com.pda.app.ui.receivingentry.logic.UnitDraft
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UncertainSaveVerifierTest {
    private val repo = FakeEntryRepo()
    private val verifier = UncertainSaveVerifier(9, repo)

    private fun pending(sn: String? = null, ro: String? = "rod-1", lastHadRo: Boolean = true) = UncertainSave(
        draft = UnitDraft(3, "1Z", CustomerRef(7, "Pecron"), false, sn, "012345678905", null, 11, "A1", null, listOf("/a.jpg"), null, ro),
        customerName = "Pecron", carrier = "UPS", tracking = "1Z", lastRequestHadReturnOrder = lastHadRo, ackAlertId = null
    )

    private fun units(vararg u: com.pda.app.data.api.model.UnitRow) = NetworkResult.Success(UnitPage(u.toList(), u.size))

    @Test
    fun `serial check compares exactly within this package`() = runTest {
        repo.unitPages = { _, _ -> units(unit("other", 99, sn = "sn 1"), unit("mine", 3, sn = "s n1")) }
        val found = verifier.checkSerial(pending(sn = "SN1")) as SerialCheck.SameSerialFound
        assertEquals("mine", found.unit.id)
        assertEquals("SN1", repo.unitQueries.first().first)

        repo.unitPages = { _, _ -> units(unit("other", 99, sn = "SN1"), unit("mine", 3, sn = "SN10")) }
        assertEquals(SerialCheck.NotFound, verifier.checkSerial(pending(sn = "SN1")))

        repo.unitPages = { _, _ -> NetworkResult.Error("x") }
        assertEquals(SerialCheck.QueryFailed, verifier.checkSerial(pending(sn = "SN1")))
    }

    @Test
    fun `load units gives latest three and every id`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3, minute = 1), unit("b", 3, minute = 4), unit("c", 3, minute = 2), unit("d", 3, minute = 3), unit("x", 99)) }
        val view = verifier.loadUnits(pending())!!
        assertEquals(listOf("b", "d", "c"), view.recent.map { it.id })
        assertEquals(setOf("a", "b", "c", "d"), view.knownIds)
        repo.unitPages = { _, _ -> NetworkResult.Error("x") }
        assertNull(verifier.loadUnits(pending()))
    }

    @Test
    fun `resave refuses when a new unit id appeared or the query failed`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3, minute = 1), unit("new", 3, minute = 9)) }
        val r = verifier.resave(pending(), knownIds = setOf("a"), withReturnOrder = true) as ResaveOutcome.NewUnitAppeared
        assertEquals("new", r.unit.id)
        assertEquals(setOf("a", "new"), r.units.knownIds)

        repo.unitPages = { _, _ -> NetworkResult.Error("x") }
        assertEquals(ResaveOutcome.QueryFailed, verifier.resave(pending(), setOf("a"), true))
        assertTrue(repo.saveRequests.isEmpty())
    }

    @Test
    fun `resave with the line classifies the 409s`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3)) }
        val cases = listOf(
            SaveResponse.Created to ResaveOutcome.Saved(true),
            SaveResponse.Rejected(409, "该明细行已被匹配，请刷新后重新选择。") to ResaveOutcome.ProbablySaved(pending()),
            SaveResponse.Rejected(409, "退货单当前为 Received，只有已确认或收货中的退货单可以匹配。") to ResaveOutcome.ProbablySaved(pending()),
            SaveResponse.Rejected(409, "该明细行刚被他人匹配，请刷新后重新选择。") to ResaveOutcome.Failed(SaveFailure.Other("该明细行刚被他人匹配，请刷新后重新选择。")),
            SaveResponse.Rejected(409, "退货单已结单，禁止匹配。") to ResaveOutcome.Neutral(pending(), "退货单已结单，禁止匹配。"),
            SaveResponse.Rejected(409, "This receiving item has been voided; units cannot be added.") to ResaveOutcome.Failed(SaveFailure.PackageGone),
            SaveResponse.Uncertain to ResaveOutcome.StillUncertain(pending()),
            SaveResponse.Rejected(403, "No permission") to ResaveOutcome.StillUncertain(pending()),
            SaveResponse.Rejected(500, "Save failed (500)") to ResaveOutcome.Failed(SaveFailure.ServerError)
        )
        for ((resp, expected) in cases) {
            repo.saveResults += resp
            assertEquals(resp.toString(), expected, verifier.resave(pending(), setOf("a"), withReturnOrder = true))
            assertEquals("rod-1", repo.saveRequests.last().returnOrderDetailId)
        }
    }

    @Test
    fun `resave without the line sends none and 409 is a normal failure`() = runTest {
        repo.unitPages = { _, _ -> units(unit("a", 3)) }
        repo.saveResults += SaveResponse.Rejected(409, "退货单已结单，禁止匹配。")
        assertEquals(ResaveOutcome.Failed(SaveFailure.Other("退货单已结单，禁止匹配。")), verifier.resave(pending(), setOf("a"), withReturnOrder = false))
        assertNull(repo.saveRequests.single().returnOrderDetailId)

        repo.saveResults += SaveResponse.Uncertain
        val still = verifier.resave(pending(), setOf("a"), withReturnOrder = false) as ResaveOutcome.StillUncertain
        assertEquals(false, still.pending.lastRequestHadReturnOrder)
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.UncertainSaveVerifierTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitRow
import com.pda.app.data.repository.ReceivingEntryRepository
import java.time.LocalDateTime

sealed interface SerialCheck {
    /** 「这个 SN 已经在本包裹里（HH:mm 录入），是刚才超时那次存上的吗？」 */
    data class SameSerialFound(val unit: UnitRow) : SerialCheck
    /** 没存上：回 ③ 提示「上次没存上，请重新保存」。 */
    data object NotFound : SerialCheck
    data object QueryFailed : SerialCheck
}

data class RecentUnits(val recent: List<UnitRow>, val knownIds: Set<String>)

sealed interface ResaveOutcome {
    data class Saved(val returnOrderAttached: Boolean) : ResaveOutcome
    /** 出现了打开窗口时没见过的本包裹单件：不保存，刷新列表再问一次。 */
    data class NewUnitAppeared(val unit: UnitRow, val units: RecentUnits) : ResaveOutcome
    /** 重查单件失败：不保存，「查不到单件列表，请重试」。 */
    data object QueryFailed : ResaveOutcome
    /** 又是超时 / 502-504 / 403：仍然不确定，这次请求成为新的「超时的那次」。 */
    data class StillUncertain(val pending: UncertainSave) : ResaveOutcome
    /** 「退货单那一行已经被匹配，上次很可能已经存上了」：按钮「已保存，下一件」（默认）和「不挂退货单保存」。 */
    data class ProbablySaved(val pending: UncertainSave) : ResaveOutcome
    /** 说明不了存没存上：显示后端原文，按钮同上但都不设默认。 */
    data class Neutral(val pending: UncertainSave, val message: String) : ResaveOutcome
    /** 确定的错误：不确定结束，按 §6.6 处理。 */
    data class Failed(val failure: SaveFailure) : ResaveOutcome
}

private val WS = Regex("\\s+")
private fun normSerial(s: String) = s.replace(WS, "").uppercase()

class UncertainSaveVerifier(
    private val warehouseId: Int,
    private val repo: ReceivingEntryRepository
) {
    /** 有 SN：加 serialNumber 查（包含匹配），再按 SN 精确比较（后端重复检查是精确相等）。 */
    suspend fun checkSerial(p: UncertainSave): SerialCheck {
        val raw = p.draft.serial?.trim()?.takeIf { it.isNotEmpty() } ?: return SerialCheck.NotFound
        val key = normSerial(raw)
        val units = PackageUnits.collect(repo, warehouseId, p.tracking, raw, p.draft.receivingItemId)
            ?: return SerialCheck.QueryFailed
        return units.firstOrNull { normSerial(it.serialNumber.orEmpty()) == key }
            ?.let { SerialCheck.SameSerialFound(it) } ?: SerialCheck.NotFound
    }

    /** 没有 SN：本包裹最新 3 条 + 全部单件 ID（「重新保存」按 ID 比较）。失败返回 null。 */
    suspend fun loadUnits(p: UncertainSave): RecentUnits? =
        PackageUnits.collect(repo, warehouseId, p.tracking, null, p.draft.receivingItemId)?.let(::recentOf)

    /**
     * 「重新保存」（withReturnOrder = 超时那次请求有没有带行）和「不挂退货单保存」（withReturnOrder = false）。
     * 先重查单件：出现新 ID 就不保存。
     */
    suspend fun resave(p: UncertainSave, knownIds: Set<String>, withReturnOrder: Boolean): ResaveOutcome {
        val units = PackageUnits.collect(repo, warehouseId, p.tracking, null, p.draft.receivingItemId)
            ?: return ResaveOutcome.QueryFailed
        val fresh = units.filter { it.id !in knownIds }
        if (fresh.isNotEmpty()) {
            return ResaveOutcome.NewUnitAppeared(fresh.maxBy { it.createdAt ?: LocalDateTime.MIN }, recentOf(units))
        }
        val withRo = withReturnOrder && p.draft.returnOrderDetailId != null
        val next = p.copy(lastRequestHadReturnOrder = withRo)
        return when (val r = submitUnit(repo, next, withRo)) {
            SaveResponse.Created -> ResaveOutcome.Saved(withRo)
            SaveResponse.Uncertain -> ResaveOutcome.StillUncertain(next)
            is SaveResponse.Rejected -> when {
                r.code == 403 -> ResaveOutcome.StillUncertain(next)
                r.code == 401 -> ResaveOutcome.Failed(SaveFailure.SessionExpired)
                withRo && r.code == 409 -> when (classifyRoResaveConflict(r.message)) {
                    RoResaveConflict.ProbablySaved -> ResaveOutcome.ProbablySaved(next)
                    RoResaveConflict.NotSaved -> ResaveOutcome.Failed(SaveFailure.Other(r.message.trim()))
                    RoResaveConflict.PackageGone -> ResaveOutcome.Failed(SaveFailure.PackageGone)
                    RoResaveConflict.Neutral -> ResaveOutcome.Neutral(next, r.message.trim())
                }
                else -> ResaveOutcome.Failed(classifySaveFailure(r.code, r.message))
            }
        }
    }

    private fun recentOf(units: List<UnitRow>) = RecentUnits(
        recent = units.sortedByDescending { it.createdAt ?: LocalDateTime.MIN }.take(3),
        knownIds = units.map { it.id }.toSet()
    )
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.UncertainSaveVerifierTest"`
Expected: PASS。

- [ ] **Step 5: 跑全部单测**

Run: `.\gradlew.bat testDebugUnitTest`
Expected: 全部 PASS（包括码头收货原有测试）。

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/UncertainSaveVerifier.kt app/src/test/java/com/pda/app/receivingentry/UncertainSaveVerifierTest.kt
git commit -m "feat(receiving-entry): verifier for uncertain saves" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

## 设计覆盖对照（本计划部分）

| 设计条目 | 任务 |
|---|---|
| §6.6 两种错误体、码头收货一起换 | 1 |
| §6.5 序列化（status / quantity 必发；`source = "AI"`） | 2、3、15 |
| §9 ReceivingItemRowDto / ReceivingAlertDto 补字段，新搜索方法 | 3、4、14 |
| §6.1 找包裹（不传 status、排除 V、O/C 取最新、30 天提示、查询失败不建、重试先查） | 10、18 |
| §6.1 面单照片地址按新建 / 已有选，C 不挂，409 跳过，只吞照片已满的 400，同包裹只挂一次 | 18 |
| §6.1 批次：一次一个、409 换批次、待关列表、关批 / 补关、快照排除当前 | 16、18 |
| §6.2 条码分类、UPC-E、SN 候选、AI SN 被条码纠正、合并 | 5、6 |
| §6.2 手选产品后条码保留 / 清除；发产品资料 SKU；SN 和 UPC/EAN 至少一个 | 11 |
| §6.3 findAutoMatchDetail、本地标已用、还差 N 件、400/409 去掉行重试 | 7、19 |
| §6.4 Condition 过滤、nameZh、提交 name、32 字符、AI 预选 | 3、8 |
| §6.5 客户写回（四种情况、PUT 后再读、主动改前重查单件） | 10、19 |
| §6.5 结果不确定（有 SN 自动重试一次、各分支、不循环、无 SN 直接核对） | 19、20 |
| §6.5 核对窗口（SN 精确、最新 3 条、按 ID 比较、重查失败不存、带不带行、409 三类） | 21 |
| §6.6 英文常量、作废 / 不存在、500 | 9 |
| §6.7 精确 / 宽查询、占位值、DB 的 Tracking / RMA、C/W、按身份记、失败分开 | 12、15、19 |
| §4 ③a 改客户前逐页查单件、找到就停、失败按禁止 | 17、19 |
| §8 两个权限、reports、Admin | 13 |

由 ViewModel / 界面负责、放在第 ② 份计划里的：等上传完成、保存成功后计数 / acknowledge / 刷新退货单候选（失败时 `markLineUsed`）、确认过的提醒在保存成功或下一件时清空、改客户后按新客户重新查产品 / 状况 / 配件、所有中文提示。
