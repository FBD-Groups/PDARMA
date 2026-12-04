package com.pda.app.receivingentry

import com.pda.app.data.api.model.ProductAnalysis
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.PhotoRecognition
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import com.pda.app.ui.receivingentry.logic.pickSerial
import com.pda.app.ui.receivingentry.logic.resolveProductCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductRecognitionTest {

    private fun ai(sn: String? = null, upc: String? = null, sku: String? = null, cond: String? = null) =
        ProductAnalysis(sn, upc, sku, cond)

    @Test
    fun `barcode corrects the ai serial for case spaces and O-0 I-1`() {
        assertEquals("SN0011", pickSerial("sn O0I1", listOf("PN-123456", "SN0011")))
    }

    @Test
    fun `ai serial wins when no barcode is close`() {
        assertEquals("ABC12345", pickSerial("ABC12345", listOf("PN-123456", "MODEL-99")))
    }

    @Test
    fun `without ai serial only a single candidate is used`() {
        assertEquals("SN778899", pickSerial(null, listOf("SN778899")))
        assertNull(pickSerial(" ", listOf("SN778899", "PN-123456")))
        assertNull(pickSerial(null, emptyList()))
    }

    @Test
    fun `first non blank ai value wins across photos and barcodes beat ai upc`() {
        val photos = listOf(
            PhotoRecognition(ai = ai(sn = null, upc = "111111111111", sku = "A1-BLK")),
            PhotoRecognition(
                barcodes = listOf(ScannedBarcode("012345678905", BarcodeKind.UPC_A)),
                ai = ai(sn = "XYZ98765", sku = "IGNORED", cond = "Damage")
            )
        )
        val r = resolveProductCodes(photos, tracking = "1Z")
        assertEquals("XYZ98765", r.serial)
        assertEquals("012345678905", r.upc)
        assertNull(r.ean)
        assertEquals("A1-BLK", r.aiSku)
        assertEquals("Damage", r.aiCondition)
    }

    @Test
    fun `ai upc is used only when no barcode upc or ean, 13 digits go to ean`() {
        assertEquals("042100005264", resolveProductCodes(listOf(PhotoRecognition(ai = ai(upc = "042100005264"))), null).upc)
        val r = resolveProductCodes(listOf(PhotoRecognition(ai = ai(upc = "4006381333931"))), null)
        assertEquals("4006381333931", r.ean)
        assertNull(r.upc)
        assertNull(resolveProductCodes(listOf(PhotoRecognition(ai = ai(upc = "N/A"))), null).upc)
    }

    @Test
    fun `placeholder ai serial on photo 1 does not hide the real one on photo 2`() {
        val photos = listOf(
            PhotoRecognition(ai = ai(sn = "N/A")),
            PhotoRecognition(ai = ai(sn = "XYZ98765"))
        )
        assertEquals("XYZ98765", resolveProductCodes(photos, null).serial)
    }

    @Test
    fun `placeholder or too short ai serial falls back to the single barcode candidate`() {
        val barcode = listOf(ScannedBarcode("SN778899", BarcodeKind.CODE_128))
        for (placeholder in listOf("Not visible", " unknown ", "-", "?", "--/--", "AB12")) {
            val r = resolveProductCodes(listOf(PhotoRecognition(barcodes = barcode, ai = ai(sn = placeholder))), null)
            assertEquals(placeholder, "SN778899", r.serial)
        }
    }

    @Test
    fun `placeholder ai upc on photo 1 does not drop a valid upc on photo 2`() {
        val photos = listOf(
            PhotoRecognition(ai = ai(upc = "N/A")),
            PhotoRecognition(ai = ai(upc = "042100005264"))
        )
        assertEquals("042100005264", resolveProductCodes(photos, null).upc)
    }

    @Test
    fun `placeholder ai sku and condition are dropped`() {
        val photos = listOf(
            PhotoRecognition(ai = ai(sku = "none", cond = "N/A")),
            PhotoRecognition(ai = ai(sku = " A1-BLK ", cond = "Damage"))
        )
        val r = resolveProductCodes(photos, null)
        assertEquals("A1-BLK", r.aiSku)
        assertEquals("Damage", r.aiCondition)
    }
}
