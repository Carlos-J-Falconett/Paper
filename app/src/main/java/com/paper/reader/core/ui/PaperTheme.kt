package com.paper.reader.core.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.R

/**
 * One complete set of Paper colors. Every screen draws from [PaperColors], which reads the active
 * palette, so a new theme only needs a new palette registered in [PaperThemes].
 */
data class PaperPalette(
    val isDark: Boolean,
    /** Primary text, rules and frames. */
    val ink: Color,
    /** Raised surfaces: cards, sheets, menus, dialogs. */
    val coverPaper: Color,
    /** App background and the book page. */
    val readingPage: Color,
    /** Top and bottom bars. */
    val chrome: Color,
    val segmentBackground: Color,
    val segmentSelected: Color,
    val quietText: Color,
    val accentTeal: Color,
    val rust: Color,
    val openingStage: Color,
    val currentRowHighlight: Color,
    /** Surround behind comic and manga pages. */
    val comicSurround: Color,
    /** Drop shadows and scrims; stays dark in every theme. */
    val shadow: Color,
    val slate: Color = Color(0xFF4E6688),
    val ochre: Color = Color(0xFFB8923A),
    val tealTint: Color = Color(0xFFBFD3CF),
    val rose: Color = Color(0xFFE3B8A8),
    val sand: Color = Color(0xFFE6D7A6),
    val sage: Color = Color(0xFFCED5B8),
    val sky: Color = Color(0xFFBCC8D9),
    val nightLightAmber: Color = Color(0xFFFFB76B)
)

object PaperPalettes {
    /** Exact Paper e-ink palette from 05-ui-and-interactions.md §1. */
    val Light = PaperPalette(
        isDark = false,
        ink = Color(0xFF1A1A1A),
        coverPaper = Color(0xFFF6F5F0),
        readingPage = Color(0xFFEEEDE8),
        chrome = Color(0xFFF2F1EC),
        segmentBackground = Color(0xFFE1E0D9),
        segmentSelected = Color(0xFFFAF9F5),
        quietText = Color(0xFF4A4A47),
        accentTeal = Color(0xFF346664),
        rust = Color(0xFF9A4A33),
        openingStage = Color(0xFFD9D8D2),
        currentRowHighlight = Color(0xFFE3EBE8),
        comicSurround = Color(0xFF2A2A28),
        shadow = Color(0xFF1A1A1A)
    )

    /** Warm parchment paper with deep espresso ink for relaxed long-form book reading. */
    val Sepia = PaperPalette(
        isDark = false,
        ink = Color(0xFF261C14),
        coverPaper = Color(0xFFFAF4E6),
        readingPage = Color(0xFFF3EBD8),
        chrome = Color(0xFFEBE1CA),
        segmentBackground = Color(0xFFDFD4BA),
        segmentSelected = Color(0xFFFAF4E6),
        quietText = Color(0xFF524436),
        accentTeal = Color(0xFF245553),
        rust = Color(0xFF8A3C26),
        openingStage = Color(0xFFD7CCB4),
        currentRowHighlight = Color(0xFFE0E5DA),
        comicSurround = Color(0xFF231E19),
        shadow = Color(0xFF1A140F)
    )

    /** Comfortable dark grey paper with crisp white words; accents lifted to keep AA contrast. */
    val Dark = PaperPalette(
        isDark = true,
        ink = Color(0xFFF5F5F7),
        coverPaper = Color(0xFF303033),
        readingPage = Color(0xFF262628),
        chrome = Color(0xFF2B2B2E),
        segmentBackground = Color(0xFF3A3A3E),
        segmentSelected = Color(0xFF525258),
        quietText = Color(0xFFC2C2C7),
        accentTeal = Color(0xFF82C4BC),
        rust = Color(0xFFEB9478),
        openingStage = Color(0xFF1A1A1C),
        currentRowHighlight = Color(0xFF2E3D3B),
        comicSurround = Color(0xFF141416),
        shadow = Color(0xFF000000)
    )
}

/** A selectable app theme. Add an entry to [PaperThemes.all] to offer a new one. */
data class PaperThemeSpec(val id: String, val displayName: String, val palette: PaperPalette)

object PaperThemes {
    /** Not a palette: follows the phone's dark-mode setting between [LIGHT] and [DARK]. */
    const val SYSTEM_ID = "system"
    val LIGHT = PaperThemeSpec("light", "Light", PaperPalettes.Light)
    val SEPIA = PaperThemeSpec("sepia", "Sepia", PaperPalettes.Sepia)
    val DARK = PaperThemeSpec("dark", "Dark", PaperPalettes.Dark)

    val all: List<PaperThemeSpec> = listOf(LIGHT, SEPIA, DARK)

    /** Choices offered in settings, in order: System first, then every theme. */
    val choices: List<Pair<String, String>> = listOf(SYSTEM_ID to "System") + all.map { it.id to it.displayName }

    fun resolve(id: String?, systemDark: Boolean): PaperThemeSpec =
        all.firstOrNull { it.id == id } ?: if (systemDark) DARK else LIGHT
}

/**
 * The active palette's colors. Values are read from snapshot state, so composables and draw
 * blocks that read them update when the theme changes.
 */
object PaperColors {
    var palette: PaperPalette by mutableStateOf(PaperPalettes.Light)
        internal set

    val isDark: Boolean get() = palette.isDark
    val Ink: Color get() = palette.ink
    val CoverPaper: Color get() = palette.coverPaper
    val ReadingPage: Color get() = palette.readingPage
    val Chrome: Color get() = palette.chrome
    val SegmentBackground: Color get() = palette.segmentBackground
    val SegmentSelected: Color get() = palette.segmentSelected
    val QuietText: Color get() = palette.quietText
    val AccentTeal: Color get() = palette.accentTeal
    val Rust: Color get() = palette.rust
    val OpeningStage: Color get() = palette.openingStage
    val CurrentRowHighlight: Color get() = palette.currentRowHighlight
    val ComicSurround: Color get() = palette.comicSurround
    val Shadow: Color get() = palette.shadow

    // Spine colors
    val Slate: Color get() = palette.slate
    val Ochre: Color get() = palette.ochre
    val TealTint: Color get() = palette.tealTint
    val Rose: Color get() = palette.rose
    val Sand: Color get() = palette.sand
    val Sage: Color get() = palette.sage
    val Sky: Color get() = palette.sky

    // Warm night-light amber tint
    val NightLightAmber: Color get() = palette.nightLightAmber
}

/**
 * Bundled Google Fonts (SIL OFL 1.1) for Paper (05-ui-and-interactions.md §1):
 * - Literata (Regular, Medium, SemiBold, Bold, Italic via official variable TTFs)
 * - Bangers (comic display)
 * - Parisienne (handwritten `Start` / `End` at the ends of a series)
 */
@OptIn(ExperimentalTextApi::class)
object PaperFonts {
    val Literary: FontFamily = FontFamily(
        Font(
            resId = R.font.literata_variable,
            weight = FontWeight.Normal,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400))
        ),
        Font(
            resId = R.font.literata_variable,
            weight = FontWeight.Medium,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(500))
        ),
        Font(
            resId = R.font.literata_variable,
            weight = FontWeight.SemiBold,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        ),
        Font(
            resId = R.font.literata_variable,
            weight = FontWeight.Bold,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(700))
        ),
        Font(
            resId = R.font.literata_italic_variable,
            weight = FontWeight.Normal,
            style = FontStyle.Italic,
            variationSettings = FontVariation.Settings(FontVariation.weight(400))
        ),
        Font(
            resId = R.font.literata_italic_variable,
            weight = FontWeight.SemiBold,
            style = FontStyle.Italic,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        )
    )

    val ComicDisplay: FontFamily = FontFamily(
        Font(
            resId = R.font.bangers_regular,
            weight = FontWeight.Normal,
            style = FontStyle.Normal
        )
    )

    /** Handwritten script (Parisienne, OFL) for the "Start" and "End" of a series. */
    val Flourish: FontFamily = FontFamily(
        Font(
            resId = R.font.parisienne_regular,
            weight = FontWeight.Normal,
            style = FontStyle.Normal
        )
    )

    val UiSans: FontFamily = FontFamily.SansSerif
    val Monospace: FontFamily = FontFamily.Monospace
}

private fun paperColorScheme(p: PaperPalette): ColorScheme {
    val base = if (p.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.accentTeal,
        onPrimary = p.coverPaper,
        primaryContainer = p.currentRowHighlight,
        onPrimaryContainer = p.ink,
        secondary = p.rust,
        onSecondary = p.coverPaper,
        secondaryContainer = p.segmentBackground,
        onSecondaryContainer = p.ink,
        background = p.readingPage,
        onBackground = p.ink,
        surface = p.coverPaper,
        onSurface = p.ink,
        surfaceVariant = p.chrome,
        onSurfaceVariant = p.quietText,
        surfaceContainer = p.coverPaper,
        surfaceContainerLow = p.coverPaper,
        surfaceContainerHigh = p.coverPaper,
        surfaceContainerHighest = p.segmentBackground,
        inverseSurface = p.ink,
        inverseOnSurface = p.coverPaper,
        outline = p.ink,
        outlineVariant = p.segmentBackground,
        error = p.rust,
        onError = p.coverPaper
    )
}

/**
 * Paper typography leaves [TextStyle.color] unspecified so Material components (`Button`,
 * `TextButton`, `Snackbar`, `OutlinedTextField`, `AlertDialog`) can style text via
 * `LocalContentColor` across every theme. [PaperTheme] sets `LocalContentColor` to `palette.ink`.
 */
fun paperTypography(): Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.2).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleLarge = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = PaperFonts.UiSans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = PaperFonts.UiSans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.4.sp
    ),
    labelMedium = TextStyle(
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.6.sp
    ),
    labelSmall = TextStyle(
        fontFamily = PaperFonts.UiSans,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.8.sp
    )
)

val PaperShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp),
    extraLarge = RoundedCornerShape(4.dp)
)

/**
 * Applies the theme chosen in settings ([themeId], or follow the system when it is
 * [PaperThemes.SYSTEM_ID] / unknown) to [PaperColors] and Material components.
 */
@Composable
fun PaperTheme(themeId: String? = PaperThemes.SYSTEM_ID, content: @Composable () -> Unit) {
    val palette = PaperThemes.resolve(themeId, isSystemInDarkTheme()).palette
    // Set before the children compose so the whole tree draws with one palette.
    if (PaperColors.palette != palette) PaperColors.palette = palette
    val colorScheme = remember(palette) { paperColorScheme(palette) }
    val typography = remember { paperTypography() }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        shapes = PaperShapes
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.ink, content = content)
    }
}
