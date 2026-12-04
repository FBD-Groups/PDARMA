package com.pda.app.receivingentry

import com.pda.app.ui.receivingentry.logic.RoResaveConflict
import com.pda.app.ui.receivingentry.logic.SaveFailure
import com.pda.app.ui.receivingentry.logic.classifyRoResaveConflict
import com.pda.app.ui.receivingentry.logic.classifySaveFailure
import com.pda.app.ui.receivingentry.logic.isDuplicateSerialMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveFailuresTest {

    @Test
    fun `backend texts map to failures`() {
        val dup = "SN A1 已在本包裹录入,请去编辑该单元。"
        assertEquals(SaveFailure.DuplicateSerial(dup), classifySaveFailure(409, dup))
        assertTrue(isDuplicateSerialMessage(dup))
        assertEquals(SaveFailure.NoCustomer, classifySaveFailure(400, "The package has no customer. Pick the package customer before receiving units."))
        assertEquals(SaveFailure.ProductNotFound, classifySaveFailure(400, "No active product in product master data matches this UPC/EAN or SKU for this customer. Add the product in product master data first."))
        assertEquals(SaveFailure.ProductNotFound, classifySaveFailure(400, "The selected product does not match this UPC/EAN or SKU for this customer."))
        assertEquals(SaveFailure.ProductAmbiguous, classifySaveFailure(400, "Several products match this UPC/EAN or SKU. Pick the product."))
        assertEquals(SaveFailure.NoProductCode, classifySaveFailure(400, "UPC/EAN or SKU is required to match a product in product master data."))
        assertEquals(SaveFailure.AccessoriesUnconfirmed, classifySaveFailure(400, "Please confirm every accessory (present or missing): Cable."))
        assertEquals(SaveFailure.PackageGone, classifySaveFailure(409, "This receiving item has been voided; units cannot be added."))
        assertEquals(SaveFailure.PackageGone, classifySaveFailure(400, "Receiving item not found. Re-query Tracking No., or refresh the page (stored id may be stale after DB reset)."))
        assertEquals(SaveFailure.ServerError, classifySaveFailure(500, "Save failed (500)"))
        assertEquals(SaveFailure.SessionExpired, classifySaveFailure(401, "whatever"))
        assertEquals(SaveFailure.Other("明细行 SKU 与收货件 SKU 不一致，无法匹配。"), classifySaveFailure(400, "明细行 SKU 与收货件 SKU 不一致，无法匹配。"))
    }

    @Test
    fun `only server body text for 400 and 409 is shown as is, the rest is classified by code`() {
        assertEquals(SaveFailure.Other("退货单已结单，禁止匹配。"), classifySaveFailure(409, "退货单已结单，禁止匹配。", fromServer = true))
        // 兜底 / 异常文字：不能原样显示。
        assertEquals(SaveFailure.ServerError, classifySaveFailure(400, "Save failed (400)", fromServer = false))
        assertEquals(SaveFailure.ServerError, classifySaveFailure(404, "Save failed (404)", fromServer = false))
        assertEquals(SaveFailure.Network, classifySaveFailure(0, "java.net.SocketException: reset", fromServer = false))
        assertEquals(SaveFailure.NoPermission, classifySaveFailure(403, "No permission, contact your administrator", fromServer = false))
        // 后端原文但不是 400 / 409：也按状态码。
        assertEquals(SaveFailure.NoPermission, classifySaveFailure(403, "Forbidden"))
        assertEquals(SaveFailure.ServerError, classifySaveFailure(422, "Unprocessable"))
        assertEquals(SaveFailure.ServerError, classifySaveFailure(409, "   "))
        // 后端英文原文（没有固定开头可认）：不原样显示。
        assertEquals(SaveFailure.ServerError, classifySaveFailure(400, "Field(s) too long: ReturnType (max 100)"))
        // 固定开头的后端文字照样识别；401 永远是会话过期。
        assertEquals(SaveFailure.SessionExpired, classifySaveFailure(401, "Save failed (401)", fromServer = false))
    }

    @Test
    fun `return order 409 texts split into three groups`() {
        assertEquals(RoResaveConflict.ProbablySaved, classifyRoResaveConflict("该明细行已被匹配，请刷新后重新选择。"))
        assertEquals(RoResaveConflict.ProbablySaved, classifyRoResaveConflict("退货单当前为 Received，只有已确认或收货中的退货单可以匹配。"))
        assertEquals(RoResaveConflict.NotSaved, classifyRoResaveConflict("该明细行刚被他人匹配，请刷新后重新选择。"))
        assertEquals(RoResaveConflict.NotSaved, classifyRoResaveConflict("该收货件刚被他人匹配，请刷新后重新选择。"))
        assertEquals(RoResaveConflict.PackageGone, classifyRoResaveConflict("This receiving item has been voided; units cannot be added."))
        assertEquals(RoResaveConflict.Neutral, classifyRoResaveConflict("退货单已结单，禁止匹配。"))
        assertEquals(RoResaveConflict.Neutral, classifyRoResaveConflict("退货单当前为 Draft，只有已确认或收货中的退货单可以匹配。"))
    }
}
