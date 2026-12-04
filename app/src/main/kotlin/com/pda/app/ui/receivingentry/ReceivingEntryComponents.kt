package com.pda.app.ui.receivingentry

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.BrokenImage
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.ReceivingAlertInfo
import com.pda.app.ui.i18n.LocalAppStrings
import com.pda.app.ui.receivingentry.logic.AlertPrompt
import com.pda.app.ui.receivingentry.logic.AlertRole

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

/** 缩略图解码尺寸（最长边像素），按 EXIF 转正，和查看器共用缓存（[rememberPhotoBitmap]）。 */
private const val THUMB_EDGE_PX = 256

/** 一张照片：上传中转圈，失败显示重试图标；点它打开查看器（在查看器里重传 / 旋转 / 删除）。 */
@Composable
fun PhotoThumb(photo: UnitPhoto, onOpen: () -> Unit) {
    val s = LocalAppStrings.current
    val bmp = rememberPhotoBitmap(photo.file, THUMB_EDGE_PX)
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onOpen)
    ) {
        when (bmp) {
            is PhotoBitmap.Ready -> Image(bmp.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            PhotoBitmap.Failed -> Icon(
                Icons.Default.BrokenImage, contentDescription = s.rcv_photoUnreadable,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp).align(Alignment.Center)
            )
            PhotoBitmap.Loading -> Unit
        }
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
    }
}

/** ③ 的缩略图一行；点一张在查看器里打开它。 */
@Composable
fun PhotoStrip(
    photos: List<UnitPhoto>,
    onOpen: (Long) -> Unit,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp)
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = contentPadding) {
        items(photos, key = { it.id }) { p ->
            PhotoThumb(p, onOpen = { onOpen(p.id) })
        }
    }
}

enum class StatusTone { Normal, Busy, Warn, Error }

/**
 * ② 状态面板的一行：标签 · 值 · 可选按钮（重试 / 重拍面单）。
 * 标签不折行（大字体下宽度跟着字变，最少 72dp）；值只占一行，面板高度不随结果跳。
 */
@Composable
fun StatusLine(label: String, value: String, tone: StatusTone = StatusTone.Normal, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    val color = when (tone) {
        StatusTone.Normal, StatusTone.Busy -> MaterialTheme.colorScheme.onSurface
        StatusTone.Warn -> MaterialTheme.colorScheme.tertiary
        StatusTone.Error -> MaterialTheme.colorScheme.error
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val rowWidth = maxWidth
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            RowLabel(label, rowWidth = rowWidth, minWidth = 72.dp, style = MaterialTheme.typography.bodySmall)
            if (tone == StatusTone.Busy) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(value, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(actionLabel) }
            }
        }
    }
}

/**
 * 「标签 · 值」行（② 状态面板、③ 已识别区）的标签：不折行，至少 [minWidth]，最多整行的 40%，
 * 再长就省略号截断，大字体 / 西语长标签时值至少还有六成宽度。
 */
@Composable
fun RowLabel(text: String, rowWidth: Dp, minWidth: Dp, style: TextStyle) {
    val max = rowWidth * 0.4f
    Text(
        text,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        softWrap = false,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(min = minOf(minWidth, max), max = max).padding(end = 8.dp)
    )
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
 * - 默认 / 新单件 / 查询失败：「已保存」「重新保存」（没查到单件列表时禁用）「刷新」；
 * - 很可能已存上：「已保存」（主按钮）「不挂退货单保存」；
 * - 说明不了：同上两个按钮，都不设主按钮。
 * 「已保存」按成功处理，之后去哪按员工当初点的「下一件」（回 ②）还是「保存」（回 ①）。
 */
@Composable
fun NoSerialDialog(
    dialog: EntryDialog.NoSerial,
    busy: Boolean,
    onAlreadySaved: () -> Unit,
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
                        Button(onClick = onAlreadySaved, enabled = !busy) { Text(s.rcv_alreadySaved) }
                        TextButton(onClick = onWithoutReturnOrder, enabled = !busy) { Text(s.rcv_saveWithoutReturnOrder) }
                    }
                    is UncertainHint.Neutral -> {
                        OutlinedButton(onClick = onAlreadySaved, enabled = !busy) { Text(s.rcv_alreadySaved) }
                        OutlinedButton(onClick = onWithoutReturnOrder, enabled = !busy) { Text(s.rcv_saveWithoutReturnOrder) }
                    }
                    else -> {
                        OutlinedButton(onClick = onAlreadySaved, enabled = !busy) { Text(s.rcv_alreadySaved) }
                        OutlinedButton(onClick = onResave, enabled = !busy && dialog.units != null) { Text(s.rcv_resave) }
                        TextButton(onClick = onRefresh, enabled = !busy) { Text(s.rcv_refresh) }
                    }
                }
            }
        }
    )
}
