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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.ui.i18n.LocalAppStrings
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 固定客户标签：放在顶栏右侧，锁形图标 + 客户名，只显示、不能点（设置页设计 §3.1）。
 * 不另占一行，给相机多留空间；读屏时念「固定客户：A」。
 */
@Composable
fun FixedCustomerChip(customer: CustomerRef) {
    val label = LocalAppStrings.current.rcv_fixedCustomerBanner(customer.name)
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .widthIn(max = 200.dp)
            .clearAndSetSemantics { contentDescription = label }
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                customer.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 顶栏 trailing：有固定客户时显示 [FixedCustomerChip]，「全部」时为 null（不占位）。 */
fun fixedCustomerTrailing(customer: CustomerRef?): (@Composable () -> Unit)? =
    customer?.let { c -> { FixedCustomerChip(c) } }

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
                    is UncertainHint.Neutral -> Text(h.message.ifBlank { s.rcv_uncertainNoReason })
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
