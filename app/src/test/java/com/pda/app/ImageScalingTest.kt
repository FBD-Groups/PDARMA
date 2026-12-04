package com.pda.app

import com.pda.app.ui.dockreceiving.calculateInSampleSize
import com.pda.app.ui.dockreceiving.displaySampleSize
import com.pda.app.ui.dockreceiving.exifOrientationAfterRotate90
import com.pda.app.ui.dockreceiving.scaledSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageScalingTest {

    @Test
    fun `inSampleSize is 1 when image already within maxEdge`() {
        assertEquals(1, calculateInSampleSize(1600, 1200, 1800))
    }

    @Test
    fun `inSampleSize grows as powers of two for oversized images`() {
        assertEquals(2, calculateInSampleSize(4000, 3000, 1800))
        assertEquals(4, calculateInSampleSize(8000, 6000, 1800))
    }

    @Test
    fun `scaledSize keeps longest edge at maxEdge and preserves aspect ratio`() {
        val (w, h) = scaledSize(3600, 1800, 1800)
        assertEquals(1800, w)
        assertEquals(900, h)
    }

    @Test
    fun `scaledSize is unchanged when within maxEdge`() {
        val (w, h) = scaledSize(1000, 800, 1800)
        assertEquals(1000, w)
        assertEquals(800, h)
    }

    @Test
    fun `scaledSize handles portrait orientation`() {
        val (w, h) = scaledSize(1200, 3600, 1800)
        assertEquals(600, w)
        assertEquals(1800, h)
    }

    @Test
    fun `display sample size stays within about 1_5x of the target and may go a bit below`() {
        assertEquals(1, displaySampleSize(1600, 1200, 1600))
        assertEquals(2, displaySampleSize(4000, 3000, 1600))   // 2000px，目标的 1.25 倍
        assertEquals(8, displaySampleSize(8000, 6000, 1080))   // 1000px，略小于目标
        assertEquals(16, displaySampleSize(4000, 3000, 256))   // 缩略图：250px
        assertEquals(1, displaySampleSize(0, 0, 256))
    }

    @Test
    fun `exif orientation after a clockwise quarter turn`() {
        // 不翻转：1 → 6 → 3 → 8 → 1；翻转：2 → 7 → 4 → 5 → 2（和 androidx ExifInterface.rotate 一致）。
        assertEquals(listOf(6, 3, 8, 1), listOf(1, 6, 3, 8).map(::exifOrientationAfterRotate90))
        assertEquals(listOf(7, 4, 5, 2), listOf(2, 7, 4, 5).map(::exifOrientationAfterRotate90))
        assertEquals(6, exifOrientationAfterRotate90(0))   // 未定义按正常处理
    }

    @Test
    fun `scaledSize never returns zero for tiny inputs`() {
        val (w, h) = scaledSize(1, 1, 1800)
        assertTrue(w >= 1 && h >= 1)
    }
}
