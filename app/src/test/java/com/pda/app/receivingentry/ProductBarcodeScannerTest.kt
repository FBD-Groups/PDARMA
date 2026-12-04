package com.pda.app.receivingentry

import com.google.mlkit.vision.barcode.common.Barcode
import com.pda.app.ui.receivingentry.barcodeKindOf
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductBarcodeScannerTest {
    @Test
    fun `ml kit formats map to barcode kinds`() {
        assertEquals(BarcodeKind.UPC_A, barcodeKindOf(Barcode.FORMAT_UPC_A))
        assertEquals(BarcodeKind.UPC_E, barcodeKindOf(Barcode.FORMAT_UPC_E))
        assertEquals(BarcodeKind.EAN_13, barcodeKindOf(Barcode.FORMAT_EAN_13))
        assertEquals(BarcodeKind.EAN_8, barcodeKindOf(Barcode.FORMAT_EAN_8))
        assertEquals(BarcodeKind.CODE_128, barcodeKindOf(Barcode.FORMAT_CODE_128))
        assertEquals(BarcodeKind.CODE_39, barcodeKindOf(Barcode.FORMAT_CODE_39))
        assertEquals(BarcodeKind.CODE_93, barcodeKindOf(Barcode.FORMAT_CODE_93))
        assertEquals(BarcodeKind.ITF, barcodeKindOf(Barcode.FORMAT_ITF))
        assertEquals(BarcodeKind.CODABAR, barcodeKindOf(Barcode.FORMAT_CODABAR))
        assertEquals(BarcodeKind.QR_CODE, barcodeKindOf(Barcode.FORMAT_QR_CODE))
        assertEquals(BarcodeKind.DATA_MATRIX, barcodeKindOf(Barcode.FORMAT_DATA_MATRIX))
        assertEquals(BarcodeKind.PDF417, barcodeKindOf(Barcode.FORMAT_PDF417))
        assertEquals(BarcodeKind.AZTEC, barcodeKindOf(Barcode.FORMAT_AZTEC))
        assertEquals(BarcodeKind.OTHER, barcodeKindOf(Barcode.FORMAT_UNKNOWN))
    }
}
