package com.pda.app.ui.receivingentry

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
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
    val customersLoading by viewModel.customersLoading.collectAsStateWithLifecycle()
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
                    fixedCustomer = state.fixedCustomer,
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
                    onRotatePhoto = viewModel::rotatePhoto,
                    onRetryUpload = viewModel::retryUpload,
                    onPhotoNoticeShown = viewModel::clearPhotoNotice,
                    onRetakeLabel = { nav.popBackStack("label", inclusive = false) },
                    onRetryPackage = viewModel::retryPackage,
                    onRetryReturnOrders = viewModel::retryReturnOrders,
                    onConfirm = { nav.navigate("confirm") { launchSingleTop = true } }
                )
            }
            composable("confirm") {
                ConfirmScreen(
                    state = state,
                    // 顶栏返回和「重新拍照」都回 ②（③ 只能从 ② 进来，返回栈是 label → product → confirm）。
                    onBack = { nav.popBackStack("product", inclusive = false) },
                    onRetake = { nav.popBackStack("product", inclusive = false) },
                    onPick = { tab ->
                        viewModel.openPick(tab)
                        nav.navigate("pick/${tab.name}") { launchSingleTop = true }
                    },
                    onCondition = viewModel::selectCondition,
                    onAccessory = viewModel::answerAccessory,
                    onRetryUpload = viewModel::retryUpload,
                    onRotatePhoto = viewModel::rotatePhoto,
                    onDeletePhoto = viewModel::deletePhoto,
                    onPhotoNoticeShown = viewModel::clearPhotoNotice,
                    onRetryReturnOrders = viewModel::retryReturnOrders,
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
                    customersLoading = customersLoading,
                    initialTab = tab,
                    onBack = { nav.popBackStack() },
                    onTab = viewModel::onPickTab,
                    onRetryCustomers = viewModel::retryCustomers,
                    onRetryLock = viewModel::retryCustomerLock,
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
            confirmButton = { Button(onClick = { vm.answerSerialFound(true) }) { Text(s.rcv_yesSaved) } },
            dismissButton = { TextButton(onClick = { vm.answerSerialFound(false) }) { Text(s.rcv_no) } }
        )
        EntryDialog.SerialQueryFailed -> AlertDialog(
            onDismissRequest = {},
            title = { Text(s.rcv_uncertainTitle) },
            text = { Text(s.rcv_unitsQueryFailed) },
            confirmButton = { Button(onClick = vm::retrySerialCheck) { Text(s.common_retry) } },
            // 断网时一直重试也查不到：允许先回 ③，之后再存会被后端的 SN 重复检查兜住。
            dismissButton = { TextButton(onClick = vm::leaveSerialCheck) { Text(s.rcv_backToConfirmLater) } }
        )
        is EntryDialog.FixedCustomerMismatch -> AlertDialog(
            // 不能点外面或返回键关掉：必须二选一（设置页设计 §3.5）。
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(s.rcv_fixedMismatchTitle) },
            text = { Text(boldNames(s.rcv_fixedMismatchBody(d.packageCustomer.name, d.fixed.name), d.packageCustomer.name, d.fixed.name)) },
            confirmButton = {
                Button(onClick = vm::confirmFixedCustomer, enabled = !d.checking) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (d.checking) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(s.rcv_fixedMismatchYes(d.fixed.name))
                    }
                }
            },
            dismissButton = { TextButton(onClick = vm::rejectFixedCustomer, enabled = !d.checking) { Text(s.rcv_fixedMismatchNo) } }
        )
        is EntryDialog.NoSerial -> NoSerialDialog(
            dialog = d,
            busy = state.savePhase == SavePhase.Saving,
            onAlreadySaved = vm::confirmUncertainSaved,
            onResave = { vm.resaveUncertain(null) },
            onRefresh = vm::refreshUncertain,
            onWithoutReturnOrder = { vm.resaveUncertain(false) }
        )
    }
}

/** 把 [text] 里出现的客户名加粗（客户不一致确认里的 B 和 A）。 */
private fun boldNames(text: String, vararg names: String): AnnotatedString = buildAnnotatedString {
    append(text)
    names.filter { it.isNotBlank() }.distinct().forEach { name ->
        var i = text.indexOf(name)
        while (i >= 0) {
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), i, i + name.length)
            i = text.indexOf(name, i + name.length)
        }
    }
}
