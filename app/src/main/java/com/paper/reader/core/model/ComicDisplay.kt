package com.paper.reader.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * How comic/manga pages are shown: page shaping (crop, split, spread pairing) and image
 * adjustments. Applied live while reading; the files are never changed.
 */
@Serializable
data class ComicDisplaySettings(
    /** Trim the plain white or black border around each page. */
    val cropMargins: Boolean = false,
    /** On a one-page screen, show a wide double page as its two halves in reading order. */
    val splitDoublePages: Boolean = false,
    /** Legacy flag: kept for saved-prefs compatibility; superseded by [coverPageMode]. */
    val shiftSpreads: Boolean = false,
    /** How page 1 is aligned in two-page spreads: auto-detect cover, always solo, or pair from 1. */
    val coverPageMode: CoverPageMode? = null,
    /** How a page is sized to the screen. */
    val pageFit: PageFit = PageFit.FIT,
    /** Tap a speech bubble to show an enlarged copy of it over the page. */
    val magnifyBubbles: Boolean = true,
    /** Press and hold a page to open it on its own, zoomed in on the held spot. */
    val holdToOpenPage: Boolean = true,
    /** Added to every channel, -0.4..0.4 of full scale. */
    val brightness: Float = 0f,
    /** Around mid grey, 0.5..2. */
    val contrast: Float = 1f,
    /** Above 1 darkens mid-tones and thin lines, below 1 lightens them. 0.5..2.2. */
    val gamma: Float = 1f,
    /** 0 = grayscale, 1 = as printed, up to 1.6. */
    val saturation: Float = 1f,
    /** Warm paper tint, 0..1. */
    val sepia: Float = 0f
) {
    val hasColorAdjustments: Boolean
        get() = brightness != 0f || contrast != 1f || saturation != 1f || sepia != 0f

    val hasGamma: Boolean get() = gamma != 1f

    /** Resolved cover-alignment mode (migrates legacy [shiftSpreads] seamlessly). */
    val effectiveCoverPageMode: CoverPageMode
        get() = coverPageMode ?: if (shiftSpreads) CoverPageMode.PAIRED else CoverPageMode.AUTO

    /** Same page shaping with neutral colors. */
    fun withNeutralImage(): ComicDisplaySettings =
        copy(brightness = 0f, contrast = 1f, gamma = 1f, saturation = 1f, sepia = 0f)

    /** Values clamped to the ranges the controls offer (guards hand-edited or old data). */
    fun sanitized(): ComicDisplaySettings = copy(
        brightness = brightness.finiteOr(0f).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
        contrast = contrast.finiteOr(1f).coerceIn(MIN_CONTRAST, MAX_CONTRAST),
        gamma = gamma.finiteOr(1f).coerceIn(MIN_GAMMA, MAX_GAMMA),
        saturation = saturation.finiteOr(1f).coerceIn(MIN_SATURATION, MAX_SATURATION),
        sepia = sepia.finiteOr(0f).coerceIn(0f, 1f)
    )

    /**
     * Row-major 4×5 color matrix (Android [android.graphics.ColorMatrix] layout, offsets in
     * 0..255) for brightness, contrast, saturation and sepia, in that order of effect:
     * saturation and sepia first, then contrast around mid grey, then brightness.
     */
    fun colorMatrix(): FloatArray {
        var m = identity()
        if (saturation != 1f) m = concat(saturationMatrix(saturation), m)
        if (sepia != 0f) m = concat(sepiaMatrix(sepia), m)
        if (contrast != 1f || brightness != 0f) {
            val offset = 127.5f * (1f - contrast) + brightness * 255f
            m = concat(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, offset,
                    0f, contrast, 0f, 0f, offset,
                    0f, 0f, contrast, 0f, offset,
                    0f, 0f, 0f, 1f, 0f
                ),
                m
            )
        }
        return m
    }

    companion object {
        const val MIN_BRIGHTNESS = -0.4f
        const val MAX_BRIGHTNESS = 0.4f
        const val MIN_CONTRAST = 0.5f
        const val MAX_CONTRAST = 2f
        const val MIN_GAMMA = 0.5f
        const val MAX_GAMMA = 2.2f
        const val MIN_SATURATION = 0f
        const val MAX_SATURATION = 1.6f

        private fun Float.finiteOr(fallback: Float) = if (isFinite()) this else fallback

        private fun identity() = floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )

        // Rec. 709 luma weights, as Android's ColorMatrix.setSaturation uses.
        private fun saturationMatrix(s: Float): FloatArray {
            val r = 0.213f * (1 - s)
            val g = 0.715f * (1 - s)
            val b = 0.072f * (1 - s)
            return floatArrayOf(
                r + s, g, b, 0f, 0f,
                r, g + s, b, 0f, 0f,
                r, g, b + s, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        }

        /** Blends toward the classic sepia transform by [amount]. */
        private fun sepiaMatrix(amount: Float): FloatArray {
            val sepia = floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            val id = identity()
            return FloatArray(20) { i -> id[i] + (sepia[i] - id[i]) * amount }
        }

        /** a ∘ b: applies [b] first, then [a]. */
        internal fun concat(a: FloatArray, b: FloatArray): FloatArray {
            val out = FloatArray(20)
            for (row in 0 until 4) {
                for (col in 0 until 5) {
                    var v = if (col == 4) a[row * 5 + 4] else 0f
                    for (k in 0 until 4) v += a[row * 5 + k] * b[k * 5 + col]
                    out[row * 5 + col] = v
                }
            }
            return out
        }
    }
}

/** How comic pages are sized to the screen. */
@Serializable
enum class PageFit(val displayName: String) {
    /** Every regular page shares a uniform height and width; wide spreads keep their own shape. */
    FIT("Fit"),
    /** Stretches across the full width at 80% screen height, leaving top and bottom space to avoid distortion. */
    STRETCH_80("80%"),
    /** Resized to exactly the screen (or its half in spreads): no bars, slightly reshaped. */
    STRETCH("Stretch"),
    /** Enlarged until no bars are left, keeping its shape; the overflowing edges are cut. */
    FILL("Fill")
}

/** How the first page is handled in two-page spreads. */
@Serializable
enum class CoverPageMode(val displayName: String) {
    /** Automatically detect whether page 1 is a cover image and align all remaining pages together. */
    AUTO("Auto"),
    /** Always show page 1 on its own (1, 2–3, 4–5…). */
    ALONE("Cover Alone"),
    /** Pair starting from page 1 (1–2, 3–4…). */
    PAIRED("Pair From 1")
}

/** Global comic settings plus titles that have their own (keyed by [MetadataKeys]). */
@Serializable
data class ComicDisplayPrefs(
    val global: ComicDisplaySettings = ComicDisplaySettings(),
    val titles: Map<String, ComicDisplaySettings> = emptyMap()
) {
    /** What a title uses: its own settings when it has them, else the global ones. */
    fun effectiveFor(titleKey: String?): ComicDisplaySettings =
        (titleKey?.let { titles[it] } ?: global).sanitized()

    fun hasOwn(titleKey: String?): Boolean = titleKey != null && titleKey in titles

    fun withGlobal(settings: ComicDisplaySettings) = copy(global = settings.sanitized())

    fun withTitle(titleKey: String, settings: ComicDisplaySettings?) = copy(
        titles = if (settings == null) titles - titleKey else titles + (titleKey to settings.sanitized())
    )

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun decode(raw: String?): ComicDisplayPrefs =
            if (raw.isNullOrBlank()) ComicDisplayPrefs()
            else runCatching { json.decodeFromString(serializer(), raw) }
                .map { p -> ComicDisplayPrefs(p.global.sanitized(), p.titles.mapValues { it.value.sanitized() }) }
                .getOrDefault(ComicDisplayPrefs())
    }
}
