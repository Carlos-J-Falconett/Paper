package com.paper.reader.feature.shelf

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.BookshelfColorPreset
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.model.SpinePattern
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperPalette
import com.paper.reader.core.ui.drawPaperPattern
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sin

/** Visual material & architecture options for the Library's bookshelf view. */
enum class BookshelfStyle(
    val displayName: String,
    val tagline: String
) {
    PAPER_PRINT("Paper Print", "Classic e-ink hatch & ink ledge"),
    WARM_OAK("Warm Oak", "Honey grain & library cards"),
    DARK_WALNUT("Dark Walnut", "Wainscot & brass plates"),
    JAPANESE_HINOKI("Hinoki Cedar", "Pale timber & shoji wall"),
    FLOATING_MINIMAL("Floating", "Frameless ledges & soft shadow"),
    INDUSTRIAL_STEEL("Industrial", "Brushed iron, brackets & slate"),
    GLASS_BRASS("Glass & Brass", "Frosted glass & brass posts"),
    MIDNIGHT_STUDY("Midnight Study", "Ebony wood & warm lamp glow"),
    BOOKSHOP_CUBE("Bookshop Cube", "Thick modular cubby frame");

    companion object {
        fun fromName(name: String?): BookshelfStyle =
            entries.firstOrNull { it.name == name } ?: PAPER_PRINT
    }
}

val BookshelfConfig.bookshelfStyle: BookshelfStyle
    get() = BookshelfStyle.fromName(styleName)

val BookshelfConfig.customColor: Color?
    get() = customColorArgb?.let { Color(it) }

/** Selected [BookshelfStyle], persisted in `paper_ui` and shared live across screens. */
object BookshelfStylePreference {
    private const val KEY = "bookshelfStyle"
    @Volatile private var state: MutableStateFlow<BookshelfStyle>? = null

    fun flow(context: Context): StateFlow<BookshelfStyle> = state ?: synchronized(this) {
        state ?: MutableStateFlow(read(context)).also { state = it }
    }

    fun set(context: Context, style: BookshelfStyle) {
        prefs(context).edit().putString(KEY, style.name).apply()
        (flow(context) as MutableStateFlow).value = style
    }

    private fun read(context: Context): BookshelfStyle =
        prefs(context).getString(KEY, null)
            ?.let { name -> BookshelfStyle.entries.firstOrNull { it.name == name } }
            ?: BookshelfStyle.PAPER_PRINT

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("paper_ui", Context.MODE_PRIVATE)
}

/** Darkens (< 1) or lightens (> 1) a color cleanly while staying in valid sRGB bounds. */
private fun Color.shade(factor: Float): Color = if (factor < 1f) {
    lerp(Color.Black, this, factor.coerceIn(0f, 1f))
} else {
    lerp(this, Color.White, ((factor - 1f) / 1.5f).coerceIn(0f, 1f))
}

private fun Color.tint(custom: Color?, amount: Float): Color =
    if (custom == null) this else lerp(this, custom, amount.coerceIn(0f, 1f))

/** Harmonized recessed wall tone derived from a custom finish color. */
private fun customWallTone(baseWall: Color, custom: Color?, isDarkWall: Boolean, strength: Float): Color {
    if (custom == null) return baseWall
    val target = if (isDarkWall) {
        custom.shade(0.38f)
    } else if (custom.luminance() > 0.65f) {
        custom.shade(1.18f)
    } else {
        lerp(baseWall, custom.shade(1.45f), 0.38f)
    }
    return lerp(baseWall, target, strength)
}

/** Background color behind the scrollable list of shelves for each style. */
internal fun BookshelfStyle.containerBackground(palette: PaperPalette, customColor: Color? = null): Color {
    val base = when (this) {
        BookshelfStyle.PAPER_PRINT, BookshelfStyle.FLOATING_MINIMAL -> palette.readingPage
        BookshelfStyle.WARM_OAK -> if (palette.isDark) Color(0xFF231E18) else Color(0xFFEBE2D1)
        BookshelfStyle.DARK_WALNUT -> Color(0xFF281D15)
        BookshelfStyle.JAPANESE_HINOKI -> if (palette.isDark) Color(0xFF24211B) else Color(0xFFF3EDE0)
        BookshelfStyle.INDUSTRIAL_STEEL -> if (palette.isDark) Color(0xFF1D2024) else Color(0xFFD5D9DE)
        BookshelfStyle.GLASS_BRASS -> if (palette.isDark) Color(0xFF1B1E22) else Color(0xFFF6F6F3)
        BookshelfStyle.MIDNIGHT_STUDY -> Color(0xFF161311)
        BookshelfStyle.BOOKSHOP_CUBE -> if (palette.isDark) Color(0xFF22201E) else Color(0xFFE5DDD0)
    }
    if (customColor == null) return base
    val darkWall = this == BookshelfStyle.DARK_WALNUT || this == BookshelfStyle.MIDNIGHT_STUDY || palette.isDark
    val strength = when (this) {
        BookshelfStyle.PAPER_PRINT, BookshelfStyle.FLOATING_MINIMAL, BookshelfStyle.GLASS_BRASS -> 0.35f
        else -> 0.72f
    }
    return customWallTone(base, customColor, darkWall, strength)
}

/** Background behind the nameplate strip below the plank. */
internal fun BookshelfStyle.labelStripBackground(palette: PaperPalette, customColor: Color? = null): Color {
    val base = when (this) {
        BookshelfStyle.PAPER_PRINT, BookshelfStyle.FLOATING_MINIMAL -> palette.readingPage
        BookshelfStyle.WARM_OAK -> if (palette.isDark) Color(0xFF1F1A14) else Color(0xFFE2D7C3)
        BookshelfStyle.DARK_WALNUT -> Color(0xFF221811)
        BookshelfStyle.JAPANESE_HINOKI -> if (palette.isDark) Color(0xFF201D18) else Color(0xFFECE4D4)
        BookshelfStyle.INDUSTRIAL_STEEL -> if (palette.isDark) Color(0xFF181B1F) else Color(0xFFC9CED4)
        BookshelfStyle.GLASS_BRASS -> if (palette.isDark) Color(0xFF181B1F) else Color(0xFFF0EFEA)
        BookshelfStyle.MIDNIGHT_STUDY -> Color(0xFF13110F)
        BookshelfStyle.BOOKSHOP_CUBE -> if (palette.isDark) Color(0xFF1E1C1A) else Color(0xFFDCD3C4)
    }
    if (customColor == null) return base
    val darkWall = this == BookshelfStyle.DARK_WALNUT || this == BookshelfStyle.MIDNIGHT_STUDY || palette.isDark
    val strength = when (this) {
        BookshelfStyle.PAPER_PRINT, BookshelfStyle.FLOATING_MINIMAL, BookshelfStyle.GLASS_BRASS -> 0.35f
        else -> 0.72f
    }
    return customWallTone(base, customColor, darkWall, strength)
}

/** Draws the recessed back wall, lighting, and vertical side rails behind a shelf bay. */
internal fun DrawScope.drawShelfBay(
    style: BookshelfStyle,
    palette: PaperPalette,
    rowSeed: Int = 0,
    customColor: Color? = null
) {
    val w = size.width
    val h = size.height
    val c = customColor
    when (style) {
        BookshelfStyle.PAPER_PRINT -> {
            drawRect(style.containerBackground(palette, c))
        }
        BookshelfStyle.WARM_OAK -> {
            val wall = customWallTone(if (palette.isDark) Color(0xFF262019) else Color(0xFFEDE4D4), c, palette.isDark, 0.72f)
            drawRect(wall)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.14f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.22f
                )
            )
            val railW = 6.dp.toPx()
            val railBrush = Brush.horizontalGradient(
                listOf(
                    Color(0xFF8F6030).tint(c?.shade(0.82f), 0.85f),
                    Color(0xFFB9854B).tint(c?.shade(1.08f), 0.85f),
                    Color(0xFF7E5226).tint(c?.shade(0.72f), 0.85f)
                )
            )
            drawRect(brush = railBrush, topLeft = Offset(0f, 0f), size = Size(railW, h))
            drawRect(brush = railBrush, topLeft = Offset(w - railW, 0f), size = Size(railW, h))
        }
        BookshelfStyle.DARK_WALNUT -> {
            drawRect(customWallTone(Color(0xFF2B1F17), c, isDarkWall = true, strength = 0.78f))
            val panelW = 54.dp.toPx()
            var x = panelW
            val grooveHi = Color(0xFF4A3424).tint(c?.shade(0.68f), 0.75f).copy(alpha = 0.25f)
            while (x < w) {
                drawLine(Color.Black.copy(alpha = 0.22f), Offset(x, 0f), Offset(x, h), 1.dp.toPx())
                drawLine(grooveHi, Offset(x + 1.dp.toPx(), 0f), Offset(x + 1.dp.toPx(), h), 1.dp.toPx())
                x += panelW
            }
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.36f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.28f
                )
            )
            val railW = 7.dp.toPx()
            val railBrush = Brush.horizontalGradient(
                listOf(
                    Color(0xFF362113).tint(c?.shade(0.72f), 0.85f),
                    Color(0xFF5A3923).tint(c?.shade(0.95f), 0.85f),
                    Color(0xFF2A190E).tint(c?.shade(0.58f), 0.85f)
                )
            )
            drawRect(brush = railBrush, topLeft = Offset(0f, 0f), size = Size(railW, h))
            drawRect(brush = railBrush, topLeft = Offset(w - railW, 0f), size = Size(railW, h))
        }
        BookshelfStyle.JAPANESE_HINOKI -> {
            val wall = customWallTone(if (palette.isDark) Color(0xFF26231D) else Color(0xFFF5EFE2), c, palette.isDark, 0.65f)
            drawRect(wall)
            val gridColor = (if (palette.isDark) Color(0xFF474035) else Color(0xFFD9CEB8))
                .tint(c?.shade(if (palette.isDark) 0.7f else 0.9f), 0.55f)
                .copy(alpha = 0.45f)
            val stepX = 48.dp.toPx()
            var gx = stepX
            while (gx < w) {
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), 0.75.dp.toPx())
                gx += stepX
            }
            drawLine(gridColor, Offset(0f, h * 0.46f), Offset(w, h * 0.46f), 0.75.dp.toPx())
            val railW = 5.dp.toPx()
            val railColor = Color(0xFFCBB082).tint(c, 0.82f)
            drawRect(railColor, topLeft = Offset(0f, 0f), size = Size(railW, h))
            drawRect(railColor, topLeft = Offset(w - railW, 0f), size = Size(railW, h))
        }
        BookshelfStyle.FLOATING_MINIMAL -> {
            drawRect(style.containerBackground(palette, c))
        }
        BookshelfStyle.INDUSTRIAL_STEEL -> {
            val wall = customWallTone(if (palette.isDark) Color(0xFF1F2327) else Color(0xFFD6DADF), c, palette.isDark, 0.65f)
            drawRect(wall)
            drawLine(
                color = Color.Black.copy(alpha = if (palette.isDark) 0.25f else 0.08f),
                start = Offset(w * 0.33f, 0f),
                end = Offset(w * 0.33f, h),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = Color.Black.copy(alpha = if (palette.isDark) 0.25f else 0.08f),
                start = Offset(w * 0.67f, 0f),
                end = Offset(w * 0.67f, h),
                strokeWidth = 1.dp.toPx()
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.16f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.20f
                )
            )
            val railW = 5.dp.toPx()
            val pipeBrush = Brush.horizontalGradient(
                listOf(
                    Color(0xFF23272B).tint(c?.shade(0.65f), 0.82f),
                    Color(0xFF565E66).tint(c?.shade(1.05f), 0.82f),
                    Color(0xFF1C2024).tint(c?.shade(0.55f), 0.82f)
                )
            )
            drawRect(brush = pipeBrush, topLeft = Offset(0f, 0f), size = Size(railW, h))
            drawRect(brush = pipeBrush, topLeft = Offset(w - railW, 0f), size = Size(railW, h))
        }
        BookshelfStyle.GLASS_BRASS -> {
            val wall = customWallTone(if (palette.isDark) Color(0xFF1D2024) else Color(0xFFF8F8F5), c, palette.isDark, 0.35f)
            drawRect(wall)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        (if (palette.isDark) Color.White else Color(0xFFFFF8E6)).copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = h * 0.55f
                )
            )
            val postW = 4.dp.toPx()
            val brassBrush = Brush.horizontalGradient(
                listOf(
                    Color(0xFF9C7B38).tint(c?.shade(0.85f), 0.72f),
                    Color(0xFFE0C273).tint(c?.shade(1.22f), 0.72f),
                    Color(0xFF8C6D2E).tint(c?.shade(0.74f), 0.72f)
                )
            )
            drawRect(brush = brassBrush, topLeft = Offset(0f, 0f), size = Size(postW, h))
            drawRect(brush = brassBrush, topLeft = Offset(w - postW, 0f), size = Size(postW, h))
        }
        BookshelfStyle.MIDNIGHT_STUDY -> {
            drawRect(customWallTone(Color(0xFF161311), c, isDarkWall = true, strength = 0.75f))
            val lampRadius = (w * 0.62f).coerceAtLeast(h * 1.15f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFDDA0).copy(alpha = 0.24f),
                        Color(0xFFD89B52).copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, -h * 0.08f),
                    radius = lampRadius
                )
            )
            val railW = 6.dp.toPx()
            val railCol = Color(0xFF221C18).tint(c?.shade(0.62f), 0.80f)
            val railEdge = Color(0xFF3E3228).tint(c?.shade(0.9f), 0.75f).copy(alpha = 0.5f)
            drawRect(railCol, topLeft = Offset(0f, 0f), size = Size(railW, h))
            drawRect(railCol, topLeft = Offset(w - railW, 0f), size = Size(railW, h))
            drawLine(railEdge, Offset(railW, 0f), Offset(railW, h), 0.75.dp.toPx())
            drawLine(railEdge, Offset(w - railW, 0f), Offset(w - railW, h), 0.75.dp.toPx())
        }
        BookshelfStyle.BOOKSHOP_CUBE -> {
            val wall = customWallTone(if (palette.isDark) Color(0xFF201E1C) else Color(0xFFE6DED1), c, palette.isDark, 0.70f)
            val frame = (if (palette.isDark) Color(0xFF322F2B) else Color(0xFFF3EDE2)).tint(c, 0.85f)
            val edge = (if (palette.isDark) Color(0xFF121110) else Color(0xFFB5AA98)).tint(c?.shade(0.65f), 0.82f)
            drawRect(wall)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.24f
                )
            )
            val beamW = 10.dp.toPx()
            drawRect(frame, topLeft = Offset(0f, 0f), size = Size(beamW, h))
            drawRect(frame, topLeft = Offset(w - beamW, 0f), size = Size(beamW, h))
            drawLine(edge, Offset(beamW, 0f), Offset(beamW, h), 1.dp.toPx())
            drawLine(edge, Offset(w - beamW, 0f), Offset(w - beamW, h), 1.dp.toPx())
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.12f), Color.Transparent),
                    startX = beamW,
                    endX = beamW + 10.dp.toPx()
                ),
                topLeft = Offset(beamW, 0f),
                size = Size(10.dp.toPx(), h)
            )
        }
    }
    if (rowSeed < -99999) drawLine(Color.Transparent, Offset.Zero, Offset.Zero)
}

/** Draws the 24 dp shelf plank (and cast shadow/hardware) below the books. */
internal fun DrawScope.drawShelfPlank(
    style: BookshelfStyle,
    palette: PaperPalette,
    rowSeed: Int = 0,
    customColor: Color? = null
) {
    val w = size.width
    val h = size.height
    val c = customColor
    when (style) {
        BookshelfStyle.PAPER_PRINT -> {
            val fill = palette.chrome.tint(c, 0.82f)
            val ink = if (c != null && c.luminance() < 0.28f) Color(0xFFF4EFE4) else palette.ink
            drawRect(color = fill)
            drawPaperPattern(SpinePattern.HATCH, inkColor = ink, alpha = 0.22f)
            val stroke = 1.5.dp.toPx()
            drawLine(ink, Offset(0f, 0f), Offset(w, 0f), stroke)
            drawLine(ink, Offset(0f, h), Offset(w, h), stroke)
        }
        BookshelfStyle.WARM_OAK -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFD6A46A).tint(c?.shade(1.16f), 0.85f),
                        Color(0xFFBC874B).tint(c, 0.85f),
                        Color(0xFF986832).tint(c?.shade(0.76f), 0.85f)
                    )
                )
            )
            drawWoodGrain(Color(0xFF6B431B).tint(c?.shade(0.55f), 0.82f), alpha = 0.24f, seed = rowSeed)
            drawLine(Color(0xFFEBC38E).tint(c?.shade(1.30f), 0.82f).copy(alpha = 0.7f), Offset(0f, 1.dp.toPx()), Offset(w, 1.dp.toPx()), 1.dp.toPx())
            drawLine(Color(0xFF5A3714).tint(c?.shade(0.45f), 0.85f), Offset(0f, h - 0.5.dp.toPx()), Offset(w, h - 0.5.dp.toPx()), 1.2.dp.toPx())
        }
        BookshelfStyle.DARK_WALNUT -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF6B472D).tint(c?.shade(1.06f), 0.84f),
                        Color(0xFF4D311E).tint(c?.shade(0.84f), 0.84f),
                        Color(0xFF331F12).tint(c?.shade(0.62f), 0.84f)
                    )
                )
            )
            drawWoodGrain(Color(0xFF1A0E07).tint(c?.shade(0.35f), 0.75f), alpha = 0.34f, seed = rowSeed + 17)
            drawLine(Color(0xFF8C6242).tint(c?.shade(1.24f), 0.82f).copy(alpha = 0.55f), Offset(0f, 1.dp.toPx()), Offset(w, 1.dp.toPx()), 1.dp.toPx())
            drawLine(Color(0xFF190E07), Offset(0f, h - 0.5.dp.toPx()), Offset(w, h - 0.5.dp.toPx()), 1.5.dp.toPx())
        }
        BookshelfStyle.JAPANESE_HINOKI -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFE7D0A7).tint(c?.shade(1.18f), 0.82f),
                        Color(0xFFD9BC8B).tint(c, 0.82f),
                        Color(0xFFC3A36F).tint(c?.shade(0.82f), 0.82f)
                    )
                )
            )
            drawWoodGrain(Color(0xFF9E7F4F).tint(c?.shade(0.60f), 0.78f), alpha = 0.18f, seed = rowSeed + 31)
            drawLine(Color(0xFFF5E5C5).tint(c?.shade(1.32f), 0.78f), Offset(0f, 0.75.dp.toPx()), Offset(w, 0.75.dp.toPx()), 1.dp.toPx())
            drawLine(Color(0xFF8D7249).tint(c?.shade(0.55f), 0.82f), Offset(0f, h - 0.5.dp.toPx()), Offset(w, h - 0.5.dp.toPx()), 1.dp.toPx())
        }
        BookshelfStyle.FLOATING_MINIMAL -> {
            drawRect(style.labelStripBackground(palette, c))
            val ledgeH = h * 0.52f
            val ledgeColor = (if (palette.isDark) Color(0xFF303236) else Color(0xFFFCFBFA)).tint(c, 0.86f)
            val edgeColor = (if (palette.isDark) Color(0xFF4A4D52) else Color(0xFFD7D4CD)).tint(c?.shade(0.72f), 0.82f)
            drawRect(ledgeColor, topLeft = Offset(8.dp.toPx(), 0f), size = Size(w - 16.dp.toPx(), ledgeH))
            drawLine(edgeColor, Offset(8.dp.toPx(), 0.5.dp.toPx()), Offset(w - 8.dp.toPx(), 0.5.dp.toPx()), 1.dp.toPx())
            drawLine(edgeColor, Offset(8.dp.toPx(), ledgeH), Offset(w - 8.dp.toPx(), ledgeH), 1.dp.toPx())
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = if (palette.isDark) 0.45f else 0.16f), Color.Transparent),
                    startY = ledgeH,
                    endY = h
                ),
                topLeft = Offset(10.dp.toPx(), ledgeH),
                size = Size(w - 20.dp.toPx(), h - ledgeH)
            )
        }
        BookshelfStyle.INDUSTRIAL_STEEL -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF5A626B).tint(c?.shade(1.12f), 0.82f),
                        Color(0xFF3E454C).tint(c?.shade(0.90f), 0.82f),
                        Color(0xFF282D32).tint(c?.shade(0.68f), 0.82f)
                    )
                )
            )
            var y = 3.dp.toPx()
            while (y < h - 2.dp.toPx()) {
                drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, y), Offset(w, y), 0.75.dp.toPx())
                y += 3.5.dp.toPx()
            }
            drawLine(Color(0xFF9AA3AD).tint(c?.shade(1.30f), 0.78f).copy(alpha = 0.65f), Offset(0f, 1.dp.toPx()), Offset(w, 1.dp.toPx()), 1.dp.toPx())
            drawLine(Color(0xFF171A1D), Offset(0f, h - 0.5.dp.toPx()), Offset(w, h - 0.5.dp.toPx()), 1.5.dp.toPx())
            val rivetR = 2.dp.toPx()
            val rivetY = h * 0.52f
            val rivetTop = Color(0xFF7B858F).tint(c?.shade(1.22f), 0.75f)
            for (rx in listOf(16.dp.toPx(), 30.dp.toPx(), w - 30.dp.toPx(), w - 16.dp.toPx())) {
                drawCircle(Color(0xFF1B1F23), rivetR + 0.6.dp.toPx(), Offset(rx, rivetY))
                drawCircle(rivetTop, rivetR, Offset(rx, rivetY))
            }
        }
        BookshelfStyle.GLASS_BRASS -> {
            drawRect(style.labelStripBackground(palette, c))
            val glassH = h * 0.56f
            val glassTop = Color(0xFFBCE3DE).tint(c?.shade(1.25f), 0.72f)
            val glassBot = Color(0xFF7FB3AE).tint(c, 0.72f)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        glassTop.copy(alpha = if (palette.isDark) 0.45f else 0.72f),
                        glassBot.copy(alpha = if (palette.isDark) 0.30f else 0.48f)
                    ),
                    startY = 0f,
                    endY = glassH
                ),
                topLeft = Offset(4.dp.toPx(), 0f),
                size = Size(w - 8.dp.toPx(), glassH)
            )
            drawLine(
                Color.White.copy(alpha = if (palette.isDark) 0.55f else 0.9f),
                Offset(4.dp.toPx(), 0.75.dp.toPx()),
                Offset(w - 4.dp.toPx(), 0.75.dp.toPx()),
                1.2.dp.toPx()
            )
            drawLine(
                Color(0xFF538680).tint(c?.shade(0.75f), 0.75f).copy(alpha = 0.75f),
                Offset(4.dp.toPx(), glassH),
                Offset(w - 4.dp.toPx(), glassH),
                1.dp.toPx()
            )
            val bracketW = 10.dp.toPx()
            val bracketColor = Color(0xFFC6A454).tint(c?.shade(1.05f), 0.60f)
            drawRect(bracketColor, topLeft = Offset(0f, 0f), size = Size(bracketW, glassH + 3.dp.toPx()))
            drawRect(bracketColor, topLeft = Offset(w - bracketW, 0f), size = Size(bracketW, glassH + 3.dp.toPx()))
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF476966).tint(c?.shade(0.6f), 0.65f).copy(alpha = 0.22f), Color.Transparent),
                    startY = glassH,
                    endY = h
                ),
                topLeft = Offset(6.dp.toPx(), glassH),
                size = Size(w - 12.dp.toPx(), h - glassH)
            )
        }
        BookshelfStyle.MIDNIGHT_STUDY -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF332922).tint(c?.shade(0.80f), 0.80f),
                        Color(0xFF231C17).tint(c?.shade(0.60f), 0.80f),
                        Color(0xFF14100D).tint(c?.shade(0.42f), 0.80f)
                    )
                )
            )
            drawWoodGrain(Color(0xFF0A0806), alpha = 0.4f, seed = rowSeed + 53)
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF4A3B30).tint(c, 0.55f).copy(alpha = 0.40f),
                        Color(0xFFFFD896).copy(alpha = 0.65f),
                        Color(0xFF4A3B30).tint(c, 0.55f).copy(alpha = 0.40f)
                    )
                ),
                start = Offset(0f, 1.dp.toPx()),
                end = Offset(w, 1.dp.toPx()),
                strokeWidth = 1.2.dp.toPx()
            )
            drawLine(Color.Black, Offset(0f, h - 0.5.dp.toPx()), Offset(w, h - 0.5.dp.toPx()), 1.5.dp.toPx())
        }
        BookshelfStyle.BOOKSHOP_CUBE -> {
            val topCol = (if (palette.isDark) Color(0xFF3D3934) else Color(0xFFF6F1E7)).tint(c?.shade(1.08f), 0.85f)
            val midCol = (if (palette.isDark) Color(0xFF302D29) else Color(0xFFECE4D6)).tint(c, 0.85f)
            val edge = (if (palette.isDark) Color(0xFF121110) else Color(0xFFB5AA98)).tint(c?.shade(0.65f), 0.82f)
            drawRect(brush = Brush.verticalGradient(listOf(topCol, midCol)))
            drawLine(edge, Offset(0f, 0.5.dp.toPx()), Offset(w, 0.5.dp.toPx()), 1.2.dp.toPx())
            drawLine(edge, Offset(0f, h - 0.5.dp.toPx()), Offset(w, h - 0.5.dp.toPx()), 1.2.dp.toPx())
        }
    }
}

private fun DrawScope.drawWoodGrain(color: Color, alpha: Float, seed: Int) {
    val w = size.width
    val h = size.height
    val lineCount = 5
    for (i in 0 until lineCount) {
        val yBase = h * ((i + 0.7f) / (lineCount + 0.5f))
        val phase = (seed * 1.7f + i * 2.3f)
        val segs = 12
        val step = w / segs
        var prev = Offset(0f, yBase + sin(phase) * 1.4f)
        for (s in 1..segs) {
            val nx = s * step
            val ny = yBase + sin(phase + s * 0.85f) * 1.6f
            val next = Offset(nx, ny)
            drawLine(color.copy(alpha = alpha), prev, next, 0.9.dp.toPx())
            prev = next
        }
    }
}

/** Styled series nameplate box matching each [BookshelfStyle] and optional finish [customColor]. */
@Composable
internal fun ShelfPlateTag(
    label: String,
    style: BookshelfStyle,
    palette: PaperPalette,
    customColor: Color? = null
) {
    val bg: Color
    val borderColor: Color?
    val textColor: Color
    val font = PaperFonts.Literary

    when (style) {
        BookshelfStyle.PAPER_PRINT -> {
            bg = palette.coverPaper
            borderColor = palette.ink.tint(customColor?.shade(0.7f), 0.55f)
            textColor = palette.ink
        }
        BookshelfStyle.WARM_OAK -> {
            bg = Color(0xFFF7F0E0)
            borderColor = Color(0xFF9C7644).tint(customColor?.shade(0.8f), 0.7f)
            textColor = Color(0xFF3E2914)
        }
        BookshelfStyle.DARK_WALNUT -> {
            bg = Color(0xFFC9A659)
            borderColor = Color(0xFF7B5C21)
            textColor = Color(0xFF1F140A)
        }
        BookshelfStyle.JAPANESE_HINOKI -> {
            bg = if (palette.isDark) Color(0xFF2F2A22) else Color(0xFFFBF8F0)
            borderColor = Color(0xFFB59B6E).tint(customColor, 0.65f)
            textColor = if (palette.isDark) Color(0xFFEADDC4) else Color(0xFF3D3326)
        }
        BookshelfStyle.FLOATING_MINIMAL -> {
            bg = Color.Transparent
            borderColor = null
            textColor = palette.quietText
        }
        BookshelfStyle.INDUSTRIAL_STEEL -> {
            bg = Color(0xFF2D3339).tint(customColor?.shade(0.55f), 0.65f)
            borderColor = Color(0xFF6B747E).tint(customColor?.shade(1.1f), 0.65f)
            textColor = Color(0xFFE6EAEE)
        }
        BookshelfStyle.GLASS_BRASS -> {
            bg = if (palette.isDark) Color(0xFF25292E) else Color(0xFFFFFFFF)
            borderColor = Color(0xFFC6A454).tint(customColor, 0.55f)
            textColor = if (palette.isDark) Color(0xFFEAE5D9) else Color(0xFF2B2822)
        }
        BookshelfStyle.MIDNIGHT_STUDY -> {
            bg = Color(0xFF251F1A).tint(customColor?.shade(0.45f), 0.55f)
            borderColor = Color(0xFFB8924C)
            textColor = Color(0xFFF0D59C)
        }
        BookshelfStyle.BOOKSHOP_CUBE -> {
            bg = if (palette.isDark) Color(0xFF35322E) else Color(0xFFFDFBF7)
            borderColor = (if (palette.isDark) Color(0xFF6B655D) else Color(0xFF8C8274)).tint(customColor, 0.65f)
            textColor = if (palette.isDark) Color(0xFFF0ECE4) else Color(0xFF2B2620)
        }
    }

    Box(
        modifier = Modifier
            .background(bg)
            .then(if (borderColor != null) Modifier.border(0.75.dp, borderColor) else Modifier)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = label.uppercase(),
            fontFamily = font,
            fontWeight = FontWeight.SemiBold,
            fontSize = 8.sp,
            letterSpacing = 1.sp,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 3-column visual style picker (+ optional color finish strip) used in Settings and Bookshelf Manager. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookshelfStylePicker(
    selected: BookshelfStyle,
    onSelect: (BookshelfStyle) -> Unit,
    modifier: Modifier = Modifier,
    customColorArgb: Long? = null,
    onSelectColor: ((Long?) -> Unit)? = null
) {
    val palette = PaperColors.palette
    val previewTint = customColorArgb?.let { Color(it) }
    val rows = BookshelfStyle.entries.chunked(3)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        rows.forEach { rowStyles ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowStyles.forEach { style ->
                    val isSelected = style == selected
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(4.dp))
                            .background(PaperColors.CoverPaper)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) PaperColors.AccentTeal else PaperColors.Ink.copy(alpha = 0.3f),
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable(role = Role.RadioButton) { onSelect(style) }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            BookshelfStyleSwatch(
                                style = style,
                                palette = palette,
                                customColor = previewTint,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            )
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(3.dp)
                                        .size(16.dp)
                                        .background(PaperColors.AccentTeal, RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = PaperColors.CoverPaper,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = style.displayName,
                            fontFamily = PaperFonts.Literary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 11.sp,
                            color = if (isSelected) PaperColors.AccentTeal else PaperColors.Ink,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                repeat(3 - rowStyles.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        Text(
            text = selected.tagline,
            fontFamily = PaperFonts.UiSans,
            fontSize = 12.sp,
            color = PaperColors.QuietText
        )
        if (onSelectColor != null) {
            Spacer(Modifier.height(2.dp))
            BookshelfColorFinishPicker(
                selectedArgb = customColorArgb,
                onSelect = onSelectColor
            )
        }
    }
}

/** Curated color finish swatches to recolor any bookshelf style. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookshelfColorFinishPicker(
    selectedArgb: Long?,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier
) {
    val active = BookshelfColorPreset.fromArgb(selectedArgb)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Finish Color · ${active.displayName}",
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = PaperColors.Ink
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BookshelfColorPreset.entries.forEach { preset ->
                val isSelected = preset.argb == selectedArgb
                val swatchColor = preset.argb?.let { Color(it) } ?: PaperColors.Chrome
                val checkTint = if (swatchColor.luminance() > 0.55f) Color(0xFF1D1D1B) else Color(0xFFFAF8F2)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) PaperColors.AccentTeal else PaperColors.Ink.copy(alpha = 0.45f),
                            shape = CircleShape
                        )
                        .clickable(role = Role.RadioButton) { onSelect(preset.argb) },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = preset.displayName,
                            tint = checkTint,
                            modifier = Modifier.size(16.dp)
                        )
                    } else if (preset.argb == null) {
                        Text(
                            text = "A",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = PaperColors.Ink
                        )
                    }
                }
            }
        }
    }
}

/** Miniature live procedural preview of one bookshelf style with 4 tiny sample spines. */
@Composable
internal fun BookshelfStyleSwatch(
    style: BookshelfStyle,
    palette: PaperPalette,
    modifier: Modifier = Modifier,
    customColor: Color? = null
) {
    Column(modifier = modifier.clip(RoundedCornerShape(2.dp))) {
        Canvas(modifier = Modifier.fillMaxWidth().weight(1f)) {
            drawShelfBay(style, palette, rowSeed = style.ordinal, customColor = customColor)
            val spines = listOf(
                Triple(0.18f, 0.72f, Color(0xFF9C4B3B)),
                Triple(0.32f, 0.84f, Color(0xFF2F695E)),
                Triple(0.47f, 0.68f, Color(0xFFD6A856)),
                Triple(0.61f, 0.78f, Color(0xFF42526B))
            )
            val spineW = (size.width * 0.11f).coerceAtLeast(5f)
            for ((xFrac, hFrac, col) in spines) {
                val left = size.width * xFrac
                val sh = size.height * hFrac
                drawRect(col, topLeft = Offset(left, size.height - sh), size = Size(spineW, sh))
                drawLine(Color.Black.copy(alpha = 0.25f), Offset(left, size.height - sh), Offset(left, size.height), 1f)
            }
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(9.dp)) {
            drawShelfPlank(style, palette, rowSeed = style.ordinal, customColor = customColor)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .background(style.labelStripBackground(palette, customColor)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(3.dp)
                    .background(
                        when (style) {
                            BookshelfStyle.DARK_WALNUT -> Color(0xFFC9A659)
                            BookshelfStyle.MIDNIGHT_STUDY -> Color(0xFFB8924C)
                            BookshelfStyle.INDUSTRIAL_STEEL -> Color(0xFF6B747E)
                            BookshelfStyle.GLASS_BRASS -> Color(0xFFC6A454)
                            else -> (customColor ?: palette.ink).copy(alpha = 0.40f)
                        }
                    )
            )
        }
    }
}
