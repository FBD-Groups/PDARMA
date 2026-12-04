package com.pda.app.settings

import com.pda.app.InMemoryUserPreferences
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.prefs.fixedCustomerOf
import com.pda.app.data.repository.CustomerRepository
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.data.session.SessionManager
import com.pda.app.receivingentry.throwingProxy
import com.pda.app.ui.i18n.AppLanguage
import com.pda.app.ui.settings.SettingsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

private val PECRON = ActiveCustomer(7, "UF00106", "Pecron")
private val SEGWAY = ActiveCustomer(8, "UF00088", "Segway")
private val ANKER = ActiveCustomer(9, "UF00200", "Anker Direct")

/** 客户接口 fake：[result] 可以在测试中途换（先失败再重试成功）；[gate] 不为 null 时挂起到它 complete。 */
private class SettingsTestCustomers : CustomerRepository(throwingProxy()) {
    var result: NetworkResult<List<ActiveCustomer>> = NetworkResult.Success(listOf(PECRON, SEGWAY, ANKER))
    var gate: CompletableDeferred<Unit>? = null
    var calls = 0
    override fun getActiveCustomers(): Flow<NetworkResult<List<ActiveCustomer>>> {
        calls++
        return flow {
            emit(NetworkResult.Loading)
            gate?.await()
            emit(result)
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val customers = SettingsTestCustomers()
    private val session = SessionManager().apply {
        start("t", UserInfoDto(userId = "u1", username = "kim", email = "kim@example.com", fullName = "Kim"))
    }
    private val directory = CustomerDirectory(customers, session, dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(prefs: InMemoryUserPreferences) = SettingsViewModel(prefs, directory)

    @Test
    fun `shows the current fixed customer and language`() = runTest {
        val prefs = InMemoryUserPreferences(fixedCustomer = CustomerRef(8, "Segway"), appLanguage = AppLanguage.Spanish.persistedName)
        val vm = vm(prefs)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(CustomerRef(8, "Segway"), s.fixedCustomer)
        assertEquals(AppLanguage.Spanish, s.language)
    }

    @Test
    fun `defaults to all customers and Chinese`() = runTest {
        val vm = vm(InMemoryUserPreferences())
        advanceUntilIdle()
        assertNull(vm.uiState.value.fixedCustomer)
        assertEquals(AppLanguage.Chinese, vm.uiState.value.language)
    }

    @Test
    fun `opening the picker loads customers and the fixed customer code is shown`() = runTest {
        val vm = vm(InMemoryUserPreferences(fixedCustomer = CustomerRef(8, "Segway")))
        advanceUntilIdle()
        assertNull(vm.uiState.value.fixedCustomerCode)

        vm.openCustomerPicker()
        assertTrue(vm.uiState.value.pickerOpen)
        assertTrue(vm.uiState.value.customersLoading)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.customersLoading)
        assertFalse(s.customersFailed)
        assertEquals(listOf(PECRON, SEGWAY, ANKER), s.customers)
        assertEquals("UF00088", s.fixedCustomerCode)
        assertEquals(1, customers.calls)
    }

    @Test
    fun `picking a customer saves it and closes the picker, picking all clears it`() = runTest {
        val prefs = InMemoryUserPreferences()
        val vm = vm(prefs)
        vm.openCustomerPicker()
        advanceUntilIdle()

        vm.selectCustomer(SEGWAY)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.pickerOpen)
        assertEquals(CustomerRef(8, "Segway"), vm.uiState.value.fixedCustomer)
        assertEquals(CustomerRef(8, "Segway"), prefs.fixed.value)

        vm.openCustomerPicker()
        vm.selectCustomer(null)
        advanceUntilIdle()
        assertNull(vm.uiState.value.fixedCustomer)
        assertNull(prefs.fixed.value)
        assertEquals(listOf(CustomerRef(8, "Segway"), null), prefs.fixedWrites)
        // 列表已经有了，再打开不重新加载。
        assertEquals(1, customers.calls)
    }

    @Test
    fun `search filters by name and code ignoring case`() = runTest {
        val vm = vm(InMemoryUserPreferences())
        vm.openCustomerPicker()
        advanceUntilIdle()

        vm.onQueryChange("seg")
        assertEquals(listOf(SEGWAY), vm.uiState.value.filteredCustomers)
        vm.onQueryChange("uf001")
        assertEquals(listOf(PECRON), vm.uiState.value.filteredCustomers)
        vm.onQueryChange("  DIRECT ")
        assertEquals(listOf(ANKER), vm.uiState.value.filteredCustomers)
        vm.onQueryChange("zzz")
        assertTrue(vm.uiState.value.filteredCustomers.isEmpty())
        vm.onQueryChange("")
        assertEquals(3, vm.uiState.value.filteredCustomers.size)

        // 关掉再打开，搜索清空。
        vm.closeCustomerPicker()
        vm.openCustomerPicker()
        assertEquals("", vm.uiState.value.query)
    }

    @Test
    fun `customer load failure can be retried`() = runTest {
        customers.result = NetworkResult.Error("offline")
        val vm = vm(InMemoryUserPreferences())
        vm.openCustomerPicker()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.customersFailed)
        assertFalse(vm.uiState.value.customersLoading)
        assertTrue(vm.uiState.value.customers.isEmpty())

        customers.result = NetworkResult.Success(listOf(PECRON))
        vm.retryCustomers()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.customersFailed)
        assertEquals(listOf(PECRON), vm.uiState.value.customers)
        assertEquals(2, customers.calls)
    }

    @Test
    fun `switching language saves it`() = runTest {
        val prefs = InMemoryUserPreferences()
        val vm = vm(prefs)
        vm.selectLanguage(AppLanguage.English)
        advanceUntilIdle()
        assertEquals(AppLanguage.English.persistedName, prefs.language.value)
        assertEquals(AppLanguage.English, vm.uiState.value.language)
    }

    @Test
    fun `closing the picker while the list is loading lets the load finish`() = runTest {
        customers.gate = CompletableDeferred()
        val vm = vm(InMemoryUserPreferences())
        vm.openCustomerPicker()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.customersLoading)

        vm.closeCustomerPicker()
        assertFalse(vm.uiState.value.pickerOpen)
        customers.gate!!.complete(Unit)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.pickerOpen)
        assertFalse(s.customersLoading)
        assertFalse(s.customersFailed)
        assertEquals(listOf(PECRON, SEGWAY, ANKER), s.customers)

        // 再打开直接有列表，不重新加载。
        vm.openCustomerPicker()
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.filteredCustomers.size)
        assertEquals(1, customers.calls)
    }

    @Test
    fun `a stored customer missing from the loaded list is shown as deactivated`() = runTest {
        val vm = vm(InMemoryUserPreferences(fixedCustomer = CustomerRef(99, "OldCo")))
        advanceUntilIdle()
        // 列表还没加载：不判断。
        assertFalse(vm.uiState.value.fixedCustomerDeactivated)

        vm.openCustomerPicker()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.fixedCustomerDeactivated)
        assertNull(vm.uiState.value.fixedCustomerCode)

        // 点「已停用」那一行只是关掉，不改；改成在用客户后就不再是停用。
        vm.closeCustomerPicker()
        assertEquals(CustomerRef(99, "OldCo"), vm.uiState.value.fixedCustomer)
        vm.openCustomerPicker()
        vm.selectCustomer(SEGWAY)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.fixedCustomerDeactivated)
    }

    @Test
    fun `an active stored customer is not deactivated`() = runTest {
        val vm = vm(InMemoryUserPreferences(fixedCustomer = CustomerRef(8, "Segway")))
        vm.openCustomerPicker()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.fixedCustomerDeactivated)
    }

    @Test
    fun `a successful empty list is not a load failure`() = runTest {
        customers.result = NetworkResult.Success(emptyList())
        val vm = vm(InMemoryUserPreferences())
        vm.openCustomerPicker()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.customersLoading)
        assertFalse(s.customersFailed)
        assertTrue(s.customersLoaded)
        assertTrue(s.customers.isEmpty())
        assertTrue(s.noMatchingCustomers)
    }

    @Test
    fun `a search without matches shows no matching customers`() = runTest {
        val vm = vm(InMemoryUserPreferences())
        vm.openCustomerPicker()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.noMatchingCustomers)

        vm.onQueryChange("zzz")
        assertTrue(vm.uiState.value.noMatchingCustomers)
        assertFalse(vm.uiState.value.customersFailed)
        vm.onQueryChange("seg")
        assertFalse(vm.uiState.value.noMatchingCustomers)
    }

    @Test
    fun `a failed customer save keeps the old value and reports it`() = runTest {
        val prefs = InMemoryUserPreferences(fixedCustomer = CustomerRef(7, "Pecron"))
        val vm = vm(prefs)
        vm.openCustomerPicker()
        advanceUntilIdle()

        prefs.writeError = IOException("disk full")
        vm.selectCustomer(SEGWAY)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.pickerOpen)
        assertEquals(CustomerRef(7, "Pecron"), s.fixedCustomer)
        assertTrue(s.saveFailed)

        vm.onSaveFailedShown()
        assertFalse(vm.uiState.value.saveFailed)
    }

    @Test
    fun `a failed language save keeps the old language and reports it`() = runTest {
        val prefs = InMemoryUserPreferences().apply { writeError = IOException("disk full") }
        val vm = vm(prefs)
        vm.selectLanguage(AppLanguage.English)
        advanceUntilIdle()
        assertEquals(AppLanguage.Chinese, vm.uiState.value.language)
        assertTrue(vm.uiState.value.saveFailed)
    }
}

class FixedCustomerKeysTest {
    @Test
    fun `both keys make a customer, otherwise all customers`() {
        assertEquals(CustomerRef(8, "Segway"), fixedCustomerOf(8, "Segway"))
        assertNull(fixedCustomerOf(8, null))
        assertNull(fixedCustomerOf(null, "Segway"))
        assertNull(fixedCustomerOf(null, null))
    }
}
