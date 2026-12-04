package com.pda.app.ui.receivingentry

import com.google.mlkit.vision.barcode.common.Barcode
import com.pda.app.ui.receivingentry.logic.BarcodeKind
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import java.io.File

/** 返回一张照片里的所有条码及格式（设计 §6.2 第 1 点）。失败返回空列表，绝不抛进拍照流程。 */
interface ProductBarcodeScanner {
    suspend fun scanAll(file: File): List<ScannedBarcode>
}

fun barcodeKindOf(format: Int): BarcodeKind = when (format) {
    Barcode.FORMAT_UPC_A -> BarcodeKind.UPC_A
    Barcode.FORMAT_UPC_E -> BarcodeKind.UPC_E
    Barcode.FORMAT_EAN_13 -> BarcodeKind.EAN_13
    Barcode.FORMAT_EAN_8 -> BarcodeKind.EAN_8
    Barcode.FORMAT_CODE_128 -> BarcodeKind.CODE_128
    Barcode.FORMAT_CODE_39 -> BarcodeKind.CODE_39
    Barcode.FORMAT_CODE_93 -> BarcodeKind.CODE_93
    Barcode.FORMAT_ITF -> BarcodeKind.ITF
    Barcode.FORMAT_CODABAR -> BarcodeKind.CODABAR
    Barcode.FORMAT_QR_CODE -> BarcodeKind.QR_CODE
    Barcode.FORMAT_DATA_MATRIX -> BarcodeKind.DATA_MATRIX
    Barcode.FORMAT_PDF417 -> BarcodeKind.PDF417
    Barcode.FORMAT_AZTEC -> BarcodeKind.AZTEC
    else -> BarcodeKind.OTHER
}
