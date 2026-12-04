package com.pda.app.ui.receivingentry

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pda.app.ui.dockreceiving.applyExifOrientation
import com.pda.app.ui.dockreceiving.calculateInSampleSize
import com.pda.app.ui.dockreceiving.scaledSize
import com.pda.app.ui.i18n.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "PDA/PhotoViewer"

/**
 * 这一件已拍照片的全屏查看器（② 的「相册」、③ 点缩略图都打开它）：左右滑看大图，
 * 对当前这张可以旋转、删除（先确认）、上传失败时重传。删到一张不剩自动关闭。
 *
 * [onAddFromGallery] 非空时底部多一个「从手机相册添加」（只有 ② 有），[canAdd] 控制它能不能点。
 * [actionsEnabled] 为 false（③ 保存在途）时旋转 / 删除 / 重传都禁用，只能看。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoViewer(
    photos: List<UnitPhoto>,
    startPhotoId: Long?,
    actionsEnabled: Boolean,
    onRotate: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onDismiss: () -> Unit,
    onAddFromGallery: (() -> Unit)? = null,
    canAdd: Boolean = false
) {
    val s = LocalAppStrings.current
    val initialPage = remember { photos.indexOfFirst { it.id == startPhotoId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = initialPage) { photos.size }
    var confirmDelete by remember { mutableStateOf<Long?>(null) }

    // 删到一张不剩就关；一开始就是空的（② 还没拍）则显示空状态，可以从手机相册添加。
    var hadPhotos by remember { mutableStateOf(photos.isNotEmpty()) }
    LaunchedEffect(photos.isEmpty()) {
        if (photos.isNotEmpty()) hadPhotos = true else if (hadPhotos) onDismiss()
    }
    // 从手机相册加进来一张：翻到它。
    var lastCount by remember { mutableIntStateOf(photos.size) }
    LaunchedEffect(photos.size) {
        if (photos.size > lastCount && photos.isNotEmpty()) pager.animateScrollToPage(photos.lastIndex)
        lastCount = photos.size
    }

    val maxEdgePx = with(LocalDensity.current) {
        val c = LocalConfiguration.current
        maxOf(c.screenWidthDp, c.screenHeightDp).dp.roundToPx().coerceIn(720, 2048)
    }
    val current = photos.getOrNull(pager.currentPage.coerceAtMost(photos.lastIndex))

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    current?.let { p ->
                        s.rcv_viewerCounter(
                            photos.indexOf(p) + 1, photos.size,
                            if (p.category == PhotoCategory.Product) s.rcv_categoryProduct else s.rcv_categoryBox
                        )
                    } ?: s.rcv_photos,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = s.rcv_viewerClose, tint = Color.White)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (photos.isEmpty()) {
                    Text(s.rcv_viewerEmpty, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
                } else {
                    HorizontalPager(
                        state = pager,
                        key = { i -> photos.getOrNull(i)?.id ?: -i.toLong() },
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        photos.getOrNull(page)?.let { ViewerPage(it, maxEdgePx) }
                    }
                }
            }

            ViewerActions(
                photo = current,
                actionsEnabled = actionsEnabled,
                onRotate = onRotate,
                onAskDelete = { confirmDelete = it },
                onRetry = onRetry,
                onAddFromGallery = onAddFromGallery,
                canAdd = canAdd
            )
        }

        confirmDelete?.let { id ->
            AlertDialog(
                onDismissRequest = { confirmDelete = null },
                title = { Text(s.rcv_deletePhotoTitle) },
                text = { Text(s.rcv_deletePhotoBody) },
                confirmButton = {
                    TextButton(onClick = { confirmDelete = null; onDelete(id) }, enabled = actionsEnabled) {
                        Text(s.rcv_delete, color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(s.common_cancel) } }
            )
        }
    }
}

@Composable
private fun ViewerPage(photo: UnitPhoto, maxEdgePx: Int) {
    val bmp = rememberPhotoBitmap(photo.file, maxEdgePx)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (bmp == null) {
            CircularProgressIndicator(color = Color.White)
        } else {
            Image(bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
    }
}

/** 底部操作：上传状态一行（失败可点重试）、旋转 + 删除一行、「从手机相册添加」一行。大字体时按钮文字可以折两行。 */
@Composable
private fun ViewerActions(
    photo: UnitPhoto?,
    actionsEnabled: Boolean,
    onRotate: (Long) -> Unit,
    onAskDelete: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onAddFromGallery: (() -> Unit)?,
    canAdd: Boolean
) {
    val s = LocalAppStrings.current
    val padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (photo?.upload) {
            UploadState.Failed -> FilledTonalButton(
                onClick = { onRetry(photo.id) },
                enabled = actionsEnabled,
                contentPadding = padding,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(s.rcv_uploadFailedTapRetry, maxLines = 2, textAlign = TextAlign.Center)
            }
            UploadState.Uploading -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(s.rcv_uploading, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            is UploadState.Uploaded, null -> Unit
        }
        if (photo != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(
                    onClick = { onRotate(photo.id) },
                    enabled = actionsEnabled && photo.canRotate,
                    contentPadding = padding,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) {
                    Icon(Icons.Default.Rotate90DegreesCw, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(s.rcv_rotate, maxLines = 2, textAlign = TextAlign.Center)
                }
                FilledTonalButton(
                    onClick = { onAskDelete(photo.id) },
                    enabled = actionsEnabled,
                    contentPadding = padding,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(s.rcv_delete, maxLines = 2, textAlign = TextAlign.Center)
                }
            }
        }
        if (onAddFromGallery != null) {
            OutlinedButton(
                onClick = onAddFromGallery,
                enabled = canAdd,
                contentPadding = padding,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(s.rcv_addFromGallery, maxLines = 2, textAlign = TextAlign.Center)
            }
        }
    }
}

// ───────────────────────── 图片解码 / 缓存 ─────────────────────────

/**
 * 解码过的照片按「文件路径 @ 目标尺寸」缓存，按字节数限额（进程可用内存的 1/8）。
 * 旋转后是新文件名，自然拿到新图；淘汰时不 recycle，界面上可能还在画它。
 */
private object PhotoBitmapCache {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) {
        cache.put(key, bmp)
    }
}

/** 在 IO 线程按 [maxEdgePx] 降采样解码、按 EXIF 转正，结果缓存；解码完成前返回 null。 */
@Composable
fun rememberPhotoBitmap(file: File, maxEdgePx: Int): ImageBitmap? {
    val key = "${file.path}@$maxEdgePx"
    val bmp by produceState(initialValue = PhotoBitmapCache.get(key)?.asImageBitmap(), key) {
        val cached = PhotoBitmapCache.get(key)
        value = cached?.asImageBitmap() ?: withContext(Dispatchers.IO) {
            decodeOriented(file, maxEdgePx)?.also { PhotoBitmapCache.put(key, it) }
        }?.asImageBitmap()
    }
    return bmp
}

/** 降采样到最长边不超过 [maxEdge]，再按 EXIF 转正（和上传 / 旋转用的方向一致）。读不了返回 null。 */
private fun decodeOriented(file: File, maxEdge: Int): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge) }
        val decoded = BitmapFactory.decodeFile(file.path, opts) ?: return null
        val (w, h) = scaledSize(decoded.width, decoded.height, maxEdge)
        val scaled = if (w != decoded.width || h != decoded.height) {
            Bitmap.createScaledBitmap(decoded, w, h, true).also { if (it !== decoded) decoded.recycle() }
        } else decoded
        applyExifOrientation(scaled, file.path)
    } catch (e: Exception) {
        Log.w(TAG, "decode ${file.name} failed: ${e.message}")
        null
    }
}
