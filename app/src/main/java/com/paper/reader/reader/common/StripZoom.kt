package com.paper.reader.reader.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize

/**
 * Zoom state for a continuous vertical list (04 §10, continuous strip).
 *
 * The list is scaled around its center with a graphics layer, so the list keeps scrolling
 * natively (with fling) while zoomed: pointer deltas inside the layer are already divided by
 * the scale, so content tracks the finger exactly. [offsetX] pans horizontally; [offsetY] only
 * absorbs scroll the list can't consume at its ends, revealing the top/bottom of the zoomed
 * viewport band.
 */
@Stable
class StripZoomState(private val maxScale: Float) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offsetX by mutableFloatStateOf(0f)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set
    internal var viewport: IntSize = IntSize.Zero

    val isZoomed: Boolean get() = scale > 1.01f

    private fun maxX(s: Float) = (viewport.width * (s - 1f) / 2f).coerceAtLeast(0f)
    private fun maxY(s: Float) = (viewport.height * (s - 1f) / 2f).coerceAtLeast(0f)

    /**
     * Changes scale while keeping the content under [focal] (container px) fixed.
     * [scrollBy] scrolls the list in unscaled px (positive = forward) and returns what it consumed.
     */
    fun zoomAround(rawScale: Float, focal: Offset, scrollBy: (Float) -> Float) {
        val s = scale
        val s2 = rawScale.coerceIn(1f, maxScale)
        if (s2 == s) return
        val cx = viewport.width / 2f
        val cy = viewport.height / 2f

        val lx = (focal.x - cx - offsetX) / s
        offsetX = (focal.x - cx - lx * s2).coerceIn(-maxX(s2), maxX(s2))

        // Keep the relative position of the zoomed band, then scroll so the focal row stays put.
        val u = (focal.y - cy - offsetY) / s
        val desiredOffsetY = if (s > 1.001f) offsetY * (s2 - 1f) / (s - 1f) else 0f
        val consumed = scrollBy(u - (focal.y - cy - desiredOffsetY) / s2)
        offsetY = (focal.y - cy - (u - consumed) * s2).coerceIn(-maxY(s2), maxY(s2))
        scale = s2
    }

    /** Two-finger pan: horizontal moves the band, vertical scrolls the list first. */
    fun pan(delta: Offset, scrollBy: (Float) -> Float) {
        panHorizontally(delta.x)
        if (delta.y != 0f) {
            val wanted = -delta.y / scale
            val leftover = wanted - scrollBy(wanted)
            offsetY = (offsetY - leftover * scale).coerceIn(-maxY(scale), maxY(scale))
        }
    }

    fun panHorizontally(dx: Float) {
        if (!isZoomed) return
        offsetX = (offsetX + dx).coerceIn(-maxX(scale), maxX(scale))
    }

    /** Absorbs list scroll leftovers (drag convention: positive = finger down). Returns consumed. */
    internal fun absorbVerticalLeftover(dy: Float): Float {
        if (!isZoomed || dy == 0f) return 0f
        val before = offsetY
        offsetY = (offsetY + dy * scale).coerceIn(-maxY(scale), maxY(scale))
        return (offsetY - before) / scale
    }

    /** Maps a container point to unscaled list coordinates. */
    fun toContent(point: Offset): Offset {
        val cx = viewport.width / 2f
        val cy = viewport.height / 2f
        return Offset(
            x = cx + (point.x - cx - offsetX) / scale,
            y = cy + (point.y - cy - offsetY) / scale
        )
    }
}

/**
 * Hosts a vertical lazy list with pinch zoom that never blocks scrolling (no double-tap zoom:
 * quick taps scroll the strip).
 *
 * @param onTap single tap at a container point.
 * @param onLongPress long press with the point mapped to unscaled list coordinates.
 */
@Composable
fun ZoomableVerticalList(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    maxScale: Float = 5f,
    onZoomedChanged: (Boolean) -> Unit = {},
    onTap: ((Offset, IntSize) -> Unit)? = null,
    onLongPress: ((Offset) -> Unit)? = null,
    content: @Composable (Modifier) -> Unit
) {
    val state = remember(maxScale) { StripZoomState(maxScale) }
    val haptics = LocalHapticFeedback.current
    val reportZoomUse = LocalZoomUseReporter.current
    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnLongPress by rememberUpdatedState(onLongPress.takeIf { LocalHoldToOpenPage.current })
    val scrollBy: (Float) -> Float = { delta -> listState.dispatchRawDelta(delta) }

    LaunchedEffect(state.isZoomed) { onZoomedChanged(state.isZoomed) }

    val leftoverConnection = remember(state) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                Offset(0f, state.absorbVerticalLeftover(available.y))
        }
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { state.viewport = it }
            .nestedScroll(leftoverConnection)
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var reportedPinchZoom = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            val zoom = event.calculateZoom()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (zoom != 1f && centroid != Offset.Unspecified) {
                                val prevScale = state.scale
                                state.zoomAround(state.scale * zoom, centroid, scrollBy)
                                if (!reportedPinchZoom && state.scale > 1.05f && prevScale <= 1.05f) {
                                    reportedPinchZoom = true
                                    reportZoomUse?.invoke()
                                }
                            }
                            val pan = event.calculatePan()
                            if (pan != Offset.Zero && state.isZoomed) state.pan(pan, scrollBy)
                            // Keep the list from scrolling while two fingers are down.
                            event.changes.forEach { it.consume() }
                        } else if (pressed == 1 && state.isZoomed) {
                            // The list handles the vertical component natively; we only pan sideways.
                            val change = event.changes.first { it.pressed }
                            state.panHorizontally(change.position.x - change.previousPosition.x)
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(state) {
                detectTapGestures(
                    onTap = { point -> latestOnTap?.invoke(point, state.viewport) },
                    onLongPress = { point ->
                        latestOnLongPress?.let { handler ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            handler(state.toContent(point))
                        }
                    }
                )
            }
    ) {
        content(
            Modifier.graphicsLayer {
                scaleX = state.scale
                scaleY = state.scale
                translationX = state.offsetX
                translationY = state.offsetY
            }
        )
    }
}
