package com.paper.reader.reader.epub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.EpubHighlight
import com.paper.reader.core.domain.HighlightColor
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperTextButton
import kotlin.math.roundToInt

/** Live spread-wide text selection spanning one or more paragraphs on the current chapter. */
internal data class SpreadSelection(
    val spineIndex: Int,
    /** Inclusive start character across visible rendered blocks. */
    val start: TextPoint,
    /** Inclusive end character across visible rendered blocks. */
    val end: TextPoint,
    val color: HighlightColor = HighlightColor.AMBER,
    val isDragging: Boolean = false,
    val editingNote: Boolean = false,
    val noteDraft: String = ""
) {
    /** Extracts the selected text across all rendered blocks covered by `[start..end]`. */
    fun extractSelectedText(blocks: Collection<RenderedTextBlock>): String {
        val sorted = blocks
            .filter { it.key >= start.key && it.key <= end.key && it.text.isNotEmpty() }
            .sortedBy { it.key }
        if (sorted.isEmpty()) return ""
        return sorted.joinToString("\n") { b ->
            val r = EpubHighlightLogic.localRangeForSelection(start, end, b.key, b.text.length)
            if (r != null) b.text.substring(r.first, r.last + 1) else ""
        }.trim()
    }

    fun startBox(blocks: Map<BlockSlotKey, RenderedTextBlock>): Rect? {
        val b = blocks[start.key] ?: return null
        if (b.text.isEmpty()) return null
        val idx = start.localOffset.coerceIn(0, b.text.lastIndex)
        return b.layoutResult.getBoundingBox(idx).translate(b.originInContainer)
    }

    fun endBox(blocks: Map<BlockSlotKey, RenderedTextBlock>): Rect? {
        val b = blocks[end.key] ?: return null
        if (b.text.isEmpty()) return null
        val idx = end.localOffset.coerceIn(0, b.text.lastIndex)
        return b.layoutResult.getBoundingBox(idx).translate(b.originInContainer)
    }

    fun anchorRect(blocks: Map<BlockSlotKey, RenderedTextBlock>): Rect? {
        val sBox = startBox(blocks)
        val eBox = endBox(blocks)
        if (sBox == null && eBox == null) return null
        if (sBox == null) return eBox
        if (eBox == null) return sBox
        return if (start.key == end.key) {
            val b = blocks[start.key]!!
            rangeBoundsInContainer(b.layoutResult, start.localOffset..end.localOffset, b.originInContainer)
        } else {
            Rect(
                left = minOf(sBox.left, eBox.left),
                top = minOf(sBox.top, eBox.top),
                right = maxOf(sBox.right, eBox.right),
                bottom = maxOf(sBox.bottom, eBox.bottom)
            )
        }
    }
}

/** Floating note/action text bubble anchored right next to a tapped saved highlight. */
internal data class OpenHighlightBubble(
    val highlightId: String,
    /** Bounds of the tapped highlight in [NativeEpubReaderView]'s container coordinates. */
    val anchorRect: Rect,
    val editingNote: Boolean = false,
    val noteDraft: String = ""
)

internal fun rangeBoundsInContainer(
    layoutResult: TextLayoutResult,
    inclusiveRange: IntRange,
    blockOriginInContainer: Offset
): Rect {
    val maxIdx = (layoutResult.layoutInput.text.length - 1).coerceAtLeast(0)
    val startIdx = inclusiveRange.first.coerceIn(0, maxIdx)
    val endIdx = inclusiveRange.last.coerceIn(startIdx, maxIdx)
    val startLine = layoutResult.getLineForOffset(startIdx)
    val endLine = layoutResult.getLineForOffset(endIdx)
    val startBox = layoutResult.getBoundingBox(startIdx)
    val endBox = layoutResult.getBoundingBox(endIdx)
    val left = if (startLine == endLine) minOf(startBox.left, endBox.left) else minOf(
        layoutResult.getLineLeft(startLine),
        layoutResult.getLineLeft(endLine)
    )
    val right = if (startLine == endLine) maxOf(startBox.right, endBox.right) else maxOf(
        layoutResult.getLineRight(startLine),
        layoutResult.getLineRight(endLine)
    )
    val top = minOf(startBox.top, endBox.top)
    val bottom = maxOf(startBox.bottom, endBox.bottom)
    return Rect(left, top, right, bottom).translate(blockOriginInContainer)
}

/** Native-style selection blue for the vertical edge bars & teardrop drag handles. */
private fun selectionHandleBlue(isDark: Boolean): Color =
    if (isDark) Color(0xFF669DF6) else Color(0xFF1A73E8)

/**
 * Overlay drawn over [NativeEpubReaderView] for:
 * - native-style blue vertical edge bars + teardrop handles that drag word-by-word across lines,
 *   paragraphs, and spread columns, and
 * - the floating speech/text bubble that pops up when tapping any highlighted passage.
 */
@Composable
internal fun EpubHighlightOverlay(
    selection: SpreadSelection?,
    openBubble: OpenHighlightBubble?,
    highlights: List<EpubHighlight>,
    renderedBlocks: Map<BlockSlotKey, RenderedTextBlock>,
    visibleBlocksProvider: () -> List<RenderedTextBlock>,
    isDark: Boolean,
    onUpdateSelection: (SpreadSelection?) -> Unit,
    onUpdateBubble: (OpenHighlightBubble?) -> Unit,
    onSaveNewHighlight: (SpreadSelection, String?) -> Unit,
    onSaveNote: (highlightId: String, note: String?) -> Unit,
    onChangeColor: (highlightId: String, color: HighlightColor) -> Unit,
    onDeleteHighlight: (highlightId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (selection == null && openBubble == null) return

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val handleColor = selectionHandleBlue(isDark)
    val latestSelection by rememberUpdatedState(selection)
    val latestOpenBubble by rememberUpdatedState(openBubble)
    val latestRenderedBlocks by rememberUpdatedState(renderedBlocks)
    val latestVisibleBlocksProvider by rememberUpdatedState(visibleBlocksProvider)
    val latestUpdateSelection by rememberUpdatedState(onUpdateSelection)
    val latestUpdateBubble by rememberUpdatedState(onUpdateBubble)

    var draggingHandle by remember { mutableStateOf<Int?>(null) } // 0 = start, 1 = end
    LaunchedEffect(selection == null) {
        if (selection == null) draggingHandle = null
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .testTag("epub_highlight_overlay")
    ) {
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight
        val handleHitRadiusPx = with(density) { 40.dp.toPx() }
        val handleVisualDropPx = with(density) { 12.dp.toPx() }

        // Stationary full-screen gesture layer (mounted once finger lifts from initial long-press):
        // - Grabs Start/End handles in invariant container coordinates (zero runaway loop!)
        //   and tracks word-by-word across rows, paragraphs, and both spread columns.
        // - Tapping outside the bubble dismisses cleanly.
        if (selection?.isDragging != true) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val sel = latestSelection
                            if (sel != null && !sel.isDragging && !sel.editingNote) {
                                val blocksMap = latestRenderedBlocks
                                val startBox = sel.startBox(blocksMap)
                                val endBox = sel.endBox(blocksMap)
                                val dStart = if (startBox != null) {
                                    val c = Offset(startBox.left - 5f, startBox.bottom + handleVisualDropPx)
                                    (down.position - c).getDistance()
                                } else Float.MAX_VALUE
                                val dEnd = if (endBox != null) {
                                    val c = Offset(endBox.right + 5f, endBox.bottom + handleVisualDropPx)
                                    (down.position - c).getDistance()
                                } else Float.MAX_VALUE

                                val picked = when {
                                    dStart <= handleHitRadiusPx && dStart <= dEnd -> 0
                                    dEnd <= handleHitRadiusPx -> 1
                                    else -> null
                                }

                                if (picked != null && startBox != null && endBox != null) {
                                    down.consume()
                                    var activeHandle = picked
                                    draggingHandle = activeHandle
                                    // Fixed offset from the finger on the teardrop knob up to the text line center.
                                    // Keep X offset small so dragging to the far right/left margin never stalls
                                    // before reaching the last character or trailing punctuation.
                                    val maxXOffsetPx = with(density) { 4.dp.toPx() }
                                    val initialTextPoint = if (picked == 0) {
                                        Offset(startBox.left, startBox.center.y)
                                    } else {
                                        Offset(endBox.right, endBox.center.y)
                                    }
                                    val rawOffset = initialTextPoint - down.position
                                    val touchToTextOffset = Offset(
                                        x = rawOffset.x.coerceIn(-maxXOffsetPx, maxXOffsetPx),
                                        y = rawOffset.y
                                    )

                                    // Keep the opposite end fixed as the anchor while dragging.
                                    var anchorStart = sel.start
                                    var anchorEnd = sel.end

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            draggingHandle = null
                                            break
                                        }
                                        change.consume()
                                        val cur = latestSelection ?: break
                                        val visibleBlocks = latestVisibleBlocksProvider()
                                        val fingerOnText = change.position + touchToTextOffset
                                        val hit = EpubHighlightLogic.hitTestSpread(
                                            posInContainer = fingerOnText,
                                            blocks = visibleBlocks,
                                            allowedSpineIndex = cur.spineIndex
                                        ) ?: continue

                                        val wordStart = TextPoint(hit.block.key, hit.wordRange.first)
                                        val wordEnd = TextPoint(hit.block.key, hit.wordRange.last)

                                        val (newStart, newEnd) = if (activeHandle == 0) {
                                            if (wordStart <= anchorEnd) {
                                                wordStart to anchorEnd
                                            } else {
                                                activeHandle = 1
                                                draggingHandle = 1
                                                anchorStart = anchorEnd
                                                anchorStart to wordEnd
                                            }
                                        } else {
                                            if (wordEnd >= anchorStart) {
                                                anchorStart to wordEnd
                                            } else {
                                                activeHandle = 0
                                                draggingHandle = 0
                                                anchorEnd = anchorStart
                                                wordStart to anchorEnd
                                            }
                                        }

                                        if (newStart != cur.start || newEnd != cur.end) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            latestUpdateSelection(cur.copy(start = newStart, end = newEnd))
                                        }
                                    }
                                    return@awaitEachGesture
                                }
                            }

                            // Otherwise a clean tap outside the bubble dismisses the active UI.
                            val slop = viewConfiguration.touchSlop
                            var moved = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!moved && (latestSelection != null || latestOpenBubble != null)) {
                                        change.consume()
                                        latestUpdateSelection(null)
                                        latestUpdateBubble(null)
                                    }
                                    break
                                }
                                if ((change.position - down.position).getDistance() > slop) {
                                    moved = true
                                }
                            }
                        }
                    }
            )
        }

        // --- ACTIVE TEXT SELECTION: blue teardrop handles + floating creation bubble ---
        if (selection != null) {
            val startRect = selection.startBox(renderedBlocks)
            val endRect = selection.endBox(renderedBlocks)
            if (startRect != null) {
                SelectionHandlePin(box = startRect, isStart = true, color = handleColor)
            }
            if (endRect != null) {
                SelectionHandlePin(box = endRect, isStart = false, color = handleColor)
            }

            if (!selection.isDragging && draggingHandle == null) {
                val singleBlock = if (selection.start.key == selection.end.key) {
                    renderedBlocks[selection.start.key]
                } else null
                val sentenceRange = remember(singleBlock?.text, selection.start, selection.end) {
                    singleBlock?.let { b ->
                        EpubHighlightLogic.sentenceRangeAt(
                            b.text,
                            selection.start.localOffset,
                            selection.end.localOffset
                        )
                    }
                }
                val canExpandSentence = singleBlock != null && sentenceRange != null &&
                    (sentenceRange.first != selection.start.localOffset || sentenceRange.last != selection.end.localOffset)
                val anchorRect = selection.anchorRect(renderedBlocks)

                if (anchorRect != null) {
                    AnchoredTextBubble(
                        anchorRect = anchorRect,
                        containerW = containerW,
                        containerH = containerH,
                        preferAbove = !selection.editingNote
                    ) {
                        if (selection.editingNote) {
                            InlineNoteEditor(
                                excerpt = selection.extractSelectedText(renderedBlocks.values),
                                noteDraft = selection.noteDraft,
                                selectedColor = selection.color,
                                onColorPick = { onUpdateSelection(selection.copy(color = it)) },
                                onNoteChange = { onUpdateSelection(selection.copy(noteDraft = it)) },
                                onCancel = { onUpdateSelection(selection.copy(editingNote = false)) },
                                onSave = {
                                    onSaveNewHighlight(selection, selection.noteDraft)
                                    onUpdateSelection(null)
                                }
                            )
                        } else {
                            SelectionActionContent(
                                selectedColor = selection.color,
                                canExpandSentence = canExpandSentence,
                                onColorPick = { onUpdateSelection(selection.copy(color = it)) },
                                onExpandSentence = {
                                    if (singleBlock != null && sentenceRange != null) {
                                        onUpdateSelection(
                                            selection.copy(
                                                start = TextPoint(singleBlock.key, sentenceRange.first),
                                                end = TextPoint(singleBlock.key, sentenceRange.last)
                                            )
                                        )
                                    }
                                },
                                onHighlight = {
                                    onSaveNewHighlight(selection, null)
                                    onUpdateSelection(null)
                                },
                                onAddNote = {
                                    onUpdateSelection(selection.copy(editingNote = true))
                                }
                            )
                        }
                    }
                }
            }
        }

        // --- TAPPED SAVED HIGHLIGHT: floating text bubble showing the note ---
        if (openBubble != null && selection == null) {
            val liveHighlight = highlights.firstOrNull { it.id == openBubble.highlightId }
            if (liveHighlight == null) {
                LaunchedEffect(openBubble.highlightId) { onUpdateBubble(null) }
            } else {
                AnchoredTextBubble(
                    anchorRect = openBubble.anchorRect,
                    containerW = containerW,
                    containerH = containerH,
                    preferAbove = true
                ) {
                    if (openBubble.editingNote) {
                        InlineNoteEditor(
                            excerpt = liveHighlight.selectedText,
                            noteDraft = openBubble.noteDraft,
                            selectedColor = liveHighlight.color,
                            onColorPick = { onChangeColor(liveHighlight.id, it) },
                            onNoteChange = { onUpdateBubble(openBubble.copy(noteDraft = it)) },
                            onCancel = {
                                onUpdateBubble(openBubble.copy(editingNote = false, noteDraft = liveHighlight.note.orEmpty()))
                            },
                            onSave = {
                                onSaveNote(liveHighlight.id, openBubble.noteDraft)
                                onUpdateBubble(openBubble.copy(editingNote = false))
                            }
                        )
                    } else {
                        SavedHighlightBubbleContent(
                            highlight = liveHighlight,
                            onColorPick = { onChangeColor(liveHighlight.id, it) },
                            onEditNote = {
                                onUpdateBubble(
                                    openBubble.copy(
                                        editingNote = true,
                                        noteDraft = liveHighlight.note.orEmpty()
                                    )
                                )
                            },
                            onDelete = {
                                onDeleteHighlight(liveHighlight.id)
                                onUpdateBubble(null)
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Floating speech/text bubble anchored above (or below, when near the top) [anchorRect], with a
 * crisp triangular pointer tail aimed directly at the highlighted passage.
 */
@Composable
private fun AnchoredTextBubble(
    anchorRect: Rect,
    containerW: Int,
    containerH: Int,
    preferAbove: Boolean,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val marginPx = with(density) { 12.dp.roundToPx() }
    val tailHeightPx = with(density) { 9.dp.roundToPx() }
    val tailHalfWidthPx = with(density) { 8.dp.roundToPx() }
    val anchorGapPx = with(density) { 12.dp.roundToPx() }
    val cornerRadius = 10.dp

    var bubbleW by remember { mutableIntStateOf(0) }
    var bubbleH by remember { mutableIntStateOf(0) }

    val spaceAbove = anchorRect.top.roundToInt() - marginPx
    val spaceBelow = containerH - anchorRect.bottom.roundToInt() - marginPx
    val placeAbove = when {
        bubbleH == 0 -> preferAbove && spaceAbove >= with(density) { 96.dp.roundToPx() }
        preferAbove -> spaceAbove >= bubbleH + tailHeightPx + anchorGapPx || spaceAbove >= spaceBelow
        else -> spaceBelow < bubbleH + tailHeightPx + anchorGapPx && spaceAbove > spaceBelow
    }

    val bubbleLeft = (anchorRect.center.x.roundToInt() - bubbleW / 2)
        .coerceIn(marginPx, (containerW - bubbleW - marginPx).coerceAtLeast(marginPx))
    val bubbleTop = if (placeAbove) {
        (anchorRect.top.roundToInt() - bubbleH - tailHeightPx - anchorGapPx)
            .coerceIn(marginPx, (containerH - bubbleH - tailHeightPx - marginPx).coerceAtLeast(marginPx))
    } else {
        (anchorRect.bottom.roundToInt() + anchorGapPx + with(density) { 16.dp.roundToPx() })
            .coerceIn(marginPx, (containerH - bubbleH - tailHeightPx - marginPx).coerceAtLeast(marginPx))
    }

    val tailCenterInBubble = (anchorRect.center.x - bubbleLeft)
        .coerceIn(tailHalfWidthPx + 14f, (bubbleW - tailHalfWidthPx - 14f).coerceAtLeast(tailHalfWidthPx + 14f))

    val fillColor = PaperColors.CoverPaper
    val borderColor = PaperColors.Ink

    Column(
        modifier = Modifier
            .offset { IntOffset(bubbleLeft, bubbleTop) }
            .widthIn(min = 180.dp, max = 320.dp)
            .testTag("epub_text_bubble")
            .pointerInput(Unit) {
                detectTapGestures { }
            }
    ) {
        if (!placeAbove && bubbleW > 0) {
            BubbleTail(
                pointingUp = true,
                centerX = tailCenterInBubble,
                widthPx = bubbleW,
                tailHeightPx = tailHeightPx,
                tailHalfWidthPx = tailHalfWidthPx,
                fillColor = fillColor,
                borderColor = borderColor
            )
        }
        Box(
            modifier = Modifier
                .onSizeChanged {
                    bubbleW = it.width
                    bubbleH = it.height
                }
                .shadow(elevation = 6.dp, shape = RoundedCornerShape(cornerRadius))
                .clip(RoundedCornerShape(cornerRadius))
                .background(fillColor)
                .border(1.2.dp, borderColor, RoundedCornerShape(cornerRadius))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            content()
        }
        if (placeAbove && bubbleW > 0) {
            BubbleTail(
                pointingUp = false,
                centerX = tailCenterInBubble,
                widthPx = bubbleW,
                tailHeightPx = tailHeightPx,
                tailHalfWidthPx = tailHalfWidthPx,
                fillColor = fillColor,
                borderColor = borderColor
            )
        }
    }
}

@Composable
private fun BubbleTail(
    pointingUp: Boolean,
    centerX: Float,
    widthPx: Int,
    tailHeightPx: Int,
    tailHalfWidthPx: Int,
    fillColor: Color,
    borderColor: Color
) {
    val density = LocalDensity.current
    Canvas(
        modifier = Modifier
            .width(with(density) { widthPx.toDp() })
            .height(with(density) { tailHeightPx.toDp() })
    ) {
        val strokeW = 1.2.dp.toPx()
        val leftX = centerX - tailHalfWidthPx
        val rightX = centerX + tailHalfWidthPx
        val overlap = 1.5f
        val fillPath = Path().apply {
            if (pointingUp) {
                moveTo(leftX, size.height + overlap)
                lineTo(centerX, 0f)
                lineTo(rightX, size.height + overlap)
                close()
            } else {
                moveTo(leftX, -overlap)
                lineTo(centerX, size.height)
                lineTo(rightX, -overlap)
                close()
            }
        }
        val edgePath = Path().apply {
            if (pointingUp) {
                moveTo(leftX, size.height)
                lineTo(centerX, 0f)
                lineTo(rightX, size.height)
            } else {
                moveTo(leftX, 0f)
                lineTo(centerX, size.height)
                lineTo(rightX, 0f)
            }
        }
        drawPath(fillPath, color = fillColor)
        drawPath(edgePath, color = borderColor, style = Stroke(width = strokeW))
    }
}

/**
 * Native-style blue selection line + teardrop handle at the start or end of the selection.
 * Gestures are handled by the stationary overlay layer so moving this pin never causes drag drift.
 */
@Composable
private fun SelectionHandlePin(
    box: Rect,
    isStart: Boolean,
    color: Color
) {
    val density = LocalDensity.current
    val border = PaperColors.CoverPaper
    val knobRadiusPx = with(density) { 8.5.dp.toPx() }
    val stemWidthPx = with(density) { 2.4.dp.toPx() }
    val lineH = box.height.coerceAtLeast(16f)
    val totalW = (knobRadiusPx * 2.8f).roundToInt()
    val totalH = (lineH + knobRadiusPx * 2.6f).roundToInt()
    val stemX = if (isStart) box.left else box.right
    val offsetX = if (isStart) {
        (stemX - totalW + knobRadiusPx * 0.55f).roundToInt()
    } else {
        (stemX - knobRadiusPx * 0.55f).roundToInt()
    }
    val offsetY = box.top.roundToInt()

    Canvas(
        modifier = Modifier
            .offset { IntOffset(offsetX, offsetY) }
            .size(width = with(density) { totalW.toDp() }, height = with(density) { totalH.toDp() })
            .testTag(if (isStart) "selection_handle_start" else "selection_handle_end")
    ) {
        val localStemX = if (isStart) size.width - knobRadiusPx * 0.55f else knobRadiusPx * 0.55f
        // Crisp blue vertical bar along the text edge (just like native Android selection).
        drawLine(
            color = color,
            start = Offset(localStemX, 0f),
            end = Offset(localStemX, lineH + 2f),
            strokeWidth = stemWidthPx
        )
        // Teardrop handle below the baseline.
        val cx = if (isStart) localStemX - knobRadiusPx * 0.65f else localStemX + knobRadiusPx * 0.65f
        val cy = lineH + knobRadiusPx * 1.05f
        drawCircle(color = border, radius = knobRadiusPx + 1.5.dp.toPx(), center = Offset(cx, cy))
        drawCircle(color = color, radius = knobRadiusPx, center = Offset(cx, cy))
    }
}

@Composable
private fun SelectionActionContent(
    selectedColor: HighlightColor,
    canExpandSentence: Boolean,
    onColorPick: (HighlightColor) -> Unit,
    onExpandSentence: () -> Unit,
    onHighlight: () -> Unit,
    onAddNote: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ColorDotsRow(selectedColor = selectedColor, onColorPick = onColorPick)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PaperTextButton(
                onClick = onHighlight,
                tone = ButtonTone.PRIMARY
            ) {
                Text("Highlight", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            PaperTextButton(
                onClick = onAddNote,
                tone = ButtonTone.NEUTRAL
            ) {
                Text("Add Note", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            if (canExpandSentence) {
                Text(
                    text = "Sentence",
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    color = PaperColors.Ink,
                    modifier = Modifier
                        .border(1.dp, PaperColors.Ink.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                        .clickable(role = Role.Button, onClick = onExpandSentence)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun SavedHighlightBubbleContent(
    highlight: EpubHighlight,
    onColorPick: (HighlightColor) -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (highlight.hasNote) {
            Text(
                text = highlight.note.orEmpty(),
                fontFamily = PaperFonts.Literary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = PaperColors.Ink,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState())
            )
            PaperHairlineDivider()
        }
        ColorDotsRow(selectedColor = highlight.color, onColorPick = onColorPick)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            if (highlight.hasNote) {
                IconButton(onClick = onEditNote, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit note",
                        tint = PaperColors.Ink,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Text(
                    text = "Add Note",
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = PaperColors.AccentTeal,
                    modifier = Modifier
                        .border(1.dp, PaperColors.AccentTeal, RoundedCornerShape(4.dp))
                        .clickable(role = Role.Button, onClick = onEditNote)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Remove highlight",
                    tint = PaperColors.Rust,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun InlineNoteEditor(
    excerpt: String,
    noteDraft: String,
    selectedColor: HighlightColor,
    onColorPick: (HighlightColor) -> Unit,
    onNoteChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "“$excerpt”",
            fontFamily = PaperFonts.Literary,
            fontSize = 12.sp,
            color = PaperColors.QuietText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp, max = 140.dp)
                .border(1.dp, PaperColors.Ink.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                .background(PaperColors.ReadingPage, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (noteDraft.isEmpty()) {
                Text(
                    text = "Write a note…",
                    fontFamily = PaperFonts.Literary,
                    fontSize = 14.sp,
                    color = PaperColors.QuietText.copy(alpha = 0.7f)
                )
            }
            BasicTextField(
                value = noteDraft,
                onValueChange = onNoteChange,
                textStyle = TextStyle(
                    fontFamily = PaperFonts.Literary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = PaperColors.Ink
                ),
                cursorBrush = SolidColor(PaperColors.AccentTeal),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .testTag("epub_note_input")
            )
        }
        ColorDotsRow(selectedColor = selectedColor, onColorPick = onColorPick)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            PaperTextButton(onClick = onCancel, tone = ButtonTone.NEUTRAL) {
                Text("Cancel", fontSize = 12.sp)
            }
            Spacer(Modifier.width(6.dp))
            PaperTextButton(onClick = onSave, tone = ButtonTone.PRIMARY) {
                Text("Save", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorDotsRow(
    selectedColor: HighlightColor,
    onColorPick: (HighlightColor) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        for (color in HighlightColor.entries) {
            val active = color == selectedColor
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(color.swatch)
                    .then(
                        if (active) Modifier.border(2.dp, PaperColors.Ink, CircleShape)
                        else Modifier.border(1.dp, PaperColors.Ink.copy(alpha = 0.25f), CircleShape)
                    )
                    .clickable(role = Role.Button) { onColorPick(color) }
            )
        }
    }
}
