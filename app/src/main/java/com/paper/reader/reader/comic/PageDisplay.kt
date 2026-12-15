package com.paper.reader.reader.comic

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.paper.reader.core.model.ComicDisplaySettings
import com.paper.reader.core.model.PageFit
import com.paper.reader.reader.common.reportPageFlipImageBounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * The comic display settings for the open title (crop, split, pairing, image adjustments).
 * Null for books and anything that isn't a comic, which then draws as before.
 */
val LocalComicDisplay = compositionLocalOf<ComicDisplaySettings?> { null }

/** The color filter for comic pages: the adjustments when there are any, else [base]. */
@Composable
fun ComicDisplaySettings?.colorFilterOr(base: ColorFilter?): ColorFilter? {
    val settings = this
    return remember(settings, base) {
        if (settings != null && settings.hasColorAdjustments) {
            ColorFilter.colorMatrix(ColorMatrix(settings.colorMatrix()))
        } else {
            base
        }
    }
}

/**
 * Remembers each page's printed area so margins are measured once per page. Crops are kept as
 * fractions, so they still fit when the page is decoded again at another size.
 */
class PageCropCache {
    private object NoCrop

    private val bounds = ConcurrentHashMap<Long, Any>()

    private fun key(page: Int, half: PageHalf?): Long = page.toLong() * 3 + (half?.ordinal?.plus(1) ?: 0)

    /** The area to draw when already measured; null when not measured yet. */
    fun cached(page: Int, half: PageHalf?, bitmap: Bitmap): PixelRect? {
        val region = PixelRect.half(bitmap.width, bitmap.height, half)
        return when (val found = bounds[key(page, half)]) {
            null -> null
            NoCrop -> region
            else -> (found as PageCrop.Bounds).applyTo(region)
        }
    }

    suspend fun measure(page: Int, half: PageHalf?, bitmap: Bitmap): PixelRect {
        cached(page, half, bitmap)?.let { return it }
        val region = PixelRect.half(bitmap.width, bitmap.height, half)
        val found = withContext(Dispatchers.Default) {
            runCatching { bitmap.lumaSample(region)?.let { (luma, w, h) -> PageCrop.contentBounds(luma, w, h) } }.getOrNull()
        }
        bounds[key(page, half)] = found ?: NoCrop
        return found?.applyTo(region) ?: region
    }
}

/** A grayscale copy of [region], at most ~240 px on its long side. */
private fun Bitmap.lumaSample(region: PixelRect): Triple<IntArray, Int, Int>? {
    if (isRecycled || region.width <= 0 || region.height <= 0) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && config == Bitmap.Config.HARDWARE) return null
    val scale = min(1f, 240f / max(region.width, region.height))
    val small = Bitmap.createBitmap(
        this, region.left, region.top, region.width, region.height,
        Matrix().apply { setScale(scale, scale) }, true
    )
    try {
        val w = small.width
        val h = small.height
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            pixels[i] = (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) shr 8
        }
        return Triple(pixels, w, h)
    } finally {
        if (small !== this) small.recycle()
    }
}

/**
 * The part of [bitmap] to show for [page]: the whole page or one [half], trimmed of its border
 * when [crop] is on. Null only while the border is being measured (a few milliseconds).
 */
@Composable
fun rememberPageRect(
    cache: PageCropCache,
    page: Int,
    half: PageHalf?,
    bitmap: Bitmap,
    crop: Boolean
): PixelRect? {
    if (!crop) return PixelRect.half(bitmap.width, bitmap.height, half)
    var rect by remember(cache, page, half, bitmap) { mutableStateOf(cache.cached(page, half, bitmap)) }
    LaunchedEffect(cache, page, half, bitmap) {
        if (rect == null) rect = cache.measure(page, half, bitmap)
    }
    return rect
}

/** Draws [rect] of [bitmap], sharpened when enlarged and with the comic [gamma] applied. */
@Composable
fun PageImage(
    bitmap: Bitmap,
    rect: PixelRect,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.Center,
    colorFilter: ColorFilter? = null,
    gamma: Float = 1f
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val painter = remember(image, rect) {
        BitmapPainter(
            image = image,
            srcOffset = IntOffset(rect.left, rect.top),
            srcSize = IntSize(rect.width.coerceAtLeast(1), rect.height.coerceAtLeast(1)),
            filterQuality = FilterQuality.High
        )
    }
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = contentScale,
        alignment = alignment,
        colorFilter = colorFilter,
        modifier = modifier
            .reportPageFlipImageBounds(
                contentWidthPx = rect.width,
                contentHeightPx = rect.height,
                contentScale = contentScale,
                alignment = alignment
            )
            .bubbleTarget { size -> listOf(BubbleMagnifierState.Piece(bitmap, rect, placedRect(rect, size, contentScale, alignment))) }
            .pageSharpening(rect.width, rect.height)
            .pageGamma(gamma)
    )
}

/** How [Image] sizes a page for this fit. */
val PageFit.contentScale: ContentScale
    get() = when (this) {
        PageFit.FIT -> ContentScale.Fit
        PageFit.STRETCH_80, PageFit.STRETCH -> ContentScale.FillBounds
        PageFit.FILL -> ContentScale.Crop
    }

/**
 * Pure sizing math for uniform Fit pages and 80%-height Stretch pages across manga and books:
 * - In Fit mode, every non-wide page in a chapter/book shares one canonical height and width
 *   (the median single-page aspect ratio fitted into the pane), while wide 2-page spreads are
 *   exempt and keep their own wide shape.
 * - In Stretch 80% mode, pages stretch across the full pane width at 80% of the screen height,
 *   leaving 10% breathing room at top and bottom so tall screens/panes don't distort the artwork.
 */
object PageSizing {
    const val DEFAULT_SINGLE_PAGE_ASPECT = 0.70f
    const val MIN_CANONICAL_ASPECT = 0.50f
    const val MAX_CANONICAL_ASPECT = 0.95f
    const val STRETCH_80_HEIGHT_FRACTION = 0.80f

    /** Median aspect ratio of non-wide pages, clamped to a natural single-page range. */
    fun canonicalPageAspect(ratios: Collection<Float>): Float {
        val single = ratios.filter {
            it.isFinite() && it >= 0.25f && !com.paper.reader.reader.common.Spreads.isDoublePageSpread(it)
        }.sorted()
        if (single.isEmpty()) return DEFAULT_SINGLE_PAGE_ASPECT
        val mid = single.size / 2
        val median = if (single.size % 2 == 1) single[mid] else (single[mid - 1] + single[mid]) / 2f
        return median.coerceIn(MIN_CANONICAL_ASPECT, MAX_CANONICAL_ASPECT)
    }

    /** Exact (width, height) in pixels that fits [canonicalAspect] inside [paneWidth] × [paneHeight]. */
    fun uniformFitSize(paneWidth: Float, paneHeight: Float, canonicalAspect: Float): Pair<Float, Float> {
        if (paneWidth <= 0f || paneHeight <= 0f || !canonicalAspect.isFinite() || canonicalAspect <= 0f) {
            return paneWidth.coerceAtLeast(0f) to paneHeight.coerceAtLeast(0f)
        }
        val paneAspect = paneWidth / paneHeight
        return if (canonicalAspect > paneAspect) {
            paneWidth to (paneWidth / canonicalAspect)
        } else {
            (paneHeight * canonicalAspect) to paneHeight
        }
    }

    /** Exact (width, height) in pixels for 80%-height stretch (10% space at top and bottom). */
    fun stretch80Size(paneWidth: Float, paneHeight: Float): Pair<Float, Float> =
        paneWidth.coerceAtLeast(0f) to (paneHeight * STRETCH_80_HEIGHT_FRACTION).coerceAtLeast(0f)
}

/** Width / height of what [rect] shows. */
val PixelRect.aspectRatio: Float get() = width.toFloat() / height.coerceAtLeast(1)

private const val GAMMA_AGSL = """
uniform shader image;
uniform float gamma;

half4 main(float2 c) {
    half4 p = image.eval(c);
    if (p.a <= 0.0) return p;
    half3 rgb = pow(p.rgb / p.a, half3(gamma));
    return half4(rgb * p.a, p.a);
}
"""

/**
 * Applies a gamma curve on the GPU: above 1 darkens mid-tones and thin line art (the e-reader
 * trick for pale scans), below 1 lightens them. No-op below Android 13.
 */
@Composable
fun Modifier.pageGamma(gamma: Float): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || gamma == 1f) return this
    val shader = remember { GammaShader() }
    return graphicsLayer { renderEffect = shader.effect(gamma) }
}

/** Whether this device can show the gamma setting. */
val gammaSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class GammaShader {
    private val shader = RuntimeShader(GAMMA_AGSL)

    fun effect(gamma: Float): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("gamma", gamma)
        return RenderEffect.createRuntimeShaderEffect(shader, "image").asComposeRenderEffect()
    }
}
