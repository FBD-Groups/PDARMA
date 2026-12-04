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
    var askRetakeLabel by remember { mutableStateOf(false) }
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
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = canShoot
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
            Text(
                s.rcv_photoSummary(state.photos.size, state.productPhotos, state.boxPhotos, ReceivingEntryViewModel.MAX_PHOTOS),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            PhotoStrip(state.photos, onDelete = onDeletePhoto, onRetry = onRetryUpload)
        }
        StatusPanel(state, retakeLabel, onRetryPackage)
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
            // 固定客户时不叫员工去选客户（客户只会是 A），只提示在等包裹 / 等确认。
            state.customer == null && state.pkg is PackageState.Ready ->
                if (state.fixedCustomer != null) StatusLine(s.rcv_statusProduct, s.rcv_fixedWaitingPackage)
                else StatusLine(s.rcv_statusProduct, s.rcv_customerMissing, StatusTone.Warn)
            product.matches.size > 1 -> StatusLine(s.rcv_statusProduct, s.rcv_productAmbiguous, StatusTone.Warn)
            state.productPhotos > 0 -> StatusLine(s.rcv_statusProduct, s.rcv_notFound, StatusTone.Warn)
        }
    }
}
