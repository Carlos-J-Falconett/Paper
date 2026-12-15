package com.paper.reader.feature.recap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.RecapCard
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.feature.shelf.rememberReducedMotionEnabled
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

/** Where the month's cards lie, left to right, and how far down the page. */
private val SLOT_X = listOf(0.2f, 0.4f, 0.6f, 0.8f)
private const val SLOT_Y = 0.6f
private const val SLOTS = 4

/**
 * The month's [cards] laid face down in a row. A pulled card lifts to the middle, turns over and
 * grows to be read; tapping it again puts it back face up. Turned cards stay face up
 * ([revealedKinds] / [onRevealed]). [key] starts the row over (a different month).
 *
 * The shuffling dealer that used to come before this is parked in `parked/recap-dealer/`.
 */
@Composable
internal fun RecapCardRow(
    cards: List<RecapCard>,
    coverRepository: CoverRepository,
    key: Any,
    modifier: Modifier = Modifier,
    revealedKinds: Set<String> = emptySet(),
    onRevealed: (RecapCard) -> Unit = {}
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val revealed = remember(key) {
        mutableStateListOf(*Array(SLOTS) { i -> cards.getOrNull(i)?.kind?.name in revealedKinds })
    }
    var selected by remember(key) { mutableStateOf<Int?>(null) }
    val lift = remember(key) { Animatable(0f) }
    val turn = remember(key) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    fun pull(slot: Int) {
        if (selected != null) return
        selected = slot
        scope.launch {
            val alreadyFaceUp = revealed[slot]
            if (alreadyFaceUp) turn.snapTo(180f) else turn.snapTo(0f)
            launch { lift.animateTo(1f, tween(if (reducedMotion) 0 else 420)) }
            if (!alreadyFaceUp) turn.animateTo(180f, tween(if (reducedMotion) 0 else 560, delayMillis = if (reducedMotion) 0 else 160))
            revealed[slot] = true
            onRevealed(cards[slot])
        }
    }

    fun putBack() {
        if (selected == null || lift.isRunning || turn.isRunning) return
        scope.launch {
            lift.animateTo(0f, tween(if (reducedMotion) 0 else 360))
            selected = null
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        // As wide as a fifth of the row allows, and up to 40% of the height (short landscape screens).
        val cardW = min(w * 0.18f, h * 0.4f / CARD_RATIO)
        val cardH = cardW * CARD_RATIO
        val slots = cards.size.coerceAtMost(SLOTS)

        for (slot in 0 until slots) {
            if (selected == slot) continue
            val cx = SLOT_X[slot] * w
            val cy = SLOT_Y * h
            val celestial = rememberCelestialCard(celestialHintFor(cards[slot].kind.name), slot)
            FlipCard(
                angle = if (revealed[slot]) 180f else 0f,
                back = { CelestialBack(celestial) },
                modifier = Modifier
                    .offset { IntOffset((cx - cardW / 2).roundToInt(), (cy - cardH / 2).roundToInt()) }
                    .size(with(density) { cardW.toDp() }, with(density) { cardH.toDp() })
                    .clickable(role = Role.Button) { pull(slot) }
                    .semantics { contentDescription = if (revealed[slot]) "Card ${cards[slot].numeral}: ${cards[slot].label}" else "Face-down card ${slot + 1}, tap to draw" }
            ) {
                RecapCardFace(cards[slot], celestial, large = false, width = with(density) { cardW.toDp() }, coverRepository = coverRepository)
            }
        }
        val allRevealed = (0 until slots).all { revealed[it] }
        if (selected == null && !allRevealed) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, (h * 0.3f).roundToInt()) },
                contentAlignment = Alignment.TopCenter
            ) {
                Text(
                    if (revealed.none { it }) "Pick a card" else "Pick another",
                    fontFamily = PaperFonts.Literary,
                    fontStyle = FontStyle.Italic,
                    fontSize = 20.sp,
                    color = PaperColors.Ink,
                    textAlign = TextAlign.Center
                )
            }
        }

        // The pulled card: lifted from its slot to the middle, turned over and enlarged.
        val pulled = selected
        if (pulled != null) {
            val p = lift.value
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f * p))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { putBack() }
            )
            val bigW = min(min(w * 0.62f, with(density) { 300.dp.toPx() }), h * 0.84f / CARD_RATIO)
            val bigH = bigW * CARD_RATIO
            val fromX = SLOT_X[pulled] * w
            val fromY = SLOT_Y * h
            val toX = w / 2
            // Kept whole on screen even when the card fills most of a short screen's height.
            val toY = (h * 0.44f).coerceAtLeast(bigW * CARD_RATIO / 2 + with(density) { 8.dp.toPx() })
            val scale = (cardW / bigW) + (1f - cardW / bigW) * p
            val celestial = rememberCelestialCard(celestialHintFor(cards[pulled].kind.name), pulled)
            FlipCard(
                angle = turn.value,
                back = { CelestialBack(celestial) },
                modifier = Modifier
                    .offset { IntOffset((w / 2 - bigW / 2).roundToInt(), (h / 2 - bigH / 2).roundToInt()) }
                    .size(with(density) { bigW.toDp() }, with(density) { bigH.toDp() })
                    .graphicsLayer {
                        translationX = (fromX + (toX - fromX) * p) - w / 2
                        translationY = (fromY + (toY - fromY) * p) - h / 2
                        scaleX = scale
                        scaleY = scale
                        // A little lift off the table on the way up.
                        rotationZ = (1f - p) * (if (pulled % 2 == 0) -6f else 6f)
                    }
                    .tiltable()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { putBack() }
            ) {
                RecapCardFace(cards[pulled], celestial, large = true, width = with(density) { bigW.toDp() }, coverRepository = coverRepository)
            }
        }
    }
}
