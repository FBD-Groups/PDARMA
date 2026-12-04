package com.pda.app.ui.camera

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 把相册选中的图片复制到 cacheDir，返回和相机拍照一样的临时文件（设计 §4 ②「相册」）。失败返回 null。 */
suspend fun copyImageToCache(context: Context, uri: Uri): File? = withContext(Dispatchers.IO) {
    val file = File.createTempFile("gallery", ".jpg", context.cacheDir)
    try {
        val input = context.contentResolver.openInputStream(uri)
        if (input == null) {
            file.delete()
            return@withContext null
        }
        input.use { src -> file.outputStream().use { dst -> src.copyTo(dst) } }
        file
    } catch (e: Exception) {
        Log.w("PDA/GalleryImport", "copyImageToCache: ${e.message}")
        file.delete()
        null
    }
}
