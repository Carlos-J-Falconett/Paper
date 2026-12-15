package com.paper.reader.reader.comic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Improves low-quality comic/manga pages:
 * - **Faded scans** (here, at decode time): grey-ish black-and-white scans get their black and
 *   white points restored with one native color-matrix pass. Color pages are left untouched so
 *   artwork keeps its intended tones.
 * - **Low resolution** (at draw time, see [pageSharpening]): pages shown larger than their source
 *   pixels are sharpened on the GPU at screen resolution, so line art stays crisp at no decode cost.
 */
object PageEnhancer {
    /** Mirrors the "Enhance Low-Quality Pages" setting. */
    @Volatile
    var enabled: Boolean = true

    private const val LEVELS_SAMPLE_WIDTH = 256

    /** Black/white points that stretch a faded grayscale scan to full contrast. */
    class Levels(val black: Int, val white: Int) {
        /** v -> (v - black) * 255 / (white - black) on every color channel (clamped by the draw). */
        val colorMatrix: ColorMatrix
            get() {
                val scale = 255f / (white - black)
                val offset = -black * scale
                return ColorMatrix(
                    floatArrayOf(
                        scale, 0f, 0f, 0f, offset,
                        0f, scale, 0f, 0f, offset,
                        0f, 0f, scale, 0f, offset,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
    }

    /**
     * Measures a small preview of the page. Returns null for color pages, pages that already use
     * the full tonal range, and nearly blank pages (stretching those would only amplify noise).
     */
    fun levelsFor(bytes: ByteArray, srcWidth: Int): Levels? {
        if (!enabled) return null
        var sample = 1
        while (srcWidth / (sample * 2) >= LEVELS_SAMPLE_WIDTH) sample *= 2
        val preview = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull() ?: return null
        try {
            return levelsFor(preview)
        } finally {
            preview.recycle()
        }
    }

    internal fun levelsFor(preview: Bitmap): Levels? {
        val w = preview.width
        val h = preview.height
        if (w < 8 || h < 8) return null
        val px = IntArray(w * h)
        preview.getPixels(px, 0, w, 0, 0, w, h)
        val histogram = IntArray(256)
        var colorful = 0
        for (p in px) {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            if (max(r, max(g, b)) - min(r, min(g, b)) > 40) colorful++
            histogram[(r * 77 + g * 151 + b * 28) ushr 8]++
        }
        // More than a few percent of saturated pixels means a color page: leave it as drawn.
        if (colorful > px.size / 25) return null
        val black = percentile(histogram, px.size, 0.005f)
        val white = percentile(histogram, px.size, 0.995f)
        if (black <= 12 && white >= 243) return null
        if (white - black < 96) return null
        // Never stretch by more than ~1.6× so heavy grain doesn't turn into speckle.
        val minSpread = (255 / 1.6f).roundToInt()
        return if (white - black >= minSpread) Levels(black, white) else Levels(black, black + minSpread)
    }

    private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
        val goal = (total * fraction).toInt()
        var seen = 0
        for (v in 0..255) {
            seen += histogram[v]
            if (seen > goal) return v
        }
        return 255
    }

    /** Returns [bitmap] with [levels] applied (a new bitmap; [bitmap] is recycled), or as-is. */
    fun applyLevels(bitmap: Bitmap, levels: Levels?): Bitmap {
        if (levels == null) return bitmap
        val out = runCatching { Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888) }
            .getOrNull() ?: return bitmap
        Canvas(out).drawBitmap(bitmap, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(levels.colorMatrix) })
        bitmap.recycle()
        return out
    }
}
