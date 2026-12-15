package com.paper.reader.reader.common

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.storage.ReaderHandoff
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Readers report here whether the screen now shows two pages (a facing pair or one double-page
 * image), so the shelf can open the book onto both of them.
 */
val LocalTwoPageReporter = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/**
 * Readers report the exact 0-based original page indices currently visible on screen (1 index in
 * single-page mode, 1 or 2 indices in double-page spread mode) so page-level flagging knows
 * which exact page(s) the user is looking at.
 */
val LocalVisiblePagesReporter = staticCompositionLocalOf<(List<Int>) -> Unit> { {} }

/**
 * Timing of the hand-over from the shelf's opening animation to the screen it opens. The screen is
 * opened [NAV_LEAD_MS] before the animation ends, so it is built while the motion eases out, and
 * is revealed over [REVEAL_MS] as the motion lands.
 */
object OpeningHandover {
    const val NAV_LEAD_MS = 260L
    const val REVEAL_MS = 220
}

/**
 * Page-image readers call this once a page's picture is on screen, so the opening hand-off fades
 * onto a drawn page rather than an empty reader.
 */
val LocalPageShownReporter = staticCompositionLocalOf<() -> Unit> { {} }

/** The snapshot key of a reader target: `c:<local chapter>` or `s:<server item>`. */
fun OpenTarget.snapshotKey(): String? = when (this) {
    is OpenTarget.LocalChapter -> "c:$chapterId"
    is OpenTarget.StreamPages -> "s:$serverItemId"
    is OpenTarget.StreamEpub -> "s:$serverItemId"
    else -> null
}

/**
 * Copies what [window] shows, web views and surfaces included, or null when it can't. The copy
 * comes from the screen's own buffer, so it is exactly what the reader saw.
 */
suspend fun captureWindow(window: Window): Bitmap? {
    val view = window.decorView
    if (view.width <= 0 || view.height <= 0) return null
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    return suspendCancellableCoroutine { cont ->
        try {
            PixelCopy.request(window, bitmap, { result ->
                if (result == PixelCopy.SUCCESS) {
                    cont.resume(bitmap)
                } else {
                    bitmap.recycle()
                    cont.resume(null)
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            // The window has no surface yet (or any more).
            bitmap.recycle()
            cont.resume(null)
        }
    }
}

/**
 * The page the shelf's opening animation ended on, held over the reader until the reader has
 * drawn its own page, then faded out, so the hand-over from the animation is seamless.
 *
 * @param ready true once the reader has loaded its content.
 * @param onGone called when the image has faded out.
 */
@Composable
fun OpeningHandoffOverlay(handoff: ReaderHandoff?, ready: Boolean, onGone: () -> Unit) {
    if (handoff == null) return
    val alpha = remember(handoff) { Animatable(1f) }
    val image = remember(handoff) { handoff.image.asImageBitmap() }
    val readyState = rememberUpdatedState(ready)
    LaunchedEffect(handoff) {
        // Not before the reader has finished fading in over the animation's last frame.
        delay(OpeningHandover.NAV_LEAD_MS + OpeningHandover.REVEAL_MS)
        withTimeoutOrNull(HANDOFF_MAX_WAIT_MS) { snapshotFlow { readyState.value }.first { it } }
        // Let the reader's page reach the screen beneath before fading: two frames, then a moment
        // for text images to settle.
        withFrameNanos {}
        withFrameNanos {}
        delay(HANDOFF_SETTLE_MS)
        alpha.animateTo(0f, tween(HANDOFF_FADE_MS))
        onGone()
    }
    if (alpha.value > 0f) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            alpha = alpha.value,
            modifier = Modifier.fillMaxSize().clearAndSetSemantics {}
        )
    }
}

private const val HANDOFF_MAX_WAIT_MS = 2_500L
private const val HANDOFF_SETTLE_MS = 60L
private const val HANDOFF_FADE_MS = 220
