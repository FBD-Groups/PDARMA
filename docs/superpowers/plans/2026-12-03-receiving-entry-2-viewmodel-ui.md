# 收货录入 ② ViewModel 与界面 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在第 ① 份计划的数据层和协调器之上，做出收货录入的 ViewModel、四个页面（拍面单 / 拍产品 / 确认 / 补选）、弹窗、导航和首页入口。

**Architecture:** 一个 `ReceivingEntryViewModel` 管整个流程（按包裹保持状态），内部持有 `PackageResolver` / `SaveCoordinator` / `UncertainSaveVerifier`。包裹级和单件级协程分别挂在两个 `SupervisorJob` 下，换包裹 / 下一件时整体取消。界面是一个 `ReceivingEntryFlow`：外层路由 `receiving-entry/{warehouseId}` 里放一个嵌套 `NavHost`（`label` / `product` / `confirm` / `pick/{tab}`），共用同一个 ViewModel；一次性事件（跳页、提示）用 `SharedFlow`，在 Flow 这一层统一收。

**Tech Stack:** Jetpack Compose（Material 3）、Navigation Compose 2.8、Hilt、CameraX 1.4、ML Kit barcode 17.3、Coroutines / Flow、JUnit4 + kotlinx-coroutines-test。

**前置:** 第 ① 份计划 `2026-12-03-receiving-entry-1-data-logic.md` 已全部完成（本计划直接用它的类型和 `app/src/test/java/com/pda/app/receivingentry/TestSupport.kt` 里的 fake）。

**设计依据:** `docs/superpowers/specs/2026-12-03-pda-receiving-entry-design.md`（下称「设计」）。UI 示意：设计文档顶部的链接。

---

## 与设计文档的偏差

1. 设计 §9 写「内部子页面用嵌套导航」。这里用的是**外层一个路由 + 里面一个嵌套 `NavHost`**，而不是 `navigation()` 子图：ViewModel 直接 `hiltViewModel()` 拿到外层路由的作用域，事件和弹窗只在一处处理，提示不会因为换页丢掉。
2. 首页「今日我的收货」卡片和「我的收货」磁贴放在第 ③ 份计划（它们依赖统计仓库），本计划只加「收货录入」磁贴，并把磁贴改成两行、给第 ③ 份计划留一个位置。
3. 相机拍照回调从单线程 executor 改到主线程（`ContextCompat.getMainExecutor`）：收货录入拍完面单要立刻跳页，导航只能在主线程调用。码头收货的 ViewModel 在主线程收到回调没有影响（它本来就只更新 `StateFlow`、`launch` 协程）。

## 运行测试的命令

```powershell
.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryUiStateTest"
```

全部单测 / 编译：

```powershell
.\gradlew.bat testDebugUnitTest
```

```powershell
.\gradlew.bat assembleDebug
```

## 文件结构

新建（`app/src/main/kotlin/com/pda/app/` 下）：

| 文件 | 职责 |
|---|---|
| `ui/camera/CameraCapture.kt` | 从码头收货抽出来的相机预览 + 快门（两边共用） |
| `ui/camera/GalleryImport.kt` | 相册选图复制成临时文件 |
| `ui/receivingentry/ProductBarcodeScanner.kt` | 返回照片里所有条码及格式的接口 + ML Kit 格式映射 |
| `ui/receivingentry/logic/LabelRecognition.kt` | 面单条码 + AI 结果合并（照搬码头收货规则） |
| `ui/receivingentry/ReceivingEntryUiState.kt` | 界面状态、事件、提示、派生属性、组装 `UnitDraft` |
| `ui/receivingentry/ReceivingEntryViewModel.kt` | 整个流程的 ViewModel |
| `ui/receivingentry/ReceivingEntryComponents.kt` | 步骤条、缩略图、状态面板行、提示文字、提醒 / 核对弹窗 |
| `ui/receivingentry/LabelCaptureScreen.kt` | ① 拍面单 + 手动输入 |
| `ui/receivingentry/ProductCaptureScreen.kt` | ② 拍产品 / 外箱 |
| `ui/receivingentry/ConfirmScreen.kt` | ③ 确认保存 |
| `ui/receivingentry/PickScreen.kt` | ③a 补选客户 / 产品 |
| `ui/receivingentry/ReceivingEntryFlow.kt` | 嵌套 NavHost、事件、弹窗 |

修改：

| 文件 | 改动 |
|---|---|
| `ui/dockreceiving/DockReceivingScreen.kt` | 删掉私有相机代码，改用 `ui/camera/CameraCapture` |
| `ui/dockreceiving/MlKitBarcodeDecoder.kt` | 同时实现 `ProductBarcodeScanner` |
| `ui/dockreceiving/BarcodeDecoder.kt` | Hilt 绑定 `ProductBarcodeScanner` |
| `ui/i18n/AppStrings.kt`、`ChineseStrings.kt`、`EnglishStrings.kt`、`SpanishStrings.kt` | 收货录入文字 |
| `ui/home/HomeUiState.kt`、`HomeViewModel.kt`、`HomeScreen.kt` | 「收货录入」磁贴（按权限显示） |
| `ui/login/LoginViewModel.kt` | 登录成功后补关待关批次 |
| `MainActivity.kt` | 路由 `receiving-entry/{warehouseId}` |

测试（`app/src/test/java/com/pda/app/` 下）：`receivingentry/` 里新增若干 `*Test.kt` 和 `EntryVmTestSupport.kt`，修改 `receivingentry/TestSupport.kt`、`AppStringsParityTest.kt`。

---

### Task 1: 抽出共用相机 + 相册导入

设计 §9「相机复用 `ui/dockreceiving` 里的 CameraX」。现在相机代码是 `DockReceivingScreen.kt` 里的私有函数，收货录入没法用。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/camera/CameraCapture.kt`
- Create: `app/src/main/kotlin/com/pda/app/ui/camera/GalleryImport.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/dockreceiving/DockReceivingScreen.kt:676-840`

- [ ] **Step 1: 新建 `ui/camera/CameraCapture.kt`**

```kotlin
package com.pda.app.ui.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.pda.app.ui.i18n.LocalAppStrings
import java.io.File
import kotlin.math.sqrt

private const val TAG = "PDA/CameraCapture"

/**
 * 全屏相机预览 + 快门，码头收货和收货录入共用。
 * [controls] 决定快门放在哪儿：默认居中贴底（码头收货的布局）；收货录入 ② 把快门放进「相册 · 快门 · 空」一行。
 * [onPhotoCaptured] 在**主线程**回调，调用方可以直接导航。
 */
@Composable
fun CameraCapture(
    modifier: Modifier = Modifier,
    onPhotoCaptured: (File) -> Unit,
    captureEnabled: Boolean = true,
    controls: @Composable BoxScope.(shutter: @Composable () -> Unit) -> Unit = { shutter ->
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)) { shutter() }
    }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    if (!hasPermission) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(LocalAppStrings.current.dock_cameraPermission, textAlign = TextAlign.Center)
        }
        return
    }

    val controller = remember {
        LifecycleCameraController(context).apply {
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
        }
    }
    DisposableEffect(lifecycleOwner) {
        controller.bindToLifecycle(lifecycleOwner)
        onDispose { controller.unbind() }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    this.controller = controller
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        val steady = rememberCameraSteady()
        controls {
            ShutterButton(
                ready = steady,
                enabled = captureEnabled,
                onClick = { capturePhoto(context, controller, onPhotoCaptured) }
            )
        }
    }
}

/** 用陀螺仪判断设备是否端稳：角速度低于阈值并持续约 250ms 视为稳定。无陀螺仪直接视为稳定。 */
@Composable
private fun rememberCameraSteady(): Boolean {
    val context = LocalContext.current
    var steady by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        if (gyro == null) {
            steady = true
            onDispose {}
        } else {
            var steadySinceNanos = 0L
            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val mag = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                    if (mag < STEADY_THRESHOLD) {
                        if (steadySinceNanos == 0L) steadySinceNanos = e.timestamp
                        if (!steady && e.timestamp - steadySinceNanos > STEADY_HOLD_NANOS) steady = true
                    } else {
                        steadySinceNanos = 0L
                        if (steady) steady = false
                    }
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            sm.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_UI)
            onDispose { sm.unregisterListener(listener) }
        }
    }
    return steady
}

private const val STEADY_THRESHOLD = 0.12f          // rad/s，手持端稳的角速度上限
private const val STEADY_HOLD_NANOS = 250_000_000L  // 持续稳定 250ms 才算就绪

/** 半透明快门：描边环 + 透明底。就绪为主色，晃动为淡白；enabled=false 时点击不触发。 */
@Composable
fun ShutterButton(
    ready: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val ring by animateColorAsState(
        targetValue = if (ready) MaterialTheme.colorScheme.primary.copy(alpha = 0.95f) else Color.White.copy(alpha = 0.55f),
        label = "shutterRing"
    )
    Box(
        modifier = modifier
            .size(72.dp)
            .clip(CircleShape)
            .border(width = 4.dp, color = ring, shape = CircleShape)
            .background(Color.Black.copy(alpha = 0.15f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(ring.copy(alpha = if (ready) 0.35f else 0.2f))
        )
    }
}

private fun capturePhoto(context: Context, controller: LifecycleCameraController, onPhotoCaptured: (File) -> Unit) {
    val file = File.createTempFile("capture", ".jpg", context.cacheDir)
    val output = ImageCapture.OutputFileOptions.Builder(file).build()
    controller.takePicture(
        output,
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) = onPhotoCaptured(file)
            override fun onError(exception: ImageCaptureException) {
                Log.w(TAG, "takePicture failed: ${exception.message}")
                file.delete()
            }
        }
    )
}
```

- [ ] **Step 2: 新建 `ui/camera/GalleryImport.kt`**

```kotlin
package com.pda.app.ui.camera

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 把相册选中的图片复制到 cacheDir，返回和相机拍照一样的临时文件（设计 §4 ②「相册」）。失败返回 null。 */
suspend fun copyImageToCache(context: Context, uri: Uri): File? = withContext(Dispatchers.IO) {
    val file = File.createTempFile("gallery", ".jpg", context.cacheDir)
    try {
        val input = context.contentResolver.openInputStream(uri)
        if (input == null) {
            file.delete()
            return@withContext null
        }
        input.use { src -> file.outputStream().use { dst -> src.copyTo(dst) } }
        file
    } catch (e: Exception) {
        Log.w("PDA/GalleryImport", "copyImageToCache: ${e.message}")
        file.delete()
        null
    }
}
```

- [ ] **Step 3: 码头收货改用共用相机**

在 `DockReceivingScreen.kt` 里：

1. 删掉从 `@Composable private fun CameraCapture(` 开始，到 `private fun capturePhoto(...)` 函数结束为止的全部代码（原第 676-840 行，包括 `rememberCameraSteady`、`STEADY_THRESHOLD`、`STEADY_HOLD_NANOS`、`ShutterButton`、`capturePhoto`）。
2. 在 import 区加一行：

```kotlin
import com.pda.app.ui.camera.CameraCapture
```

3. 文件里原来调用 `CameraCapture(modifier = …, onPhotoCaptured = …, captureEnabled = …)` 的地方不用改，参数名一致。
4. 删掉 IDE 标灰的、不再使用的 import（`Sensor*`、`CameraSelector`、`ImageCapture*`、`LifecycleCameraController`、`PreviewView`、`Executors`、`sqrt` 等）。多余的 import 不会让编译失败，只是保持整洁。

- [ ] **Step 4: 编译 + 跑码头收货原有测试**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.DockReceivingViewModelTest"`
Expected: PASS。

- [ ] **Step 5: 真机冒烟**

装到手机上进「Dock 收货 → 拍照」，拍一张面单：照片照常上传、识别、入库。

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/camera app/src/main/kotlin/com/pda/app/ui/dockreceiving/DockReceivingScreen.kt
git commit -m "refactor(camera): share camera capture between dock and receiving entry" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: 产品条码扫描接口（所有条码 + 格式）

设计 §6.2 第 1 点：现有 `MlKitBarcodeDecoder` 只返回一个像运单号的值。新增**另一个接口**而不是给 `BarcodeDecoder` 加方法：`DockReceivingViewModelTest` 里手写了 `BarcodeDecoder` 的 fake，加方法就要改它。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ProductBarcodeScanner.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/dockreceiving/MlKitBarcodeDecoder.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/dockreceiving/BarcodeDecoder.kt:66-72`
- Test: `app/src/test/java/com/pda/app/receivingentry/ProductBarcodeScannerTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.google.mlkit.vision.barcode.common.Barcode
import com.pda.app.ui.receivingentry.barcodeKindOf
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductBarcodeScannerTest {
    @Test
    fun `ml kit formats map to barcode kinds`() {
        assertEquals(BarcodeKind.UPC_A, barcodeKindOf(Barcode.FORMAT_UPC_A))
        assertEquals(BarcodeKind.UPC_E, barcodeKindOf(Barcode.FORMAT_UPC_E))
        assertEquals(BarcodeKind.EAN_13, barcodeKindOf(Barcode.FORMAT_EAN_13))
        assertEquals(BarcodeKind.EAN_8, barcodeKindOf(Barcode.FORMAT_EAN_8))
        assertEquals(BarcodeKind.CODE_128, barcodeKindOf(Barcode.FORMAT_CODE_128))
        assertEquals(BarcodeKind.CODE_39, barcodeKindOf(Barcode.FORMAT_CODE_39))
        assertEquals(BarcodeKind.CODE_93, barcodeKindOf(Barcode.FORMAT_CODE_93))
        assertEquals(BarcodeKind.ITF, barcodeKindOf(Barcode.FORMAT_ITF))
        assertEquals(BarcodeKind.CODABAR, barcodeKindOf(Barcode.FORMAT_CODABAR))
        assertEquals(BarcodeKind.QR_CODE, barcodeKindOf(Barcode.FORMAT_QR_CODE))
        assertEquals(BarcodeKind.DATA_MATRIX, barcodeKindOf(Barcode.FORMAT_DATA_MATRIX))
        assertEquals(BarcodeKind.PDF417, barcodeKindOf(Barcode.FORMAT_PDF417))
        assertEquals(BarcodeKind.AZTEC, barcodeKindOf(Barcode.FORMAT_AZTEC))
        assertEquals(BarcodeKind.OTHER, barcodeKindOf(Barcode.FORMAT_UNKNOWN))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ProductBarcodeScannerTest"`
Expected: 编译失败（`barcodeKindOf` 不存在）。

- [ ] **Step 3: 实现**

`app/src/main/kotlin/com/pda/app/ui/receivingentry/ProductBarcodeScanner.kt`：

```kotlin
package com.pda.app.ui.receivingentry

import com.google.mlkit.vision.barcode.common.Barcode
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import java.io.File

/** 返回一张照片里的所有条码及格式（设计 §6.2 第 1 点）。失败返回空列表，绝不抛进拍照流程。 */
interface ProductBarcodeScanner {
    suspend fun scanAll(file: File): List<ScannedBarcode>
}

fun barcodeKindOf(format: Int): BarcodeKind = when (format) {
    Barcode.FORMAT_UPC_A -> BarcodeKind.UPC_A
    Barcode.FORMAT_UPC_E -> BarcodeKind.UPC_E
    Barcode.FORMAT_EAN_13 -> BarcodeKind.EAN_13
    Barcode.FORMAT_EAN_8 -> BarcodeKind.EAN_8
    Barcode.FORMAT_CODE_128 -> BarcodeKind.CODE_128
    Barcode.FORMAT_CODE_39 -> BarcodeKind.CODE_39
    Barcode.FORMAT_CODE_93 -> BarcodeKind.CODE_93
    Barcode.FORMAT_ITF -> BarcodeKind.ITF
    Barcode.FORMAT_CODABAR -> BarcodeKind.CODABAR
    Barcode.FORMAT_QR_CODE -> BarcodeKind.QR_CODE
    Barcode.FORMAT_DATA_MATRIX -> BarcodeKind.DATA_MATRIX
    Barcode.FORMAT_PDF417 -> BarcodeKind.PDF417
    Barcode.FORMAT_AZTEC -> BarcodeKind.AZTEC
    else -> BarcodeKind.OTHER
}
```

`MlKitBarcodeDecoder.kt` 整个替换成：

```kotlin
package com.pda.app.ui.dockreceiving

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.pda.app.ui.receivingentry.ProductBarcodeScanner
import com.pda.app.ui.receivingentry.barcodeKindOf
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Bundled ML Kit 条码解码（离线、不依赖 Google Play 服务）。对**全分辨率原图**解码。
 * 码头收货用 [decodeTracking]（挑出运单号），收货录入用 [scanAll]（全部条码 + 格式）。
 * 任何失败都返回 null / 空列表，绝不抛进拍照流程。
 */
@Singleton
class MlKitBarcodeDecoder @Inject constructor(
    @ApplicationContext private val context: Context
) : BarcodeDecoder, ProductBarcodeScanner {

    private companion object {
        const val TAG = "PDA/MlKitBarcodeDecoder"
    }

    // 不限制格式：标签上可能同时有 Code 128、QR Code、Data Matrix 等多种条码。
    private val scanner by lazy { BarcodeScanning.getClient() }

    private suspend fun decode(file: File): List<Barcode> = withContext(Dispatchers.IO) {
        try {
            val image = InputImage.fromFilePath(context, Uri.fromFile(file))
            suspendCancellableCoroutine { cont ->
                scanner.process(image)
                    .addOnSuccessListener { barcodes -> cont.resume(barcodes) }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "decode failed: ${e.message}")
                        cont.resume(emptyList())
                    }
            }
        } catch (e: Exception) {
            Log.w(TAG, "decode: ${e.message}", e)
            emptyList()
        }
    }

    override suspend fun decodeTracking(file: File): String? {
        val values = decode(file).mapNotNull { it.rawValue }
        val picked = pickTrackingBarcode(values)
        Log.i(TAG, "decoded ${values.size} barcode(s): $values -> tracking=${picked ?: "none"}")
        return picked
    }

    override suspend fun scanAll(file: File): List<ScannedBarcode> {
        val list = decode(file).mapNotNull { b -> b.rawValue?.let { ScannedBarcode(it, barcodeKindOf(b.format)) } }
        Log.i(TAG, "product barcodes: ${list.map { "${it.kind}:${it.value}" }}")
        return list
    }
}
```

`BarcodeDecoder.kt` 末尾的 `BarcodeDecoderModule` 替换成：

```kotlin
@Module
@InstallIn(SingletonComponent::class)
abstract class BarcodeDecoderModule {
    @Binds
    @Singleton
    abstract fun bindBarcodeDecoder(impl: MlKitBarcodeDecoder): BarcodeDecoder

    @Binds
    @Singleton
    abstract fun bindProductBarcodeScanner(impl: MlKitBarcodeDecoder): com.pda.app.ui.receivingentry.ProductBarcodeScanner
}
```

- [ ] **Step 4: 跑测试 + 编译**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ProductBarcodeScannerTest"`
Expected: PASS。

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/ProductBarcodeScanner.kt app/src/main/kotlin/com/pda/app/ui/dockreceiving/MlKitBarcodeDecoder.kt app/src/main/kotlin/com/pda/app/ui/dockreceiving/BarcodeDecoder.kt app/src/test/java/com/pda/app/receivingentry/ProductBarcodeScannerTest.kt
git commit -m "feat(receiving-entry): scan all product barcodes with formats" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: 面单识别结果合并

设计 §6.1 第 1 点「复用码头收货的识别链」。把 `DockReceivingViewModel.runAnalyze` 里的合并规则抽成纯函数（码头收货本身不改）：AI 运单号优先（避免 FWD 等内部码抢先），AI 没给才用条码；承运商 `normalizeCarrier`，FedEx 长码兜底；**只有拿到非空 customerId 才算识别到客户**。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/LabelRecognition.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/LabelRecognitionTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.ui.receivingentry.logic.mergeLabelRecognition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelRecognitionTest {
    private val customers = listOf(ActiveCustomer(7, "UF00106", "Pecron"), ActiveCustomer(8, "UF00088", "Segway"))
    private fun ai(tracking: String?, carrier: String? = null, code: String? = null) =
        ShippingAnalysis(trackingNumber = tracking, carrier = carrier, service = null, raw = null, customerCode = code, customerName = null)

    @Test
    fun `ai tracking wins over barcode and customer needs an id`() {
        val r = mergeLabelRecognition("FWD12345678", ai("1Z999AA10123456784", "ups", "UF00106-RMA"), customers)!!
        assertEquals("1Z999AA10123456784", r.tracking)
        assertEquals("UPS", r.carrier)
        assertEquals(CustomerRef(7, "Pecron"), r.customer)
        assertEquals("AI", r.source)
    }

    @Test
    fun `barcode is used when ai has no tracking`() {
        val r = mergeLabelRecognition("9400136110139348703814", ai(null), customers)!!
        assertEquals("9400136110139348703814", r.tracking)
        assertEquals("Barcode", r.source)
        assertEquals("", r.carrier)
        assertNull(r.customer)
    }

    @Test
    fun `unknown customer code is not a customer`() {
        assertNull(mergeLabelRecognition(null, ai("1Z999AA10123456784", code = "UF09999"), customers)!!.customer)
    }

    @Test
    fun `fedex long ai tracking is shortened and carrier guessed`() {
        val r = mergeLabelRecognition(null, ai("9612345678901234567890123456789012"), customers)!!
        assertEquals("123456789012", r.tracking)
        assertEquals("FedEx", r.carrier)
    }

    @Test
    fun `nothing recognized gives null`() {
        assertNull(mergeLabelRecognition(null, null, customers))
        assertNull(mergeLabelRecognition("FWD12345678", ai("N/A"), customers))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.LabelRecognitionTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry.logic

import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.ui.dockreceiving.normalizeCarrier
import com.pda.app.ui.dockreceiving.resolveCustomerFromAnalyze
import com.pda.app.ui.dockreceiving.sanitizeTracking
import com.pda.app.ui.dockreceiving.wasFedExLongBarcode

data class LabelResult(
    val tracking: String,
    /** 猜不出为空字符串，建包裹时填 Other。 */
    val carrier: String,
    val customer: CustomerRef?,
    /** Barcode / AI（建包裹请求的 source）。 */
    val source: String
)

/**
 * 照搬 DockReceivingViewModel.runAnalyze 的合并规则。返回 null 表示没识别到 Tracking（② 显示「请重拍或手动输入」）。
 * @param barcodeTracking BarcodeDecoder.decodeTracking 的结果（已经挑过、清洗过）。
 * @param ai `/api/analyze`（mode shipping）结果；失败传 null。
 */
fun mergeLabelRecognition(
    barcodeTracking: String?,
    ai: ShippingAnalysis?,
    customers: List<ActiveCustomer>
): LabelResult? {
    val barcode = barcodeTracking?.let { sanitizeTracking(it) }?.takeIf { it.isNotBlank() }
    val aiTracking = sanitizeTracking(ai?.trackingNumber)
    val fromBarcode = aiTracking.isBlank() && barcode != null
    val tracking = aiTracking.ifBlank { barcode ?: return null }
    val carrier = normalizeCarrier(ai?.carrier).ifBlank {
        when {
            wasFedExLongBarcode(ai?.trackingNumber) -> "FedEx"
            fromBarcode && wasFedExLongBarcode(barcodeTracking) -> "FedEx"
            else -> ""
        }
    }
    val (id, name) = resolveCustomerFromAnalyze(ai?.customerCode, ai?.customerName, customers)
    return LabelResult(
        tracking = tracking,
        carrier = carrier,
        customer = id?.let { CustomerRef(it, name) },
        source = if (fromBarcode) "Barcode" else "AI"
    )
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.LabelRecognitionTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/logic/LabelRecognition.kt app/src/test/java/com/pda/app/receivingentry/LabelRecognitionTest.kt
git commit -m "feat(receiving-entry): merge label barcode and AI results" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: 界面文字（中 / 英 / 西）

设计 §9「用户可见文字走现有的 `AppStrings`，补齐中文、英文、西班牙文」。`AppStringsParityTest` 会检查每个无参字符串在三种语言里都不为空。

**Files:**
- Modify: `app/src/main/kotlin/com/pda/app/ui/i18n/AppStrings.kt`（接口末尾 `}` 之前）
- Modify: `app/src/main/kotlin/com/pda/app/ui/i18n/ChineseStrings.kt`、`EnglishStrings.kt`、`SpanishStrings.kt`（各自末尾 `}` 之前）
- Modify: `app/src/test/java/com/pda/app/AppStringsParityTest.kt`

- [ ] **Step 1: 先给测试加参数化用例（会编译失败）**

在 `AppStringsParityTest` 类里加：

```kotlin
    @Test
    fun `receiving entry parameterized strings interpolate in every language`() {
        impls.forEach { (name, s) ->
            assertTrue("$name photoCounter", s.rcv_photoCounter(3, 10).contains("3") && s.rcv_photoCounter(3, 10).contains("10"))
            assertTrue("$name photoSummary", s.rcv_photoSummary(5, 3, 2, 10).contains("5"))
            assertTrue("$name goConfirm", s.rcv_goConfirm(4).contains("4"))
            assertTrue("$name packageExisting", s.rcv_packageExisting("12-01", 2).contains("12-01"))
            assertTrue("$name packageCreated", s.rcv_packageCreated(2).contains("2"))
            assertTrue("$name oldPackage", s.rcv_oldPackage("10-01").contains("10-01"))
            assertTrue("$name roRemaining", s.rcv_returnOrderRemaining("RO-1", 3).contains("RO-1"))
            assertTrue("$name packageNth", s.rcv_packageNth(true, 2).contains("2") && s.rcv_packageNth(false, 2) != s.rcv_packageNth(true, 2))
            assertTrue("$name roLine", s.rcv_returnOrderLine("RO-1", 2).contains("RO-1"))
            assertTrue("$name customerConflict", s.rcv_customerConflict("Pecron").contains("Pecron"))
            assertTrue("$name duplicateSerial", s.rcv_duplicateSerial("SN1").contains("SN1"))
            assertTrue("$name alertOther", s.rcv_alertOther("SN-B", null).contains("SN-B"))
            assertTrue("$name alertOther none", s.rcv_alertOther(null, null).isNotBlank())
            assertTrue("$name serialThere", s.rcv_serialAlreadyThere("09:30").contains("09:30"))
            assertTrue("$name newUnit", s.rcv_newUnitAppeared("09:31").contains("09:31"))
        }
    }
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.AppStringsParityTest"`
Expected: 编译失败（`rcv_*` 不存在）。

- [ ] **Step 3: 接口加字段**

`AppStrings.kt` 末尾 `}` 之前加：

```kotlin
    // ── Receiving Entry ───────────────────────────────────────────────────────
    val home_receivingEntry: String
    val rcv_title: String
    val rcv_stepLabel: String
    val rcv_stepProduct: String
    val rcv_stepConfirm: String
    val rcv_manualTracking: String
    val rcv_trackingInput: String
    val rcv_start: String
    val rcv_hintProduct: String
    val rcv_hintBox: String
    val rcv_categoryProduct: String
    val rcv_categoryBox: String
    val rcv_gallery: String
    val rcv_deletePhoto: String      // contentDescription
    val rcv_retryUpload: String      // contentDescription
    fun rcv_photoCounter(n: Int, max: Int): String
    fun rcv_photoSummary(total: Int, product: Int, box: Int, max: Int): String
    fun rcv_goConfirm(n: Int): String
    val rcv_discardTitle: String
    val rcv_discardBody: String
    val rcv_discardConfirm: String
    val rcv_statusTracking: String
    val rcv_statusPackage: String
    val rcv_statusReturnOrder: String
    val rcv_statusProduct: String
    val rcv_recognizing: String
    val rcv_notFound: String
    val rcv_queryFailed: String
    val rcv_trackingNotRecognized: String
    val rcv_retakeLabel: String
    fun rcv_packageExisting(date: String, saved: Int): String
    fun rcv_packageCreated(saved: Int): String
    fun rcv_oldPackage(date: String): String
    val rcv_labelPhotoFailed: String
    fun rcv_returnOrderRemaining(number: String, remaining: Int): String
    val rcv_noReturnOrder: String
    val rcv_productAmbiguous: String
    val rcv_customerMissing: String
    val rcv_alertBanner: String
    val rcv_photos: String
    val rcv_retake: String
    val rcv_recognized: String
    val rcv_fieldTracking: String
    val rcv_fieldPackage: String
    val rcv_fieldCustomer: String
    val rcv_fieldProduct: String
    val rcv_fieldSerial: String
    val rcv_fieldUpc: String
    val rcv_fieldReturnOrder: String
    val rcv_change: String
    fun rcv_packageNth(created: Boolean, nth: Int): String
    fun rcv_returnOrderLine(number: String, line: Int): String
    val rcv_needPick: String
    val rcv_pickCustomer: String
    val rcv_pickProduct: String
    val rcv_condition: String
    val rcv_accessories: String
    val rcv_accessoryPresent: String
    val rcv_accessoryMissing: String
    val rcv_saveNextPackage: String
    val rcv_saveNextUnit: String
    val rcv_waitingUploads: String
    val rcv_checkingAlerts: String
    val rcv_saving: String
    val rcv_blockNoPackage: String
    val rcv_blockCustomerProduct: String
    val rcv_blockMissingCode: String
    val rcv_blockCodesCleared: String
    val rcv_blockAccessories: String
    val rcv_blockPhotoUpload: String
    val rcv_pickTitle: String
    val rcv_tabCustomer: String
    val rcv_tabProduct: String
    val rcv_searchCustomer: String
    val rcv_searchProduct: String
    val rcv_customerLocked: String
    val rcv_customerChecking: String
    val rcv_customerWillChange: String
    val rcv_productNote: String
    val rcv_selectCustomerFirst: String
    val rcv_ok: String
    val rcv_saved: String
    val rcv_savedReturnOrderMissing: String
    fun rcv_customerConflict(name: String): String
    val rcv_customerChangeBlocked: String
    val rcv_errNoCustomer: String
    val rcv_errProductNotFound: String
    val rcv_errProductAmbiguous: String
    val rcv_errNoCode: String
    val rcv_errAccessories: String
    val rcv_errPackageGone: String
    val rcv_errServer: String
    val rcv_notSavedRetry: String
    fun rcv_duplicateSerial(sn: String): String
    val rcv_alertTitle: String
    val rcv_alertAck: String
    fun rcv_alertOther(serial: String?, rma: String?): String
    val rcv_uncertainTitle: String
    fun rcv_serialAlreadyThere(time: String): String
    val rcv_yesNext: String
    val rcv_no: String
    val rcv_recentUnits: String
    val rcv_noUnits: String
    val rcv_savedNext: String
    val rcv_resave: String
    val rcv_refresh: String
    val rcv_saveWithoutReturnOrder: String
    fun rcv_newUnitAppeared(time: String): String
    val rcv_unitsQueryFailed: String
    val rcv_probablySaved: String
```

- [ ] **Step 4: 中文**

`ChineseStrings.kt` 末尾 `}` 之前加：

```kotlin
    override val home_receivingEntry = "收货录入"
    override val rcv_title = "收货录入"
    override val rcv_stepLabel = "① 面单"
    override val rcv_stepProduct = "② 产品"
    override val rcv_stepConfirm = "③ 确认"
    override val rcv_manualTracking = "没有面单 / 拍不清？手动输入 Tracking"
    override val rcv_trackingInput = "Tracking"
    override val rcv_start = "开始收货"
    override val rcv_hintProduct = "对准产品标签（UPC / SN）"
    override val rcv_hintBox = "拍外箱（可不拍）"
    override val rcv_categoryProduct = "产品"
    override val rcv_categoryBox = "外箱"
    override val rcv_gallery = "相册"
    override val rcv_deletePhoto = "删除照片"
    override val rcv_retryUpload = "重新上传"
    override fun rcv_photoCounter(n: Int, max: Int) = "$n / $max 张"
    override fun rcv_photoSummary(total: Int, product: Int, box: Int, max: Int) = "已拍 $total 张 · 产品 $product · 外箱 $box · 最多 $max 张"
    override fun rcv_goConfirm(n: Int) = "拍好了，去确认（$n 张）"
    override val rcv_discardTitle = "放弃这一件？"
    override val rcv_discardBody = "已拍的照片会丢掉，回到拍面单。"
    override val rcv_discardConfirm = "放弃"
    override val rcv_statusTracking = "Tracking"
    override val rcv_statusPackage = "包裹"
    override val rcv_statusReturnOrder = "退货单"
    override val rcv_statusProduct = "产品"
    override val rcv_recognizing = "识别中…"
    override val rcv_notFound = "未找到"
    override val rcv_queryFailed = "查询失败"
    override val rcv_trackingNotRecognized = "没识别到 Tracking，请重拍或手动输入"
    override val rcv_retakeLabel = "重拍面单"
    override fun rcv_packageExisting(date: String, saved: Int) = "码头已收（$date）· 本次已收 $saved 件"
    override fun rcv_packageCreated(saved: Int) = "新建 · 本次已收 $saved 件"
    override fun rcv_oldPackage(date: String) = "这个运单 $date 已有包裹，不是同一票货请到网页端处理"
    override val rcv_labelPhotoFailed = "面单照片没挂上"
    override fun rcv_returnOrderRemaining(number: String, remaining: Int) = "$number · 还差 $remaining 件"
    override val rcv_noReturnOrder = "没有退货单，只收货"
    override val rcv_productAmbiguous = "对上多个产品，请在确认页选"
    override val rcv_customerMissing = "没识别到客户，请在确认页选"
    override val rcv_alertBanner = "收货提醒"
    override val rcv_photos = "照片"
    override val rcv_retake = "补拍"
    override val rcv_recognized = "已识别"
    override val rcv_fieldTracking = "Tracking"
    override val rcv_fieldPackage = "包裹"
    override val rcv_fieldCustomer = "客户"
    override val rcv_fieldProduct = "产品"
    override val rcv_fieldSerial = "SN"
    override val rcv_fieldUpc = "UPC / EAN"
    override val rcv_fieldReturnOrder = "退货单"
    override val rcv_change = "改"
    override fun rcv_packageNth(created: Boolean, nth: Int) = if (created) "新建，第 $nth 件" else "码头已收，第 $nth 件"
    override fun rcv_returnOrderLine(number: String, line: Int) = "$number · 第 $line 行"
    override val rcv_needPick = "没识别到，请选"
    override val rcv_pickCustomer = "选客户"
    override val rcv_pickProduct = "选产品"
    override val rcv_condition = "状况"
    override val rcv_accessories = "配件"
    override val rcv_accessoryPresent = "有"
    override val rcv_accessoryMissing = "缺"
    override val rcv_saveNextPackage = "保存，换包裹"
    override val rcv_saveNextUnit = "保存，下一件"
    override val rcv_waitingUploads = "等照片上传…"
    override val rcv_checkingAlerts = "检查收货提醒…"
    override val rcv_saving = "保存中…"
    override val rcv_blockNoPackage = "还没有包裹，请回拍产品页点重试"
    override val rcv_blockCustomerProduct = "选好客户和产品才能保存"
    override val rcv_blockMissingCode = "没识别到 SN 或 UPC，请补拍产品标签"
    override val rcv_blockCodesCleared = "条码对不上所选产品，又没有 SN，请补拍产品标签，或到网页端处理"
    override val rcv_blockAccessories = "请逐项确认配件"
    override val rcv_blockPhotoUpload = "有照片没传上，请点缩略图重试"
    override val rcv_pickTitle = "补选客户 / 产品"
    override val rcv_tabCustomer = "① 客户"
    override val rcv_tabProduct = "② 产品"
    override val rcv_searchCustomer = "搜客户代码或名称"
    override val rcv_searchProduct = "搜 SKU 或产品名"
    override val rcv_customerLocked = "这个包裹已经收过货，改客户请到网页端"
    override val rcv_customerChecking = "正在检查这个包裹上有没有单件…"
    override val rcv_customerWillChange = "会改掉这个包裹的客户"
    override val rcv_productNote = "列表只有这个客户在产品资料里启用的产品。找不到要先去网页端「产品资料」新增。"
    override val rcv_selectCustomerFirst = "请先选客户"
    override val rcv_ok = "确定"
    override val rcv_saved = "已保存"
    override val rcv_savedReturnOrderMissing = "已收货，退货单没挂上，请到网页端补匹配"
    override fun rcv_customerConflict(name: String) = "包裹客户已是 $name，请核对产品后再保存"
    override val rcv_customerChangeBlocked = "这个包裹刚有人收了货，改客户请到网页端"
    override val rcv_errNoCustomer = "包裹没有客户，请先选客户"
    override val rcv_errProductNotFound = "这个客户的产品资料里没有这个产品，请从列表选；列表里也没有就先去网页端新增"
    override val rcv_errProductAmbiguous = "对上多个产品，请选一个"
    override val rcv_errNoCode = "没识别到 UPC / SKU，请从列表选产品"
    override val rcv_errAccessories = "请确认每一项配件"
    override val rcv_errPackageGone = "这个包裹已作废，已换到新包裹，请重新保存"
    override val rcv_errServer = "保存失败（服务器错误），请重试；一直失败请到网页端录入"
    override val rcv_notSavedRetry = "上次没存上，请重新保存"
    override fun rcv_duplicateSerial(sn: String) = "SN $sn 已在本包裹录入，请到网页端编辑该单元"
    override val rcv_alertTitle = "收货提醒"
    override val rcv_alertAck = "知道了"
    override fun rcv_alertOther(serial: String?, rma: String?): String {
        val target = listOfNotNull(serial?.let { "SN $it" }, rma?.let { "RMA $it" }).joinToString(" / ")
        return if (target.isEmpty()) "这条提醒本次保存不会关闭" else "这条提醒针对 $target，本次保存不会关闭它"
    }
    override val rcv_uncertainTitle = "网络超时，不确定这件是否已保存"
    override fun rcv_serialAlreadyThere(time: String) = "这个 SN 已经在本包裹里（$time 录入），是刚才超时那次存上的吗？"
    override val rcv_yesNext = "是，下一件"
    override val rcv_no = "不是"
    override val rcv_recentUnits = "本包裹最新 3 条"
    override val rcv_noUnits = "本包裹还没有单件"
    override val rcv_savedNext = "已保存，下一件"
    override val rcv_resave = "重新保存"
    override val rcv_refresh = "刷新"
    override val rcv_saveWithoutReturnOrder = "不挂退货单保存"
    override fun rcv_newUnitAppeared(time: String) = "刚出现一条 $time 的单件，可能就是上次那件"
    override val rcv_unitsQueryFailed = "查不到单件列表，请重试"
    override val rcv_probablySaved = "退货单那一行已经被匹配，上次很可能已经存上了"
```

- [ ] **Step 5: 英文**

`EnglishStrings.kt` 末尾 `}` 之前加：

```kotlin
    override val home_receivingEntry = "Receiving"
    override val rcv_title = "Receiving"
    override val rcv_stepLabel = "① Label"
    override val rcv_stepProduct = "② Product"
    override val rcv_stepConfirm = "③ Confirm"
    override val rcv_manualTracking = "No label / unreadable? Enter tracking manually"
    override val rcv_trackingInput = "Tracking"
    override val rcv_start = "Start receiving"
    override val rcv_hintProduct = "Aim at the product label (UPC / SN)"
    override val rcv_hintBox = "Shoot the outer box (optional)"
    override val rcv_categoryProduct = "Product"
    override val rcv_categoryBox = "Box"
    override val rcv_gallery = "Gallery"
    override val rcv_deletePhoto = "Delete photo"
    override val rcv_retryUpload = "Retry upload"
    override fun rcv_photoCounter(n: Int, max: Int) = "$n / $max"
    override fun rcv_photoSummary(total: Int, product: Int, box: Int, max: Int) = "$total photos · product $product · box $box · max $max"
    override fun rcv_goConfirm(n: Int) = "Done, review ($n photos)"
    override val rcv_discardTitle = "Discard this unit?"
    override val rcv_discardBody = "Photos taken will be discarded and you go back to the label."
    override val rcv_discardConfirm = "Discard"
    override val rcv_statusTracking = "Tracking"
    override val rcv_statusPackage = "Package"
    override val rcv_statusReturnOrder = "Return order"
    override val rcv_statusProduct = "Product"
    override val rcv_recognizing = "Recognizing…"
    override val rcv_notFound = "Not found"
    override val rcv_queryFailed = "Lookup failed"
    override val rcv_trackingNotRecognized = "Tracking not recognized, retake or enter it manually"
    override val rcv_retakeLabel = "Retake label"
    override fun rcv_packageExisting(date: String, saved: Int) = "Dock received ($date) · $saved this session"
    override fun rcv_packageCreated(saved: Int) = "New · $saved this session"
    override fun rcv_oldPackage(date: String) = "This tracking already has a package from $date. If it is a different shipment, handle it on the web."
    override val rcv_labelPhotoFailed = "Label photo not attached"
    override fun rcv_returnOrderRemaining(number: String, remaining: Int) = "$number · $remaining to go"
    override val rcv_noReturnOrder = "No return order, receive only"
    override val rcv_productAmbiguous = "Several products match, pick one on review"
    override val rcv_customerMissing = "Customer not recognized, pick it on review"
    override val rcv_alertBanner = "Receiving alert"
    override val rcv_photos = "Photos"
    override val rcv_retake = "Add photos"
    override val rcv_recognized = "Recognized"
    override val rcv_fieldTracking = "Tracking"
    override val rcv_fieldPackage = "Package"
    override val rcv_fieldCustomer = "Customer"
    override val rcv_fieldProduct = "Product"
    override val rcv_fieldSerial = "SN"
    override val rcv_fieldUpc = "UPC / EAN"
    override val rcv_fieldReturnOrder = "Return order"
    override val rcv_change = "Change"
    override fun rcv_packageNth(created: Boolean, nth: Int) = if (created) "New, unit #$nth" else "Dock received, unit #$nth"
    override fun rcv_returnOrderLine(number: String, line: Int) = "$number · line $line"
    override val rcv_needPick = "Not recognized, please pick"
    override val rcv_pickCustomer = "Pick customer"
    override val rcv_pickProduct = "Pick product"
    override val rcv_condition = "Condition"
    override val rcv_accessories = "Accessories"
    override val rcv_accessoryPresent = "Yes"
    override val rcv_accessoryMissing = "Missing"
    override val rcv_saveNextPackage = "Save, next package"
    override val rcv_saveNextUnit = "Save, next unit"
    override val rcv_waitingUploads = "Waiting for uploads…"
    override val rcv_checkingAlerts = "Checking alerts…"
    override val rcv_saving = "Saving…"
    override val rcv_blockNoPackage = "No package yet, go back and tap retry"
    override val rcv_blockCustomerProduct = "Pick customer and product to save"
    override val rcv_blockMissingCode = "No SN or UPC recognized, add a photo of the product label"
    override val rcv_blockCodesCleared = "Barcode does not match the picked product and there is no SN. Add a label photo or handle it on the web."
    override val rcv_blockAccessories = "Confirm every accessory"
    override val rcv_blockPhotoUpload = "Some photos failed to upload, tap a thumbnail to retry"
    override val rcv_pickTitle = "Pick customer / product"
    override val rcv_tabCustomer = "① Customer"
    override val rcv_tabProduct = "② Product"
    override val rcv_searchCustomer = "Search customer code or name"
    override val rcv_searchProduct = "Search SKU or product name"
    override val rcv_customerLocked = "This package already has units. Change the customer on the web."
    override val rcv_customerChecking = "Checking units on this package…"
    override val rcv_customerWillChange = "This changes the package's customer"
    override val rcv_productNote = "Only products enabled for this customer are listed. If it is missing, add it in Product Master on the web first."
    override val rcv_selectCustomerFirst = "Pick a customer first"
    override val rcv_ok = "OK"
    override val rcv_saved = "Saved"
    override val rcv_savedReturnOrderMissing = "Received, but the return order was not attached. Match it on the web."
    override fun rcv_customerConflict(name: String) = "Package customer is already $name. Check the product and save again."
    override val rcv_customerChangeBlocked = "Someone just received a unit on this package. Change the customer on the web."
    override val rcv_errNoCustomer = "Package has no customer, pick one first"
    override val rcv_errProductNotFound = "This customer's product master has no such product. Pick from the list, or add it on the web first."
    override val rcv_errProductAmbiguous = "Several products match, pick one"
    override val rcv_errNoCode = "No UPC / SKU recognized, pick the product from the list"
    override val rcv_errAccessories = "Confirm every accessory"
    override val rcv_errPackageGone = "This package was voided. Switched to a new package, save again."
    override val rcv_errServer = "Save failed (server error). Retry; if it keeps failing, enter it on the web."
    override val rcv_notSavedRetry = "Last save did not go through, save again"
    override fun rcv_duplicateSerial(sn: String) = "SN $sn is already in this package. Edit that unit on the web."
    override val rcv_alertTitle = "Receiving alert"
    override val rcv_alertAck = "Got it"
    override fun rcv_alertOther(serial: String?, rma: String?): String {
        val target = listOfNotNull(serial?.let { "SN $it" }, rma?.let { "RMA $it" }).joinToString(" / ")
        return if (target.isEmpty()) "This save will not close this alert" else "This alert is for $target; this save will not close it"
    }
    override val rcv_uncertainTitle = "Network timeout, not sure whether this unit was saved"
    override fun rcv_serialAlreadyThere(time: String) = "This SN is already in the package (entered $time). Was it saved by the request that timed out?"
    override val rcv_yesNext = "Yes, next unit"
    override val rcv_no = "No"
    override val rcv_recentUnits = "Latest 3 units of this package"
    override val rcv_noUnits = "No units on this package yet"
    override val rcv_savedNext = "Saved, next unit"
    override val rcv_resave = "Save again"
    override val rcv_refresh = "Refresh"
    override val rcv_saveWithoutReturnOrder = "Save without return order"
    override fun rcv_newUnitAppeared(time: String) = "A unit from $time just appeared, it may be the last one"
    override val rcv_unitsQueryFailed = "Could not load units, retry"
    override val rcv_probablySaved = "That return order line is already matched; the last save most likely went through"
```

- [ ] **Step 6: 西班牙文**

`SpanishStrings.kt` 末尾 `}` 之前加：

```kotlin
    override val home_receivingEntry = "Recepción"
    override val rcv_title = "Recepción"
    override val rcv_stepLabel = "① Etiqueta"
    override val rcv_stepProduct = "② Producto"
    override val rcv_stepConfirm = "③ Confirmar"
    override val rcv_manualTracking = "¿Sin etiqueta o ilegible? Ingresar tracking a mano"
    override val rcv_trackingInput = "Tracking"
    override val rcv_start = "Empezar recepción"
    override val rcv_hintProduct = "Apunte a la etiqueta del producto (UPC / SN)"
    override val rcv_hintBox = "Foto de la caja (opcional)"
    override val rcv_categoryProduct = "Producto"
    override val rcv_categoryBox = "Caja"
    override val rcv_gallery = "Galería"
    override val rcv_deletePhoto = "Borrar foto"
    override val rcv_retryUpload = "Reintentar subida"
    override fun rcv_photoCounter(n: Int, max: Int) = "$n / $max"
    override fun rcv_photoSummary(total: Int, product: Int, box: Int, max: Int) = "$total fotos · producto $product · caja $box · máx. $max"
    override fun rcv_goConfirm(n: Int) = "Listo, revisar ($n fotos)"
    override val rcv_discardTitle = "¿Descartar esta unidad?"
    override val rcv_discardBody = "Las fotos tomadas se descartan y vuelve a la etiqueta."
    override val rcv_discardConfirm = "Descartar"
    override val rcv_statusTracking = "Tracking"
    override val rcv_statusPackage = "Paquete"
    override val rcv_statusReturnOrder = "Orden de devolución"
    override val rcv_statusProduct = "Producto"
    override val rcv_recognizing = "Reconociendo…"
    override val rcv_notFound = "No encontrado"
    override val rcv_queryFailed = "Falló la consulta"
    override val rcv_trackingNotRecognized = "No se reconoció el tracking; repita la foto o ingréselo a mano"
    override val rcv_retakeLabel = "Repetir etiqueta"
    override fun rcv_packageExisting(date: String, saved: Int) = "Recibido en muelle ($date) · $saved en esta sesión"
    override fun rcv_packageCreated(saved: Int) = "Nuevo · $saved en esta sesión"
    override fun rcv_oldPackage(date: String) = "Este tracking ya tiene un paquete del $date. Si es otro envío, resuélvalo en la web."
    override val rcv_labelPhotoFailed = "No se adjuntó la foto de la etiqueta"
    override fun rcv_returnOrderRemaining(number: String, remaining: Int) = "$number · faltan $remaining"
    override val rcv_noReturnOrder = "Sin orden de devolución, solo recibir"
    override val rcv_productAmbiguous = "Coinciden varios productos, elija en la revisión"
    override val rcv_customerMissing = "Cliente no reconocido, elíjalo en la revisión"
    override val rcv_alertBanner = "Alerta de recepción"
    override val rcv_photos = "Fotos"
    override val rcv_retake = "Más fotos"
    override val rcv_recognized = "Reconocido"
    override val rcv_fieldTracking = "Tracking"
    override val rcv_fieldPackage = "Paquete"
    override val rcv_fieldCustomer = "Cliente"
    override val rcv_fieldProduct = "Producto"
    override val rcv_fieldSerial = "SN"
    override val rcv_fieldUpc = "UPC / EAN"
    override val rcv_fieldReturnOrder = "Orden de devolución"
    override val rcv_change = "Cambiar"
    override fun rcv_packageNth(created: Boolean, nth: Int) = if (created) "Nuevo, unidad #$nth" else "Recibido en muelle, unidad #$nth"
    override fun rcv_returnOrderLine(number: String, line: Int) = "$number · línea $line"
    override val rcv_needPick = "No reconocido, elija"
    override val rcv_pickCustomer = "Elegir cliente"
    override val rcv_pickProduct = "Elegir producto"
    override val rcv_condition = "Estado"
    override val rcv_accessories = "Accesorios"
    override val rcv_accessoryPresent = "Sí"
    override val rcv_accessoryMissing = "Falta"
    override val rcv_saveNextPackage = "Guardar, otro paquete"
    override val rcv_saveNextUnit = "Guardar, siguiente"
    override val rcv_waitingUploads = "Esperando subidas…"
    override val rcv_checkingAlerts = "Revisando alertas…"
    override val rcv_saving = "Guardando…"
    override val rcv_blockNoPackage = "Aún no hay paquete; vuelva y pulse reintentar"
    override val rcv_blockCustomerProduct = "Elija cliente y producto para guardar"
    override val rcv_blockMissingCode = "No se reconoció SN ni UPC; tome foto de la etiqueta del producto"
    override val rcv_blockCodesCleared = "El código no coincide con el producto elegido y no hay SN. Tome foto de la etiqueta o resuélvalo en la web."
    override val rcv_blockAccessories = "Confirme cada accesorio"
    override val rcv_blockPhotoUpload = "Algunas fotos no se subieron; toque la miniatura para reintentar"
    override val rcv_pickTitle = "Elegir cliente / producto"
    override val rcv_tabCustomer = "① Cliente"
    override val rcv_tabProduct = "② Producto"
    override val rcv_searchCustomer = "Buscar código o nombre de cliente"
    override val rcv_searchProduct = "Buscar SKU o nombre de producto"
    override val rcv_customerLocked = "Este paquete ya tiene unidades. Cambie el cliente en la web."
    override val rcv_customerChecking = "Revisando unidades de este paquete…"
    override val rcv_customerWillChange = "Esto cambia el cliente del paquete"
    override val rcv_productNote = "Solo se listan productos activos de este cliente. Si falta, agréguelo primero en Productos en la web."
    override val rcv_selectCustomerFirst = "Elija primero un cliente"
    override val rcv_ok = "Aceptar"
    override val rcv_saved = "Guardado"
    override val rcv_savedReturnOrderMissing = "Recibido, pero no se adjuntó la orden de devolución. Asóciela en la web."
    override fun rcv_customerConflict(name: String) = "El cliente del paquete ya es $name. Revise el producto y guarde de nuevo."
    override val rcv_customerChangeBlocked = "Alguien acaba de recibir una unidad en este paquete. Cambie el cliente en la web."
    override val rcv_errNoCustomer = "El paquete no tiene cliente; elija uno primero"
    override val rcv_errProductNotFound = "Este producto no está en los productos del cliente. Elija de la lista o agréguelo primero en la web."
    override val rcv_errProductAmbiguous = "Coinciden varios productos; elija uno"
    override val rcv_errNoCode = "No se reconoció UPC / SKU; elija el producto de la lista"
    override val rcv_errAccessories = "Confirme cada accesorio"
    override val rcv_errPackageGone = "Este paquete fue anulado. Se cambió a un paquete nuevo; guarde de nuevo."
    override val rcv_errServer = "Error al guardar (servidor). Reintente; si sigue fallando, regístrelo en la web."
    override val rcv_notSavedRetry = "El último guardado no se realizó; guarde de nuevo"
    override fun rcv_duplicateSerial(sn: String) = "El SN $sn ya está en este paquete. Edite esa unidad en la web."
    override val rcv_alertTitle = "Alerta de recepción"
    override val rcv_alertAck = "Entendido"
    override fun rcv_alertOther(serial: String?, rma: String?): String {
        val target = listOfNotNull(serial?.let { "SN $it" }, rma?.let { "RMA $it" }).joinToString(" / ")
        return if (target.isEmpty()) "Este guardado no cerrará esta alerta" else "Esta alerta es para $target; este guardado no la cerrará"
    }
    override val rcv_uncertainTitle = "Tiempo de espera agotado; no se sabe si la unidad se guardó"
    override fun rcv_serialAlreadyThere(time: String) = "Este SN ya está en el paquete (registrado a las $time). ¿Lo guardó la solicitud que se agotó?"
    override val rcv_yesNext = "Sí, siguiente"
    override val rcv_no = "No"
    override val rcv_recentUnits = "Últimas 3 unidades del paquete"
    override val rcv_noUnits = "Este paquete aún no tiene unidades"
    override val rcv_savedNext = "Guardado, siguiente"
    override val rcv_resave = "Guardar de nuevo"
    override val rcv_refresh = "Actualizar"
    override val rcv_saveWithoutReturnOrder = "Guardar sin orden de devolución"
    override fun rcv_newUnitAppeared(time: String) = "Acaba de aparecer una unidad de las $time; puede ser la anterior"
    override val rcv_unitsQueryFailed = "No se pudieron cargar las unidades; reintente"
    override val rcv_probablySaved = "Esa línea de la orden ya está asociada; lo más probable es que el último guardado se realizó"
```

- [ ] **Step 7: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.AppStringsParityTest"`
Expected: PASS。

- [ ] **Step 8: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/i18n app/src/test/java/com/pda/app/AppStringsParityTest.kt
git commit -m "feat(receiving-entry): UI strings in Chinese, English and Spanish" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: 界面状态、事件、派生属性

一次把整个流程要用的状态定下来，后面的 ViewModel 任务只往里填值。派生属性（条码合并、保存拦截项、自动匹配的退货单行、组装 `UnitDraft`）是纯函数，在这里单测。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryUiState.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryUiStateTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.PhotoCategory
import com.pda.app.ui.receivingentry.ProductState
import com.pda.app.ui.receivingentry.ReceivingEntryUiState
import com.pda.app.ui.receivingentry.ReturnOrderState
import com.pda.app.ui.receivingentry.UnitPhoto
import com.pda.app.ui.receivingentry.UploadState
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import com.pda.app.ui.receivingentry.toDraft
import com.pda.app.ui.receivingentry.withCustomer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReceivingEntryUiStateTest {
    private val pkg = PackageRow(3, "1Z", "UPS", null, null, null, "O", null)
    private val a1 = ProductCandidate(11, "A1", "E1500")

    private fun photo(id: Long, upc: String? = null, sn: String? = null, upload: UploadState = UploadState.Uploaded("/u$id.jpg"), category: PhotoCategory = PhotoCategory.Product) =
        UnitPhoto(
            id = id, file = File("p$id.jpg"), category = category, upload = upload,
            recognition = if (category == PhotoCategory.Product) PhotoRecognition(
                listOfNotNull(upc?.let { ScannedBarcode(it, BarcodeKind.UPC_A) }, sn?.let { ScannedBarcode(it, BarcodeKind.CODE_128) })
            ) else null,
            recognizing = false
        )

    private fun ready(customer: CustomerRef? = CustomerRef(7, "Pecron")) = ReceivingEntryUiState(
        pkg = PackageState.Ready(pkg, created = false, isOld = false, labelPhoto = LabelPhotoStatus.NoPhoto),
        customer = customer?.let { ChosenCustomer(it, CustomerSource.Label) }
    )

    @Test
    fun `codes come from product photos, box photos only count`() {
        val s = ready().copy(photos = listOf(photo(1, upc = "012345678905"), photo(2, sn = "SN123456"), photo(3, category = PhotoCategory.Box)))
        assertEquals("012345678905", s.upc)
        assertEquals("SN123456", s.serial)
        assertEquals(2, s.productPhotos)
        assertEquals(1, s.boxPhotos)
    }

    @Test
    fun `codes cleared by manual pick hide upc and ean`() {
        val s = ready().copy(photos = listOf(photo(1, upc = "012345678905")), product = ProductState(selected = a1, pickedManually = true, codesCleared = true))
        assertNull(s.upc)
        assertEquals(listOf(SaveBlocker.CodesClearedNoSerial), s.blockers)
    }

    @Test
    fun `blockers list everything missing`() {
        val s = ReceivingEntryUiState(photos = listOf(photo(1, upload = UploadState.Failed)))
        assertEquals(
            listOf(SaveBlocker.NoPackage, SaveBlocker.MissingCustomer, SaveBlocker.MissingProduct, SaveBlocker.MissingCode, SaveBlocker.PhotoUploadFailed),
            s.blockers
        )
    }

    @Test
    fun `accessories required until every one is answered`() {
        val req = AccessoryRequirement(true, listOf(Accessory("g1", "Cable"), Accessory("g2", "Manual")))
        val base = ready().copy(photos = listOf(photo(1, upc = "012345678905")), product = ProductState(selected = a1, accessories = req))
        assertEquals(listOf(SaveBlocker.AccessoriesIncomplete), base.copy(accessoryAnswers = mapOf("g1" to true)).blockers)
        assertTrue(base.copy(accessoryAnswers = mapOf("g1" to true, "g2" to false)).blockers.isEmpty())
    }

    @Test
    fun `return order line follows the selected product sku`() {
        val ro = ReturnOrderCandidate("r", "RO-1", 7, "Pecron", listOf(ReturnOrderLine("d1", "A1", null, "Unmatched", null)))
        val s = ready().copy(returnOrders = ReturnOrderState(candidates = listOf(ro)), photos = listOf(photo(1, upc = "012345678905")))
        assertNull(s.returnOrderLine)
        assertEquals("d1", s.copy(product = ProductState(selected = a1)).returnOrderLine?.detailId)
        assertEquals(1, s.unmatchedLines)
    }

    @Test
    fun `toDraft carries uploaded urls, product sku and the auto line`() {
        val ro = ReturnOrderCandidate("r", "RO-1", 7, "Pecron", listOf(ReturnOrderLine("d1", "A1", null, "Unmatched", null)))
        val s = ready().copy(
            photos = listOf(photo(1, upc = "012345678905"), photo(2, category = PhotoCategory.Box)),
            product = ProductState(selected = a1),
            returnOrders = ReturnOrderState(candidates = listOf(ro)),
            condition = "Good",
            customerChangedByOperator = true
        )
        val d = s.toDraft()!!
        assertEquals(3, d.receivingItemId)
        assertEquals("1Z", d.tracking)
        assertEquals(listOf("/u1.jpg", "/u2.jpg"), d.photoUrls)
        assertEquals(11L, d.productId)
        assertEquals("A1", d.productSku)
        assertEquals("012345678905", d.upc)
        assertEquals("Good", d.condition)
        assertEquals("d1", d.returnOrderDetailId)
        assertTrue(d.customerChangedByOperator)
        assertNull(ReceivingEntryUiState().toDraft())
    }

    @Test
    fun `withCustomer updates the package row only when ready`() {
        val s = ready().pkg.withCustomer(CustomerRef(8, "Segway")) as PackageState.Ready
        assertEquals(8L, s.pkg.customerId)
        assertEquals(PackageState.Looking, PackageState.Looking.withCustomer(CustomerRef(8, "Segway")))
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryUiStateTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.pda.app.ui.receivingentry

import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.UnitRow
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.DraftCheck
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.RecentUnits
import com.pda.app.ui.receivingentry.logic.ResolvedCodes
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.UnitDraft
import com.pda.app.ui.receivingentry.logic.accessoryChecks
import com.pda.app.ui.receivingentry.logic.findAutoMatchLine
import com.pda.app.ui.receivingentry.logic.resolveProductCodes
import com.pda.app.ui.receivingentry.logic.saveBlockers
import com.pda.app.ui.receivingentry.logic.unmatchedLineCount
import java.io.File
import java.time.LocalDateTime

/** 只在 PDA 本地用来计数和显示，后端只存 URL 列表（设计 §6.5 末尾）。 */
enum class PhotoCategory { Product, Box }

sealed interface UploadState {
    data object Uploading : UploadState
    data class Uploaded(val url: String) : UploadState
    data object Failed : UploadState
}

/** 这一件的一张照片。识别结果跟着照片走：删掉照片，它的识别结果也一起没了。 */
data class UnitPhoto(
    val id: Long,
    val file: File,
    val category: PhotoCategory,
    val upload: UploadState = UploadState.Uploading,
    /** 产品类照片的识别结果；识别完成前为 null。外箱类不做产品识别，永远 null（设计 §6.2 第 4 点）。 */
    val recognition: PhotoRecognition? = null,
    val recognizing: Boolean = category == PhotoCategory.Product
)

data class LabelState(
    val recognizing: Boolean = false,
    val tracking: String? = null,
    val carrier: String = "",
    /** 面单 AI 识别到、并且对上了客户列表的客户（非空 id）。 */
    val customer: CustomerRef? = null,
    val source: String = "AI",
    /** 条码和 AI 都没给出 Tracking。 */
    val failed: Boolean = false
)

sealed interface PackageState {
    data object Idle : PackageState
    data object Looking : PackageState
    data class Ready(val pkg: PackageRow, val created: Boolean, val isOld: Boolean, val labelPhoto: LabelPhotoStatus) : PackageState
    /** 查询失败或超时：不自动新建，② 显示「重试」（设计 §6.1）。 */
    data class LookupFailed(val message: String) : PackageState
    data class CreateFailed(val message: String) : PackageState
}

fun PackageState.withCustomer(c: CustomerRef): PackageState =
    if (this is PackageState.Ready) copy(pkg = pkg.copy(customerId = c.id, customerName = c.name)) else this

data class ReturnOrderState(
    val loading: Boolean = false,
    val failed: Boolean = false,
    val candidates: List<ReturnOrderCandidate> = emptyList()
)

data class ProductState(
    val matching: Boolean = false,
    val matchFailed: Boolean = false,
    /** 最近一次 product-match 的候选；手选时用来判断条码保留还是清掉（设计 §6.2）。 */
    val matches: List<ProductCandidate> = emptyList(),
    val selected: ProductCandidate? = null,
    val pickedManually: Boolean = false,
    /** 手选的产品不在条码候选里，UPC / EAN 被清掉。 */
    val codesCleared: Boolean = false,
    val accessories: AccessoryRequirement? = null,
    val accessoriesLoading: Boolean = false
)

/** ③a 客户标签能不能改（设计 §4 ③a「判断方法」）。 */
enum class CustomerLock { Unknown, Checking, Allowed, Locked }

data class PickState(
    val customerLock: CustomerLock = CustomerLock.Unknown,
    val products: List<ProductCandidate> = emptyList(),
    val productsLoading: Boolean = false,
    val productsFailed: Boolean = false
)

enum class SavePhase { Idle, WaitingUploads, Checking, Saving, Verifying }

enum class NextAction { NextUnit, NextPackage }

enum class PickTab { Customer, Product }

/** 核对窗口（没有 SN）里列表上方的提示。 */
sealed interface UncertainHint {
    data object None : UncertainHint
    data class NewUnitAppeared(val time: LocalDateTime?) : UncertainHint
    data object QueryFailed : UncertainHint
    /** 「退货单那一行已经被匹配，上次很可能已经存上了」：按钮「已保存，下一件」（默认）和「不挂退货单保存」。 */
    data object ProbablySaved : UncertainHint
    /** 其他退货单 409：显示后端原文，两个按钮都不设默认。 */
    data class Neutral(val message: String) : UncertainHint
}

sealed interface EntryDialog {
    data class Alerts(val prompts: List<AlertPrompt>) : EntryDialog
    data class SerialFound(val unit: UnitRow) : EntryDialog
    data object SerialQueryFailed : EntryDialog
    /** units 为 null 表示单件列表没查到。 */
    data class NoSerial(val units: RecentUnits?, val hint: UncertainHint) : EntryDialog
}

/** 一次性提示（Snackbar）。文字在界面层按语言取，见 ReceivingEntryComponents.kt 的 text()。 */
sealed interface EntryMessage {
    data object Saved : EntryMessage
    data object SavedReturnOrderMissing : EntryMessage
    data class CustomerConflict(val name: String) : EntryMessage
    data object CustomerChangeBlocked : EntryMessage
    data object ErrNoCustomer : EntryMessage
    data object ErrProductNotFound : EntryMessage
    data object ErrProductAmbiguous : EntryMessage
    data object ErrNoCode : EntryMessage
    data object ErrAccessories : EntryMessage
    data object PackageGoneSwitched : EntryMessage
    data object ErrServer : EntryMessage
    data object NotSavedRetry : EntryMessage
    data class DuplicateSerial(val serial: String) : EntryMessage
    /** 后端原文（后端本身是中文的提示，或者没法归类的 400 / 409）。 */
    data class Text(val value: String) : EntryMessage
}

sealed interface EntryEvent {
    /** 保存成功，下一件：回到 ②。 */
    data object GoProduct : EntryEvent
    /** 保存成功，换包裹：回到 ①。 */
    data object GoLabel : EntryEvent
    data class OpenPick(val tab: PickTab) : EntryEvent
    data class Message(val message: EntryMessage) : EntryEvent
}

data class ReceivingEntryUiState(
    val label: LabelState = LabelState(),
    val pkg: PackageState = PackageState.Idle,
    /** 横幅预览：只按 Tracking 查，没有「知道了」、不 acknowledge（设计 §6.7 规则 1）。 */
    val alertPreview: ReceivingAlertInfo? = null,
    val returnOrders: ReturnOrderState = ReturnOrderState(),
    val customer: ChosenCustomer? = null,
    val customerChangedByOperator: Boolean = false,
    /** 本次在这个包裹上保存成功的件数，纯本地计数，换包裹清零（设计 §6.1 第 5 点）。 */
    val savedOnPackage: Int = 0,
    val photos: List<UnitPhoto> = emptyList(),
    val category: PhotoCategory = PhotoCategory.Product,
    val product: ProductState = ProductState(),
    val conditions: List<ConditionOption> = emptyList(),
    /** 选中选项的 name（提交用 name，设计 §6.4）。 */
    val condition: String? = null,
    /** 员工点过状况就不再按 AI 预选覆盖。 */
    val conditionTouched: Boolean = false,
    val accessoryAnswers: Map<String, Boolean> = emptyMap(),
    /** 配件没点完就保存，或后端说配件未确认：配件区标红。 */
    val accessoryError: Boolean = false,
    val savePhase: SavePhase = SavePhase.Idle,
    val dialog: EntryDialog? = null,
    val pick: PickState = PickState()
) {
    val packageRow: PackageRow? get() = (pkg as? PackageState.Ready)?.pkg
    val packageCustomer: CustomerRef? get() = packageRow?.let { p -> p.customerId?.let { CustomerRef(it, p.customerName.orEmpty()) } }
    val codes: ResolvedCodes get() = resolveProductCodes(photos.mapNotNull { it.recognition }, label.tracking)
    val serial: String? get() = codes.serial
    val upc: String? get() = if (product.codesCleared) null else codes.upc
    val ean: String? get() = if (product.codesCleared) null else codes.ean
    val productPhotos: Int get() = photos.count { it.category == PhotoCategory.Product }
    val boxPhotos: Int get() = photos.size - productPhotos
    val recognizingPhotos: Boolean get() = photos.any { it.recognizing }
    val returnOrderLine: ReturnOrderLine? get() = findAutoMatchLine(returnOrders.candidates, serial, product.selected?.sku)
    val unmatchedLines: Int get() = unmatchedLineCount(returnOrders.candidates)
    val blockers: List<SaveBlocker>
        get() = saveBlockers(
            DraftCheck(
                hasPackage = packageRow != null,
                customerId = customer?.customer?.id,
                productId = product.selected?.productId,
                serial = serial,
                upc = upc,
                ean = ean,
                codesClearedByPick = product.codesCleared,
                accessoriesRequired = product.accessories?.confirmRequired == true,
                accessoryIds = product.accessories?.accessories.orEmpty().map { it.id },
                accessoryAnswers = accessoryAnswers,
                photoUploadFailed = photos.any { it.upload is UploadState.Failed }
            )
        )
}

/** 点保存时组装草稿。没有包裹返回 null（保存拦截项里已有 NoPackage）。 */
fun ReceivingEntryUiState.toDraft(): UnitDraft? {
    val row = packageRow ?: return null
    return UnitDraft(
        receivingItemId = row.receivingItemId,
        tracking = row.trackingNumber,
        customer = customer?.customer,
        customerChangedByOperator = customerChangedByOperator,
        serial = serial,
        upc = upc,
        ean = ean,
        productId = product.selected?.productId,
        productSku = product.selected?.sku,
        condition = condition,
        photoUrls = photos.mapNotNull { (it.upload as? UploadState.Uploaded)?.url },
        accessoryChecks = accessoryChecks(product.accessories, accessoryAnswers),
        returnOrderDetailId = returnOrderLine?.detailId
    )
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryUiStateTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryUiState.kt app/src/test/java/com/pda/app/receivingentry/ReceivingEntryUiStateTest.kt
git commit -m "feat(receiving-entry): UI state with derived codes, blockers and draft" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: ViewModel 测试支撑

后面 5 个任务都要用：把第 ① 份计划的两个 fake 仓库补上 ViewModel 会调到的方法，再加一个搭 ViewModel 的 harness。

**Files:**
- Modify: `app/src/test/java/com/pda/app/receivingentry/TestSupport.kt`
- Create: `app/src/test/java/com/pda/app/receivingentry/EntryVmTestSupport.kt`

- [ ] **Step 1: `FakeEntryRepo` 补字段和覆写**

`TestSupport.kt` 顶部补 import：

```kotlin
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ShippingAnalysis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
```

`FakeEntryRepo` 里把原来的 `uploadUnitPhoto` 覆写换成下面这个（结果在收集时才读，并且可以用 `uploadGate` 卡住，测「等上传完成」）：

```kotlin
    /** 不为 null 时，上传会挂起到它 complete。 */
    var uploadGate: CompletableDeferred<Unit>? = null

    override fun uploadUnitPhoto(bytes: ByteArray, filename: String): Flow<NetworkResult<String>> = flow {
        unitUploads++
        emit(NetworkResult.Loading)
        uploadGate?.await()
        emit(unitUploadResult)
    }
```

在 `FakeEntryRepo` 类体末尾（最后一个 `override` 之后、类的 `}` 之前）加：

```kotlin
    var matchResult: NetworkResult<List<ProductCandidate>> = NetworkResult.Success(emptyList())
    /** 每次 product-match 的 [customerId, upc, ean, sku]。 */
    val matchQueries = mutableListOf<List<Any?>>()
    var optionsResult: NetworkResult<List<ProductCandidate>> = NetworkResult.Success(emptyList())
    var optionsCalls = 0
    var accessoriesResult: NetworkResult<AccessoryRequirement> = NetworkResult.Success(AccessoryRequirement(false, emptyList()))
    val accessoryQueries = mutableListOf<Long>()
    var conditionsResult: NetworkResult<List<ConditionOption>> = NetworkResult.Success(emptyList())
    val conditionQueries = mutableListOf<Long>()
    var analyzeResult: NetworkResult<ProductAnalysis> = NetworkResult.Error("no ai")
    var analyzeCalls = 0
    var candidatesResult: NetworkResult<List<ReturnOrderCandidate>> = NetworkResult.Success(emptyList())
    var candidatesCalls = 0

    override fun matchProducts(customerId: Long, upc: String?, ean: String?, sku: String?): Flow<NetworkResult<List<ProductCandidate>>> {
        matchQueries += listOf(customerId, upc, ean, sku); return result(matchResult)
    }
    override fun productOptions(customerId: Long): Flow<NetworkResult<List<ProductCandidate>>> { optionsCalls++; return result(optionsResult) }
    override fun requiredAccessories(productId: Long, sku: String?): Flow<NetworkResult<AccessoryRequirement>> {
        accessoryQueries += productId; return result(accessoriesResult)
    }
    override fun conditionOptions(customerId: Long): Flow<NetworkResult<List<ConditionOption>>> {
        conditionQueries += customerId; return result(conditionsResult)
    }
    override fun analyzeProduct(base64: String): Flow<NetworkResult<ProductAnalysis>> { analyzeCalls++; return result(analyzeResult) }
    override fun matchCandidates(tracking: String, warehouseId: Int): Flow<NetworkResult<List<ReturnOrderCandidate>>> {
        candidatesCalls++; return result(candidatesResult)
    }
```

- [ ] **Step 2: `FakeDockRepo` 补面单 AI 和提醒 acknowledge**

`FakeDockRepo` 类体末尾加：

```kotlin
    var shippingResult: NetworkResult<ShippingAnalysis> = NetworkResult.Error("no ai")
    val acknowledged = mutableListOf<String>()

    override fun analyzeShipping(base64: String): Flow<NetworkResult<ShippingAnalysis>> = result(shippingResult)
    override fun acknowledgeAlertBestEffort(id: String) { acknowledged += id }
```

- [ ] **Step 3: 新建 `EntryVmTestSupport.kt`**

```kotlin
package com.pda.app.receivingentry

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.CustomerApiService
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.ConditionOption
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReceivingItemDetailDto
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.repository.CustomerRepository
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.data.session.PendingBatchCloser
import com.pda.app.data.session.SessionManager
import com.pda.app.ui.dockreceiving.BarcodeDecoder
import com.pda.app.ui.dockreceiving.CompressedImage
import com.pda.app.ui.dockreceiving.ImageEncoder
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.ProductBarcodeScanner
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import java.io.File
import java.time.LocalDateTime

const val TRACKING = "1Z999AA10123456784"
const val UPC = "012345678905"
val PECRON = CustomerRef(7, "Pecron")
val SEGWAY = CustomerRef(8, "Segway")
val ACTIVE_CUSTOMERS = listOf(ActiveCustomer(7, "UF00106", "Pecron"), ActiveCustomer(8, "UF00088", "Segway"))
val CONDITIONS = listOf(ConditionOption("New", "全新"), ConditionOption("Warning", "轻微"), ConditionOption("Damaged", "损坏"))
val A1 = ProductCandidate(11, "A1", "E1500")
val B2 = ProductCandidate(12, "B2", "E3600")

fun pkgRow(id: Int = 3, customer: CustomerRef? = PECRON, status: String = "O") =
    PackageRow(id, TRACKING, "UPS", customer?.id, customer?.name, null, status, LocalDateTime.now().minusDays(1))

fun detail(id: Int = 3, customer: CustomerRef? = PECRON) =
    NetworkResult.Success(ReceivingItemDetailDto(id, carrier = "UPS", trackingNumber = TRACKING, customerId = customer?.id, customerName = customer?.name))

fun roWithLine(sku: String = "A1", customer: CustomerRef = PECRON) =
    ReturnOrderCandidate("r1", "RO-1", customer.id, customer.name, listOf(ReturnOrderLine("d1", sku, null, "Unmatched", null)))

fun upcCode(v: String = UPC) = ScannedBarcode(v, BarcodeKind.UPC_A)
fun snCode(v: String) = ScannedBarcode(v, BarcodeKind.CODE_128)

class FakeEncoder : ImageEncoder {
    override suspend fun prepareForUpload(file: File): ByteArray = byteArrayOf(1, 2)
    override suspend fun compress(file: File): CompressedImage = CompressedImage(byteArrayOf(1), "b64")
}

class FakeTrackingDecoder : BarcodeDecoder {
    var tracking: String? = null
    override suspend fun decodeTracking(file: File): String? = tracking
}

class FakeProductScanner : ProductBarcodeScanner {
    /** 每拍一张产品照取一组；取完返回空。 */
    val results = ArrayDeque<List<ScannedBarcode>>()
    var calls = 0
    override suspend fun scanAll(file: File): List<ScannedBarcode> { calls++; return results.removeFirstOrNull().orEmpty() }
}

class FakeCustomers : CustomerRepository(throwingProxy<CustomerApiService>()) {
    var list = ACTIVE_CUSTOMERS
    override fun getActiveCustomers(): Flow<NetworkResult<List<ActiveCustomer>>> = result(NetworkResult.Success(list))
}

/** 搭一个收货录入 ViewModel：仓库 9，默认查到 Pecron 的已有包裹（id 3，O），客户 Pecron 有三个状况选项。 */
class EntryHarness(dispatcher: CoroutineDispatcher) {
    val entry = FakeEntryRepo().apply {
        packagesResult = NetworkResult.Success(listOf(pkgRow()))
        conditionsResult = NetworkResult.Success(CONDITIONS)
    }
    val dock = FakeDockRepo()
    val store = InMemoryPendingBatchStore()
    val encoder = FakeEncoder()
    val decoder = FakeTrackingDecoder()
    val scanner = FakeProductScanner()
    private val session = SessionManager().apply {
        start("t", UserInfoDto(userId = "u1", username = "kim", email = "kim@example.com", fullName = "Kim"))
    }
    val directory = CustomerDirectory(FakeCustomers(), session, dispatcher)
    val closer = PendingBatchCloser(store, dock, dispatcher)

    fun vm() = ReceivingEntryViewModel(
        entry, dock, directory, encoder, decoder, scanner, store, closer,
        SavedStateHandle(mapOf("warehouseId" to "9"))
    )

    /** 放进 ViewModelStore 构造，测试里 store.clear() 就会触发 onCleared()。 */
    fun vmIn(store: ViewModelStore): ReceivingEntryViewModel =
        ViewModelProvider(store, viewModelFactory { initializer { vm() } })[ReceivingEntryViewModel::class.java]

    fun tempJpg(): File = File.createTempFile("pda", ".jpg").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
}

/** 手动输入 Tracking 开始，等后台查询全部结束。 */
fun TestScope.readyVm(h: EntryHarness): ReceivingEntryViewModel {
    val vm = h.vm()
    vm.startManual(TRACKING)
    advanceUntilIdle()
    return vm
}

/** 拍一张照片（当前类别），条码由 scanner 给；等上传、识别、查产品结束。返回照片文件。 */
fun TestScope.shoot(h: EntryHarness, vm: ReceivingEntryViewModel, vararg codes: ScannedBarcode): File {
    h.scanner.results += codes.toList()
    val f = h.tempJpg()
    vm.onPhotoCaptured(f)
    advanceUntilIdle()
    return f
}

fun TestScope.collectEvents(vm: ReceivingEntryViewModel): MutableList<EntryEvent> {
    val list = mutableListOf<EntryEvent>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { list += it } }
    return list
}
```

- [ ] **Step 4: 编译测试源码**

Run: `.\gradlew.bat compileDebugUnitTestKotlin`
Expected: 失败，只报 `ReceivingEntryViewModel` / `EntryEvent` 不存在（Task 7 建）。其他报错（拼写、import）这一步就修掉。

- [ ] **Step 5: 暂不提交**

和 Task 7 一起提交（单独提交编译不过）。

---

### Task 7: ReceivingEntryViewModel（整个类）+ 面单 / 包裹测试

ViewModel 的各个部分互相调用（改客户要重查产品，保存成功要重置单件），拆成几次往类里加方法会产生很多临时桩代码。所以这个任务一次写完整个类，配面单 / 包裹的测试；Task 8-11 再按区域补测试，锁住每块行为。

关键约定（对应设计）：

- 包裹级协程（查包裹、提醒预览、退货单、状况、改客户检查、产品列表）挂在 `packageJob` 下；单件级（上传、识别、查产品、配件）挂在 `unitJob`（`packageJob` 的子 job）下。换包裹取消 `packageJob`，下一件取消 `unitJob`（设计 §4「后台查询不打断员工」）。
- 保存和核对窗口的协程直接挂在 `viewModelScope` 下，不会被「下一件」取消掉一半。
- 一次性事件（跳页、提示）用 `SharedFlow`；弹窗是状态（`dialog`），旋转屏幕不丢。
- 会话过期（401）由 `AuthInterceptor` 调 `SessionManager.expire()`、`MainActivity` 跳登录，ViewModel 不再处理。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryViewModel.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryLabelTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import androidx.lifecycle.ViewModelStore
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.ShippingAnalysis
import com.pda.app.data.prefs.PendingBatch
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.logic.CustomerSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryLabelTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun ai(code: String? = null) =
        ShippingAnalysis(trackingNumber = TRACKING, carrier = "ups", service = null, raw = null, customerCode = code, customerName = null)

    @Test
    fun `label photo finds the package, package customer wins, conditions and alert preview load`() = runTest {
        h.dock.shippingResult = NetworkResult.Success(ai(code = "UF00088"))
        h.entry.alertFor = { _, _ -> NetworkResult.Success(ReceivingAlertInfo("A1", "hold", null, null)) }
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(TRACKING, s.label.tracking)
        assertEquals("UPS", s.label.carrier)
        assertTrue(s.pkg is PackageState.Ready)
        assertEquals(PECRON, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
        assertEquals(CONDITIONS, s.conditions)
        assertEquals("A1", s.alertPreview?.id)
        assertEquals(listOf(Triple(TRACKING, null, null)), h.entry.alertQueries)
        assertEquals(listOf(3 to "/api/receiving-photos/l.jpg"), h.entry.attached)
        assertEquals(0, h.dock.dockUploads)
    }

    @Test
    fun `label customer is used when the package has none`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(customer = null)))
        h.dock.shippingResult = NetworkResult.Success(ai(code = "UF00088"))
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
        assertEquals(CustomerSource.Label, vm.uiState.value.customer?.source)
        assertEquals(listOf(8L), h.entry.conditionQueries)
    }

    @Test
    fun `no tracking marks the label failed and looks nothing up`() = runTest {
        val vm = h.vm()
        vm.onLabelCaptured(h.tempJpg())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.label.failed)
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
        assertEquals(0, h.entry.findCalls)
    }

    @Test
    fun `lookup failure never creates and retry searches again`() = runTest {
        h.entry.packagesResult = NetworkResult.Error("timeout")
        val vm = readyVm(h)
        assertTrue(vm.uiState.value.pkg is PackageState.LookupFailed)
        assertEquals(0, h.dock.batchCalls)

        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow()))
        vm.retryPackage()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pkg is PackageState.Ready)
        assertEquals(2, h.entry.findCalls)
    }

    @Test
    fun `manual tracking creates a package without a photo`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val vm = readyVm(h)

        val pkg = vm.uiState.value.pkg as PackageState.Ready
        assertTrue(pkg.created)
        assertEquals(77, pkg.pkg.receivingItemId)
        assertEquals("Manual", vm.uiState.value.label.source)
        val req = h.dock.createItemRequests.single()
        assertEquals("Manual", req.source)
        assertNull(req.photoPaths)
        assertEquals(0, h.dock.dockUploads)
        assertNull(vm.uiState.value.customer)
    }

    @Test
    fun `return order customer fills in when package and label have none`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(customer = null)))
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine(customer = SEGWAY)))
        val vm = readyVm(h)
        assertEquals(SEGWAY, vm.uiState.value.customer?.customer)
        assertEquals(CustomerSource.ReturnOrder, vm.uiState.value.customer?.source)
        assertEquals(1, vm.uiState.value.unmatchedLines)
    }

    @Test
    fun `leaving closes the batch created this session`() = runTest {
        h.entry.packagesResult = NetworkResult.Success(emptyList())
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val store = ViewModelStore()
        val vm = h.vmIn(store)
        vm.startManual(TRACKING)
        advanceUntilIdle()
        assertEquals(listOf(PendingBatch(50, 9)), h.store.items)

        store.clear()
        advanceUntilIdle()
        assertEquals(listOf(50), h.dock.closed)
        assertTrue(h.store.items.isEmpty())
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryLabelTest"`
Expected: 编译失败（`ReceivingEntryViewModel` 不存在）。

- [ ] **Step 3: 实现 ViewModel**

```kotlin
package com.pda.app.ui.receivingentry

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.awaitResult
import com.pda.app.data.prefs.PendingBatchStore
import com.pda.app.data.repository.ReceivingEntryRepository
import com.pda.app.data.repository.ReceivingRepository
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.data.session.PendingBatchCloser
import com.pda.app.ui.dockreceiving.BarcodeDecoder
import com.pda.app.ui.dockreceiving.ImageEncoder
import com.pda.app.ui.dockreceiving.sanitizeTracking
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.ConfirmedAlert
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.LabelInput
import com.pda.app.ui.receivingentry.logic.PackageLookup
import com.pda.app.ui.receivingentry.logic.PackageResolver
import com.pda.app.ui.receivingentry.logic.PackageUnits
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.ResaveOutcome
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.SaveCoordinator
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.SaveStep
import com.pda.app.ui.receivingentry.logic.SerialCheck
import com.pda.app.ui.receivingentry.logic.UncertainSave
import com.pda.app.ui.receivingentry.logic.UncertainSaveVerifier
import com.pda.app.ui.receivingentry.logic.UnitDraft
import com.pda.app.ui.receivingentry.logic.UnitPresence
import com.pda.app.ui.receivingentry.logic.agreedCandidateCustomer
import com.pda.app.ui.receivingentry.logic.codesAfterProductPick
import com.pda.app.ui.receivingentry.logic.markLineUsed
import com.pda.app.ui.receivingentry.logic.mergeLabelRecognition
import com.pda.app.ui.receivingentry.logic.preselectCondition
import com.pda.app.ui.receivingentry.logic.resolveInitialCustomer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * 收货录入整个流程（① 面单 → ② 产品 → ③ 确认 → ③a 补选）共用一个 ViewModel，按包裹保持状态。
 * 后台查询全部静默失败（设计 §4「不打断员工」），结果只反映在状态面板上。
 */
@HiltViewModel
class ReceivingEntryViewModel @Inject constructor(
    private val entryRepo: ReceivingEntryRepository,
    private val dockRepo: ReceivingRepository,
    private val customerDirectory: CustomerDirectory,
    private val encoder: ImageEncoder,
    private val trackingDecoder: BarcodeDecoder,
    private val productScanner: ProductBarcodeScanner,
    batchStore: PendingBatchStore,
    private val batchCloser: PendingBatchCloser,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "PDA/ReceivingEntryViewModel"
        /** 每件最多 10 张（后端单件照片上限，设计 §4 ②）。 */
        const val MAX_PHOTOS = 10
        private val WHITESPACE = Regex("\\s+")
    }

    val warehouseId: Int = requireNotNull(savedStateHandle.get<String>("warehouseId")?.toIntOrNull()) { "warehouseId missing" }

    private val resolver = PackageResolver(warehouseId, entryRepo, dockRepo, batchStore)
    private val coordinator = SaveCoordinator(warehouseId, entryRepo)
    private val verifier = UncertainSaveVerifier(warehouseId, entryRepo)

    private val _uiState = MutableStateFlow(ReceivingEntryUiState())
    val uiState: StateFlow<ReceivingEntryUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<EntryEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<EntryEvent> = _events.asSharedFlow()

    /** ③a 客户列表。 */
    val customers: StateFlow<List<ActiveCustomer>> = customerDirectory.customers

    private val rootJob: Job? get() = viewModelScope.coroutineContext[Job]
    private var packageJob: Job = SupervisorJob(rootJob)
    private var unitJob: Job = SupervisorJob(packageJob)

    /** 当前包裹的面单输入：重试查包裹、包裹作废后换包裹时复用。 */
    private var lastLabelInput: LabelInput? = null
    private var photoSeq = 0L
    /** 上一次 product-match 的 [customerId, upc, ean, aiSku]；一样就不再查。 */
    private var lastMatchKey: List<Any?>? = null
    /** 当前这一件点过「知道了」的提醒；保存成功或下一件时清空（设计 §6.7 规则 3）。 */
    private val confirmedAlerts = mutableSetOf<ConfirmedAlert>()
    private var nextAction = NextAction.NextUnit
    private var pending: UncertainSave? = null
    private var knownUnitIds: Set<String> = emptySet()

    init {
        // 进入收货录入时补关上次没关掉的批次（设计 §6.1 第 6 点）；本次还没建批次，不用排除。
        batchCloser.closeAllInBackground()
        viewModelScope.launch { attempt("customers") { customerDirectory.ensureLoaded() } }
    }

    // ───────────────────────── 协程工具 ─────────────────────────

    private fun launchUnder(job: Job, name: String, block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch(job) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$name failed: ${e.message}", e)
            }
        }

    private fun launchForPackage(name: String, block: suspend CoroutineScope.() -> Unit) = launchUnder(packageJob, name, block)
    private fun launchForUnit(name: String, block: suspend CoroutineScope.() -> Unit) = launchUnder(unitJob, name, block)

    /** 失败返回 null（取消照常抛出）。 */
    private suspend fun <T> attempt(name: String, block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$name failed: ${e.message}", e)
            null
        }

    private fun message(m: EntryMessage) {
        _events.tryEmit(EntryEvent.Message(m))
    }

    private fun setPhase(p: SavePhase) = _uiState.update { it.copy(savePhase = p) }

    private fun updatePhoto(id: Long, f: (UnitPhoto) -> UnitPhoto) =
        _uiState.update { s -> s.copy(photos = s.photos.map { if (it.id == id) f(it) else it }) }

    private suspend fun activeCustomers(): List<ActiveCustomer> {
        attempt("customers") { customerDirectory.ensureLoaded() }
        return customerDirectory.customers.value
    }

    // ───────────────────────── ① 面单 ─────────────────────────

    /** 拍完面单：界面立刻进 ②，这里在后台识别 → 查 / 建包裹 → 提醒预览 → 退货单（设计 §6.1）。 */
    fun onLabelCaptured(file: File) {
        resetForNewPackage()
        _uiState.update { it.copy(label = LabelState(recognizing = true)) }
        launchForPackage("label") {
            val bytes = async { attempt("prepareForUpload") { encoder.prepareForUpload(file) } }
            val barcode = async { attempt("decodeTracking") { trackingDecoder.decodeTracking(file) } }
            val ai = async {
                attempt("analyzeShipping") {
                    (dockRepo.analyzeShipping(encoder.compress(file).base64).awaitResult() as? NetworkResult.Success)?.data
                }
            }
            val merged = mergeLabelRecognition(barcode.await(), ai.await(), activeCustomers())
            val photo = bytes.await()
            file.delete()
            if (merged == null) {
                _uiState.update { it.copy(label = LabelState(failed = true)) }
                return@launchForPackage
            }
            _uiState.update {
                it.copy(label = LabelState(tracking = merged.tracking, carrier = merged.carrier, customer = merged.customer, source = merged.source))
            }
            startPackage(LabelInput(merged.tracking, merged.carrier, merged.customer, merged.source, photo, file.name))
        }
    }

    /** 手动输入 Tracking（设计 §4 ①）：没有面单照片，source = Manual。清洗不出来（比如被当成内部码）就按原样去空白用。 */
    fun startManual(raw: String) {
        val compact = raw.replace(WHITESPACE, "")
        val tracking = sanitizeTracking(compact).ifBlank { compact }
        if (tracking.isEmpty()) return
        resetForNewPackage()
        _uiState.update { it.copy(label = LabelState(tracking = tracking, source = "Manual")) }
        startPackage(LabelInput(tracking, carrier = "", customer = null, source = "Manual", labelPhoto = null, labelPhotoName = ""))
    }

    private fun startPackage(input: LabelInput) {
        lastLabelInput = input
        _uiState.update { it.copy(pkg = PackageState.Looking, returnOrders = ReturnOrderState(loading = true)) }
        launchForPackage("alertPreview") {
            val r = entryRepo.matchAlertFor(input.tracking, null, null).awaitResult()
            _uiState.update { it.copy(alertPreview = (r as? NetworkResult.Success)?.data) }
        }
        launchForPackage("returnOrders") {
            val r = entryRepo.matchCandidates(input.tracking, warehouseId).awaitResult()
            _uiState.update {
                it.copy(returnOrders = if (r is NetworkResult.Success) ReturnOrderState(candidates = r.data) else ReturnOrderState(failed = true))
            }
            refreshCustomer()
        }
        launchForPackage("package") { resolvePackage(input) }
    }

    /** ② 状态面板的「重试」：查询失败 / 建包裹失败时才有。 */
    fun retryPackage() {
        val input = lastLabelInput ?: return
        val pkg = _uiState.value.pkg
        if (pkg !is PackageState.LookupFailed && pkg !is PackageState.CreateFailed) return
        _uiState.update { it.copy(pkg = PackageState.Looking) }
        launchForPackage("package") { resolvePackage(input) }
    }

    private suspend fun resolvePackage(input: LabelInput) {
        val next = when (val r = resolver.resolve(input)) {
            is PackageLookup.Found -> PackageState.Ready(r.pkg, created = false, isOld = r.isOld, labelPhoto = r.photo)
            is PackageLookup.Created -> PackageState.Ready(r.pkg, created = true, isOld = false, labelPhoto = r.photo)
            is PackageLookup.LookupFailed -> PackageState.LookupFailed(r.message)
            is PackageLookup.CreateFailed -> PackageState.CreateFailed(r.message)
        }
        _uiState.update { it.copy(pkg = next) }
        refreshCustomer()
    }

    /** 包裹已有客户 → 面单 AI → 退货单候选一致的客户（设计 §6.1 第 4 点）。员工改过就不再自动换。 */
    private fun refreshCustomer() {
        val s = _uiState.value
        if (s.pkg is PackageState.Idle || s.pkg is PackageState.Looking || s.customerChangedByOperator) return
        val chosen = resolveInitialCustomer(s.packageCustomer, s.label.customer, agreedCandidateCustomer(s.returnOrders.candidates)) ?: return
        if (chosen.customer.id == s.customer?.customer?.id) {
            if (chosen != s.customer) _uiState.update { it.copy(customer = chosen) }
            return
        }
        applyCustomer(chosen, operatorChanged = false)
    }

    /** 换客户：产品、状况、配件全部按新客户重查（设计 §4 ③a、§6.5 客户冲突）。 */
    private fun applyCustomer(chosen: ChosenCustomer, operatorChanged: Boolean) {
        lastMatchKey = null
        _uiState.update {
            it.copy(
                customer = chosen,
                customerChangedByOperator = operatorChanged,
                product = ProductState(),
                conditions = emptyList(),
                condition = null,
                conditionTouched = false,
                accessoryAnswers = emptyMap(),
                accessoryError = false,
                pick = it.pick.copy(products = emptyList(), productsLoading = false, productsFailed = false)
            )
        }
        loadConditions(chosen.customer.id)
        rematchProduct()
    }

    private fun loadConditions(customerId: Long) = launchForPackage("conditions") {
        val r = entryRepo.conditionOptions(customerId).awaitResult()
        if (_uiState.value.customer?.customer?.id != customerId) return@launchForPackage
        _uiState.update { it.copy(conditions = (r as? NetworkResult.Success)?.data.orEmpty()) }
        preselectConditionIfUntouched()
    }

    // ───────────────────────── ② 照片 ─────────────────────────

    fun setCategory(category: PhotoCategory) = _uiState.update { it.copy(category = category) }

    /** 相机或相册来的一张照片：立即后台上传；产品类再做条码 + AI 识别（设计 §6.2）。 */
    fun onPhotoCaptured(file: File) {
        val s = _uiState.value
        if (s.photos.size >= MAX_PHOTOS) {
            file.delete()
            return
        }
        val photo = UnitPhoto(id = ++photoSeq, file = file, category = s.category)
        _uiState.update { it.copy(photos = it.photos + photo) }
        upload(photo)
        if (photo.category == PhotoCategory.Product) recognize(photo)
    }

    private fun upload(photo: UnitPhoto) = launchForUnit("upload") {
        val url = attempt("upload") {
            val bytes = encoder.prepareForUpload(photo.file)
            (entryRepo.uploadUnitPhoto(bytes, photo.file.name).awaitResult() as? NetworkResult.Success)?.data
        }
        updatePhoto(photo.id) { it.copy(upload = if (url != null) UploadState.Uploaded(url) else UploadState.Failed) }
    }

    /** 点失败的缩略图重传。 */
    fun retryUpload(id: Long) {
        val photo = _uiState.value.photos.firstOrNull { it.id == id && it.upload is UploadState.Failed } ?: return
        updatePhoto(id) { it.copy(upload = UploadState.Uploading) }
        upload(photo)
    }

    private fun recognize(photo: UnitPhoto) = launchForUnit("recognize") {
        val codes = async { attempt("scanAll") { productScanner.scanAll(photo.file) }.orEmpty() }
        val ai = async {
            attempt("analyzeProduct") {
                (entryRepo.analyzeProduct(encoder.compress(photo.file).base64).awaitResult() as? NetworkResult.Success)?.data
            }
        }
        val rec = PhotoRecognition(codes.await(), ai.await())
        updatePhoto(photo.id) { it.copy(recognition = rec, recognizing = false) }
        rematchProduct()
        preselectConditionIfUntouched()
    }

    /** 删照片：它的识别结果一起没了，条码重新合并、产品重新查。 */
    fun deletePhoto(id: Long) {
        val photo = _uiState.value.photos.firstOrNull { it.id == id } ?: return
        _uiState.update { s -> s.copy(photos = s.photos.filterNot { it.id == id }) }
        photo.file.delete()
        rematchProduct()
    }

    /** ② 返回键确认「放弃这一件」。 */
    fun discardUnit() = resetUnit()

    // ───────────────────────── 产品 / 状况 / 配件 ─────────────────────────

    /** 有客户、员工没手选时，按 [customerId, upc, ean, aiSku] 查 product-match；唯一一个就自动选（设计 §6.2）。 */
    private fun rematchProduct() {
        val s = _uiState.value
        val customerId = s.customer?.customer?.id ?: return
        if (s.product.pickedManually) return
        val upc = s.upc
        val ean = s.ean
        val aiSku = s.codes.aiSku
        val key = listOf(customerId, upc, ean, aiSku)
        if (key == lastMatchKey) return
        lastMatchKey = key
        if (upc == null && ean == null && aiSku == null) {
            _uiState.update { it.copy(product = ProductState(), accessoryAnswers = emptyMap(), accessoryError = false) }
            return
        }
        _uiState.update { it.copy(product = it.product.copy(matching = true, matchFailed = false)) }
        launchForUnit("productMatch") {
            val r = entryRepo.matchProducts(customerId, upc, ean, aiSku).awaitResult()
            if (lastMatchKey != key || _uiState.value.product.pickedManually) return@launchForUnit
            if (r is NetworkResult.Success) {
                val unique = r.data.singleOrNull()
                val before = _uiState.value.product
                val sameProduct = unique != null && unique.productId == before.selected?.productId
                _uiState.update {
                    it.copy(
                        product = ProductState(
                            matches = r.data,
                            selected = unique,
                            accessories = if (sameProduct) before.accessories else null
                        ),
                        accessoryAnswers = if (sameProduct) it.accessoryAnswers else emptyMap()
                    )
                }
                if (unique != null && !sameProduct) loadAccessories(unique)
            } else {
                lastMatchKey = null   // 下次条码变化或新照片时再查
                _uiState.update { it.copy(product = it.product.copy(matching = false, matchFailed = true)) }
            }
        }
    }

    private fun loadAccessories(p: ProductCandidate) {
        _uiState.update {
            it.copy(product = it.product.copy(accessories = null, accessoriesLoading = true), accessoryAnswers = emptyMap(), accessoryError = false)
        }
        launchForUnit("accessories") {
            val r = entryRepo.requiredAccessories(p.productId, p.sku).awaitResult()
            if (_uiState.value.product.selected?.productId != p.productId) return@launchForUnit
            _uiState.update { it.copy(product = it.product.copy(accessories = (r as? NetworkResult.Success)?.data, accessoriesLoading = false)) }
        }
    }

    /** AI 状况映射到现有选项；员工点过就不再覆盖（设计 §6.4）。 */
    private fun preselectConditionIfUntouched() {
        val s = _uiState.value
        if (s.conditionTouched) return
        val pick = preselectCondition(s.codes.aiCondition, s.conditions) ?: return
        if (pick != s.condition) _uiState.update { it.copy(condition = pick) }
    }

    fun selectCondition(name: String) = _uiState.update { it.copy(condition = name, conditionTouched = true) }

    fun answerAccessory(id: String, present: Boolean) = _uiState.update {
        val answers = it.accessoryAnswers + (id to present)
        val ids = it.product.accessories?.accessories.orEmpty().map { a -> a.id }
        it.copy(accessoryAnswers = answers, accessoryError = it.accessoryError && ids.any { a -> a !in answers })
    }

    // ───────────────────────── ③a 补选 ─────────────────────────

    /** 打开 ③a：判断客户能不能改；在产品标签就加载产品列表。 */
    fun openPick(tab: PickTab) {
        checkCustomerLock()
        onPickTab(tab)
    }

    fun onPickTab(tab: PickTab) {
        if (tab == PickTab.Product) loadProductOptions()
    }

    /** 设计 §4 ③a「判断方法」：本次已存过 → 禁止；否则逐页查单件，确定没有才允许，查询失败按禁止。 */
    private fun checkCustomerLock() {
        val s = _uiState.value
        val row = s.packageRow
        when {
            s.pick.customerLock == CustomerLock.Checking -> return
            s.savedOnPackage > 0 -> setLock(CustomerLock.Locked)
            row == null -> setLock(CustomerLock.Allowed)
            else -> {
                setLock(CustomerLock.Checking)
                launchForPackage("customerLock") {
                    val p = attempt("presence") {
                        PackageUnits.presence(entryRepo, warehouseId, row.trackingNumber, row.receivingItemId)
                    } ?: UnitPresence.Unknown
                    setLock(if (p == UnitPresence.NoUnits) CustomerLock.Allowed else CustomerLock.Locked)
                }
            }
        }
    }

    private fun setLock(lock: CustomerLock) = _uiState.update { it.copy(pick = it.pick.copy(customerLock = lock)) }

    private fun loadProductOptions() {
        val s = _uiState.value
        val customerId = s.customer?.customer?.id ?: return
        if (s.pick.productsLoading || s.pick.products.isNotEmpty()) return
        _uiState.update { it.copy(pick = it.pick.copy(productsLoading = true, productsFailed = false)) }
        launchForPackage("productOptions") {
            val r = attempt("productOptions") { entryRepo.productOptions(customerId).awaitResult() }
            if (_uiState.value.customer?.customer?.id != customerId) return@launchForPackage
            val list = (r as? NetworkResult.Success)?.data
            _uiState.update { it.copy(pick = it.pick.copy(productsLoading = false, products = list.orEmpty(), productsFailed = list == null)) }
        }
    }

    /** 选客户：只在允许改时生效；保存时写回包裹（设计 §6.5 第 2 步）。 */
    fun pickCustomer(c: ActiveCustomer) {
        val s = _uiState.value
        if (s.pick.customerLock != CustomerLock.Allowed || c.id == s.customer?.customer?.id) return
        applyCustomer(ChosenCustomer(CustomerRef(c.id, c.name), CustomerSource.Operator), operatorChanged = true)
    }

    /** 手选产品：在这次条码候选里保留 UPC / EAN，不在就清掉（设计 §6.2）。 */
    fun pickProduct(p: ProductCandidate) {
        val s = _uiState.value
        if (s.customer == null) return
        val (upc, ean) = codesAfterProductPick(p.productId, s.product.matches, s.codes.upc, s.codes.ean)
        val cleared = (s.codes.upc != null || s.codes.ean != null) && upc == null && ean == null
        _uiState.update { it.copy(product = it.product.copy(selected = p, pickedManually = true, codesCleared = cleared, matching = false)) }
        loadAccessories(p)
    }

    // ───────────────────────── ③ 保存 ─────────────────────────

    fun save(next: NextAction) {
        val s = _uiState.value
        if (s.savePhase != SavePhase.Idle || s.dialog != null) return
        nextAction = next
        viewModelScope.launch {
            try {
                runSave()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "save failed: ${e.message}", e)
                setPhase(SavePhase.Idle)
                message(EntryMessage.ErrServer)
            }
        }
    }

    /** 设计 §6.5 保存顺序：等上传 → 拦截项 → （协调器）客户写回 → 提醒 → 提交。 */
    private suspend fun runSave() {
        if (_uiState.value.photos.any { it.upload is UploadState.Uploading }) {
            setPhase(SavePhase.WaitingUploads)
            _uiState.first { s -> s.photos.none { it.upload is UploadState.Uploading } }
        }
        val s = _uiState.value
        val draft = s.toDraft()
        if (s.blockers.isNotEmpty() || draft == null) {
            _uiState.update { it.copy(savePhase = SavePhase.Idle, accessoryError = SaveBlocker.AccessoriesIncomplete in s.blockers) }
            return
        }
        setPhase(SavePhase.Checking)
        val step = coordinator.save(draft, confirmedAlerts.toSet(), s.savedOnPackage > 0) { setPhase(SavePhase.Saving) }
        handleStep(step, draft)
    }

    private fun handleStep(step: SaveStep, draft: UnitDraft) {
        when (step) {
            is SaveStep.Saved -> {
                val line = draft.returnOrderDetailId
                onSaved(step.ackAlertId, usedLine = line.takeIf { step.returnOrderAttached }, returnOrderMissing = line != null && !step.returnOrderAttached)
            }
            is SaveStep.CustomerConflict -> {
                setPhase(SavePhase.Idle)
                _uiState.update { it.copy(pkg = it.pkg.withCustomer(step.customer)) }
                applyCustomer(ChosenCustomer(step.customer, CustomerSource.Package), operatorChanged = false)
                message(EntryMessage.CustomerConflict(step.customer.name))
            }
            SaveStep.CustomerChangeBlocked -> {
                _uiState.update { it.copy(savePhase = SavePhase.Idle, pick = it.pick.copy(customerLock = CustomerLock.Locked)) }
                message(EntryMessage.CustomerChangeBlocked)
            }
            is SaveStep.ConfirmAlerts ->
                _uiState.update { it.copy(savePhase = SavePhase.Idle, dialog = EntryDialog.Alerts(step.prompts)) }
            is SaveStep.Failed -> {
                setPhase(SavePhase.Idle)
                handleFailure(step.failure)
            }
            is SaveStep.Uncertain -> startVerification(step.pending)
            is SaveStep.Error -> {
                setPhase(SavePhase.Idle)
                message(if (step.message.isBlank()) EntryMessage.ErrServer else EntryMessage.Text(step.message))
            }
        }
    }

    /**
     * 保存成功（含核对后按「已保存」处理的）：acknowledge 提醒、计数 +1、本地标掉用过的退货单行；
     * 下一件时再后台刷新退货单候选，刷新失败保留本地标记（设计 §6.3、§6.5）。
     */
    private fun onSaved(ackAlertId: String?, usedLine: String?, returnOrderMissing: Boolean) {
        ackAlertId?.let { dockRepo.acknowledgeAlertBestEffort(it) }
        _uiState.update { s ->
            s.copy(
                savedOnPackage = s.savedOnPackage + 1,
                returnOrders = if (usedLine != null) s.returnOrders.copy(candidates = markLineUsed(s.returnOrders.candidates, usedLine)) else s.returnOrders,
                savePhase = SavePhase.Idle,
                dialog = null
            )
        }
        message(if (returnOrderMissing) EntryMessage.SavedReturnOrderMissing else EntryMessage.Saved)
        val tracking = _uiState.value.packageRow?.trackingNumber
        if (nextAction == NextAction.NextUnit && tracking != null) {
            launchForPackage("refreshReturnOrders") {
                val r = entryRepo.matchCandidates(tracking, warehouseId).awaitResult()
                if (r is NetworkResult.Success) _uiState.update { it.copy(returnOrders = ReturnOrderState(candidates = r.data)) }
            }
        }
        finishUnit()
    }

    private fun finishUnit() {
        pending = null
        knownUnitIds = emptySet()
        when (nextAction) {
            NextAction.NextUnit -> {
                resetUnit()
                _events.tryEmit(EntryEvent.GoProduct)
            }
            NextAction.NextPackage -> {
                resetForNewPackage()
                _events.tryEmit(EntryEvent.GoLabel)
            }
        }
    }

    /** 设计 §6.6：确定没存上的错误 → 提示，需要时打开补选。 */
    private fun handleFailure(f: SaveFailure) {
        when (f) {
            is SaveFailure.DuplicateSerial -> message(EntryMessage.DuplicateSerial(_uiState.value.serial.orEmpty()))
            SaveFailure.NoCustomer -> openPickFor(PickTab.Customer, EntryMessage.ErrNoCustomer)
            SaveFailure.ProductNotFound -> openPickFor(PickTab.Product, EntryMessage.ErrProductNotFound)
            SaveFailure.ProductAmbiguous -> openPickFor(PickTab.Product, EntryMessage.ErrProductAmbiguous)
            SaveFailure.NoProductCode -> openPickFor(PickTab.Product, EntryMessage.ErrNoCode)
            SaveFailure.AccessoriesUnconfirmed -> {
                _uiState.value.product.selected?.let(::loadAccessories)
                _uiState.update { it.copy(accessoryError = true) }
                message(EntryMessage.ErrAccessories)
            }
            SaveFailure.PackageGone -> relocatePackage()
            SaveFailure.ServerError -> message(EntryMessage.ErrServer)
            SaveFailure.SessionExpired -> Unit // AuthInterceptor 已经 expire()，MainActivity 会跳回登录页
            is SaveFailure.Other -> message(EntryMessage.Text(f.message))
        }
    }

    private fun openPickFor(tab: PickTab, m: EntryMessage) {
        message(m)
        openPick(tab)
        _events.tryEmit(EntryEvent.OpenPick(tab))
    }

    /** 包裹已作废 / 不存在：按原 Tracking 重新找或建（不再挂面单照片），本包裹计数清零；员工改过的客户保留（设计 §6.6）。 */
    private fun relocatePackage() {
        val input = lastLabelInput ?: return
        _uiState.update { it.copy(pkg = PackageState.Looking, savedOnPackage = 0, pick = it.pick.copy(customerLock = CustomerLock.Unknown)) }
        message(EntryMessage.PackageGoneSwitched)
        launchForPackage("relocate") { resolvePackage(input.copy(labelPhoto = null)) }
    }

    /** 提醒弹窗「知道了」：按身份记下，重新走保存（设计 §6.7 规则 3）。 */
    fun acknowledgeAlerts() {
        val d = _uiState.value.dialog as? EntryDialog.Alerts ?: return
        d.prompts.forEach { confirmedAlerts += ConfirmedAlert(it.alert.id, it.role) }
        _uiState.update { it.copy(dialog = null) }
        save(nextAction)
    }

    fun dismissAlerts() {
        if (_uiState.value.dialog is EntryDialog.Alerts) _uiState.update { it.copy(dialog = null) }
    }

    // ───────────────────────── 结果不确定 ─────────────────────────

    private fun launchVerify(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "verify failed: ${e.message}", e)
            val p = pending ?: return@launch
            showDialog(if (p.draft.serial.isNullOrBlank()) EntryDialog.NoSerial(null, UncertainHint.QueryFailed) else EntryDialog.SerialQueryFailed)
        }
    }

    private fun showDialog(d: EntryDialog) = _uiState.update { it.copy(savePhase = SavePhase.Verifying, dialog = d) }

    private fun startVerification(p: UncertainSave) {
        pending = p
        setPhase(SavePhase.Verifying)
        launchVerify { if (p.draft.serial.isNullOrBlank()) showNoSerial(p, UncertainHint.None) else checkSerial(p) }
    }

    private suspend fun checkSerial(p: UncertainSave) {
        when (val r = verifier.checkSerial(p)) {
            is SerialCheck.SameSerialFound -> showDialog(EntryDialog.SerialFound(r.unit))
            SerialCheck.NotFound -> endUncertain(EntryMessage.NotSavedRetry)
            SerialCheck.QueryFailed -> showDialog(EntryDialog.SerialQueryFailed)
        }
    }

    private suspend fun showNoSerial(p: UncertainSave, hint: UncertainHint) {
        val units = verifier.loadUnits(p)
        if (units != null) knownUnitIds = units.knownIds
        showDialog(EntryDialog.NoSerial(units, if (units == null) UncertainHint.QueryFailed else hint))
    }

    private fun endUncertain(m: EntryMessage?) {
        pending = null
        knownUnitIds = emptySet()
        _uiState.update { it.copy(savePhase = SavePhase.Idle, dialog = null) }
        m?.let(::message)
    }

    /** 「这个 SN 已经在本包裹里…是刚才那次存上的吗？」是 → 按已保存；不是 → 就是 SN 重复。 */
    fun answerSerialFound(sameUnit: Boolean) {
        val p = pending ?: return
        if (sameUnit) onSavedAfterUncertain(p) else endUncertain(EntryMessage.DuplicateSerial(p.draft.serial.orEmpty()))
    }

    fun retrySerialCheck() {
        val p = pending ?: return
        _uiState.update { it.copy(dialog = null) }
        launchVerify { checkSerial(p) }
    }

    fun refreshUncertain() {
        val p = pending ?: return
        launchVerify { showNoSerial(p, UncertainHint.None) }
    }

    /** 「已保存，下一件」。 */
    fun confirmUncertainSaved() {
        pending?.let(::onSavedAfterUncertain)
    }

    private fun onSavedAfterUncertain(p: UncertainSave) =
        onSaved(p.ackAlertId, usedLine = p.draft.returnOrderDetailId.takeIf { p.lastRequestHadReturnOrder }, returnOrderMissing = false)

    /** @param withReturnOrder null = 「重新保存」（按超时那次带没带行）；false = 「不挂退货单保存」。 */
    fun resaveUncertain(withReturnOrder: Boolean?) {
        val p = pending ?: return
        if (_uiState.value.savePhase == SavePhase.Saving) return
        val withRo = withReturnOrder ?: p.lastRequestHadReturnOrder
        val shownUnits = (_uiState.value.dialog as? EntryDialog.NoSerial)?.units
        setPhase(SavePhase.Saving)
        launchVerify {
            when (val r = verifier.resave(p, knownUnitIds, withRo)) {
                is ResaveOutcome.Saved -> {
                    val line = p.draft.returnOrderDetailId
                    onSaved(p.ackAlertId, usedLine = line.takeIf { r.returnOrderAttached }, returnOrderMissing = line != null && !r.returnOrderAttached)
                }
                is ResaveOutcome.NewUnitAppeared -> {
                    knownUnitIds = r.units.knownIds
                    showDialog(EntryDialog.NoSerial(r.units, UncertainHint.NewUnitAppeared(r.unit.createdAt)))
                }
                ResaveOutcome.QueryFailed -> showDialog(EntryDialog.NoSerial(shownUnits, UncertainHint.QueryFailed))
                is ResaveOutcome.StillUncertain -> {
                    pending = r.pending
                    showNoSerial(r.pending, UncertainHint.None)
                }
                is ResaveOutcome.ProbablySaved -> {
                    pending = r.pending
                    showDialog(EntryDialog.NoSerial(shownUnits, UncertainHint.ProbablySaved))
                }
                is ResaveOutcome.Neutral -> {
                    pending = r.pending
                    showDialog(EntryDialog.NoSerial(shownUnits, UncertainHint.Neutral(r.message)))
                }
                is ResaveOutcome.Failed -> {
                    endUncertain(null)
                    handleFailure(r.failure)
                }
            }
        }
    }

    // ───────────────────────── 重置 / 退出 ─────────────────────────

    /** 下一件：清照片和单件状态，保留包裹、客户、状况选项、退货单。 */
    private fun resetUnit() {
        unitJob.cancel()
        unitJob = SupervisorJob(packageJob)
        lastMatchKey = null
        confirmedAlerts.clear()
        val files = _uiState.value.photos.map { it.file }
        _uiState.update {
            it.copy(
                photos = emptyList(),
                category = PhotoCategory.Product,
                product = ProductState(),
                condition = null,
                conditionTouched = false,
                accessoryAnswers = emptyMap(),
                accessoryError = false,
                savePhase = SavePhase.Idle,
                dialog = null,
                pick = it.pick.copy(customerLock = CustomerLock.Unknown)
            )
        }
        files.forEach { it.delete() }
    }

    /** 换包裹：取消所有包裹级查询，状态回到初始（本包裹计数清零）。 */
    private fun resetForNewPackage() {
        packageJob.cancel()
        packageJob = SupervisorJob(rootJob)
        unitJob = SupervisorJob(packageJob)
        lastLabelInput = null
        lastMatchKey = null
        confirmedAlerts.clear()
        pending = null
        knownUnitIds = emptySet()
        val files = _uiState.value.photos.map { it.file }
        _uiState.value = ReceivingEntryUiState()
        files.forEach { it.delete() }
    }

    /** 退出收货录入：关本次建的批次（挂在 PendingBatchCloser 的进程级 scope 上，设计 §6.1 第 6 点）。 */
    override fun onCleared() {
        resolver.currentBatchId?.let { batchCloser.closeInBackground(it) }
        _uiState.value.photos.forEach { it.file.delete() }
    }
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryLabelTest"`
Expected: PASS（7 个）。

- [ ] **Step 5: 编译 + Commit**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL（Hilt 能生成 ViewModel 工厂：所有构造参数都有绑定）。

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryViewModel.kt app/src/test/java/com/pda/app/receivingentry/TestSupport.kt app/src/test/java/com/pda/app/receivingentry/EntryVmTestSupport.kt app/src/test/java/com/pda/app/receivingentry/ReceivingEntryLabelTest.kt
git commit -m "feat(receiving-entry): view model with label and package flow" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: ViewModel 测试：照片、识别、产品、状况

设计 §4 ②、§6.2、§6.4。

**Files:**
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryPhotoTest.kt`

- [ ] **Step 1: 写测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.ui.receivingentry.PhotoCategory
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.UploadState
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryPhotoTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `product photo upc gives a unique match and loads accessories`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.accessoriesResult = NetworkResult.Success(AccessoryRequirement(true, listOf(Accessory("g1", "Cable"))))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())

        val s = vm.uiState.value
        assertEquals(UPC, s.upc)
        assertEquals(A1, s.product.selected)
        assertEquals(listOf(listOf<Any?>(7L, UPC, null, null)), h.entry.matchQueries)
        assertEquals(listOf(11L), h.entry.accessoryQueries)
        assertEquals("Cable", s.product.accessories?.accessories?.single()?.name)
        assertEquals(UploadState.Uploaded("/api/receiving-photos/l.jpg"), s.photos.single().upload)
        assertFalse(s.photos.single().recognizing)
    }

    @Test
    fun `same codes from a second photo do not query product-match again`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        shoot(h, vm, upcCode())
        assertEquals(1, h.entry.matchQueries.size)
        assertEquals(2, vm.uiState.value.productPhotos)
    }

    @Test
    fun `box photos are uploaded but not recognized`() = runTest {
        val vm = readyVm(h)
        vm.setCategory(PhotoCategory.Box)
        shoot(h, vm)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.entry.analyzeCalls)
        assertEquals(1, h.entry.unitUploads)
        assertEquals(1, vm.uiState.value.boxPhotos)
        assertNull(vm.uiState.value.photos.single().recognition)
    }

    @Test
    fun `photo limit is ten`() = runTest {
        val vm = readyVm(h)
        repeat(ReceivingEntryViewModel.MAX_PHOTOS) { shoot(h, vm) }
        val extra = shoot(h, vm)
        assertEquals(10, vm.uiState.value.photos.size)
        assertFalse(extra.exists())
    }

    @Test
    fun `deleting the photo drops its codes and the auto product`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        val f = shoot(h, vm, upcCode())
        vm.deletePhoto(vm.uiState.value.photos.single().id)
        advanceUntilIdle()
        assertNull(vm.uiState.value.upc)
        assertNull(vm.uiState.value.product.selected)
        assertFalse(f.exists())
    }

    @Test
    fun `failed upload blocks saving until retried`() = runTest {
        h.entry.unitUploadResult = NetworkResult.Error("offline")
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertTrue(SaveBlocker.PhotoUploadFailed in vm.uiState.value.blockers)

        h.entry.unitUploadResult = NetworkResult.Success("/api/receiving-photos/b.jpg")
        vm.retryUpload(vm.uiState.value.photos.single().id)
        advanceUntilIdle()
        assertFalse(SaveBlocker.PhotoUploadFailed in vm.uiState.value.blockers)
        assertEquals(2, h.entry.unitUploads)
    }

    @Test
    fun `ai condition preselects an option until the operator picks one`() = runTest {
        h.entry.analyzeResult = NetworkResult.Success(ProductAnalysis(null, null, null, "Damage"))
        val vm = readyVm(h)
        shoot(h, vm)
        assertEquals("Damaged", vm.uiState.value.condition)

        vm.selectCondition("New")
        shoot(h, vm)
        assertEquals("New", vm.uiState.value.condition)
    }
}
```

- [ ] **Step 2: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryPhotoTest"`
Expected: PASS。哪个失败就说明 Task 7 的 ViewModel 和设计不一致：改 ViewModel，不改测试。

- [ ] **Step 3: Commit**

```powershell
git add app/src/test/java/com/pda/app/receivingentry/ReceivingEntryPhotoTest.kt
git commit -m "test(receiving-entry): photos, recognition, product match, condition" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: ViewModel 测试：补选客户 / 产品

设计 §4 ③a、§6.2「手选产品后的条码处理」。

**Files:**
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryPickTest.kt`

- [ ] **Step 1: 写测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.CustomerLock
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryPickTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)
    private val segway = ActiveCustomer(8, "UF00088", "Segway")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `customer is locked when the package already has units`() = runTest {
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3)), 1)) }
        val vm = readyVm(h)
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Locked, vm.uiState.value.pick.customerLock)
        vm.pickCustomer(segway)
        assertEquals(PECRON, vm.uiState.value.customer?.customer)
    }

    @Test
    fun `customer can change when the package has no units, conditions and product reload`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Allowed, vm.uiState.value.pick.customerLock)

        vm.pickCustomer(segway)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Operator, s.customer?.source)
        assertTrue(s.customerChangedByOperator)
        assertEquals(listOf(7L, 8L), h.entry.conditionQueries)
        assertEquals(8L, h.entry.matchQueries.last()[0])
    }

    @Test
    fun `after a save on this package the customer is locked without querying units`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)

        vm.openPick(PickTab.Customer)
        advanceUntilIdle()
        assertEquals(CustomerLock.Locked, vm.uiState.value.pick.customerLock)
        assertTrue(h.entry.unitQueries.isEmpty())
    }

    @Test
    fun `picking a product outside the barcode matches clears the codes`() = runTest {
        h.entry.matchResult = NetworkResult.Success(emptyList())
        h.entry.optionsResult = NetworkResult.Success(listOf(A1, B2))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        assertEquals(listOf(A1, B2), vm.uiState.value.pick.products)

        vm.pickProduct(B2)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.product.codesCleared)
        assertNull(s.upc)
        assertEquals(listOf(SaveBlocker.CodesClearedNoSerial), s.blockers)
        assertEquals(listOf(12L), h.entry.accessoryQueries)
    }

    @Test
    fun `picking a product among the barcode matches keeps the codes`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1, B2))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        assertNull(vm.uiState.value.product.selected)

        vm.pickProduct(A1)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.product.codesCleared)
        assertEquals(UPC, s.upc)
        assertTrue(s.blockers.isEmpty())
    }

    @Test
    fun `product list is loaded once per customer`() = runTest {
        h.entry.optionsResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        vm.openPick(PickTab.Product)
        advanceUntilIdle()
        vm.onPickTab(PickTab.Product)
        advanceUntilIdle()
        assertEquals(1, h.entry.optionsCalls)
    }
}
```

- [ ] **Step 2: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryPickTest"`
Expected: PASS。

- [ ] **Step 3: Commit**

```powershell
git add app/src/test/java/com/pda/app/receivingentry/ReceivingEntryPickTest.kt
git commit -m "test(receiving-entry): pick customer lock and manual product codes" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 10: ViewModel 测试：保存

设计 §6.5 保存顺序、§6.6、§6.7。

**Files:**
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntrySaveTest.kt`

- [ ] **Step 1: 写测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.BatchInfo
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.PickTab
import com.pda.app.ui.receivingentry.ReceivingEntryViewModel
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.logic.ALERT_NONE_PLACEHOLDER
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import com.pda.app.ui.receivingentry.logic.CustomerSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntrySaveTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    /** 包裹 3（Pecron）+ 一张 UPC 照片 → 唯一产品 A1 + 状况 New，可以保存。 */
    private fun TestScope.prepared(): ReceivingEntryViewModel {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.selectCondition("New")
        return vm
    }

    @Test
    fun `save next unit counts, marks the return order line and goes back to product`() = runTest {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        val vm = prepared()
        h.entry.candidatesResult = NetworkResult.Error("offline")   // 保存后的刷新失败 → 保留本地标记
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(1, s.savedOnPackage)
        assertTrue(s.photos.isEmpty())
        assertEquals(0, s.unmatchedLines)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue(s.pkg is PackageState.Ready)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.Saved), EntryEvent.GoProduct), events)
        val req = h.entry.saveRequests.single()
        assertEquals("d1", req.returnOrderDetailId)
        assertEquals("A1", req.unit.sku)
        assertEquals("New", req.unit.condition)
        assertEquals(UPC, req.unit.upc)
        assertEquals(2, h.entry.candidatesCalls)
    }

    @Test
    fun `save next package resets everything and goes to label`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)
        vm.save(NextAction.NextPackage)
        advanceUntilIdle()
        assertEquals(PackageState.Idle, vm.uiState.value.pkg)
        assertEquals(0, vm.uiState.value.savedOnPackage)
        assertEquals(EntryEvent.GoLabel, events.last())
    }

    @Test
    fun `blockers stop the save before any request and flag accessories`() = runTest {
        h.entry.accessoriesResult = NetworkResult.Success(AccessoryRequirement(true, listOf(Accessory("g1", "Cable"))))
        val vm = prepared()
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertTrue(h.entry.saveRequests.isEmpty())
        assertTrue(vm.uiState.value.accessoryError)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)

        vm.answerAccessory("g1", false)
        assertTrue(!vm.uiState.value.accessoryError)
    }

    @Test
    fun `save waits for uploads to finish`() = runTest {
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        val gate = CompletableDeferred<Unit>()
        h.entry.uploadGate = gate
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(SavePhase.WaitingUploads, vm.uiState.value.savePhase)
        assertTrue(h.entry.saveRequests.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)
        assertEquals(listOf("/api/receiving-photos/l.jpg"), h.entry.saveRequests.single().unit.photoPaths)
    }

    @Test
    fun `alert must be acknowledged, then the save acks the closing one`() = runTest {
        val c = ReceivingAlertInfo("C1", "hold for QA", null, null)
        h.entry.alertFor = { sn, _ -> NetworkResult.Success(if (sn == ALERT_NONE_PLACEHOLDER) c else null) }
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Created

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryDialog.Alerts(listOf(AlertPrompt(c, AlertRole.Closes))), vm.uiState.value.dialog)
        assertTrue(h.entry.saveRequests.isEmpty())

        vm.acknowledgeAlerts()
        advanceUntilIdle()
        assertEquals(1, h.entry.saveRequests.size)
        assertEquals(listOf("C1"), h.dock.acknowledged)
    }

    @Test
    fun `customer conflict switches to the package customer and stays on confirm`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail(customer = SEGWAY)
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(SEGWAY, s.customer?.customer)
        assertEquals(CustomerSource.Package, s.customer?.source)
        assertEquals(SEGWAY, s.packageCustomer)
        assertEquals(SavePhase.Idle, s.savePhase)
        assertTrue(h.entry.saveRequests.isEmpty())
        assertEquals(listOf(EntryEvent.Message(EntryMessage.CustomerConflict("Segway"))), events)
        assertEquals(8L, h.entry.matchQueries.last()[0])
    }

    @Test
    fun `product not found opens product pick`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(400, "No active product in product master data matches this UPC/EAN.")
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(
            listOf(EntryEvent.Message(EntryMessage.ErrProductNotFound), EntryEvent.OpenPick(PickTab.Product)),
            events
        )
        assertEquals(1, h.entry.optionsCalls)
    }

    @Test
    fun `voided package switches to a new package`() = runTest {
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(409, "This receiving item has been voided.")
        h.entry.packagesResult = NetworkResult.Success(listOf(pkgRow(status = "V")))
        h.dock.batchResults += NetworkResult.Success(BatchInfo(50, "B-50"))
        h.dock.createItemResults += NetworkResult.Success(77)
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        assertEquals(77, vm.uiState.value.packageRow?.receivingItemId)
        assertEquals(0, vm.uiState.value.savedOnPackage)
        assertEquals(1, vm.uiState.value.photos.size)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.PackageGoneSwitched)), events)
    }

    @Test
    fun `return order missing after the strip retry is reported`() = runTest {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        val vm = prepared()
        h.entry.packageDetails += detail()
        h.entry.saveResults += SaveResponse.Rejected(409, "该收货件刚被他人匹配，请刷新后重新选择。")
        h.entry.saveResults += SaveResponse.Created
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(EntryEvent.Message(EntryMessage.SavedReturnOrderMissing), events.first())
        assertEquals(1, vm.uiState.value.unmatchedLines)
    }
}
```

- [ ] **Step 2: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntrySaveTest"`
Expected: PASS。

- [ ] **Step 3: Commit**

```powershell
git add app/src/test/java/com/pda/app/receivingentry/ReceivingEntrySaveTest.kt
git commit -m "test(receiving-entry): save flow, alerts, conflicts and failures" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 11: ViewModel 测试：结果不确定 / 核对窗口

设计 §6.5「保存结果不确定」「核对窗口」。

**Files:**
- Test: `app/src/test/java/com/pda/app/receivingentry/ReceivingEntryUncertainTest.kt`

- [ ] **Step 1: 写测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.SaveResponse
import com.pda.app.data.api.model.UnitPage
import com.pda.app.ui.receivingentry.EntryDialog
import com.pda.app.ui.receivingentry.EntryEvent
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.NextAction
import com.pda.app.ui.receivingentry.SavePhase
import com.pda.app.ui.receivingentry.UncertainHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceivingEntryUncertainTest {
    private val dispatcher = StandardTestDispatcher()
    private val h = EntryHarness(dispatcher)
    private val sn = "SN12345678"

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        h.entry.matchResult = NetworkResult.Success(listOf(A1))
        h.entry.packageDetails += detail()
    }
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `serial unit retries, finds the same serial and the operator confirms`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { serial, _ ->
            NetworkResult.Success(if (serial != null) UnitPage(listOf(unit("u9", 3, sn = sn, minute = 5)), 1) else UnitPage(emptyList(), 0))
        }
        val vm = readyVm(h)
        shoot(h, vm, upcCode(), snCode(sn))
        val events = collectEvents(vm)

        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(2, h.entry.saveRequests.size)
        assertEquals("u9", (vm.uiState.value.dialog as EntryDialog.SerialFound).unit.id)
        assertEquals(SavePhase.Verifying, vm.uiState.value.savePhase)

        vm.answerSerialFound(true)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertNull(vm.uiState.value.dialog)
        assertEquals(listOf(EntryEvent.Message(EntryMessage.Saved), EntryEvent.GoProduct), events)
    }

    @Test
    fun `serial not found means it was not saved`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.saveResults += SaveResponse.Uncertain
        val vm = readyVm(h)
        shoot(h, vm, upcCode(), snCode(sn))
        val events = collectEvents(vm)
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        assertEquals(listOf(EntryEvent.Message(EntryMessage.NotSavedRetry)), events)
        assertEquals(SavePhase.Idle, vm.uiState.value.savePhase)
        assertEquals(0, vm.uiState.value.savedOnPackage)
        assertEquals(1, vm.uiState.value.photos.size)
    }

    @Test
    fun `no serial shows the latest units and resave saves`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1)), 1)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()
        val d = vm.uiState.value.dialog as EntryDialog.NoSerial
        assertEquals(listOf("u1"), d.units?.recent?.map { it.id })
        assertEquals(UncertainHint.None, d.hint)
        assertEquals(1, h.entry.saveRequests.size)

        h.entry.saveResults += SaveResponse.Created
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals(2, h.entry.saveRequests.size)
        assertEquals(1, vm.uiState.value.savedOnPackage)
    }

    @Test
    fun `a new unit blocks the resave`() = runTest {
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1)), 1)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(listOf(unit("u1", 3, minute = 1), unit("u2", 3, minute = 2)), 2)) }
        vm.resaveUncertain(null)
        advanceUntilIdle()
        val d = vm.uiState.value.dialog as EntryDialog.NoSerial
        assertTrue(d.hint is UncertainHint.NewUnitAppeared)
        assertEquals(1, h.entry.saveRequests.size)
    }

    @Test
    fun `probably saved lets the operator take it as saved and marks the line`() = runTest {
        h.entry.candidatesResult = NetworkResult.Success(listOf(roWithLine()))
        h.entry.saveResults += SaveResponse.Uncertain
        h.entry.unitPages = { _, _ -> NetworkResult.Success(UnitPage(emptyList(), 0)) }
        val vm = readyVm(h)
        shoot(h, vm, upcCode())
        vm.save(NextAction.NextUnit)
        advanceUntilIdle()

        h.entry.saveResults += SaveResponse.Rejected(409, "该明细行已被匹配")
        vm.resaveUncertain(null)
        advanceUntilIdle()
        assertEquals("d1", h.entry.saveRequests.last().returnOrderDetailId)
        assertEquals(UncertainHint.ProbablySaved, (vm.uiState.value.dialog as EntryDialog.NoSerial).hint)

        h.entry.candidatesResult = NetworkResult.Error("offline")
        vm.confirmUncertainSaved()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.savedOnPackage)
        assertEquals(0, vm.uiState.value.unmatchedLines)
    }
}
```

- [ ] **Step 2: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.ReceivingEntryUncertainTest"`
Expected: PASS（第一个用例里有 3 秒自动重试，虚拟时间，瞬间跑完）。

- [ ] **Step 3: 跑全部单测**

Run: `.\gradlew.bat testDebugUnitTest`
Expected: 全部 PASS。

- [ ] **Step 4: Commit**

```powershell
git add app/src/test/java/com/pda/app/receivingentry/ReceivingEntryUncertainTest.kt
git commit -m "test(receiving-entry): uncertain save verification flows" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 12: 提示文字映射 + 共用界面组件

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/EntryTexts.kt`
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryComponents.kt`
- Test: `app/src/test/java/com/pda/app/receivingentry/EntryTextsTest.kt`

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.pda.app.receivingentry

import com.pda.app.ui.i18n.ChineseStrings
import com.pda.app.ui.i18n.EnglishStrings
import com.pda.app.ui.i18n.SpanishStrings
import com.pda.app.ui.receivingentry.EntryMessage
import com.pda.app.ui.receivingentry.hhmm
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class EntryTextsTest {
    private val messages = listOf(
        EntryMessage.Saved, EntryMessage.SavedReturnOrderMissing, EntryMessage.CustomerConflict("Pecron"),
        EntryMessage.CustomerChangeBlocked, EntryMessage.ErrNoCustomer, EntryMessage.ErrProductNotFound,
        EntryMessage.ErrProductAmbiguous, EntryMessage.ErrNoCode, EntryMessage.ErrAccessories,
        EntryMessage.PackageGoneSwitched, EntryMessage.ErrServer, EntryMessage.NotSavedRetry,
        EntryMessage.DuplicateSerial("SN1"), EntryMessage.Text("raw")
    )

    @Test
    fun `every message and blocker has text in every language`() {
        listOf(ChineseStrings, EnglishStrings, SpanishStrings).forEach { s ->
            messages.forEach { assertTrue("$s $it", it.text(s).isNotBlank()) }
            SaveBlocker.entries.forEach { assertTrue("$s $it", it.text(s).isNotBlank()) }
        }
        assertTrue(EntryMessage.CustomerConflict("Pecron").text(ChineseStrings).contains("Pecron"))
        assertTrue(EntryMessage.DuplicateSerial("SN1").text(EnglishStrings).contains("SN1"))
        assertEquals("raw", EntryMessage.Text("raw").text(SpanishStrings))
    }

    @Test
    fun `time format falls back when unknown`() {
        assertEquals("09:05", LocalDateTime.of(2026, 12, 3, 9, 5).hhmm())
        assertEquals("--:--", null.hhmm())
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.EntryTextsTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现 `EntryTexts.kt`**（纯 Kotlin，不碰 Compose，方便单测）

```kotlin
package com.pda.app.ui.receivingentry

import com.pda.app.ui.i18n.AppStrings
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
private val MMDD = DateTimeFormatter.ofPattern("MM-dd")

fun LocalDateTime?.hhmm(): String = this?.format(HHMM) ?: "--:--"
fun LocalDateTime?.mmdd(): String = this?.format(MMDD) ?: "--"

fun EntryMessage.text(s: AppStrings): String = when (this) {
    EntryMessage.Saved -> s.rcv_saved
    EntryMessage.SavedReturnOrderMissing -> s.rcv_savedReturnOrderMissing
    is EntryMessage.CustomerConflict -> s.rcv_customerConflict(name)
    EntryMessage.CustomerChangeBlocked -> s.rcv_customerChangeBlocked
    EntryMessage.ErrNoCustomer -> s.rcv_errNoCustomer
    EntryMessage.ErrProductNotFound -> s.rcv_errProductNotFound
    EntryMessage.ErrProductAmbiguous -> s.rcv_errProductAmbiguous
    EntryMessage.ErrNoCode -> s.rcv_errNoCode
    EntryMessage.ErrAccessories -> s.rcv_errAccessories
    EntryMessage.PackageGoneSwitched -> s.rcv_errPackageGone
    EntryMessage.ErrServer -> s.rcv_errServer
    EntryMessage.NotSavedRetry -> s.rcv_notSavedRetry
    is EntryMessage.DuplicateSerial -> s.rcv_duplicateSerial(serial)
    is EntryMessage.Text -> value
}

fun SaveBlocker.text(s: AppStrings): String = when (this) {
    SaveBlocker.NoPackage -> s.rcv_blockNoPackage
    SaveBlocker.MissingCustomer, SaveBlocker.MissingProduct -> s.rcv_blockCustomerProduct
    SaveBlocker.MissingCode -> s.rcv_blockMissingCode
    SaveBlocker.CodesClearedNoSerial -> s.rcv_blockCodesCleared
    SaveBlocker.AccessoriesIncomplete -> s.rcv_blockAccessories
    SaveBlocker.PhotoUploadFailed -> s.rcv_blockPhotoUpload
}
```

- [ ] **Step 4: 跑测试**

Run: `.\gradlew.bat testDebugUnitTest --tests "com.pda.app.receivingentry.EntryTextsTest"`
Expected: PASS。

- [ ] **Step 5: 实现 `ReceivingEntryComponents.kt`**

```kotlin
package com.pda.app.ui.receivingentry

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.ui.i18n.LocalAppStrings
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** ① ② ③ 步骤条。[current] 从 0 开始。 */
@Composable
fun StepBar(current: Int) {
    val s = LocalAppStrings.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(s.rcv_stepLabel, s.rcv_stepProduct, s.rcv_stepConfirm).forEachIndexed { i, label ->
            val on = i == current
            Surface(
                color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    label,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (i < current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            }
        }
    }
}

/** 缩略图：按目标尺寸降采样解码，避免把 12MP 原图读进内存。 */
@Composable
fun rememberThumbnail(file: File, targetPx: Int = 192): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) { decodeThumbnail(file, targetPx) }
    }
    return bmp
}

private fun decodeThumbnail(file: File, target: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
} catch (e: Exception) {
    null
}

/** 一张照片：上传中转圈，失败显示重试图标（点整张图重传），[onDelete] 非空时右上角可删。 */
@Composable
fun PhotoThumb(photo: UnitPhoto, onDelete: (() -> Unit)?, onRetry: () -> Unit) {
    val s = LocalAppStrings.current
    val bmp = rememberThumbnail(photo.file)
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = photo.upload is UploadState.Failed, onClick = onRetry)
    ) {
        bmp?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        when (photo.upload) {
            UploadState.Uploading -> CircularProgressIndicator(Modifier.size(20.dp).align(Alignment.Center), strokeWidth = 2.dp)
            UploadState.Failed -> Icon(
                Icons.Default.Refresh, contentDescription = s.rcv_retryUpload,
                tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(28.dp).align(Alignment.Center)
            )
            is UploadState.Uploaded -> Unit
        }
        Text(
            if (photo.category == PhotoCategory.Product) s.rcv_categoryProduct else s.rcv_categoryBox,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 4.dp)
        )
        if (onDelete != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(22.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, contentDescription = s.rcv_deletePhoto, tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
fun PhotoStrip(
    photos: List<UnitPhoto>,
    onDelete: ((Long) -> Unit)?,
    onRetry: (Long) -> Unit,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp)
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = contentPadding) {
        items(photos, key = { it.id }) { p ->
            PhotoThumb(p, onDelete = onDelete?.let { d -> { d(p.id) } }, onRetry = { onRetry(p.id) })
        }
    }
}

enum class StatusTone { Normal, Busy, Warn, Error }

/** ② 状态面板的一行：标签 · 值 · 可选按钮（重试 / 重拍面单）。 */
@Composable
fun StatusLine(label: String, value: String, tone: StatusTone = StatusTone.Normal, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    val color = when (tone) {
        StatusTone.Normal, StatusTone.Busy -> MaterialTheme.colorScheme.onSurface
        StatusTone.Warn -> MaterialTheme.colorScheme.tertiary
        StatusTone.Error -> MaterialTheme.colorScheme.error
    }
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(72.dp))
        if (tone == StatusTone.Busy) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(value, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(actionLabel) }
        }
    }
}

/** 收货提醒横幅：只是预览，没有「知道了」（设计 §6.7 规则 1）。 */
@Composable
fun AlertBanner(alert: ReceivingAlertInfo) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(LocalAppStrings.current.rcv_alertBanner, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(alert.instruction, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/** 保存前命中的提醒：C 照常显示；W 加一句「本次保存不会关闭它」（设计 §6.7 规则 4）。 */
@Composable
fun AlertsDialog(prompts: List<AlertPrompt>, onAck: () -> Unit, onDismiss: () -> Unit) {
    val s = LocalAppStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.rcv_alertTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                prompts.forEach { p ->
                    Column {
                        Text(p.alert.instruction, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        if (p.role == AlertRole.Other) {
                            Text(
                                s.rcv_alertOther(p.alert.serialNumber, p.alert.rmaNumber),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onAck) { Text(s.rcv_alertAck) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.common_cancel) } }
    )
}

/**
 * 没有 SN 的核对窗口（设计 §6.5）。按钮随提示变：
 * - 默认 / 新单件 / 查询失败：「已保存，下一件」「重新保存」（没查到单件列表时禁用）「刷新」；
 * - 很可能已存上：「已保存，下一件」（主按钮）「不挂退货单保存」；
 * - 说明不了：同上两个按钮，都不设主按钮。
 */
@Composable
fun NoSerialDialog(
    dialog: EntryDialog.NoSerial,
    busy: Boolean,
    onSavedNext: () -> Unit,
    onResave: () -> Unit,
    onRefresh: () -> Unit,
    onWithoutReturnOrder: () -> Unit
) {
    val s = LocalAppStrings.current
    AlertDialog(
        onDismissRequest = {},
        title = { Text(s.rcv_uncertainTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val h = dialog.hint) {
                    UncertainHint.None -> Unit
                    is UncertainHint.NewUnitAppeared -> Text(s.rcv_newUnitAppeared(h.time.hhmm()), color = MaterialTheme.colorScheme.tertiary)
                    UncertainHint.QueryFailed -> Text(s.rcv_unitsQueryFailed, color = MaterialTheme.colorScheme.error)
                    UncertainHint.ProbablySaved -> Text(s.rcv_probablySaved, color = MaterialTheme.colorScheme.tertiary)
                    is UncertainHint.Neutral -> Text(h.message)
                }
                dialog.units?.let { u ->
                    Text(s.rcv_recentUnits, style = MaterialTheme.typography.labelLarge)
                    if (u.recent.isEmpty()) Text(s.rcv_noUnits, style = MaterialTheme.typography.bodySmall)
                    u.recent.forEach { r ->
                        Text("${r.createdAt.hhmm()} · ${r.sku.orEmpty()} · ${r.serialNumber ?: "—"}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (dialog.hint) {
                    UncertainHint.ProbablySaved -> {
                        Button(onClick = onSavedNext, enabled = !busy) { Text(s.rcv_savedNext) }
                        TextButton(onClick = onWithoutReturnOrder, enabled = !busy) { Text(s.rcv_saveWithoutReturnOrder) }
                    }
                    is UncertainHint.Neutral -> {
                        OutlinedButton(onClick = onSavedNext, enabled = !busy) { Text(s.rcv_savedNext) }
                        OutlinedButton(onClick = onWithoutReturnOrder, enabled = !busy) { Text(s.rcv_saveWithoutReturnOrder) }
                    }
                    else -> {
                        OutlinedButton(onClick = onSavedNext, enabled = !busy) { Text(s.rcv_savedNext) }
                        OutlinedButton(onClick = onResave, enabled = !busy && dialog.units != null) { Text(s.rcv_resave) }
                        TextButton(onClick = onRefresh, enabled = !busy) { Text(s.rcv_refresh) }
                    }
                }
            }
        }
    )
}
```

- [ ] **Step 6: 编译**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 7: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/EntryTexts.kt app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryComponents.kt app/src/test/java/com/pda/app/receivingentry/EntryTextsTest.kt
git commit -m "feat(receiving-entry): message texts and shared components" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 13: ① 拍面单页

设计 §4 ①：进来直接是相机，拍一张就开始；下面可以展开手动输入 Tracking。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/LabelCaptureScreen.kt`

- [ ] **Step 1: 实现**

```kotlin
package com.pda.app.ui.receivingentry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.pda.app.ui.camera.CameraCapture
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.LocalAppStrings
import java.io.File

@Composable
fun LabelCaptureScreen(
    onBack: () -> Unit,
    onCaptured: (File) -> Unit,
    onManual: (String) -> Unit
) {
    val s = LocalAppStrings.current
    var manualOpen by rememberSaveable { mutableStateOf(false) }
    var tracking by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (tracking.isNotBlank()) {
            onManual(tracking.trim())
            tracking = ""
            manualOpen = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_title, onBack = onBack)
        StepBar(current = 0)
        CameraCapture(modifier = Modifier.weight(1f).fillMaxWidth(), onPhotoCaptured = onCaptured)
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            if (!manualOpen) {
                TextButton(onClick = { manualOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(s.rcv_manualTracking) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tracking,
                        onValueChange = { tracking = it },
                        label = { Text(s.rcv_trackingInput) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = submit, enabled = tracking.isNotBlank()) { Text(s.rcv_start) }
                }
            }
        }
    }
}
```

- [ ] **Step 2: 编译**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/LabelCaptureScreen.kt
git commit -m "feat(receiving-entry): label capture screen with manual tracking" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 14: ② 拍产品 / 外箱页

设计 §4 ②：相机上方切换「产品 / 外箱」和提示，底部一行「相册 · 快门 · 张数」；缩略图条；状态面板（Tracking / 包裹 / 退货单 / 产品 / 提醒横幅）；「拍好了，去确认」。返回时有照片要确认放弃。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ProductCaptureScreen.kt`

- [ ] **Step 1: 实现**

```kotlin
package com.pda.app.ui.receivingentry

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pda.app.ui.camera.CameraCapture
import com.pda.app.ui.camera.copyImageToCache
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.LocalAppStrings
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ProductCaptureScreen(
    state: ReceivingEntryUiState,
    onDiscard: () -> Unit,
    onPhoto: (File) -> Unit,
    onCategory: (PhotoCategory) -> Unit,
    onDeletePhoto: (Long) -> Unit,
    onRetryUpload: (Long) -> Unit,
    onRetakeLabel: () -> Unit,
    onRetryPackage: () -> Unit,
    onConfirm: () -> Unit
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var askDiscard by remember { mutableStateOf(false) }
    val back: () -> Unit = {
        if (state.photos.isEmpty()) {
            onDiscard()
        } else {
            askDiscard = true
        }
    }
    BackHandler(onBack = back)
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { copyImageToCache(context, uri)?.let(onPhoto) }
    }
    val full = state.photos.size >= ReceivingEntryViewModel.MAX_PHOTOS
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = Color.Black.copy(alpha = 0.4f),
        labelColor = Color.White,
        selectedContainerColor = MaterialTheme.colorScheme.primary,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
    )

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_title, onBack = back)
        StepBar(current = 1)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CameraCapture(
                modifier = Modifier.fillMaxSize(),
                onPhotoCaptured = onPhoto,
                captureEnabled = !full,
                controls = { shutter ->
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = !full
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(s.rcv_gallery)
                        }
                        shutter()
                        Text(
                            s.rcv_photoCounter(state.photos.size, ReceivingEntryViewModel.MAX_PHOTOS),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(96.dp)
                        )
                    }
                }
            )
            Column(Modifier.align(Alignment.TopCenter).padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhotoCategory.entries.forEach { c ->
                        FilterChip(
                            selected = state.category == c,
                            onClick = { onCategory(c) },
                            label = { Text(if (c == PhotoCategory.Product) s.rcv_categoryProduct else s.rcv_categoryBox) },
                            colors = chipColors
                        )
                    }
                }
                Text(
                    if (state.category == PhotoCategory.Product) s.rcv_hintProduct else s.rcv_hintBox,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        if (state.photos.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            PhotoStrip(state.photos, onDelete = onDeletePhoto, onRetry = onRetryUpload)
        }
        StatusPanel(state, onRetakeLabel, onRetryPackage)
        Button(
            onClick = onConfirm,
            enabled = state.photos.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(52.dp)
        ) { Text(s.rcv_goConfirm(state.photos.size)) }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(s.rcv_discardTitle) },
            text = { Text(s.rcv_discardBody) },
            confirmButton = {
                TextButton(onClick = { askDiscard = false; onDiscard() }) {
                    Text(s.rcv_discardConfirm, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text(s.common_cancel) } }
        )
    }
}

/** 后台查询进度：不挡操作，员工继续拍（设计 §4 ②）。 */
@Composable
private fun StatusPanel(state: ReceivingEntryUiState, onRetakeLabel: () -> Unit, onRetryPackage: () -> Unit) {
    val s = LocalAppStrings.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        state.alertPreview?.let { AlertBanner(it) }

        val label = state.label
        when {
            label.recognizing -> StatusLine(s.rcv_statusTracking, s.rcv_recognizing, StatusTone.Busy)
            label.failed -> StatusLine(s.rcv_statusTracking, s.rcv_trackingNotRecognized, StatusTone.Error, s.rcv_retakeLabel, onRetakeLabel)
            label.tracking != null -> StatusLine(s.rcv_statusTracking, listOf(label.tracking, label.carrier).filter { it.isNotBlank() }.joinToString(" · "))
        }

        when (val p = state.pkg) {
            PackageState.Idle -> Unit
            PackageState.Looking -> StatusLine(s.rcv_statusPackage, s.rcv_recognizing, StatusTone.Busy)
            is PackageState.Ready -> {
                StatusLine(
                    s.rcv_statusPackage,
                    if (p.created) s.rcv_packageCreated(state.savedOnPackage) else s.rcv_packageExisting(p.pkg.receivedDate.mmdd(), state.savedOnPackage)
                )
                if (p.isOld) StatusLine("", s.rcv_oldPackage(p.pkg.receivedDate.mmdd()), StatusTone.Warn)
                if (p.labelPhoto == LabelPhotoStatus.Failed) StatusLine("", s.rcv_labelPhotoFailed, StatusTone.Warn)
            }
            is PackageState.LookupFailed, is PackageState.CreateFailed ->
                StatusLine(s.rcv_statusPackage, s.rcv_queryFailed, StatusTone.Error, s.common_retry, onRetryPackage)
        }

        if (state.pkg != PackageState.Idle) {
            val ro = state.returnOrders
            when {
                ro.loading -> StatusLine(s.rcv_statusReturnOrder, s.rcv_recognizing, StatusTone.Busy)
                ro.failed -> StatusLine(s.rcv_statusReturnOrder, s.rcv_queryFailed, StatusTone.Warn)
                ro.candidates.isEmpty() -> StatusLine(s.rcv_statusReturnOrder, s.rcv_noReturnOrder)
                else -> StatusLine(s.rcv_statusReturnOrder, s.rcv_returnOrderRemaining(ro.candidates.joinToString("、") { it.number }, state.unmatchedLines))
            }
        }

        val product = state.product
        when {
            state.recognizingPhotos || product.matching -> StatusLine(s.rcv_statusProduct, s.rcv_recognizing, StatusTone.Busy)
            product.selected != null -> StatusLine(s.rcv_statusProduct, "${product.selected.sku} · ${product.selected.productName}")
            state.customer == null && state.pkg is PackageState.Ready -> StatusLine(s.rcv_statusProduct, s.rcv_customerMissing, StatusTone.Warn)
            product.matches.size > 1 -> StatusLine(s.rcv_statusProduct, s.rcv_productAmbiguous, StatusTone.Warn)
            state.productPhotos > 0 -> StatusLine(s.rcv_statusProduct, s.rcv_notFound, StatusTone.Warn)
        }
    }
}
```

- [ ] **Step 2: 编译**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/ProductCaptureScreen.kt
git commit -m "feat(receiving-entry): product and box capture screen with status panel" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 15: ③ 确认保存页

设计 §4 ③：只显示识别到的内容；客户 / 产品没有时红框「没识别到，请选」，有也能点「改」；状况单选；产品要求时配件「有 / 缺」；拦截项写在按钮上方；两个保存按钮。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ConfirmScreen.kt`

- [ ] **Step 1: 实现**

```kotlin
package com.pda.app.ui.receivingentry

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.AppLanguage
import com.pda.app.ui.i18n.LocalAppLanguage
import com.pda.app.ui.i18n.LocalAppStrings
import com.pda.app.ui.receivingentry.logic.lineLabel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConfirmScreen(
    state: ReceivingEntryUiState,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    onPick: (PickTab) -> Unit,
    onCondition: (String) -> Unit,
    onAccessory: (String, Boolean) -> Unit,
    onRetryUpload: (Long) -> Unit,
    onSave: (NextAction) -> Unit
) {
    val s = LocalAppStrings.current
    val chinese = LocalAppLanguage.current == AppLanguage.Chinese

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_title, onBack = onBack)
        StepBar(current = 2)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.alertPreview?.let { AlertBanner(it) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.rcv_photoSummary(state.photos.size, state.productPhotos, state.boxPhotos, ReceivingEntryViewModel.MAX_PHOTOS),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRetake) { Text(s.rcv_retake) }
            }
            PhotoStrip(state.photos, onDelete = null, onRetry = onRetryUpload, contentPadding = PaddingValues(0.dp))

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.rcv_recognized, style = MaterialTheme.typography.labelLarge)
                    FieldRow(s.rcv_fieldTracking, state.packageRow?.trackingNumber ?: state.label.tracking)
                    FieldRow(s.rcv_fieldPackage, (state.pkg as? PackageState.Ready)?.let { s.rcv_packageNth(it.created, state.savedOnPackage + 1) })
                    FieldRow(
                        s.rcv_fieldCustomer, state.customer?.customer?.name, required = true,
                        actionLabel = if (state.customer == null) s.rcv_pickCustomer else s.rcv_change,
                        onAction = { onPick(PickTab.Customer) }
                    )
                    FieldRow(
                        s.rcv_fieldProduct, state.product.selected?.let { "${it.sku} · ${it.productName}" }, required = true,
                        actionLabel = if (state.product.selected == null) s.rcv_pickProduct else s.rcv_change,
                        onAction = { onPick(PickTab.Product) }
                    )
                    state.serial?.let { FieldRow(s.rcv_fieldSerial, it) }
                    (state.upc ?: state.ean)?.let { FieldRow(s.rcv_fieldUpc, it) }
                    state.returnOrderLine?.let { line ->
                        lineLabel(state.returnOrders.candidates, line.detailId)?.let { (number, index) ->
                            FieldRow(s.rcv_fieldReturnOrder, s.rcv_returnOrderLine(number, index))
                        }
                    }
                }
            }

            if (state.conditions.isNotEmpty()) {
                Text(s.rcv_condition, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.conditions.forEach { c ->
                        FilterChip(selected = state.condition == c.name, onClick = { onCondition(c.name) }, label = { Text(c.label(chinese)) })
                    }
                }
            }

            state.product.accessories?.takeIf { it.confirmRequired }?.let { req ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (state.accessoryError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(12.dp)
                ) {
                    Text(s.rcv_accessories, style = MaterialTheme.typography.labelLarge)
                    req.accessories.forEach { a ->
                        val answer = state.accessoryAnswers[a.id]
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(a.name, modifier = Modifier.weight(1f))
                            FilterChip(selected = answer == true, onClick = { onAccessory(a.id, true) }, label = { Text(s.rcv_accessoryPresent) })
                            Spacer(Modifier.width(8.dp))
                            FilterChip(selected = answer == false, onClick = { onAccessory(a.id, false) }, label = { Text(s.rcv_accessoryMissing) })
                        }
                    }
                }
            }

            state.blockers.map { it.text(s) }.distinct().forEach {
                Text("· $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(4.dp))
        }

        val busyText = when (state.savePhase) {
            SavePhase.Idle -> null
            SavePhase.WaitingUploads -> s.rcv_waitingUploads
            SavePhase.Checking -> s.rcv_checkingAlerts
            SavePhase.Saving, SavePhase.Verifying -> s.rcv_saving
        }
        val canSave = state.blockers.isEmpty() && busyText == null
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { onSave(NextAction.NextPackage) }, enabled = canSave, modifier = Modifier.weight(1f).height(52.dp)) {
                Text(s.rcv_saveNextPackage)
            }
            Button(onClick = { onSave(NextAction.NextUnit) }, enabled = canSave, modifier = Modifier.weight(1f).height(52.dp)) {
                Text(busyText ?: s.rcv_saveNextUnit)
            }
        }
    }
}

/** 一行字段。required 且没值：红框 + 「没识别到，请选」，整行可点。 */
@Composable
private fun FieldRow(label: String, value: String?, required: Boolean = false, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    val s = LocalAppStrings.current
    val missing = required && value == null
    val base = Modifier.fillMaxWidth().heightIn(min = 40.dp)
    val decorated = if (missing && onAction != null) {
        base.border(1.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(8.dp)).clickable(onClick = onAction)
    } else base
    Row(decorated.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(88.dp))
        Text(
            value ?: if (missing) s.rcv_needPick else "—",
            color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (missing) FontWeight.Normal else FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}
```

- [ ] **Step 2: 编译**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/ConfirmScreen.kt
git commit -m "feat(receiving-entry): confirm screen with condition, accessories and blockers" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 16: ③a 补选客户 / 产品页

设计 §4 ③a：两个标签；客户能不能改按 `customerLock` 显示；产品只列该客户启用的，找不到提示去网页端新增。

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/PickScreen.kt`

- [ ] **Step 1: 实现**

```kotlin
package com.pda.app.ui.receivingentry

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.LocalAppStrings

@Composable
fun PickScreen(
    state: ReceivingEntryUiState,
    customers: List<ActiveCustomer>,
    initialTab: PickTab,
    onBack: () -> Unit,
    onTab: (PickTab) -> Unit,
    onPickCustomer: (ActiveCustomer) -> Unit,
    onPickProduct: (ProductCandidate) -> Unit
) {
    val s = LocalAppStrings.current
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var query by rememberSaveable(tab) { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_pickTitle, onBack = onBack)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickTab.entries.forEach { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { tab = t; onTab(t) },
                        label = { Text(if (t == PickTab.Customer) s.rcv_tabCustomer else s.rcv_tabProduct) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(if (tab == PickTab.Customer) s.rcv_searchCustomer else s.rcv_searchProduct) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            when (tab) {
                PickTab.Customer -> CustomerList(state, customers, query.trim(), onPickCustomer, Modifier.weight(1f))
                PickTab.Product -> ProductList(state, query.trim(), onPickProduct, onRetry = { onTab(PickTab.Product) }, Modifier.weight(1f))
            }
        }
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp)) { Text(s.rcv_ok) }
    }
}

@Composable
private fun CustomerList(
    state: ReceivingEntryUiState,
    customers: List<ActiveCustomer>,
    query: String,
    onPick: (ActiveCustomer) -> Unit,
    modifier: Modifier
) {
    val s = LocalAppStrings.current
    val lock = state.pick.customerLock
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (lock) {
            CustomerLock.Unknown, CustomerLock.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(s.rcv_customerChecking, style = MaterialTheme.typography.bodySmall)
            }
            CustomerLock.Locked -> Text(s.rcv_customerLocked, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            CustomerLock.Allowed -> if (state.packageCustomer != null) {
                Text(s.rcv_customerWillChange, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
        val list = customers.filter { query.isEmpty() || it.code.contains(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true) }
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.id }) { c ->
                PickRow(
                    main = "${c.code} · ${c.name}",
                    sub = null,
                    selected = c.id == state.customer?.customer?.id,
                    enabled = lock == CustomerLock.Allowed,
                    onClick = { onPick(c) }
                )
            }
        }
    }
}

@Composable
private fun ProductList(
    state: ReceivingEntryUiState,
    query: String,
    onPick: (ProductCandidate) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier
) {
    val s = LocalAppStrings.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            state.customer == null -> Text(s.rcv_selectCustomerFirst, color = MaterialTheme.colorScheme.error)
            state.pick.productsLoading -> CircularProgressIndicator(Modifier.size(24.dp))
            state.pick.productsFailed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.rcv_queryFailed, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text(s.common_retry) }
            }
            else -> {
                val list = state.pick.products.filter {
                    query.isEmpty() || it.sku.contains(query, ignoreCase = true) || it.productName.contains(query, ignoreCase = true)
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it.productId }) { p ->
                        PickRow(main = p.sku, sub = p.productName, selected = p.productId == state.product.selected?.productId, enabled = true, onClick = { onPick(p) })
                    }
                }
            }
        }
        Text(s.rcv_productNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PickRow(main: String, sub: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(main, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        HorizontalDivider()
    }
}
```

- [ ] **Step 2: 编译**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/PickScreen.kt
git commit -m "feat(receiving-entry): pick customer and product screen" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 17: 流程导航、弹窗、首页入口、登录后补关批次

**Files:**
- Create: `app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryFlow.kt`
- Modify: `app/src/main/kotlin/com/pda/app/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/home/HomeUiState.kt`、`HomeViewModel.kt`、`HomeScreen.kt`
- Modify: `app/src/main/kotlin/com/pda/app/ui/login/LoginViewModel.kt`

- [ ] **Step 1: 新建 `ReceivingEntryFlow.kt`**

```kotlin
package com.pda.app.ui.receivingentry

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pda.app.ui.i18n.LocalAppStrings
import kotlinx.coroutines.launch

/**
 * 收货录入的外壳：一个 ViewModel（外层路由 `receiving-entry/{warehouseId}` 作用域），
 * 里面嵌套 NavHost 放四个页面；事件、提示、弹窗都在这一层处理，换页不丢。
 */
@Composable
fun ReceivingEntryFlow(onExit: () -> Unit, viewModel: ReceivingEntryViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val strings by rememberUpdatedState(LocalAppStrings.current)
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { e ->
            when (e) {
                EntryEvent.GoProduct -> nav.popBackStack("product", inclusive = false)
                EntryEvent.GoLabel -> nav.popBackStack("label", inclusive = false)
                is EntryEvent.OpenPick -> nav.navigate("pick/${e.tab.name}") { launchSingleTop = true }
                is EntryEvent.Message -> scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(e.message.text(strings))
                }
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        NavHost(navController = nav, startDestination = "label", modifier = Modifier.padding(padding)) {
            composable("label") {
                LabelCaptureScreen(
                    onBack = onExit,
                    onCaptured = { file ->
                        viewModel.onLabelCaptured(file)
                        nav.navigate("product") { launchSingleTop = true }
                    },
                    onManual = { tracking ->
                        viewModel.startManual(tracking)
                        nav.navigate("product") { launchSingleTop = true }
                    }
                )
            }
            composable("product") {
                ProductCaptureScreen(
                    state = state,
                    onDiscard = {
                        viewModel.discardUnit()
                        nav.popBackStack("label", inclusive = false)
                    },
                    onPhoto = viewModel::onPhotoCaptured,
                    onCategory = viewModel::setCategory,
                    onDeletePhoto = viewModel::deletePhoto,
                    onRetryUpload = viewModel::retryUpload,
                    onRetakeLabel = { nav.popBackStack("label", inclusive = false) },
                    onRetryPackage = viewModel::retryPackage,
                    onConfirm = { nav.navigate("confirm") { launchSingleTop = true } }
                )
            }
            composable("confirm") {
                ConfirmScreen(
                    state = state,
                    onBack = { nav.popBackStack() },
                    onRetake = { nav.popBackStack("product", inclusive = false) },
                    onPick = { tab ->
                        viewModel.openPick(tab)
                        nav.navigate("pick/${tab.name}") { launchSingleTop = true }
                    },
                    onCondition = viewModel::selectCondition,
                    onAccessory = viewModel::answerAccessory,
                    onRetryUpload = viewModel::retryUpload,
                    onSave = viewModel::save
                )
            }
            composable(
                route = "pick/{tab}",
                arguments = listOf(navArgument("tab") { type = NavType.StringType })
            ) { entry ->
                val tab = entry.arguments?.getString("tab")?.let { runCatching { PickTab.valueOf(it) }.getOrNull() } ?: PickTab.Customer
                PickScreen(
                    state = state,
                    customers = customers,
                    initialTab = tab,
                    onBack = { nav.popBackStack() },
                    onTab = viewModel::onPickTab,
                    onPickCustomer = viewModel::pickCustomer,
                    onPickProduct = viewModel::pickProduct
                )
            }
        }
    }

    EntryDialogs(state, viewModel)
}

@Composable
private fun EntryDialogs(state: ReceivingEntryUiState, vm: ReceivingEntryViewModel) {
    val s = LocalAppStrings.current
    when (val d = state.dialog) {
        null -> Unit
        is EntryDialog.Alerts -> AlertsDialog(d.prompts, onAck = vm::acknowledgeAlerts, onDismiss = vm::dismissAlerts)
        is EntryDialog.SerialFound -> AlertDialog(
            onDismissRequest = {},
            title = { Text(s.rcv_uncertainTitle) },
            text = { Text(s.rcv_serialAlreadyThere(d.unit.createdAt.hhmm())) },
            confirmButton = { Button(onClick = { vm.answerSerialFound(true) }) { Text(s.rcv_yesNext) } },
            dismissButton = { TextButton(onClick = { vm.answerSerialFound(false) }) { Text(s.rcv_no) } }
        )
        EntryDialog.SerialQueryFailed -> AlertDialog(
            onDismissRequest = {},
            title = { Text(s.rcv_uncertainTitle) },
            text = { Text(s.rcv_unitsQueryFailed) },
            confirmButton = { Button(onClick = vm::retrySerialCheck) { Text(s.common_retry) } }
        )
        is EntryDialog.NoSerial -> NoSerialDialog(
            dialog = d,
            busy = state.savePhase == SavePhase.Saving,
            onSavedNext = vm::confirmUncertainSaved,
            onResave = { vm.resaveUncertain(null) },
            onRefresh = vm::refreshUncertain,
            onWithoutReturnOrder = { vm.resaveUncertain(false) }
        )
    }
}
```

- [ ] **Step 2: 首页「收货录入」磁贴（按权限显示）**

`HomeUiState.kt` 的 `HomeUiState` 加一个字段：

```kotlin
data class HomeUiState(
    val userFullName: String = "",
    val warehouseState: WarehouseState = WarehouseState.Loading,
    val selectedWarehouse: WarehouseDto? = null,
    /** 同时有 receiving 和 dock-receiving 页面权限（设计 §8）。 */
    val canUseReceivingEntry: Boolean = false
)
```

`HomeViewModel.kt`：import 加 `import com.pda.app.data.session.PagePermissions`，`_uiState` 初始值改成：

```kotlin
    private val _uiState = MutableStateFlow(
        HomeUiState(
            userFullName = sessionManager.session.value?.user?.fullName ?: "",
            canUseReceivingEntry = PagePermissions.canUseReceivingEntry(sessionManager.session.value?.user)
        )
    )
```

`HomeScreen.kt`：

1. 函数参数在 `onNavigateToReceiveReport` 后加 `onNavigateToReceivingEntry: (Int) -> Unit,`。
2. import 加 `import androidx.compose.material.icons.filled.QrCodeScanner`。
3. 把「功能磁贴行」整段（`// 功能磁贴行：Dock Receive + 预留` 开始的 `Row { ... }`）替换成两行：

```kotlin
            // 功能磁贴：第一行收货（码头收货 / 收货录入），第二行报表（收货报表 / 预留给「我的收货」）
            val goWith: ((Int) -> Unit) -> Unit = { navigate ->
                val wh = uiState.selectedWarehouse
                if (wh == null) {
                    scope.launch { snackbarHostState.showSnackbar(strings.home_selectWarehouseFirst) }
                } else {
                    navigate(wh.id)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                ActionTile(
                    label = strings.home_dockReceive,
                    icon = Icons.Default.MoveToInbox,
                    enabled = uiState.selectedWarehouse != null,
                    modifier = Modifier.weight(1f)
                ) { goWith(onNavigateToDockReceiving) }
                if (uiState.canUseReceivingEntry) {
                    ActionTile(
                        label = strings.home_receivingEntry,
                        icon = Icons.Default.QrCodeScanner,
                        enabled = uiState.selectedWarehouse != null,
                        modifier = Modifier.weight(1f)
                    ) { goWith(onNavigateToReceivingEntry) }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                ActionTile(
                    label = strings.home_receiveReport,
                    icon = Icons.Default.Assessment,
                    enabled = uiState.selectedWarehouse != null,
                    modifier = Modifier.weight(1f)
                ) { goWith(onNavigateToReceiveReport) }
                Spacer(Modifier.weight(1f))
            }
```

- [ ] **Step 3: `MainActivity` 加路由**

import 加：

```kotlin
import com.pda.app.ui.receivingentry.ReceivingEntryFlow
```

`HomeScreen(...)` 调用里加参数：

```kotlin
                                onNavigateToReceivingEntry = { warehouseId ->
                                    navController.navigate("receiving-entry/$warehouseId")
                                }
```

在 `composable("receive-report/{warehouseId}")` 之前加：

```kotlin
                        composable(
                            route = "receiving-entry/{warehouseId}",
                            arguments = listOf(navArgument("warehouseId") { type = NavType.StringType })
                        ) {
                            ReceivingEntryFlow(onExit = { navController.popBackStack() })
                        }
```

- [ ] **Step 4: 登录成功后补关批次**

`LoginViewModel.kt`：

1. import 加 `import com.pda.app.data.session.PendingBatchCloser`。
2. 构造参数在 `customerDirectory` 后加 `private val pendingBatchCloser: PendingBatchCloser`。
3. `viewModelScope.launch { customerDirectory.ensureLoaded() }` 下一行加：

```kotlin
                        // 上次退出收货录入时没关掉的批次（断网 / 杀进程），登录后补关（设计 §6.1 第 6 点）。
                        pendingBatchCloser.closeAllInBackground()
```

- [ ] **Step 5: 编译 + 全部单测**

Run: `.\gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL。

Run: `.\gradlew.bat testDebugUnitTest`
Expected: 全部 PASS。

Run: `.\gradlew.bat lint`
Expected: 没有新增 Error（Warning 可以有）。

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/kotlin/com/pda/app/ui/receivingentry/ReceivingEntryFlow.kt app/src/main/kotlin/com/pda/app/MainActivity.kt app/src/main/kotlin/com/pda/app/ui/home app/src/main/kotlin/com/pda/app/ui/login/LoginViewModel.kt
git commit -m "feat(receiving-entry): flow navigation, dialogs, home tile and batch cleanup on login" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 18: 真机验收

单测覆盖不了相机、ML Kit、真实后端。用测试账号在 PDA 上逐条走一遍，结果记在 PR 描述里。

**Files:** 无代码改动。

- [ ] **Step 1: 装到手机**

Run: `.\gradlew.bat installDebug`
Expected: Installed on 1 device。

- [ ] **Step 2: 按清单逐条验**

| # | 操作 | 期望 |
|---|---|---|
| 1 | 没有 receiving 或 dock-receiving 权限的账号登录 | 首页没有「收货录入」 |
| 2 | 有权限的账号，点「收货录入」 | 直接是相机，步骤条在 ① |
| 3 | 拍一张 UPS 面单 | 立刻进 ②；状态面板 Tracking「识别中…」→ 显示单号和承运商；包裹显示「码头已收 / 新建」 |
| 4 | ② 继续拍产品标签（不等后台） | 缩略图出现、转圈后消失；产品行显示 SKU |
| 5 | 切「外箱」拍一张 | 缩略图左下角「外箱」；产品识别不变 |
| 6 | 拍满 10 张 | 快门和「相册」变灰 |
| 7 | 「相册」选一张图 | 和拍照一样加入 |
| 8 | 关 Wi-Fi 拍一张 → 开 Wi-Fi 点红色缩略图 | 失败显示重试图标；点击后重新上传成功 |
| 9 | ③ 客户没识别到 | 红框「没识别到，请选」，点进 ③a 选客户；回 ③ 产品自动重查 |
| 10 | ③a 对已经收过件的包裹改客户 | 提示「这个包裹已经收过货，改客户请到网页端」，列表不能点 |
| 11 | 产品对不上，③a 手选一个别的产品 | ③ 的 UPC 行消失；没有 SN 时按钮上方出现「条码对不上所选产品…」 |
| 12 | 产品要求配件 | 配件区出现，每项「有 / 缺」；没点完不能保存 |
| 13 | 后台给这个运单建一条收货提醒，点保存 | 先显示「检查收货提醒…」，弹提醒；点「知道了」后保存成功，网页端提醒已处理 |
| 14 | 「保存，下一件」 | 提示「已保存」，回 ②，包裹行「本次已收 1 件」 |
| 15 | 「保存，换包裹」 | 回 ①，相机就绪 |
| 16 | 手动输入一个系统里没有的 Tracking | 新建包裹；网页端能看到这个包裹，没有面单照片 |
| 17 | 退出收货录入 | 网页端本次自动建的批次变成已关闭 |
| 18 | 保存时拔网线 / 关 Wi-Fi 让请求超时 | 出现「网络超时，不确定这件是否已保存」核对窗口；按提示操作后网页端单件不重复 |
| 19 | 中文 / 英文 / 西班牙文各切一次 | 所有收货录入文字都跟着变，没有空白或英文残留 |
| 20 | 码头收货拍照入库一次 | 和改动前一样（共用相机没有破坏原功能） |

- [ ] **Step 3: 记录**

不符合期望的条目开 issue 或在本分支修，修完重跑对应条目。

---

## 设计覆盖对照（本计划部分）

| 设计条目 | 任务 |
|---|---|
| §4 ① 进来是相机、拍一张就开始、手动输入 Tracking | 13、7 |
| §4 ② 产品 / 外箱、每件最多 10 张、相册、缩略图删 / 重传、状态面板、不等后台 | 1、14、7、8 |
| §4 ③ 只显示识别到的、红框补选、「改」、状况单选、配件有 / 缺、拦截项、两个保存按钮 | 15、5、10 |
| §4 ③a 选客户写回包裹、已收过件不能改、逐页查单件、产品只列该客户的 | 16、7、9 |
| §6.1 识别链复用（AI 优先、条码兜底、FedEx 长码、客户要 id） | 3、7 |
| §6.1 查 / 建包裹、重试、旧包裹提示、面单照片挂不上的提示 | 7、14（逻辑在第 ① 份 Task 18） |
| §6.1 第 4 点客户优先级 | 7 |
| §6.1 第 5 点本次已收件数、换包裹清零 | 5、7、10 |
| §6.1 第 6 点退出关批、进入 / 登录后补关 | 7、17 |
| §6.2 所有条码 + 格式、外箱不识别、合并、自动选产品、手选条码处理 | 2、5、7、8、9 |
| §6.3 退货单候选、自动匹配行、保存后本地标记 / 刷新、「退货单没挂上」 | 5、7、10、11 |
| §6.4 状况选项、AI 预选、员工点过不覆盖、中文显示 nameZh | 7、8、15 |
| §6.5 等上传完成、客户冲突改用包裹客户并重查、按钮文字随阶段变 | 7、10、15 |
| §6.5 结果不确定 / 核对窗口全部按钮 | 7、11、12、17 |
| §6.6 每类失败的提示和打开哪个补选、作废换包裹 | 7、10、12 |
| §6.7 横幅预览、保存前确认、「知道了」、W 的说明、acknowledge | 7、10、12、17 |
| §8 首页入口按权限显示 | 17 |
| §9 Compose / Hilt / 相机复用 / 三种语言 | 1、4、17 |

首页「今日我的收货」卡片、「我的收货」页和磁贴在第 ③ 份计划 `2026-12-03-my-receiving-stats.md`。

