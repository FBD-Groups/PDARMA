package com.pda.app.receivingentry

import com.pda.app.data.api.model.Accessory
import com.pda.app.data.api.model.AccessoryRequirement
import com.pda.app.data.api.model.CustomerRef
import com.pda.app.data.api.model.PackageRow
import com.pda.app.data.api.model.ProductCandidate
import com.pda.app.data.api.model.ReturnOrderCandidate
import com.pda.app.data.api.model.ReturnOrderLine
import com.pda.app.ui.receivingentry.PackageState
import com.pda.app.ui.receivingentry.PhotoCategory
import com.pda.app.ui.receivingentry.ProductState
import com.pda.app.ui.receivingentry.ReceivingEntryUiState
import com.pda.app.ui.receivingentry.ReturnOrderState
import com.pda.app.ui.receivingentry.UnitPhoto
import com.pda.app.ui.receivingentry.UploadState
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ChosenCustomer
import com.pda.app.ui.receivingentry.logic.CustomerSource
import com.pda.app.ui.receivingentry.logic.LabelPhotoStatus
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.SaveBlocker
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import com.pda.app.ui.receivingentry.toDraft
import com.pda.app.ui.receivingentry.withCustomer
import com.pda.app.ui.receivingentry.withUploadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReceivingEntryUiStateTest {
    private val pkg = PackageRow(3, "1Z", "UPS", null, null, null, "O", null)
    private val a1 = ProductCandidate(11, "A1", "E1500")

    private fun photo(id: Long, upc: String? = null, sn: String? = null, upload: UploadState = UploadState.Uploaded("/u$id.jpg"), category: PhotoCategory = PhotoCategory.Product) =
        UnitPhoto(
            id = id, file = File("p$id.jpg"), category = category, upload = upload,
            recognition = if (category == PhotoCategory.Product) PhotoRecognition(
                listOfNotNull(upc?.let { ScannedBarcode(it, BarcodeKind.UPC_A) }, sn?.let { ScannedBarcode(it, BarcodeKind.CODE_128) })
            ) else null,
            recognizing = false
        )

    private fun ready(customer: CustomerRef? = CustomerRef(7, "Pecron")) = ReceivingEntryUiState(
        pkg = PackageState.Ready(pkg, created = false, isOld = false, labelPhoto = LabelPhotoStatus.NoPhoto),
        customer = customer?.let { ChosenCustomer(it, CustomerSource.Label) }
    )

    @Test
    fun `codes come from product photos, box photos only count`() {
        val s = ready().copy(photos = listOf(photo(1, upc = "012345678905"), photo(2, sn = "SN123456"), photo(3, category = PhotoCategory.Box)))
        assertEquals("012345678905", s.upc)
        assertEquals("SN123456", s.serial)
        assertEquals(2, s.productPhotos)
        assertEquals(1, s.boxPhotos)
    }

    @Test
    fun `codes cleared by manual pick hide upc and ean`() {
        val s = ready().copy(photos = listOf(photo(1, upc = "012345678905")), product = ProductState(selected = a1, pickedManually = true, codesCleared = true))
        assertNull(s.upc)
        assertTrue(s.blockers.isEmpty())
    }

    @Test
    fun `blockers list everything missing`() {
        val s = ReceivingEntryUiState(photos = listOf(photo(1, upload = UploadState.Failed)))
        assertEquals(
            listOf(SaveBlocker.NoPackage, SaveBlocker.MissingCustomer, SaveBlocker.MissingProduct, SaveBlocker.PhotoUploadFailed),
            s.blockers
        )
    }

    @Test
    fun `accessories required until every one is answered`() {
        val req = AccessoryRequirement(true, listOf(Accessory("g1", "Cable"), Accessory("g2", "Manual")))
        val base = ready().copy(photos = listOf(photo(1, upc = "012345678905")), product = ProductState(selected = a1, accessories = req))
        assertEquals(listOf(SaveBlocker.AccessoriesIncomplete), base.copy(accessoryAnswers = mapOf("g1" to true)).blockers)
        assertTrue(base.copy(accessoryAnswers = mapOf("g1" to true, "g2" to false)).blockers.isEmpty())
    }

    @Test
    fun `return order line follows the selected product sku`() {
        val ro = ReturnOrderCandidate("r", "RO-1", 7, "Pecron", listOf(ReturnOrderLine("d1", "A1", null, "Unmatched", null)))
        val s = ready().copy(returnOrders = ReturnOrderState(candidates = listOf(ro)), photos = listOf(photo(1, upc = "012345678905")))
        assertNull(s.returnOrderLine)
        assertEquals("d1", s.copy(product = ProductState(selected = a1)).returnOrderLine?.detailId)
        assertEquals(1, s.unmatchedLines)
    }

    @Test
    fun `next unit button only when the return order still has items after this one`() {
        fun line(id: String, sku: String, status: String = "Unmatched") = ReturnOrderLine(id, sku, null, status, null)
        fun ro(vararg lines: ReturnOrderLine) = ReturnOrderCandidate("r", "RO-1", 7, "Pecron", lines.toList())
        val base = ready().copy(photos = listOf(photo(1)), product = ProductState(selected = a1))

        // 没有退货单 / 退货单只有一件：只有「保存」
        assertFalse(base.hasMoreOnReturnOrder)
        assertFalse(base.copy(returnOrders = ReturnOrderState(candidates = listOf(ro(line("d1", "A1"))))).hasMoreOnReturnOrder)
        // 两件，这一件挂一行，还剩一行：出现「下一件」
        assertTrue(base.copy(returnOrders = ReturnOrderState(candidates = listOf(ro(line("d1", "A1"), line("d2", "B2"))))).hasMoreOnReturnOrder)
        // 两件，另一行已经收过：这是最后一件
        assertFalse(base.copy(returnOrders = ReturnOrderState(candidates = listOf(ro(line("d1", "A1"), line("d2", "B2", "Matched"))))).hasMoreOnReturnOrder)
        // 两件都没收，这一件对不上任何一行：退货单的两件都还在，出现「下一件」
        val other = base.copy(product = ProductState(selected = ProductCandidate(12, "Z9", "Other")))
        assertTrue(other.copy(returnOrders = ReturnOrderState(candidates = listOf(ro(line("d1", "A1"), line("d2", "B2"))))).hasMoreOnReturnOrder)
    }

    private fun roLine(id: String, sku: String, sn: String? = null, status: String = "Unmatched") = ReturnOrderLine(id, sku, sn, status, null)

    @Test
    fun `next unit counts a line matched by serial even when the sku does not match`() {
        // 这一件产品 Z9，但 SN 对上 d1（d1 的 SKU 是 A1）。
        val base = ready().copy(photos = listOf(photo(1, sn = "SN777001")), product = ProductState(selected = ProductCandidate(12, "Z9", "Other")))
        val two = base.copy(returnOrders = ReturnOrderState(candidates = listOf(ReturnOrderCandidate("r", "RO-1", 7, "Pecron", listOf(roLine("d1", "A1", sn = "sn 777001"), roLine("d2", "B2"))))))
        assertEquals("d1", two.returnOrderLine?.detailId)
        assertTrue(two.hasMoreOnReturnOrder)
        // 另一行已经收过：SN 行就是最后一件
        val last = base.copy(returnOrders = ReturnOrderState(candidates = listOf(ReturnOrderCandidate("r", "RO-1", 7, "Pecron", listOf(roLine("d1", "A1", sn = "SN777001"), roLine("d2", "B2", status = "Matched"))))))
        assertEquals("d1", last.returnOrderLine?.detailId)
        assertFalse(last.hasMoreOnReturnOrder)
    }

    @Test
    fun `next unit sums lines across all candidate return orders`() {
        val base = ready().copy(photos = listOf(photo(1)), product = ProductState(selected = a1))
        // 两张退货单各一行：每张都只有一行，但加起来两行，这一件挂 RO-1 后 RO-2 还有一件
        val ro1 = ReturnOrderCandidate("r1", "RO-1", 7, "Pecron", listOf(roLine("d1", "A1")))
        val ro2 = ReturnOrderCandidate("r2", "RO-2", 7, "Pecron", listOf(roLine("d2", "B2")))
        val s = base.copy(returnOrders = ReturnOrderState(candidates = listOf(ro1, ro2)))
        assertEquals("d1", s.returnOrderLine?.detailId)
        assertEquals(2, s.unmatchedLines)
        assertTrue(s.hasMoreOnReturnOrder)
        // RO-2 那一行已经收过：这是最后一件
        val done = base.copy(returnOrders = ReturnOrderState(candidates = listOf(ro1, ro2.copy(lines = listOf(roLine("d2", "B2", status = "Matched"))))))
        assertFalse(done.hasMoreOnReturnOrder)
    }

    @Test
    fun `next unit counts the UNKNOWN sku wildcard line`() {
        val base = ready().copy(photos = listOf(photo(1)), product = ProductState(selected = ProductCandidate(12, "Z9", "Other")))
        fun ro(vararg lines: ReturnOrderLine) = ReturnOrderState(candidates = listOf(ReturnOrderCandidate("r", "RO-1", 7, "Pecron", lines.toList())))
        // 只有一行通配：这一件挂它，存完就没了
        val single = base.copy(returnOrders = ro(roLine("d1", "UNKNOWN")))
        assertEquals("d1", single.returnOrderLine?.detailId)
        assertFalse(single.hasMoreOnReturnOrder)
        // 通配行 + 另一行：挂通配行，还剩一行
        val two = base.copy(returnOrders = ro(roLine("d1", "unknown"), roLine("d2", "B2")))
        assertEquals("d1", two.returnOrderLine?.detailId)
        assertTrue(two.hasMoreOnReturnOrder)
    }

    @Test
    fun `next unit is hidden while candidates are loading or failed`() {
        val base = ready().copy(photos = listOf(photo(1)), product = ProductState(selected = a1))
        assertFalse(base.copy(returnOrders = ReturnOrderState(loading = true)).hasMoreOnReturnOrder)
        assertFalse(base.copy(returnOrders = ReturnOrderState(failed = true)).hasMoreOnReturnOrder)
    }

    @Test
    fun `toDraft carries uploaded urls, product sku and the auto line`() {
        val ro = ReturnOrderCandidate("r", "RO-1", 7, "Pecron", listOf(ReturnOrderLine("d1", "A1", null, "Unmatched", null)))
        val s = ready().copy(
            photos = listOf(photo(1, upc = "012345678905"), photo(2, category = PhotoCategory.Box)),
            product = ProductState(selected = a1),
            returnOrders = ReturnOrderState(candidates = listOf(ro)),
            condition = "Good",
            customerChangedByOperator = true
        )
        val d = s.toDraft()!!
        assertEquals(3, d.receivingItemId)
        assertEquals("1Z", d.tracking)
        assertEquals(listOf("/u1.jpg", "/u2.jpg"), d.photoUrls)
        assertEquals(11L, d.productId)
        assertEquals("A1", d.productSku)
        assertEquals("012345678905", d.upc)
        assertEquals("Good", d.condition)
        assertEquals("d1", d.returnOrderDetailId)
        assertTrue(d.customerChangedByOperator)
        assertNull(ReceivingEntryUiState().toDraft())
    }

    @Test
    fun `a unit without photos cannot be saved even with package, customer and product`() {
        val s = ready().copy(product = ProductState(selected = a1))
        assertEquals(listOf(SaveBlocker.NoPhotos), s.blockers)
    }

    @Test
    fun `a stale upload result from an older revision is ignored`() {
        val p = photo(1, upload = UploadState.Uploading).copy(revision = 2)
        assertEquals(p, p.withUploadResult(1, "/old.jpg"))
        assertEquals(UploadState.Uploaded("/new.jpg"), p.withUploadResult(2, "/new.jpg").upload)
        assertEquals(UploadState.Failed, p.withUploadResult(2, null).upload)
    }

    @Test
    fun `a photo can rotate only when it is neither uploading nor being recognized`() {
        assertTrue(photo(1).canRotate)
        assertTrue(photo(1, upload = UploadState.Failed).canRotate)
        assertFalse(photo(1, upload = UploadState.Uploading).canRotate)
        assertFalse(photo(1).copy(recognizing = true).canRotate)
    }

    @Test
    fun `withCustomer updates the package row only when ready`() {
        val s = ready().pkg.withCustomer(CustomerRef(8, "Segway")) as PackageState.Ready
        assertEquals(8L, s.pkg.customerId)
        assertEquals(PackageState.Looking, PackageState.Looking.withCustomer(CustomerRef(8, "Segway")))
    }
}
