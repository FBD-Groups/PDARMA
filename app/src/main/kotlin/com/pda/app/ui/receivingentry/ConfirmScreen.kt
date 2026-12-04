package com.pda.app.ui.receivingentry

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.AppLanguage
import com.pda.app.ui.i18n.LocalAppLanguage
import com.pda.app.ui.i18n.LocalAppStrings
import com.pda.app.ui.receivingentry.logic.lineLabel
import com.pda.app.ui.theme.PdaTheme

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
    onRotatePhoto: (Long) -> Unit,
    onDeletePhoto: (Long) -> Unit,
    onPhotoNoticeShown: () -> Unit,
    onRetryReturnOrders: () -> Unit,
    onSave: (NextAction) -> Unit
) {
    val s = LocalAppStrings.current
    val chinese = LocalAppLanguage.current == AppLanguage.Chinese
    // 保存 / 核对在途时不能离开 ③：结果回来要落在这一件上（返回、补拍、补选都先挡住）。
    val busy = state.savePhase != SavePhase.Idle
    BackHandler(enabled = busy) {}
    // 点缩略图打开的照片查看器（和 ② 的「相册」是同一个）；null = 关着。
    var viewerPhoto by rememberSaveable { mutableStateOf<Long?>(null) }
    // 查看器关着时到达的照片提示（比如关掉后旋转才失败）不再留着，免得下次打开时提示过时的事。
    LaunchedEffect(viewerPhoto, state.photoNotice) {
        if (viewerPhoto == null && state.photoNotice != null) onPhotoNoticeShown()
    }
    val blockerTexts = state.blockers.map { it.text(s, fixedCustomer = state.fixedCustomer != null) }.distinct()

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_title, onBack = if (busy) null else onBack, trailing = fixedCustomerTrailing(state.fixedCustomer))
        StepBar(current = 2)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.alertPreview?.let { AlertBanner(it) }

            // 回 ② 补拍的入口是底部按钮行的「重新拍照」，不会随内容滚走。
            Text(
                s.rcv_photoSummary(state.photos.size, state.productPhotos, state.boxPhotos, ReceivingEntryViewModel.MAX_PHOTOS),
                style = MaterialTheme.typography.labelLarge
            )
            PhotoStrip(state.photos, onOpen = { viewerPhoto = it }, contentPadding = PaddingValues(0.dp))

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.rcv_recognized, style = MaterialTheme.typography.labelLarge)
                    FieldRow(s.rcv_fieldTracking, state.packageRow?.trackingNumber ?: state.label.tracking)
                    FieldRow(s.rcv_fieldPackage, (state.pkg as? PackageState.Ready)?.let { s.rcv_packageNth(it.created, state.savedOnPackage + 1) })
                    // 固定客户时客户行只显示，不能改（设置页设计 §3.6）；还没定客户时显示中性的「等待包裹」，不叫员工去选。
                    val customerEditable = state.fixedCustomer == null
                    FieldRow(
                        s.rcv_fieldCustomer,
                        state.customer?.customer?.name ?: if (customerEditable) null else s.rcv_fixedWaitingPackage,
                        required = customerEditable,
                        actionLabel = if (!customerEditable) null else if (state.customer == null) s.rcv_pickCustomer else s.rcv_change,
                        actionEnabled = !busy,
                        onAction = if (customerEditable) ({ onPick(PickTab.Customer) }) else null
                    )
                    FieldRow(
                        s.rcv_fieldProduct, state.product.selected?.let { "${it.sku} · ${it.productName}" }, required = true,
                        actionLabel = if (state.product.selected == null) s.rcv_pickProduct else s.rcv_change,
                        actionEnabled = !busy,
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

            // 第一条拦截原因固定在底部按钮上方（不会随内容滚走），其余的在这里。
            blockerTexts.drop(1).forEach {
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
        // 退货单候选还在查：先不让存。否则存出去没挂退货单行，或者候选一到按钮从两个变三个，点到「下一件」上。
        val returnOrdersLoading = state.returnOrders.loading
        val canSave = state.blockers.isEmpty() && busyText == null && !returnOrdersLoading
        // 固定区：不随内容滚动。为什么不能存（第一条原因）和回 ② 的「重新拍照」永远看得见，③ 不会走进死胡同。
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            blockerTexts.firstOrNull()?.let {
                Text(
                    "· $it",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            busyText?.let { BusyLine(it) }
            if (returnOrdersLoading) BusyLine(s.rcv_loadingReturnOrders)
            // 候选查失败时「下一件」永远不会出现：在这里给「重试」（保存在途时不能点）。
            if (state.returnOrders.failed) {
                StatusLine(
                    s.rcv_statusReturnOrder, s.rcv_queryFailed, StatusTone.Warn,
                    actionLabel = if (busy) null else s.common_retry, onAction = onRetryReturnOrders
                )
            }
            ConfirmButtonRow(
                showNextUnit = state.hasMoreOnReturnOrder,
                retakeEnabled = !busy,
                saveEnabled = canSave,
                onRetake = onRetake,
                onNextUnit = { onSave(NextAction.NextUnit) },
                onSave = { onSave(NextAction.NextPackage) }
            )
        }
    }

    viewerPhoto?.let { start ->
        PhotoViewer(
            photos = state.photos,
            startPhotoId = start,
            actionsEnabled = !busy,
            onRotate = onRotatePhoto,
            onDelete = onDeletePhoto,
            onRetry = onRetryUpload,
            onDismiss = { viewerPhoto = null },
            notice = state.photoNotice?.text(s),
            onNoticeShown = onPhotoNoticeShown
        )
    }
}

/** 固定区里「转圈 + 一行字」：保存进度、查退货单。 */
@Composable
private fun BusyLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** 字体放大超过这个倍数，③ 底部按钮的字改小一号。 */
private const val LARGE_FONT_SCALE = 1.3f

/**
 * ③ 最下面一排：重新拍照 ·（下一件）· 保存，等宽。「下一件」只在退货单还有件没收时出现。
 * 三个按钮一排时，320dp 宽、1.5 倍字体下每个按钮只有约 78dp 放字。这个项目的 Compose（BOM 2024.11 = 1.7）
 * 还没有 TextAutoSize，所以字体放大到 [LARGE_FONT_SCALE] 倍及以上时改用 12sp 基准、去掉字距、内边距收窄，
 * 「重新拍照」「Siguiente」不会断成两半；最多两行、居中，两行按词平衡断开（中文按短语，Android 13+）。
 */
@Composable
private fun ConfirmButtonRow(
    showNextUnit: Boolean,
    retakeEnabled: Boolean,
    saveEnabled: Boolean,
    onRetake: () -> Unit,
    onNextUnit: () -> Unit,
    onSave: () -> Unit
) {
    val s = LocalAppStrings.current
    val large = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val base = MaterialTheme.typography.labelLarge
    val textStyle = (if (large) base.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp) else base)
        .copy(lineBreak = LineBreak.Heading)
    val buttonPadding = PaddingValues(horizontal = if (large) 4.dp else 6.dp, vertical = 6.dp)
    val label: @Composable (String) -> Unit = { t ->
        Text(t, style = textStyle, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
    val buttonModifier = Modifier.heightIn(min = 52.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onRetake,
            enabled = retakeEnabled,
            contentPadding = buttonPadding,
            modifier = buttonModifier.weight(1f)
        ) { label(s.rcv_retakePhotos) }
        if (showNextUnit) {
            FilledTonalButton(
                onClick = onNextUnit,
                enabled = saveEnabled,
                contentPadding = buttonPadding,
                modifier = buttonModifier.weight(1f)
            ) { label(s.rcv_nextUnit) }
        }
        Button(
            onClick = onSave,
            enabled = saveEnabled,
            contentPadding = buttonPadding,
            modifier = buttonModifier.weight(1f)
        ) { label(s.rcv_save) }
    }
}

/** 预览按 @Preview 的 locale 取界面语言（app 里语言来自设置，不跟系统 locale）。 */
@Composable
private fun PreviewWithLocaleStrings(content: @Composable () -> Unit) {
    val tag = LocalConfiguration.current.locales[0].language
    val language = AppLanguage.entries.firstOrNull { it.locale.language == tag } ?: AppLanguage.Chinese
    PdaTheme {
        CompositionLocalProvider(LocalAppStrings provides language.strings, LocalAppLanguage provides language) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BusyLine(LocalAppStrings.current.rcv_loadingReturnOrders)
                content()
            }
        }
    }
}

@Composable
private fun ButtonRowPreviewContent() = PreviewWithLocaleStrings {
    ConfirmButtonRow(showNextUnit = true, retakeEnabled = true, saveEnabled = true, onRetake = {}, onNextUnit = {}, onSave = {})
}

@Preview(name = "zh 360dp 1.5x", widthDp = 360, fontScale = 1.5f, locale = "zh", showBackground = true)
@Composable
private fun ConfirmButtonRowZh360Preview() = ButtonRowPreviewContent()

@Preview(name = "zh 320dp 1.5x", widthDp = 320, fontScale = 1.5f, locale = "zh", showBackground = true)
@Composable
private fun ConfirmButtonRowZh320Preview() = ButtonRowPreviewContent()

@Preview(name = "es 360dp 1.5x", widthDp = 360, fontScale = 1.5f, locale = "es", showBackground = true)
@Composable
private fun ConfirmButtonRowEs360Preview() = ButtonRowPreviewContent()

@Preview(name = "es 320dp 1.5x", widthDp = 320, fontScale = 1.5f, locale = "es", showBackground = true)
@Composable
private fun ConfirmButtonRowEs320Preview() = ButtonRowPreviewContent()

@Preview(name = "es 320dp 1.3x", widthDp = 320, fontScale = 1.3f, locale = "es", showBackground = true)
@Composable
private fun ConfirmButtonRowEs320Scale13Preview() = ButtonRowPreviewContent()

/** 一行字段。required 且没值：红框 + 「没识别到，请选」，整行可点。 */
@Composable
private fun FieldRow(
    label: String,
    value: String?,
    required: Boolean = false,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null
) {
    val s = LocalAppStrings.current
    val missing = required && value == null
    val base = Modifier.fillMaxWidth().heightIn(min = 40.dp)
    val decorated = if (missing && onAction != null) {
        base.border(1.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(8.dp)).clickable(enabled = actionEnabled, onClick = onAction)
    } else base
    BoxWithConstraints(decorated.padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
        val rowWidth = maxWidth
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 标签不折行（「Tracking」不会断成「Trackin / g」），最少 88dp、最多整行四成（同 ② 的状态行）。
            RowLabel(label, rowWidth = rowWidth, minWidth = 88.dp, style = MaterialTheme.typography.bodyMedium)
            Text(
                value ?: if (missing) s.rcv_needPick else "—",
                color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (missing) FontWeight.Normal else FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction, enabled = actionEnabled) { Text(actionLabel) }
            }
        }
    }
}
