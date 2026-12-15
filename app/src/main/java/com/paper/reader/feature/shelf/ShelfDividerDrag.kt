package com.paper.reader.feature.shelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.offset
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.ui.PaperColors
import kotlin.math.roundToInt

/** Where a dragged divider would land: bookcase, shelf index, and x-offset from the shelf's left edge. */
data class DividerDropTarget(
    val bookcaseId: String,
    val shelf: Int,
    val offsetDp: Int
)

/**
 * A divider being moved: the finger is at [pointer] (root coordinates), holding the divider at
 * [grab] from its top-left; it would land at [target] if let go now.
 */
data class DividerDrag(
    val divider: ShelfDivider,
    val pointer: Offset,
    val grab: Offset,
    val target: DividerDropTarget? = null
)

/**
 * Draws a divider being moved: an outline of the room it will take where it would land, and the
 * divider itself under the finger. [baysByBookcase] maps each visible bookcase's shelf bays in
 * root coordinates so a divider can be moved within a bookcase or dragged across side-by-side
 * bookcases.
 */
@Composable
fun DividerDragOverlay(drag: DividerDrag, baysByBookcase: Map<String, Map<Int, Rect>>) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(10f)
            .onGloballyPositioned { origin = it.positionInRoot() }
    ) {
        val target = drag.target
        val bay = target?.let { baysByBookcase[it.bookcaseId]?.get(it.shelf) }
        Canvas(Modifier.fillMaxSize()) {
            if (target != null && bay != null) {
                val w = drag.divider.widthDp * density
                val h = drag.divider.kind.heightDp * density
                val left = bay.left + target.offsetDp * density - origin.x
                val top = bay.bottom - h - origin.y
                drawRoundRect(
                    color = PaperColors.AccentTeal.copy(alpha = 0.18f),
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(4 * density)
                )
                drawRoundRect(
                    color = PaperColors.AccentTeal,
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(4 * density),
                    style = Stroke(width = 2 * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * density, 4 * density)))
                )
            }
        }
        val at = drag.pointer - drag.grab - origin
        ShelfDividerView(
            drag.divider,
            onTap = {},
            modifier = Modifier
                .offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
                .graphicsLayer {
                    scaleX = 1.08f
                    scaleY = 1.08f
                    alpha = 0.92f
                    shadowElevation = 12 * density
                }
        )
    }
}
