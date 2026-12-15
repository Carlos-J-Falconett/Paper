package com.paper.reader.reader.common

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperPalettes
import com.paper.reader.reader.comic.PixelRect

/** Hidden-stats callback notified once per zoom-in gesture or speech-bubble magnification. */
val LocalZoomUseReporter = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Whether press and hold opens a page on its own (the comic "Press and Hold" setting). */
val LocalHoldToOpenPage = staticCompositionLocalOf { true }

/**
 * A page opened on its own by press and hold. [focus] is the held spot as fractions (0..1) of
 * [bitmap]; the page opens zoomed in there, or whole when null.
 */
data class FocusedPage(val index: Int, val bitmap: Bitmap, val focus: Offset? = null)

/** Where content of [aspect] (width/height) sits when fitted into [container]; all of it for null. */
internal fun fittedFrame(container: IntSize, aspect: Float?): Rect {
    val cw = container.width.toFloat()
    val ch = container.height.toFloat()
    if (aspect == null || aspect <= 0f || cw <= 0f || ch <= 0f) return Rect(0f, 0f, cw, ch)
    val w = if (cw / ch > aspect) ch * aspect else cw
    val h = if (cw / ch > aspect) ch else cw / aspect
    return Rect(Offset((cw - w) / 2f, (ch - h) / 2f), Size(w, h))
}

/** [point] as fractions (0..1) of [frame]. */
internal fun fractionIn(frame: Rect, point: Offset): Offset = Offset(
    if (frame.width > 0f) ((point.x - frame.left) / frame.width).coerceIn(0f, 1f) else 0.5f,
    if (frame.height > 0f) ((point.y - frame.top) / frame.height).coerceIn(0f, 1f) else 0.5f
)

/** A fraction [f] of the shown part [rect] of a [width]×[height] bitmap, as fractions of the whole bitmap. */
internal fun bitmapFraction(f: Offset, rect: PixelRect, width: Int, height: Int): Offset = Offset(
    (rect.left + f.x * rect.width) / width.coerceAtLeast(1),
    (rect.top + f.y * rect.height) / height.coerceAtLeast(1)
)

/**
 * Shared zoomable page container (04-reader-implementations.md §10):
 * - Initial scale fits the whole page (1x).
 * - Pinch zoom between 1x and 5x.
 * - No double-tap zoom: quick taps turn pages, so zooming is by pinching only.
 * - Pans strictly within zoomed image bounds and re-centers at 1x.
 * - Resets zoom when [pageKey] changes.
 * - Coordinates with parent pager: only consumes single-finger pan when zoomed (> 1.02x).
 * - Long press triggers [onLongPress] with medium haptic feedback to open focused page viewer,
 *   unless [LocalHoldToOpenPage] is off.
 */
@Composable
fun ZoomablePageContainer(
    pageKey: Any,
    modifier: Modifier = Modifier,
    maxScale: Float = 5f,
    /** Zoom used when the page opens at [initialFocus]. */
    holdZoomScale: Float = 2.5f,
    onZoomedChanged: (Boolean) -> Unit = {},
    onPinchStarted: () -> Unit = {},
    onLongPress: (() -> Unit)? = null,
    /**
     * Position-aware long press in unzoomed content coordinates. Returns true when handled (triggering
     * haptic feedback); takes precedence over [onLongPress] when provided.
     */
    onLongPressAt: ((contentOffset: Offset, containerSize: IntSize) -> Boolean)? = null,
    /** Single tap. Defaults to center-zone chrome toggle if enabled. */
    onTap: ((Offset, IntSize) -> Unit)? = null,
    enableCenterChromeToggle: Boolean = true,
    /** width/height of the fitted content; lets panning stop at the image instead of the letterbox. */
    contentAspectRatio: Float? = null,
    /** Opens zoomed in to [holdZoomScale] with this spot (fractions of the fitted content) centred. */
    initialFocus: Offset? = null,
    content: @Composable () -> Unit
) {
    val holdOpens = LocalHoldToOpenPage.current
    val onLongPress = onLongPress.takeIf { holdOpens }
    val onLongPressAt = onLongPressAt.takeIf { holdOpens }
    val haptics = LocalHapticFeedback.current
    val toggleChrome = LocalReaderChromeToggle.current
    val reportZoomUse = LocalZoomUseReporter.current
    var scale by remember(pageKey) { mutableFloatStateOf(1f) }
    var offset by remember(pageKey) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(scale > 1.02f) {
        onZoomedChanged(scale > 1.02f)
    }

    fun clampOffset(raw: Offset, currentScale: Float): Offset {
        if (currentScale <= 1.01f) return Offset.Zero
        val cw = containerSize.width.toFloat()
        val ch = containerSize.height.toFloat()
        var fittedW = cw
        var fittedH = ch
        if (contentAspectRatio != null && contentAspectRatio > 0f && cw > 0f && ch > 0f) {
            if (cw / ch > contentAspectRatio) fittedW = ch * contentAspectRatio else fittedH = cw / contentAspectRatio
        }
        val maxX = ((fittedW * currentScale - cw) / 2f).coerceAtLeast(0f)
        val maxY = ((fittedH * currentScale - ch) / 2f).coerceAtLeast(0f)
        return Offset(
            x = raw.x.coerceIn(-maxX, maxX),
            y = raw.y.coerceIn(-maxY, maxY)
        )
    }

    var focusApplied by remember(pageKey) { mutableStateOf(false) }
    LaunchedEffect(containerSize, initialFocus) {
        if (initialFocus == null || focusApplied || containerSize.width <= 0 || containerSize.height <= 0) {
            return@LaunchedEffect
        }
        focusApplied = true
        val frame = fittedFrame(containerSize, contentAspectRatio)
        val spot = Offset(frame.left + initialFocus.x * frame.width, frame.top + initialFocus.y * frame.height)
        val target = holdZoomScale.coerceIn(1.5f, maxScale)
        // graphicsLayer scales around the centre: this offset brings the spot to the middle.
        val centre = Offset(containerSize.width / 2f, containerSize.height / 2f)
        scale = target
        offset = clampOffset((centre - spot) * target, target)
        reportZoomUse?.invoke()
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(pageKey, onLongPress, onLongPressAt, onTap, enableCenterChromeToggle, toggleChrome) {
                // Taps on speech bubbles never get here: BubbleMagnifierHost takes them first.
                detectTapGestures(
                    onTap = { tapOffset ->
                        if (onTap != null) {
                            onTap(tapOffset, containerSize)
                        } else if (enableCenterChromeToggle && toggleChrome != null &&
                            isCenterTapZone(tapOffset.x, tapOffset.y, containerSize.width, containerSize.height)
                        ) {
                            toggleChrome()
                        }
                    },
                    onLongPress = if (onLongPress != null || onLongPressAt != null) {
                        { pressOffset ->
                            if (onLongPressAt != null) {
                                val cw = containerSize.width.toFloat()
                                val ch = containerSize.height.toFloat()
                                val contentPoint = if (scale > 1.001f && cw > 0f && ch > 0f) {
                                    Offset(
                                        x = cw / 2f + (pressOffset.x - cw / 2f - offset.x) / scale,
                                        y = ch / 2f + (pressOffset.y - ch / 2f - offset.y) / scale
                                    )
                                } else {
                                    pressOffset
                                }
                                if (onLongPressAt(contentPoint, containerSize)) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            } else {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPress?.invoke()
                            }
                        }
                    } else null
                )
            }
            .pointerInput(pageKey, maxScale) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var announcedPinch = false
                    var reportedPinchZoom = false
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            if (!announcedPinch) {
                                announcedPinch = true
                                onPinchStarted()
                            }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, maxScale)
                            if (!reportedPinchZoom && newScale > 1.05f && scale <= 1.05f) {
                                reportedPinchZoom = true
                                reportZoomUse?.invoke()
                            }
                            scale = newScale
                            offset = clampOffset(offset + panChange, newScale)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pressed == 1 && scale > 1.02f) {
                            // Consume pan only when zoomed so parent pager works freely at 1x
                            val panChange = event.calculatePan()
                            if (panChange != Offset.Zero) {
                                val nextOffset = clampOffset(offset + panChange, scale)
                                offset = nextOffset
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

/**
 * Full-screen focused page viewer opened via long press (~450 ms) on any rendered page
 * (01 §6, 04 §§2, 4, 10).
 */
@Composable
fun FocusedPageOverlay(
    bitmap: Bitmap,
    pageIndexZeroBased: Int,
    totalPages: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    colorFilter: ColorFilter? = null,
    /** The held spot (fractions of [bitmap]) to open zoomed in on; whole page when null. */
    focus: Offset? = null
) {
    // The pages under this view stay registered with the bubble magnifier; taps here aren't for them.
    com.paper.reader.reader.comic.BlockBubbleTaps()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PaperColors.ComicSurround)
            // Absorb pointer events so drags/taps never leak through to the reader behind the overlay.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
            .semantics { contentDescription = "Focused view, page ${pageIndexZeroBased + 1} of $totalPages" }
    ) {
        ZoomablePageContainer(
            pageKey = "focused_$pageIndexZeroBased",
            maxScale = 5f,
            enableCenterChromeToggle = false,
            contentAspectRatio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1),
            initialFocus = focus,
            modifier = Modifier.fillMaxSize()
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Page ${pageIndexZeroBased + 1} of $totalPages",
                contentScale = ContentScale.Fit,
                colorFilter = colorFilter,
                modifier = Modifier.fillMaxSize()
            )
        }

        val hudForeground = PaperPalettes.Light.coverPaper
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(PaperColors.Shadow.copy(alpha = 0.78f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (totalPages > 0) "Page ${pageIndexZeroBased + 1} of $totalPages" else "Page ${pageIndexZeroBased + 1}",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = hudForeground,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close focused page",
                    tint = hudForeground
                )
            }
        }
    }
}
