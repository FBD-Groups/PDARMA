package com.pda.app.ui.dockreceiving

import kotlin.math.max
import kotlin.math.roundToInt

/** 对齐 web imageCompress.ts。 */
const val MAX_EDGE = 1800
const val JPEG_QUALITY = 80  // web 用 0.8；Android Bitmap.compress 用 0..100

/**
 * BitmapFactory.Options.inSampleSize：最大的 2 的幂，使降采样后最长边仍 >= maxEdge，
 * 以便后续精确缩放到 maxEdge 时不放大。纯函数，可单元测试。
 */
fun calculateInSampleSize(srcWidth: Int, srcHeight: Int, maxEdge: Int): Int {
    val longest = max(srcWidth, srcHeight)
    var sample = 1
    while (longest / (sample * 2) >= maxEdge) {
        sample *= 2
    }
    return sample
}

/** 保持宽高比，把最长边缩到 maxEdge（不放大）。返回至少 1×1。 */
fun scaledSize(srcWidth: Int, srcHeight: Int, maxEdge: Int): Pair<Int, Int> {
    val longest = max(srcWidth, srcHeight)
    if (longest <= maxEdge) return srcWidth to srcHeight
    val scale = maxEdge.toDouble() / longest
    val w = max(1, (srcWidth * scale).roundToInt())
    val h = max(1, (srcHeight * scale).roundToInt())
    return w to h
}

/**
 * 只为显示解码（查看器 / 缩略图）：最大的 2 的幂 s，使降采样后最长边仍不小于 [target] 的 2/3。
 * 结果落在目标的约 0.67–1.5 倍之间，不再额外缩放，省一次大图分配。
 */
fun displaySampleSize(srcWidth: Int, srcHeight: Int, target: Int): Int {
    val longest = max(srcWidth, srcHeight)
    var sample = 1
    while (longest / (sample * 2) * 3 >= target * 2) sample *= 2
    return sample
}

/**
 * 图片顺时针转 90° 后的 EXIF 方向值（和 androidx `ExifInterface.rotate(90)` 一致）：
 * 不翻转 1 → 6 → 3 → 8 → 1，翻转 2 → 7 → 4 → 5 → 2；未定义 / 不认识的按 1（正常）处理。
 */
fun exifOrientationAfterRotate90(orientation: Int): Int {
    val plain = listOf(1, 6, 3, 8)
    val flipped = listOf(2, 7, 4, 5)
    return when (orientation) {
        in plain -> plain[(plain.indexOf(orientation) + 1) % 4]
        in flipped -> flipped[(flipped.indexOf(orientation) + 1) % 4]
        else -> 6
    }
}
