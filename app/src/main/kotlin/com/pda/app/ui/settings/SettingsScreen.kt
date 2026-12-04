package com.pda.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.pda.app.ui.i18n.LocalAppStrings

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsContent(
        state = state,
        onBack = onBack,
        onOpenPicker = viewModel::openCustomerPicker,
        onLanguage = viewModel::selectLanguage
    )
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
                        .clickable(onClick = onOpenPicker)
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.settings_fixedCustomer, style = MaterialTheme.typography.labelLarge)
                        Text(
                            fixedCustomerLabel(state, s.settings_customerAll),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (state.fixedCustomer != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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
                    AppLanguage.entries.forEach { lang ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = lang == state.language, role = Role.RadioButton, onClick = { onLanguage(lang) })
                                .heightIn(min = 48.dp)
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

            Text(
                s.settings_fixedCustomerNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 「全部（自动识别）」或「客户名（代码）」；客户列表里找不到代码时只显示名称。 */
private fun fixedCustomerLabel(state: SettingsUiState, all: String): String {
    val c = state.fixedCustomer ?: return all
    return state.fixedCustomerCode?.let { "${c.name}（$it）" } ?: c.name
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
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                )
                LazyColumn(Modifier.weight(1f)) {
                    item(key = "all") {
                        PickerRow(main = s.settings_customerAll, sub = null, selected = state.fixedCustomer == null, onClick = { onSelect(null) })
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
                        else -> items(state.filteredCustomers, key = { it.id }) { c ->
                            PickerRow(main = c.name, sub = c.code, selected = c.id == state.fixedCustomer?.id, onClick = { onSelect(c) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(main: String, sub: String?, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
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
