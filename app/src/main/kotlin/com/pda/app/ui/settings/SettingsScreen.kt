package com.pda.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.ui.components.PdaTopBar
import com.pda.app.ui.i18n.AppLanguage
import com.pda.app.ui.i18n.AppStrings
import com.pda.app.ui.i18n.LocalAppStrings
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val s = LocalAppStrings.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.saveFailed) {
        if (state.saveFailed) {
            // 先消费再显示：显示挂在外面的 scope 上，消费引起的重组不会把正在显示的提示取消掉。
            viewModel.onSaveFailedShown()
            scope.launch { snackbar.showSnackbar(s.settings_saveFailed) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        SettingsContent(
            state = state,
            onBack = onBack,
            onOpenPicker = viewModel::openCustomerPicker,
            onLanguage = viewModel::selectLanguage
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    if (state.pickerOpen) {
        CustomerPickerDialog(
            state = state,
            onQuery = viewModel::onQueryChange,
            onSelect = viewModel::selectCustomer,
            onRetry = viewModel::retryCustomers,
            onDismiss = viewModel::closeCustomerPicker
        )
    }
}

@Composable
private fun SettingsContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onOpenPicker: () -> Unit,
    onLanguage: (AppLanguage) -> Unit
) {
    val s = LocalAppStrings.current
    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.settings_title, onBack = onBack)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onOpenPicker)
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.settings_fixedCustomer, style = MaterialTheme.typography.labelLarge)
                        Text(
                            fixedCustomerLabel(state, s),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                state.fixedCustomerDeactivated -> MaterialTheme.colorScheme.error
                                state.fixedCustomer != null -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text(
                        s.settings_language,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                    // 单选组：整行是一个 radio（RadioButton 本身不接点击，语义在行上）。
                    Column(Modifier.selectableGroup()) {
                        AppLanguage.entries.forEach { lang ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(selected = lang == state.language, role = Role.RadioButton, onClick = { onLanguage(lang) })
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = lang == state.language, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(lang.displayName, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }

            Text(
                s.settings_fixedCustomerNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 「全部（自动识别）」「客户名（代码）」或「客户名（已停用）」；客户列表里找不到代码时只显示名称。 */
private fun fixedCustomerLabel(state: SettingsUiState, s: AppStrings): String {
    val c = state.fixedCustomer ?: return s.settings_customerAll
    if (state.fixedCustomerDeactivated) return s.settings_customerDeactivated(c.name)
    return state.fixedCustomerCode?.let { s.settings_customerWithCode(c.name, it) } ?: c.name
}

/** 全屏客户选择：搜索框 + 「全部」+ 在用客户，当前选中的打勾（设置页设计 §2.2）。 */
@Composable
private fun CustomerPickerDialog(
    state: SettingsUiState,
    onQuery: (String) -> Unit,
    onSelect: (ActiveCustomer?) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                PdaTopBar(title = s.settings_fixedCustomer, onBack = onDismiss)
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQuery,
                    placeholder = { Text(s.settings_searchCustomer) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (state.query.isNotEmpty()) {
                        { IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, contentDescription = s.settings_clearSearch) } }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                )
                LazyColumn(Modifier.weight(1f).selectableGroup()) {
                    // 存着的客户已停用：置顶显示、打勾，让员工看得到并能改掉；点它保持不变。
                    val fixed = state.fixedCustomer
                    if (fixed != null && state.fixedCustomerDeactivated) {
                        item(key = "deactivated") {
                            PickerRow(main = s.settings_customerDeactivated(fixed.name), sub = null, selected = true, onClick = onDismiss)
                        }
                    }
                    item(key = "all") {
                        PickerRow(main = s.settings_customerAll, sub = null, selected = fixed == null, onClick = { onSelect(null) })
                    }
                    when {
                        state.customers.isEmpty() && state.customersLoading -> item(key = "loading") {
                            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                            }
                        }
                        state.customers.isEmpty() && state.customersFailed -> item(key = "failed") {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(s.settings_customerLoadFailed, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                                TextButton(onClick = onRetry) { Text(s.common_retry) }
                            }
                        }
                        state.noMatchingCustomers -> item(key = "none") {
                            Text(
                                s.settings_noMatchingCustomer,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)
                            )
                        }
                        else -> items(state.filteredCustomers, key = { it.id }) { c ->
                            PickerRow(main = c.name, sub = c.code, selected = c.id == fixed?.id, onClick = { onSelect(c) })
                        }
                    }
                }
            }
        }
    }
}

/** 单选的一行：语义（radio + 选中）在整行上，所以打勾图标不另给 contentDescription。 */
@Composable
private fun PickerRow(main: String, sub: String?, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(main, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                if (!sub.isNullOrBlank()) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        HorizontalDivider()
    }
}
