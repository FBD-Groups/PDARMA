package com.pda.app.ui.receivingentry

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    onRotatePhoto: (Long) -> Unit,
    onRetryUpload: (Long) -> Unit,
    onPhotoNoticeShown: () -> Unit,
    onRetakeLabel: () -> Unit,
    onRetryPackage: () -> Unit,
    onRetryReturnOrders: () -> Unit,
    onConfirm: () -> Unit
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var askDiscard by remember { mutableStateOf(false) }
    var askRetakeLabel by remember { mutableStateOf(false) }
    // 「相册」= 这一件已拍的照片（全屏查看器），不是手机相册。
    var viewerOpen by rememberSaveable { mutableStateOf(false) }
    // 查看器关着时到达的照片提示不再留着（同 ③）。
    LaunchedEffect(viewerOpen, state.photoNotice) {
        if (!viewerOpen && state.photoNotice != null) onPhotoNoticeShown()
    }
    // 重拍面单会换包裹，这一件的照片跟着丢：有照片时先确认。
    val retakeLabel: () -> Unit = {
        if (state.photos.isEmpty()) onRetakeLabel() else askRetakeLabel = true
    }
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
    // 客户不一致的确认还没回答：不能拍产品（设置页设计 §3.5）。
    val canShoot = !full && !state.awaitingFixedConfirm
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = Color.Black.copy(alpha = 0.4f),
        labelColor = Color.White,
        selectedContainerColor = MaterialTheme.colorScheme.primary,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
    )

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_title, onBack = back, trailing = fixedCustomerTrailing(state.fixedCustomer))
        StepBar(current = 1)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CameraCapture(
                modifier = Modifier.fillMaxSize(),
                onPhotoCaptured = onPhoto,
                captureEnabled = canShoot,
                controls = { shutter ->
                    // 三等分：快门永远在正中，左边「相册（N）」，右边空着（张数在相册按钮的角标上）。
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            AlbumButton(
                                count = state.photos.size,
                                uploadFailed = state.photos.any { it.upload is UploadState.Failed },
                                onClick = { viewerOpen = true }
                            )
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { shutter() }
                        Spacer(Modifier.weight(1f))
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
        // 拍照前后版面不变：不再在相机下面加张数和缩略图，照片在「相册」里看。
        StatusPanel(state, retakeLabel, onRetryPackage, onRetryReturnOrders)
        Button(
            onClick = onConfirm,
            enabled = state.photos.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 52.dp)
        ) { Text(s.rcv_goConfirm(state.photos.size), maxLines = 2, textAlign = TextAlign.Center) }
    }

    if (viewerOpen) {
        PhotoViewer(
            photos = state.photos,
            startPhotoId = state.photos.lastOrNull()?.id,
            actionsEnabled = true,
            onRotate = onRotatePhoto,
            onDelete = onDeletePhoto,
            onRetry = onRetryUpload,
            onDismiss = { viewerOpen = false },
            onAddFromGallery = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            canAdd = canShoot,
            notice = state.photoNotice?.text(s),
            onNoticeShown = onPhotoNoticeShown
        )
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

    if (askRetakeLabel) {
        AlertDialog(
            onDismissRequest = { askRetakeLabel = false },
            title = { Text(s.rcv_retakeLabelTitle) },
            text = { Text(s.rcv_retakeLabelBody) },
            confirmButton = {
                TextButton(onClick = { askRetakeLabel = false; onRetakeLabel() }) {
                    Text(s.rcv_retakeLabel, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { askRetakeLabel = false }) { Text(s.common_cancel) } }
        )
    }
}

/**
 * 「相册」：打开这一件已拍照片的查看器；右上角角标是张数。没拍也能点，查看器里可以从手机相册添加。
 * 有照片没传上时角标变红、带警告图标（② 上不再有缩略图显示失败状态）。
 */
@Composable
private fun AlbumButton(count: Int, uploadFailed: Boolean, onClick: () -> Unit) {
    val s = LocalAppStrings.current
    BadgedBox(
        badge = {
            when {
                uploadFailed -> Badge(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.semantics { contentDescription = s.rcv_blockPhotoUpload }
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(12.dp))
                    Text("$count")
                }
                count > 0 -> Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) { Text("$count") }
            }
        }
    ) {
        FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
            Icon(Icons.Default.PhotoLibrary, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text(s.rcv_gallery, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 后台查询进度：不挡操作，员工继续拍（设计 §4 ②）。
 * Tracking / 包裹 / 退货单 / 产品四行一直都在（没结果时显示中性占位），相机高度不随结果跳；
 * 提醒横幅、旧包裹等警告会多出几行，面板封顶约三成屏高、里面滚动，不会把相机挤没。
 */
@Composable
private fun StatusPanel(state: ReceivingEntryUiState, onRetakeLabel: () -> Unit, onRetryPackage: () -> Unit, onRetryReturnOrders: () -> Unit) {
    val s = LocalAppStrings.current
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.32f).coerceAtLeast(120f).dp
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        state.alertPreview?.let { AlertBanner(it) }

        val label = state.label
        when {
            label.recognizing -> StatusLine(s.rcv_statusTracking, s.rcv_recognizing, StatusTone.Busy)
            label.failed -> StatusLine(s.rcv_statusTracking, s.rcv_trackingNotRecognized, StatusTone.Error, s.rcv_retakeLabel, onRetakeLabel)
            label.tracking != null -> StatusLine(s.rcv_statusTracking, listOf(label.tracking, label.carrier).filter { it.isNotBlank() }.joinToString(" · "))
            else -> StatusLine(s.rcv_statusTracking, s.rcv_statusPending)
        }

        when (val p = state.pkg) {
            PackageState.Idle -> StatusLine(s.rcv_statusPackage, s.rcv_statusPending)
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

        val ro = state.returnOrders
        when {
            state.pkg == PackageState.Idle -> StatusLine(s.rcv_statusReturnOrder, s.rcv_statusPending)
            ro.loading -> StatusLine(s.rcv_statusReturnOrder, s.rcv_recognizing, StatusTone.Busy)
            // 查失败时 ③ 不会出现「下一件」：给「重试」，同一包裹的多件退货单还能接着收。
            ro.failed -> StatusLine(s.rcv_statusReturnOrder, s.rcv_queryFailed, StatusTone.Warn, s.common_retry, onRetryReturnOrders)
            ro.candidates.isEmpty() -> StatusLine(s.rcv_statusReturnOrder, s.rcv_noReturnOrder)
            else -> StatusLine(s.rcv_statusReturnOrder, s.rcv_returnOrderRemaining(ro.candidates.joinToString("、") { it.number }, state.unmatchedLines))
        }

        val product = state.product
        when {
            state.recognizingPhotos || product.matching -> StatusLine(s.rcv_statusProduct, s.rcv_recognizing, StatusTone.Busy)
            product.selected != null -> StatusLine(s.rcv_statusProduct, "${product.selected.sku} · ${product.selected.productName}")
            // 固定客户时不叫员工去选客户（客户只会是 A），只提示在等包裹 / 等确认。
            state.customer == null && state.pkg is PackageState.Ready ->
                if (state.fixedCustomer != null) StatusLine(s.rcv_statusProduct, s.rcv_fixedWaitingPackage)
                else StatusLine(s.rcv_statusProduct, s.rcv_customerMissing, StatusTone.Warn)
            product.matches.size > 1 -> StatusLine(s.rcv_statusProduct, s.rcv_productAmbiguous, StatusTone.Warn)
            state.productPhotos > 0 -> StatusLine(s.rcv_statusProduct, s.rcv_notFound, StatusTone.Warn)
            else -> StatusLine(s.rcv_statusProduct, s.rcv_statusWaitingPhoto)
        }
    }
}
