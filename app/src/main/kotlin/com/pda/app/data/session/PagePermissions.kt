package com.pda.app.data.session

import com.pda.app.data.api.model.UserInfoDto

/**
 * 登录返回的 allowedPages 判断页面权限。后端对 Admin 角色跳过页面权限检查（PagePermissionHandler.cs:36-38），
 * 但 allowedPages 可能一行都没有，所以 roles 含 Admin 时当作全部页面（设计 §8）。
 */
object PagePermissions {
    const val RECEIVING = "receiving"
    const val DOCK_RECEIVING = "dock-receiving"
    const val REPORTS = "reports"

    fun has(user: UserInfoDto?, page: String): Boolean {
        if (user == null) return false
        if (user.roles.orEmpty().any { it.equals("Admin", ignoreCase = true) }) return true
        return user.allowedPages.orEmpty().any { it.equals(page, ignoreCase = true) }
    }

    /** 两个都要：只有 receiving 时扫到没包裹的运单，建包裹会 403（设计 §8）。 */
    fun canUseReceivingEntry(user: UserInfoDto?): Boolean = has(user, RECEIVING) && has(user, DOCK_RECEIVING)

    fun canViewReports(user: UserInfoDto?): Boolean = has(user, REPORTS)
}
