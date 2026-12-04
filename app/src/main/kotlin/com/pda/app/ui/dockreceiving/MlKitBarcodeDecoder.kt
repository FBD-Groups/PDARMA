package com.pda.app.ui.dockreceiving

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.pda.app.ui.receivingentry.ProductBarcodeScanner
import com.pda.app.ui.receivingentry.barcodeKindOf
import com.pda.app.ui.receivingentry.logic.ScannedBarcode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Bundled ML Kit 条码解码（离线、不依赖 Google Play 服务）。对**全分辨率原图**解码。
 * 码头收货用 [decodeTracking]（挑出运单号），收货录入用 [scanAll]（全部条码 + 格式）。
 * 任何失败都返回 null / 空列表，绝不抛进拍照流程。
 */
@Singleton
class MlKitBarcodeDecoder @Inject constructor(
    @ApplicationContext private val context: Context
) : BarcodeDecoder, ProductBarcodeScanner {

    private companion object {
        const val TAG = "PDA/MlKitBarcodeDecoder"
    }

    // 不限制格式：标签上可能同时有 Code 128、QR Code、Data Matrix 等多种条码。
    private val scanner by lazy { BarcodeScanning.getClient() }

    private suspend fun decode(file: File): List<Barcode> = withContext(Dispatchers.IO) {
        try {
            val image = InputImage.fromFilePath(context, Uri.fromFile(file))
            suspendCancellableCoroutine { cont ->
                scanner.process(image)
                    .addOnSuccessListener { barcodes -> cont.resume(barcodes) }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "decode failed: ${e.message}")
                        cont.resume(emptyList())
                    }
            }
        } catch (e: Exception) {
            Log.w(TAG, "decode: ${e.message}", e)
            emptyList()
        }
    }

    override suspend fun decodeTracking(file: File): String? {
        val values = decode(file).mapNotNull { it.rawValue }
        val picked = pickTrackingBarcode(values)
        Log.i(TAG, "decoded ${values.size} barcode(s): $values -> tracking=${picked ?: "none"}")
        return picked
    }

    override suspend fun scanAll(file: File): List<ScannedBarcode> {
        val list = decode(file).mapNotNull { b -> b.rawValue?.let { ScannedBarcode(it, barcodeKindOf(b.format)) } }
        Log.i(TAG, "product barcodes: ${list.map { "${it.kind}:${it.value}" }}")
        return list
    }
}
