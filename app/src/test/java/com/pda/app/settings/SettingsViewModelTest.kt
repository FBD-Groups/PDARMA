package com.pda.app.settings

import com.pda.app.InMemoryUserPreferences
import com.pda.app.data.NetworkResult
import com.pda.app.data.api.model.ActiveCustomer
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.repository.CustomerRepository
import com.pda.app.data.session.CustomerDirectory
import com.pda.app.data.session.SessionManager
import com.pda.app.receivingentry.throwingProxy
import com.pda.app.ui.i18n.AppLanguage
import com.pda.app.ui.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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

private val PECRON = ActiveCustomer(7, "UF00106", "Pecron")
private val SEGWAY = ActiveCustomer(8, "UF00088", "Segway")
private val ANKER = ActiveCustomer(9, "UF00200", "Anker Direct")

/** 客户接口 fake：[result] 可以在测试中途换（先失败再重试成功）。 */
private class SettingsTestCustomers : CustomerRepository(throwingProxy()) {
    var result: NetworkResult<List<ActiveCustomer>> = NetworkResult.Success(listOf(PECRON, SEGWAY, ANKER))
    var calls = 0
    override fun getActiveCustomers(): Flow<NetworkResult<List<ActiveCustomer>>> {
        calls++
        return flowOf(NetworkResult.Loading, result)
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
}
