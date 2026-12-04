package com.pda.app.ui.dockreceiving

import java.io.File

/** 压缩产物：上传用 bytes，AI 解析用 base64（无 data URL 前缀）。 */
data class CompressedImage(val bytes: ByteArray, val base64: String) {
    // ByteArray needs custom equals/hashCode for value semantics (used in tests/state).
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CompressedImage) return false
        return bytes.contentEquals(other.bytes) && base64 == other.base64
    }
    override fun hashCode(): Int = 31 * bytes.contentHashCode() + base64.hashCode()
}

interface ImageEncoder {
    /**
     * 存档用：尽量保留拍照原图（不按 MAX_EDGE 裁边/缩边），对齐网页 `captureVideoFrameToFile`。
     */
    suspend fun prepareForUpload(file: File): ByteArray

    /** AI 解析用：降采样 → 缩放至最长边 MAX_EDGE → JPEG → bytes + base64。 */
    suspend fun compress(file: File): CompressedImage

    /**
     * 把 [source] 顺时针转 90° 写到 [target]（调用方给新文件名，界面按路径缓存的图会刷新）；[source] 不动。
     * 无损、保留原分辨率：复制文件后把 EXIF 方向转 90°。上传（≤3MB 原样带 EXIF，更大时缩边前按 EXIF 转正）、
     * AI 压缩和界面显示都按 EXIF 方向来。写不了 EXIF 的格式（比如相册里的 HEIC）才解码、转、重新编码成 JPEG。
     * 失败时抛异常，[target] 可能已经写了一半，由调用方删。
     */
    suspend fun rotate90(source: File, target: File)
}
