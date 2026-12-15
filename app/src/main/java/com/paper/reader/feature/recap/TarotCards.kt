package com.paper.reader.feature.recap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.RecapCard
import com.paper.reader.core.domain.StatCard
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperFonts
import kotlin.math.abs

/** The Celestial card models' proportions (63.5 × 95.25 mm): this many times taller than wide. */
internal const val CARD_RATIO = 1.5f

/**
 * A card turned [angle] degrees about its upright axis, in perspective: its [back] until it's
 * edge-on (90°), then its [face], itself turned back by 180° so the face's writing isn't mirrored.
 */
@Composable
internal fun FlipCard(
    angle: Float,
    modifier: Modifier = Modifier,
    back: @Composable () -> Unit = { Canvas(Modifier.fillMaxSize()) { drawCardBackFill() } },
    face: @Composable () -> Unit
) {
    val showingFace = abs(angle % 360f) > 90f && abs(angle % 360f) < 270f
    Box(
        modifier.graphicsLayer {
            rotationY = if (showingFace) angle - 180f else angle
            cameraDistance = 14f * density
        }
    ) {
        if (showingFace) face() else back()
    }
}

/**
 * The face of a monthly recap card. [large] is the card pulled from the row to read; the small one
 * waiting face up in its slot shows only its numeral and label.
 */
@Composable
internal fun RecapCardFace(card: RecapCard, celestial: CelestialCardRef, large: Boolean, width: Dp, coverRepository: CoverRepository) {
    // The large card's writing is set for a card about 280 dp wide and shrinks with a smaller one
    // (a short landscape screen), so its headline and detail still fit.
    val k = if (large) (width / 280.dp).coerceIn(0.6f, 1f) else 1f
    CelestialBlankFace(celestial) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (large) Arrangement.spacedBy(6.dp * k) else Arrangement.Center
        ) {
            Text(card.numeral, fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, fontSize = if (large) 18.sp * k else 12.sp, color = RecapInk)
            Text(
                card.label,
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (large) 11.sp * k else 7.sp,
                letterSpacing = 1.2.sp,
                color = RecapInk.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                maxLines = 2
            )
            if (large) {
                if (card.cover != null) {
                    PaperBookCover(
                        title = card.headline,
                        author = null,
                        isManga = false,
                        coverSource = card.cover,
                        coverRepository = coverRepository,
                        compact = true,
                        modifier = Modifier.width(width * 0.34f).height(width * 0.34f * 1.45f)
                    )
                } else {
                    Spacer(Modifier.height(width * 0.08f))
                }
                Text(
                    card.headline,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (if (card.headline.length > 22) 18.sp else 24.sp) * k,
                    lineHeight = (if (card.headline.length > 22) 22.sp else 28.sp) * k,
                    color = RecapInk,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    card.detail,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 13.sp * k,
                    lineHeight = 17.sp * k,
                    color = RecapInk.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** The face of an All Stats card: what it measures, then its value. */
@Composable
internal fun StatCardFace(card: StatCard, celestial: CelestialCardRef) {
    CelestialBlankFace(celestial) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                card.label.uppercase(),
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 8.sp,
                letterSpacing = 0.8.sp,
                lineHeight = 10.sp,
                color = RecapInk.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                maxLines = 3
            )
            val long = card.value.length > 14 || '\n' in card.value
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    card.value,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = if (long) FontWeight.Normal else FontWeight.SemiBold,
                    fontSize = if (long) 10.sp else 18.sp,
                    lineHeight = if (long) 13.sp else 22.sp,
                    color = RecapInk,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (card.detail.isNotBlank()) {
                Text(
                    card.detail,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    color = RecapInk.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
