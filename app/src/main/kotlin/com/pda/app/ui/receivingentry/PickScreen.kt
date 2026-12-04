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
    customersLoading: Boolean,
    initialTab: PickTab,
    onBack: () -> Unit,
    onTab: (PickTab) -> Unit,
    onRetryCustomers: () -> Unit,
    onRetryLock: () -> Unit,
    onPickCustomer: (ActiveCustomer) -> Unit,
    onPickProduct: (ProductCandidate) -> Unit
) {
    val s = LocalAppStrings.current
    val tabs = state.pickTabs
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    // 固定客户时没有客户标签（设置页设计 §3.6）：选的标签不在就落到第一个可用的。
    val tab = if (selectedTab in tabs) selectedTab else tabs.first()
    var query by rememberSaveable(tab) { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        PdaTopBar(title = s.rcv_pickTitle, onBack = onBack, trailing = fixedCustomerTrailing(state.fixedCustomer))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tabs.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEach { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { selectedTab = t; onTab(t) },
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
                PickTab.Customer -> CustomerList(
                    state, customers, customersLoading, query.trim(), onPickCustomer, onRetryCustomers, onRetryLock, Modifier.weight(1f)
                )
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
    customersLoading: Boolean,
    query: String,
    onPick: (ActiveCustomer) -> Unit,
    onRetryCustomers: () -> Unit,
    onRetryLock: () -> Unit,
    modifier: Modifier
) {
    val s = LocalAppStrings.current
    val lock = state.pick.customerLock
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (lock) {
            // 设计 §4 ③a：确认不了按禁止处理，不能一直转圈。
            CustomerLock.Unknown -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.rcv_customerLockUnknown, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetryLock) { Text(s.common_retry) }
            }
            CustomerLock.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(s.rcv_customerChecking, style = MaterialTheme.typography.bodySmall)
            }
            CustomerLock.Locked -> Text(s.rcv_customerLocked, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            CustomerLock.Allowed -> if (state.packageCustomer != null) {
                Text(s.rcv_customerWillChange, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
        when {
            // CustomerDirectory 加载失败时列表是空的：给个提示和重试，不要空白一片。
            customers.isEmpty() && customersLoading -> CircularProgressIndicator(Modifier.size(24.dp))
            customers.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.rcv_customersLoadFailed, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetryCustomers) { Text(s.common_retry) }
            }
            else -> {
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
            // 固定客户时没有客户标签可选：只提示在等包裹，不叫员工去选客户。
            state.customer == null && state.fixedCustomer != null -> Text(s.rcv_fixedWaitingPackage, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
