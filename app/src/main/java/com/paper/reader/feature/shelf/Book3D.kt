package com.paper.reader.feature.shelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import kotlin.math.cos
import kotlin.math.sin

/** Perspective strength shared by every 3D book face (in multiples of density, Android's convention). */
private const val BOOK_CAMERA_DISTANCE = 18f

/**
 * A rigid 3D book made of a spine face and a front-cover face that share the hinge edge
 * (the left edge of the cover, x = 0 of this composable).
 *
 * [turnDegrees] = 90 shows the spine square-on (as on the shelf); 0 shows the cover square-on.
 * Both faces rotate about the same vertical hinge line, so that edge stays joined at any angle,
 * and each face darkens as it turns away from the viewer.
 *
 * The composable occupies the cover's footprint; the spine is drawn [thickness] to the left of it.
 */
@Composable
fun Book3D(
    turnDegrees: Float,
    coverWidth: Dp,
    coverHeight: Dp,
    thickness: Dp,
    modifier: Modifier = Modifier,
    spine: @Composable () -> Unit,
    front: @Composable () -> Unit
) {
    val theta = Math.toRadians(turnDegrees.toDouble())
    val frontShade = (0.5f * (1f - cos(theta).toFloat())).coerceIn(0f, 0.5f)
    val spineShade = (0.45f * (1f - sin(theta).toFloat())).coerceIn(0f, 0.45f)

    Box(modifier = modifier.size(coverWidth, coverHeight).clearAndSetSemantics {}) {
        if (turnDegrees > 0.5f) {
            Box(
                modifier = Modifier
                    .offset(x = -thickness)
                    .size(thickness, coverHeight)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(1f, 0.5f)
                        rotationY = turnDegrees - 90f
                        cameraDistance = BOOK_CAMERA_DISTANCE * density
                    }
            ) {
                spine()
                if (spineShade > 0.01f) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = spineShade)))
                }
            }
        }
        if (turnDegrees < 89.5f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        rotationY = turnDegrees
                        cameraDistance = BOOK_CAMERA_DISTANCE * density
                    }
            ) {
                front()
                if (frontShade > 0.01f) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = frontShade)))
                }
            }
        }
    }
}

/**
 * The opened book used by the opening transition: a page block with visible page edges showing
 * [page], with the front cover swinging open about its hinge.
 *
 * The angle is read only while drawing, so the animation never recomposes the book.
 *
 * @param openDegrees 0 (closed) to 180 (lying flat beside the page, its inside showing).
 * @param hingeOnRight a right-to-left book (manga): the cover swings open to the right.
 * @param coverInside what the inside of the cover shows once it has turned past 90°.
 */
@Composable
fun OpeningBook3D(
    openDegrees: () -> Float,
    hingeOnRight: Boolean,
    modifier: Modifier = Modifier,
    page: @Composable () -> Unit,
    coverInside: @Composable () -> Unit = { Endpaper(modifier = Modifier.fillMaxSize()) },
    front: @Composable () -> Unit
) {
    val edgeSide = if (hingeOnRight) -1f else 1f
    // Recomposes once, when the cover passes upright.
    val showInside by remember { derivedStateOf { openDegrees() >= 90f } }
    Box(modifier = modifier.clearAndSetSemantics {}) {
        // Page block: stacked page edges on the open side and bottom give the closed book its depth.
        // They slide under the page as the book opens flat.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val swing = (openDegrees() / 180f).coerceIn(0f, 1f)
            val edge = 1.6.dp.toPx() * (1f - swing * 0.6f)
            for (i in 4 downTo 1) {
                drawRect(
                    color = if (i % 2 == 0) PaperColors.Chrome else PaperColors.CoverPaper,
                    topLeft = Offset(edge * i * edgeSide, edge * i),
                    size = size
                )
                drawRect(
                    color = PaperColors.Ink.copy(alpha = 0.35f),
                    topLeft = Offset(edge * i * edgeSide, edge * i),
                    size = size,
                    style = Stroke(width = 0.6.dp.toPx())
                )
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    // The cover's shadow sweeps off the page as it lifts away.
                    val swing = (openDegrees() / 180f).coerceIn(0f, 1f)
                    val shadow = 0.2f * sin(Math.PI * swing).toFloat() * (1f - swing * 0.5f)
                    if (shadow > 0.01f) drawRect(Color.Black.copy(alpha = shadow))
                }
        ) { page() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val degrees = openDegrees()
                    transformOrigin = TransformOrigin(if (hingeOnRight) 1f else 0f, 0.5f)
                    rotationY = if (hingeOnRight) degrees else -degrees
                    cameraDistance = BOOK_CAMERA_DISTANCE * density
                }
                .drawWithContent {
                    drawContent()
                    val degrees = openDegrees()
                    val shade = if (degrees < 90f) 0.35f * (degrees / 90f).coerceIn(0f, 1f)
                    else 0.3f * ((180f - degrees) / 90f).coerceIn(0f, 1f)
                    if (shade > 0.01f) drawRect(Color.Black.copy(alpha = shade))
                }
        ) {
            if (!showInside) {
                front()
            } else {
                // Seen from behind: mirror it back so the inside reads the right way round.
                Box(Modifier.fillMaxSize().graphicsLayer { scaleX = -1f }) { coverInside() }
            }
        }
    }
}

/** The generated title page shown when opening to a series' chapter list. */
@Composable
fun TitlePage(title: String, author: String?, modifier: Modifier) {
    Column(
        modifier = modifier
            .background(PaperColors.ReadingPage)
            .border(1.dp, PaperColors.Ink.copy(alpha = 0.6f))
            .padding(horizontal = 18.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = title.uppercase(),
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            letterSpacing = 2.sp,
            lineHeight = 15.sp,
            color = PaperColors.Ink,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Text(text = "❦", fontFamily = PaperFonts.Literary, fontSize = 14.sp, color = PaperColors.Rust)
        if (!author.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = author,
                fontFamily = PaperFonts.Literary,
                fontSize = 10.sp,
                color = PaperColors.QuietText,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun Endpaper(modifier: Modifier) {
    Canvas(modifier = modifier.background(PaperColors.CoverPaper)) {
        val inset = 8.dp.toPx()
        drawRect(
            color = PaperColors.Ink.copy(alpha = 0.5f),
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(width = 0.75.dp.toPx())
        )
        // Hinge shading where the endpaper folds into the spine.
        drawRect(
            color = PaperColors.Shadow.copy(alpha = 0.12f),
            topLeft = Offset(0f, 0f),
            size = Size(10.dp.toPx(), size.height)
        )
    }
}
