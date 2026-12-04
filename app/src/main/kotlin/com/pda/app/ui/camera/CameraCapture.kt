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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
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

    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var hasPermission by remember { mutableStateOf(granted()) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    // 员工可能去系统设置里开 / 关了权限再回来：每次回到前台重新查一次。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { hasPermission = granted() }
    if (!hasPermission) {
        // 没有相机权限也照样放 controls：② 的「相册」不需要相机权限。快门禁用。
        // 黑底和预览区一致，controls 里的白字（比如 ② 的张数）才看得见。
        Box(modifier = modifier.background(Color.Black)) {
            Text(
                LocalAppStrings.current.dock_cameraPermission,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(16.dp)
            )
            controls { ShutterButton(ready = false, enabled = false, onClick = {}) }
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
