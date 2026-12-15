package com.paper.reader.core.model

enum class SpinePattern {
    NONE,
    DOTS,
    HATCH,
    LINES
}

enum class SpineBandStyle {
    NONE,
    TOP_BOTTOM_SINGLE,
    TOP_BOTTOM_DOUBLE,
    CENTER_RULE
}

data class SpinePaletteEntry(
    val fillArgb: Long,
    val inkArgb: Long,
    val isLight: Boolean
)

data class SpineStyle(
    val widthDp: Int,
    val heightDp: Int,
    val fillArgb: Long,
    val inkArgb: Long,
    val isLightFill: Boolean,
    val pattern: SpinePattern,
    val bandStyle: SpineBandStyle
)

/**
 * Deterministic spine appearance generator (01-product-and-features.md §2.4, 05-ui-and-interactions.md §1).
 * Uses stable 64-bit FNV-1a hash so style never changes across app launches.
 */
object SpineStyleGenerator {

    private val palette = listOf(
        SpinePaletteEntry(0xFFF6F5F0, 0xFF1A1A1A, true),  // Cover paper
        SpinePaletteEntry(0xFFBFD3CF, 0xFF1A1A1A, true),  // Teal tint
        SpinePaletteEntry(0xFFE3B8A8, 0xFF1A1A1A, true),  // Rose
        SpinePaletteEntry(0xFFE6D7A6, 0xFF1A1A1A, true),  // Sand
        SpinePaletteEntry(0xFFCED5B8, 0xFF1A1A1A, true),  // Sage
        SpinePaletteEntry(0xFFBCC8D9, 0xFF1A1A1A, true),  // Sky
        SpinePaletteEntry(0xFF346664, 0xFFF6F5F0, false), // Accent teal
        SpinePaletteEntry(0xFF9A4A33, 0xFFF6F5F0, false), // Rust
        SpinePaletteEntry(0xFF4E6688, 0xFFF6F5F0, false), // Slate
        SpinePaletteEntry(0xFFB8923A, 0xFF1A1A1A, true),  // Ochre
        SpinePaletteEntry(0xFF1A1A1A, 0xFFF6F5F0, false)  // Ink
    )

    fun stableHash64(input: String): Long {
        var hash = -0x340d631b7bdddcdbL // FNV offset basis 0xcbf29ce484222325
        val normalized = input.trim().lowercase()
        for (i in normalized.indices) {
            hash = hash xor normalized[i].code.toLong()
            hash *= 0x100000001b3L // FNV prime
        }
        return hash
    }

    fun forTitle(
        title: String,
        pageCount: Int = 0,
        chapterCount: Int = 0,
        isManga: Boolean = false
    ): SpineStyle {
        val h = stableHash64(title)
        val u1 = ((h ushr 0) and 0xFFFFL).toInt()
        val u2 = ((h ushr 16) and 0xFFFFL).toInt()
        val u3 = ((h ushr 32) and 0xFFFFL).toInt()
        val u4 = ((h ushr 48) and 0xFFFFL).toInt()

        val colorEntry = palette[u1 % palette.size]

        // Base width 20..44 dp, influenced by page count (and chapter count for manga)
        val baseWidth = 22 + (u2 % 14) // 22..35
        val pageBoost = when {
            pageCount >= 600 -> 9
            pageCount >= 350 -> 6
            pageCount >= 150 -> 3
            pageCount > 0 -> 1
            else -> 0
        }
        val chapterBoost = if (isManga && chapterCount > 1) {
            (chapterCount / 6).coerceIn(2, 12)
        } else {
            0
        }
        val widthDp = (baseWidth + pageBoost + chapterBoost).coerceIn(20, 44)

        // Height 112..140 dp
        val heightDp = 112 + (u3 % 29) // 112..140

        // Patterns only on light fills
        val pattern = if (colorEntry.isLight) {
            when (u4 % 6) {
                0 -> SpinePattern.DOTS
                1 -> SpinePattern.HATCH
                2 -> SpinePattern.LINES
                else -> SpinePattern.NONE
            }
        } else {
            SpinePattern.NONE
        }

        val bandStyle = when ((u2 + u4) % 4) {
            0 -> SpineBandStyle.NONE
            1 -> SpineBandStyle.TOP_BOTTOM_SINGLE
            2 -> SpineBandStyle.TOP_BOTTOM_DOUBLE
            else -> SpineBandStyle.CENTER_RULE
        }

        return SpineStyle(
            widthDp = widthDp,
            heightDp = heightDp,
            fillArgb = colorEntry.fillArgb,
            inkArgb = colorEntry.inkArgb,
            isLightFill = colorEntry.isLight,
            pattern = pattern,
            bandStyle = bandStyle
        )
    }
}
