package com.paper.reader.feature.shelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.BookshelfBackWall
import com.paper.reader.core.domain.BookshelfCabinetFrame
import com.paper.reader.core.domain.BookshelfLighting
import com.paper.reader.core.domain.BookshelfShadowDepth
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperPalette
import java.util.Calendar

/** True during evening/night hours (18:00–05:59) for the Evening Mood warmth toggle. */
internal fun isEveningHourNow(): Boolean {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return hour >= 18 || hour < 6
}

/**
 * Draws a custom back-wall texture when [backWall] is not [BookshelfBackWall.STYLE_DEFAULT],
 * allowing any wall texture (brick, wainscot, shoji, concrete, linen, chalkboard, plain) to be
 * mixed and matched with any bookshelf material.
 */
internal fun DrawScope.drawCustomBackWall(
    backWall: BookshelfBackWall,
    style: BookshelfStyle,
    palette: PaperPalette,
    customColor: Color?
) {
    if (backWall == BookshelfBackWall.STYLE_DEFAULT) return
    val w = size.width
    val h = size.height
    val base = style.containerBackground(palette, customColor)
    when (backWall) {
        BookshelfBackWall.STYLE_DEFAULT -> Unit
        BookshelfBackWall.PLAIN -> {
            drawRect(base)
        }
        BookshelfBackWall.WAINSCOT -> {
            val wall = lerp(base, if (palette.isDark) Color(0xFF231B15) else Color(0xFFE4D8C6), 0.35f)
            drawRect(wall)
            val panelW = 50.dp.toPx()
            var x = panelW
            while (x < w) {
                drawLine(Color.Black.copy(alpha = 0.22f), Offset(x, 0f), Offset(x, h), 1.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.14f), Offset(x + 1.2.dp.toPx(), 0f), Offset(x + 1.2.dp.toPx(), h), 1.dp.toPx())
                x += panelW
            }
        }
        BookshelfBackWall.SHOJI -> {
            val wall = if (palette.isDark) Color(0xFF25221C) else Color(0xFFF4EEE1)
            drawRect(if (customColor != null) lerp(wall, customColor, 0.18f) else wall)
            val grid = (if (palette.isDark) Color(0xFF564E40) else Color(0xFFCBBFA8)).copy(alpha = 0.55f)
            val stepX = 44.dp.toPx()
            var gx = stepX
            while (gx < w) {
                drawLine(grid, Offset(gx, 0f), Offset(gx, h), 0.9.dp.toPx())
                gx += stepX
            }
            drawLine(grid, Offset(0f, h * 0.35f), Offset(w, h * 0.35f), 0.9.dp.toPx())
            drawLine(grid, Offset(0f, h * 0.70f), Offset(w, h * 0.70f), 0.9.dp.toPx())
        }
        BookshelfBackWall.BRICK -> {
            val brickBase = if (palette.isDark) Color(0xFF3A241E) else Color(0xFFC59B87)
            val wall = if (customColor != null) lerp(brickBase, customColor, 0.45f) else brickBase
            val mortar = (if (palette.isDark) Color(0xFF1A1210) else Color(0xFFE7DCD2)).copy(alpha = 0.65f)
            drawRect(wall)
            val rowH = 18.dp.toPx()
            val brickW = 42.dp.toPx()
            var rowIdx = 0
            var y = 0f
            while (y < h) {
                drawLine(mortar, Offset(0f, y), Offset(w, y), 1.2.dp.toPx())
                val offsetX = if (rowIdx % 2 == 0) 0f else brickW * 0.5f
                var x = offsetX
                while (x < w) {
                    drawLine(mortar, Offset(x, y), Offset(x, (y + rowH).coerceAtMost(h)), 1.2.dp.toPx())
                    // Subtle brick-to-brick tone variation
                    val shadeAlpha = (((rowIdx * 7 + (x / brickW).toInt() * 13) % 5) - 2) * 0.03f
                    if (shadeAlpha > 0f) {
                        drawRect(Color.Black.copy(alpha = shadeAlpha), Offset(x + 1f, y + 1f), Size((brickW - 2f).coerceAtLeast(1f), (rowH - 2f).coerceAtLeast(1f)))
                    } else if (shadeAlpha < 0f) {
                        drawRect(Color.White.copy(alpha = -shadeAlpha), Offset(x + 1f, y + 1f), Size((brickW - 2f).coerceAtLeast(1f), (rowH - 2f).coerceAtLeast(1f)))
                    }
                    x += brickW
                }
                y += rowH
                rowIdx++
            }
        }
        BookshelfBackWall.CONCRETE -> {
            val conc = if (palette.isDark) Color(0xFF24282C) else Color(0xFFD4D8DC)
            drawRect(if (customColor != null) lerp(conc, customColor, 0.28f) else conc)
            val seam = Color.Black.copy(alpha = if (palette.isDark) 0.30f else 0.12f)
            drawLine(seam, Offset(w * 0.33f, 0f), Offset(w * 0.33f, h), 1.dp.toPx())
            drawLine(seam, Offset(w * 0.67f, 0f), Offset(w * 0.67f, h), 1.dp.toPx())
            drawLine(seam, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 0.8.dp.toPx())
            // Formwork tie-rod dots
            val dotR = 1.6.dp.toPx()
            for (fx in listOf(0.16f, 0.50f, 0.84f)) {
                drawCircle(seam, dotR, Offset(w * fx, h * 0.25f))
                drawCircle(seam, dotR, Offset(w * fx, h * 0.75f))
            }
        }
        BookshelfBackWall.LINEN -> {
            val linen = if (palette.isDark) Color(0xFF2B2823) else Color(0xFFEDE6D8)
            drawRect(if (customColor != null) lerp(linen, customColor, 0.30f) else linen)
            val thread = (if (palette.isDark) Color.White else Color(0xFF6E6250)).copy(alpha = 0.08f)
            val step = 5.dp.toPx()
            var x = 0f
            while (x < w) {
                drawLine(thread, Offset(x, 0f), Offset(x, h), 0.6.dp.toPx())
                x += step
            }
            var y = 0f
            while (y < h) {
                drawLine(thread, Offset(0f, y), Offset(w, y), 0.6.dp.toPx())
                y += step
            }
        }
        BookshelfBackWall.CHALKBOARD -> {
            val slate = Color(0xFF1C2321)
            drawRect(if (customColor != null) lerp(slate, customColor, 0.20f) else slate)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.06f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.45f),
                    radius = (w * 0.6f).coerceAtLeast(h)
                )
            )
        }
    }
}

/** Draws lighting, shadow depth, evening warmth, and arched alcove spandrels over a shelf bay. */
internal fun DrawScope.drawShelfAtmosphereOverlay(
    style: BookshelfStyle,
    lighting: BookshelfLighting,
    shadowDepth: BookshelfShadowDepth,
    eveningWarmth: Boolean,
    isEveningNow: Boolean,
    cabinetFrame: BookshelfCabinetFrame,
    customColor: Color?
) {
    val w = size.width
    val h = size.height

    // 1. Shadow depth
    when (shadowDepth) {
        BookshelfShadowDepth.FLAT -> Unit
        BookshelfShadowDepth.SOFT -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.12f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.20f
                )
            )
        }
        BookshelfShadowDepth.DEEP -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.38f), Color.Black.copy(alpha = 0.08f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.36f
                )
            )
            // Deep side recess shadows
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.24f), Color.Transparent),
                    startX = 0f,
                    endX = 24.dp.toPx()
                ),
                topLeft = Offset.Zero,
                size = Size(24.dp.toPx(), h)
            )
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.24f)),
                    startX = w - 24.dp.toPx(),
                    endX = w
                ),
                topLeft = Offset(w - 24.dp.toPx(), 0f),
                size = Size(24.dp.toPx(), h)
            )
        }
    }

    // 2. Under-shelf lighting
    val effectiveLighting = when (lighting) {
        BookshelfLighting.AUTO -> if (style == BookshelfStyle.MIDNIGHT_STUDY) BookshelfLighting.WARM_LAMP else BookshelfLighting.OFF
        else -> lighting
    }
    when (effectiveLighting) {
        BookshelfLighting.OFF, BookshelfLighting.AUTO -> Unit
        BookshelfLighting.WARM_LAMP -> {
            val radius = (w * 0.65f).coerceAtLeast(h * 1.15f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFE2AA).copy(alpha = 0.28f),
                        Color(0xFFD89B52).copy(alpha = 0.11f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, -h * 0.06f),
                    radius = radius
                )
            )
            drawLine(
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, Color(0xFFFFE6B5).copy(alpha = 0.75f), Color.Transparent)
                ),
                start = Offset(w * 0.15f, 1.dp.toPx()),
                end = Offset(w * 0.85f, 1.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
        }
        BookshelfLighting.GALLERY_COOL -> {
            drawRect(
                color = Color(0xFFF2FAFF).copy(alpha = 0.85f),
                topLeft = Offset(8.dp.toPx(), 0f),
                size = Size((w - 16.dp.toPx()).coerceAtLeast(0f), 2.5.dp.toPx())
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFDFF2FF).copy(alpha = 0.26f),
                        Color(0xFFC4E3FF).copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = h * 0.58f
                )
            )
        }
        BookshelfLighting.CANDLELIGHT -> {
            val radius = (w * 0.58f).coerceAtLeast(h * 1.1f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFB85C).copy(alpha = 0.30f),
                        Color(0xFFC96A24).copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, 0f),
                    radius = radius
                )
            )
        }
        BookshelfLighting.TEAL_ACCENT -> {
            drawRect(
                color = Color(0xFF4FB3B6).copy(alpha = 0.78f),
                topLeft = Offset(8.dp.toPx(), 0f),
                size = Size((w - 16.dp.toPx()).coerceAtLeast(0f), 2.dp.toPx())
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF2B8C90).copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = h * 0.50f
                )
            )
        }
    }

    // 3. Evening Mood automatic twilight amber warmth
    if (eveningWarmth && isEveningNow) {
        drawRect(Color(0xFFFFAE52).copy(alpha = 0.10f))
    }

    // 4. Arched alcove upper corner spandrels
    if (cabinetFrame == BookshelfCabinetFrame.ARCHED_ALCOVE) {
        val spandrelCol = lerp(
            when (style) {
                BookshelfStyle.DARK_WALNUT -> Color(0xFF3E2616)
                BookshelfStyle.MIDNIGHT_STUDY -> Color(0xFF231C17)
                BookshelfStyle.WARM_OAK -> Color(0xFFA06F39)
                BookshelfStyle.INDUSTRIAL_STEEL -> Color(0xFF2D3339)
                else -> Color(0xFF423C34)
            },
            customColor ?: Color.Transparent,
            if (customColor != null) 0.70f else 0f
        )
        val arch = 26.dp.toPx()
        val leftPath = Path().apply {
            moveTo(0f, 0f)
            lineTo(arch, 0f)
            quadraticTo(0f, 0f, 0f, arch)
            close()
        }
        val rightPath = Path().apply {
            moveTo(w, 0f)
            lineTo(w - arch, 0f)
            quadraticTo(w, 0f, w, arch)
            close()
        }
        drawPath(leftPath, spandrelCol)
        drawPath(rightPath, spandrelCol)
    }
}

/** Architectural top header trim for Crown Molding or Brass Plaque cabinet frames. */
@Composable
internal fun BookcaseCabinetTopHeader(
    cabinetFrame: BookshelfCabinetFrame,
    bookcaseName: String,
    style: BookshelfStyle,
    customColor: Color?,
    modifier: Modifier = Modifier
) {
    when (cabinetFrame) {
        BookshelfCabinetFrame.CROWN_MOLDING -> {
            val baseCol = when (style) {
                BookshelfStyle.WARM_OAK -> Color(0xFF9F6D38)
                BookshelfStyle.DARK_WALNUT -> Color(0xFF462B1A)
                BookshelfStyle.JAPANESE_HINOKI -> Color(0xFFCBB082)
                BookshelfStyle.INDUSTRIAL_STEEL -> Color(0xFF3D444C)
                BookshelfStyle.MIDNIGHT_STUDY -> Color(0xFF241D18)
                BookshelfStyle.BOOKSHOP_CUBE -> Color(0xFFDCD2C2)
                else -> PaperColors.Chrome
            }
            val trim = if (customColor != null) lerp(baseCol, customColor, 0.78f) else baseCol
            Canvas(
                modifier = modifier
                    .fillMaxWidth()
                    .height(14.dp)
            ) {
                val w = size.width
                val h = size.height
                drawRect(trim)
                drawRect(Color.White.copy(alpha = 0.22f), Offset.Zero, Size(w, h * 0.28f))
                drawLine(Color.Black.copy(alpha = 0.35f), Offset(0f, h * 0.55f), Offset(w, h * 0.55f), 1.dp.toPx())
                drawRect(Color.Black.copy(alpha = 0.25f), Offset(0f, h * 0.72f), Size(w, h * 0.28f))
                drawLine(Color.Black.copy(alpha = 0.55f), Offset(0f, h - 0.75.dp.toPx()), Offset(w, h - 0.75.dp.toPx()), 1.2.dp.toPx())
            }
        }
        BookshelfCabinetFrame.BRASS_PLAQUE -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .background(style.containerBackground(PaperColors.palette, customColor))
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFFB58E3D), Color(0xFFE0C06C), Color(0xFFA98134))
                            )
                        )
                        .border(1.dp, Color(0xFF6B4F1B))
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = bookcaseName.uppercase(),
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 1.8.sp,
                        color = Color(0xFF1F1408),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        else -> Unit
    }
}

/** Engraved small index plaque drawn on the shelf plank (e.g. "A – D", "MANGA"). */
@Composable
internal fun ShelfRowIndexPlaque(
    label: String,
    style: BookshelfStyle,
    modifier: Modifier = Modifier
) {
    val (bg, borderCol, fg) = when (style) {
        BookshelfStyle.DARK_WALNUT, BookshelfStyle.MIDNIGHT_STUDY ->
            Triple(Color(0xFFC9A659), Color(0xFF6B4E19), Color(0xFF1F140A))
        BookshelfStyle.INDUSTRIAL_STEEL ->
            Triple(Color(0xFF262B30), Color(0xFF7B858F), Color(0xFFE6EAEE))
        else ->
            Triple(PaperColors.CoverPaper.copy(alpha = 0.94f), PaperColors.Ink, PaperColors.Ink)
    }
    Box(
        modifier = modifier
            .background(bg)
            .border(0.75.dp, borderCol)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = label,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.Bold,
            fontSize = 8.sp,
            letterSpacing = 0.8.sp,
            color = fg,
            maxLines = 1
        )
    }
}
