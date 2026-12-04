package com.pda.app.receivingentry

import com.pda.app.data.api.model.UserInfoDto
import com.pda.app.data.session.PagePermissions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePermissionsTest {
    private fun user(roles: List<String>? = null, pages: List<String>? = null) =
        UserInfoDto(userId = "u1", username = "kyle", email = "", fullName = "", roles = roles, allowedPages = pages)

    @Test
    fun `receiving entry needs both receiving and dock-receiving`() {
        assertTrue(PagePermissions.canUseReceivingEntry(user(pages = listOf("receiving", "Dock-Receiving"))))
        assertFalse(PagePermissions.canUseReceivingEntry(user(pages = listOf("receiving"))))
        assertFalse(PagePermissions.canUseReceivingEntry(user()))
        assertFalse(PagePermissions.canUseReceivingEntry(null))
    }

    @Test
    fun `admin role counts as every page`() {
        assertTrue(PagePermissions.canUseReceivingEntry(user(roles = listOf("admin"), pages = emptyList())))
        assertTrue(PagePermissions.canViewReports(user(roles = listOf("Admin"))))
    }

    @Test
    fun `reports checked through allowedPages`() {
        assertTrue(PagePermissions.canViewReports(user(pages = listOf("reports"))))
        assertFalse(PagePermissions.canViewReports(user(pages = listOf("receiving"))))
    }
}
