package com.pda.app.receivingentry

import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import com.pda.app.ui.receivingentry.logic.classifyBarcodes
import com.pda.app.ui.receivingentry.logic.expandUpcE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductBarcodesTest {

    @Test
    fun `upc-e 8 digits expands and the check digit must match`() {
        assertEquals("042100005264", expandUpcE("04252614"))
        assertEquals("012345000065", expandUpcE("01234565"))
        assertNull(expandUpcE("04252615"))
        assertNull(expandUpcE("24252614"))
    }

    @Test
    fun `upc-e 7 digits only when first digit is 0 or 1`() {
        assertEquals("042100005264", expandUpcE("0425261"))
        assertNull(expandUpcE("4252614"))
    }

    @Test
    fun `upc-e 6 digits uses number system 0 for every last-digit rule`() {
        assertEquals("042100005264", expandUpcE("425261")) // 末位 0-2
        assertEquals("012300000451", expandUpcE("123453")) // 末位 3
        assertEquals("012340000015", expandUpcE("123414")) // 末位 4
        assertEquals("012345000065", expandUpcE("123456")) // 末位 5-9
    }

    @Test
    fun `upc-e 12 digits passes through, other lengths and non digits drop`() {
        assertEquals("042100005264", expandUpcE("042100005264"))
        assertNull(expandUpcE("12345"))
        assertNull(expandUpcE("04252A14"))
    }

    @Test
    fun `formats are routed to upc ean and serial candidates`() {
        val c = classifyBarcodes(
            listOf(
                ScannedBarcode("012345678905", BarcodeKind.UPC_A),
                ScannedBarcode("4006381333931", BarcodeKind.EAN_13),
                ScannedBarcode("SN12345678", BarcodeKind.CODE_128),
                ScannedBarcode("https://x.co/1", BarcodeKind.QR_CODE)
            ),
            tracking = "1Z999"
        )
        assertEquals("012345678905", c.upc)
        assertEquals("4006381333931", c.ean)
        assertEquals(listOf("SN12345678"), c.serialCandidates)
    }

    @Test
    fun `upc-e becomes upc and ean-8 becomes ean`() {
        assertEquals("042100005264", classifyBarcodes(listOf(ScannedBarcode("04252614", BarcodeKind.UPC_E)), null).upc)
        assertEquals("96385074", classifyBarcodes(listOf(ScannedBarcode("96385074", BarcodeKind.EAN_8)), null).ean)
    }

    @Test
    fun `serial candidates drop 2d, url, gs1, short and values equal to upc ean or tracking`() {
        val c = classifyBarcodes(
            listOf(
                ScannedBarcode("012345678905", BarcodeKind.UPC_A),
                ScannedBarcode("012345678905", BarcodeKind.CODE_128),
                ScannedBarcode("1Z999AA10123456784", BarcodeKind.CODE_128),
                ScannedBarcode("www.example.com/p", BarcodeKind.CODE_128),
                ScannedBarcode("]C10100012345678905", BarcodeKind.CODE_128),
                ScannedBarcode("AB\u001D123456", BarcodeKind.CODE_128),
                ScannedBarcode("12345", BarcodeKind.CODE_39),
                ScannedBarcode("SNDATAMATRIX1", BarcodeKind.DATA_MATRIX),
                ScannedBarcode("PN-778899", BarcodeKind.CODE_39),
                ScannedBarcode("sn778899x", BarcodeKind.ITF),
                ScannedBarcode("PN-778899", BarcodeKind.CODE_93)
            ),
            tracking = "1z999aa10123456784"
        )
        assertEquals(listOf("PN-778899", "sn778899x"), c.serialCandidates)
    }
}
