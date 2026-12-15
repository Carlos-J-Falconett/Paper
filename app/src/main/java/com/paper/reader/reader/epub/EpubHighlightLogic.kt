package com.paper.reader.reader.epub

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import com.paper.reader.core.domain.EpubHighlight
import com.paper.reader.core.domain.HighlightColor
import kotlin.math.abs

/**
 * Callbacks and live highlights list passed into [NativeEpubReaderView] so highlights and notes
 * work identically for local and streamed EPUBs without coupling the reader to Room.
 */
@Stable
class EpubHighlightController(
    val highlights: List<EpubHighlight>,
    val onAddHighlight: (
        spineIndex: Int,
        blockIndex: Int,
        startOffset: Int,
        endBlockIndex: Int,
        endOffset: Int,
        selectedText: String,
        note: String?,
        color: HighlightColor
    ) -> EpubHighlight,
    val onUpdateNote: (id: String, note: String?) -> Unit,
    val onUpdateColor: (id: String, color: HighlightColor) -> Unit,
    val onDeleteHighlight: (id: String) -> Unit
)

/** Uniquely identifies a rendered text slice on screen in reading order. */
internal data class BlockSlotKey(
    val spineIndex: Int,
    val blockIndex: Int,
    val startOffset: Int
) : Comparable<BlockSlotKey> {
    override fun compareTo(other: BlockSlotKey): Int =
        compareValuesBy(this, other, { it.spineIndex }, { it.blockIndex }, { it.startOffset })
}

/** A single character position inside a rendered text slice. */
internal data class TextPoint(
    val key: BlockSlotKey,
    val localOffset: Int
) : Comparable<TextPoint> {
    override fun compareTo(other: TextPoint): Int {
        val c = key.compareTo(other.key)
        return if (c != 0) c else localOffset.compareTo(other.localOffset)
    }
}

/** Layout metadata registered by each visible [EpubPageItem.TextBlock] for spread-wide selection. */
internal data class RenderedTextBlock(
    val key: BlockSlotKey,
    val text: String,
    val layoutResult: TextLayoutResult,
    val originInContainer: Offset,
    val boundsInContainer: Rect
)

internal data class SpreadHit(
    val block: RenderedTextBlock,
    val charOffset: Int,
    val wordRange: IntRange
)

/** Pure text-selection, spread hit-testing, and multi-block highlight helpers (unit tested). */
internal object EpubHighlightLogic {

    private fun isWordChar(c: Char): Boolean =
        c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-'

    /**
     * Returns the inclusive character range `[start..end]` of the word at [offset] in [text],
     * snapping to an adjacent word if [offset] landed on a space or punctuation.
     */
    fun wordRangeAt(text: String, offset: Int): IntRange? {
        if (text.isEmpty()) return null
        val clamped = offset.coerceIn(0, text.lastIndex)
        var pivot = clamped
        if (!isWordChar(text[pivot])) {
            val candidates = listOf(pivot - 1, pivot + 1, pivot - 2, pivot + 2)
            val found = candidates.firstOrNull { it in text.indices && isWordChar(text[it]) }
            if (found != null) {
                pivot = found
            } else {
                if (text[pivot].isWhitespace()) return null
                return pivot..pivot
            }
        }
        var start = pivot
        while (start > 0 && isWordChar(text[start - 1])) start--
        var end = pivot
        while (end < text.lastIndex && isWordChar(text[end + 1])) end++
        while (start < end && !text[start].isLetterOrDigit()) start++
        while (end > start && !text[end].isLetterOrDigit()) end--
        return start..end
    }

    private fun isClosingOrTerminalPunct(c: Char): Boolean =
        c == '.' || c == '!' || c == '?' || c == '…' ||
            c == '"' || c == '”' || c == '’' || c == '\'' ||
            c == ')' || c == ']' || c == '}' || c == '»'

    private fun isMidPunct(c: Char): Boolean =
        c == ',' || c == ';' || c == ':' || c == '—' || c == '–'

    private fun isOpeningPunct(c: Char): Boolean =
        c == '"' || c == '“' || c == '‘' || c == '\'' ||
            c == '(' || c == '[' || c == '{' || c == '«' ||
            c == '¡' || c == '¿'

    /**
     * Word range for interactive drag selection: extends through attached terminal/closing
     * punctuation (`.`, `!`, `?`, `…`, `”`, `)`, combinations like `!.` or `!”`), and includes
     * mid-sentence or opening punctuation when the finger lands directly on it.
     */
    fun selectionWordRangeAt(text: String, offset: Int): IntRange? {
        if (text.isEmpty()) return null
        val clamped = offset.coerceIn(0, text.lastIndex)
        val base = wordRangeAt(text, clamped) ?: return null
        var start = base.first
        var end = base.last

        if (clamped < start && isOpeningPunct(text[clamped])) {
            var s = start
            while (s > 0 && isOpeningPunct(text[s - 1])) s--
            start = s
        }

        var e = end
        while (e < text.lastIndex) {
            val next = text[e + 1]
            if (isClosingOrTerminalPunct(next) || (clamped >= e + 1 && isMidPunct(next))) {
                e++
            } else {
                break
            }
        }
        end = e
        return start..end
    }

    /**
     * Expands an inclusive character range `[start..end]` to the enclosing sentence inside [text].
     */
    fun sentenceRangeAt(text: String, start: Int, end: Int): IntRange {
        if (text.isEmpty()) return 0..0
        var s = start.coerceIn(0, text.lastIndex)
        var e = end.coerceIn(s, text.lastIndex)

        fun isSentenceEnd(c: Char): Boolean = c == '.' || c == '!' || c == '?' || c == '…' || c == '\n'
        fun isClosingQuote(c: Char): Boolean = c == '"' || c == '”' || c == '’' || c == '\'' || c == ')' || c == ']'

        while (s > 0 && !isSentenceEnd(text[s - 1])) s--
        while (s < e && (text[s].isWhitespace() || isClosingQuote(text[s]))) s++

        while (e < text.lastIndex && !isSentenceEnd(text[e])) e++
        while (e < text.lastIndex && isClosingQuote(text[e + 1])) e++
        while (e > s && text[e].isWhitespace()) e--
        return s..e
    }

    /**
     * Maps a local position inside a [TextLayoutResult] to an exact character index on that visual
     * line, strictly clamping to `[lineStart, lineEndVisible - 1]` so moving near a line's right
     * edge never spills onto the next line or jumps to the end of the paragraph.
     */
    fun charOffsetAt(layoutResult: TextLayoutResult, localPos: Offset): Int {
        val len = layoutResult.layoutInput.text.length
        if (len <= 0) return 0
        val lineCount = layoutResult.lineCount
        if (lineCount <= 0) return 0

        val clampedY = localPos.y.coerceIn(0f, (layoutResult.size.height - 1f).coerceAtLeast(0f))
        val line = layoutResult.getLineForVerticalPosition(clampedY).coerceIn(0, lineCount - 1)
        val lineStart = layoutResult.getLineStart(line).coerceIn(0, len - 1)
        val lineEndVisible = layoutResult.getLineEnd(line, visibleEnd = true).coerceIn(lineStart, len)
        if (lineEndVisible <= lineStart) return lineStart

        val lineLeft = layoutResult.getLineLeft(line)
        val lineRight = layoutResult.getLineRight(line)
        if (localPos.x <= lineLeft) return lineStart
        if (localPos.x >= lineRight) return (lineEndVisible - 1).coerceAtLeast(lineStart)

        val lineMidY = (layoutResult.getLineTop(line) + layoutResult.getLineBottom(line)) * 0.5f
        val raw = layoutResult.getOffsetForPosition(Offset(localPos.x, lineMidY))
        // getOffsetForPosition returns cursor offset (left half -> i, right half -> i+1);
        // verify which character box actually contains localPos.x so word edges feel razor-accurate.
        val candidate = raw.coerceIn(lineStart, lineEndVisible - 1)
        if (candidate > lineStart) {
            val box = layoutResult.getBoundingBox(candidate)
            if (localPos.x < box.left) {
                return candidate - 1
            }
        }
        return candidate
    }

    /**
     * Hit-tests any finger coordinate in container space against all visible rendered text blocks
     * (across paragraphs AND across left/right pages of a 2-column spread).
     */
    fun hitTestSpread(
        posInContainer: Offset,
        blocks: Collection<RenderedTextBlock>,
        allowedSpineIndex: Int? = null
    ): SpreadHit? {
        val candidates = blocks.filter {
            it.text.isNotEmpty() && (allowedSpineIndex == null || it.key.spineIndex == allowedSpineIndex)
        }
        if (candidates.isEmpty()) return null

        // 1. Direct hit inside a block's bounding box.
        val direct = candidates.firstOrNull { b ->
            posInContainer.x >= b.boundsInContainer.left - 8f &&
                posInContainer.x <= b.boundsInContainer.right + 8f &&
                posInContainer.y >= b.boundsInContainer.top &&
                posInContainer.y <= b.boundsInContainer.bottom
        }

        // 2. Otherwise pick the closest block, prioritizing horizontal column match first
        //    (important on 2-column Fold spreads so dragging below left column stays in left column
        //    until finger crosses into the right column!).
        val chosen = direct ?: run {
            val sameColumn = candidates.filter { b ->
                posInContainer.x >= b.boundsInContainer.left - 28f &&
                    posInContainer.x <= b.boundsInContainer.right + 28f
            }
            val pool = if (sameColumn.isNotEmpty()) sameColumn else candidates
            pool.minByOrNull { b ->
                val dx = when {
                    posInContainer.x < b.boundsInContainer.left -> b.boundsInContainer.left - posInContainer.x
                    posInContainer.x > b.boundsInContainer.right -> posInContainer.x - b.boundsInContainer.right
                    else -> 0f
                }
                val dy = when {
                    posInContainer.y < b.boundsInContainer.top -> b.boundsInContainer.top - posInContainer.y
                    posInContainer.y > b.boundsInContainer.bottom -> posInContainer.y - b.boundsInContainer.bottom
                    else -> 0f
                }
                // Weight horizontal column distance higher so vertical drag stays in-column.
                dx * dx * 4f + dy * dy
            } ?: return null
        }

        val local = posInContainer - chosen.originInContainer
        val charOff = when {
            posInContainer.y < chosen.boundsInContainer.top -> 0
            posInContainer.y > chosen.boundsInContainer.bottom -> chosen.text.lastIndex
            else -> charOffsetAt(chosen.layoutResult, local)
        }
        val word = selectionWordRangeAt(chosen.text, charOff) ?: (charOff..charOff)
        return SpreadHit(chosen, charOff, word)
    }

    /**
     * Returns the inclusive local character range `[start..end]` of [highlight] inside a text slice
     * at `(spineIndex, blockIndex, blockStartOffset, sliceLength)`, or null if it doesn't intersect.
     */
    fun localRangeOfHighlight(
        highlight: EpubHighlight,
        spineIndex: Int,
        blockIndex: Int,
        blockStartOffset: Int,
        sliceLength: Int
    ): IntRange? {
        if (sliceLength <= 0 || highlight.spineIndex != spineIndex) return null
        val startBlock = highlight.blockIndex
        val endBlock = highlight.effectiveEndBlockIndex
        if (blockIndex < startBlock || blockIndex > endBlock) return null

        val blockStart = if (blockIndex == startBlock) highlight.startOffset else 0
        val blockEnd = if (blockIndex == endBlock) highlight.endOffset else blockStartOffset + sliceLength
        val localStart = (blockStart - blockStartOffset).coerceIn(0, sliceLength)
        val localEndExclusive = (blockEnd - blockStartOffset).coerceIn(0, sliceLength)
        return if (localEndExclusive > localStart) localStart until localEndExclusive else null
    }

    /**
     * Finds the highlight containing [localOffset] within a text slice at
     * `(spineIndex, blockIndex, blockStartOffset)`. Prefers highlights with notes on overlap.
     */
    fun highlightAtOffset(
        spineIndex: Int,
        blockIndex: Int,
        blockStartOffset: Int,
        sliceLength: Int,
        localOffset: Int,
        chapterHighlights: List<EpubHighlight>
    ): EpubHighlight? {
        if (chapterHighlights.isEmpty() || sliceLength <= 0) return null
        val hits = chapterHighlights.mapNotNull { h ->
            val range = localRangeOfHighlight(h, spineIndex, blockIndex, blockStartOffset, sliceLength)
            if (range != null && localOffset in range) h to range else null
        }
        if (hits.isEmpty()) return null
        return hits.sortedWith(
            compareByDescending<Pair<EpubHighlight, IntRange>> { it.first.hasNote }
                .thenBy { it.second.last - it.second.first }
                .thenByDescending { it.first.updatedAt }
        ).first().first
    }

    /**
     * Overlays saved highlight fills (and a subtle underline on highlights that have a note) plus
     * an optional active selection tint onto [base] without mutating cached pagination data.
     */
    fun applyHighlightSpans(
        base: AnnotatedString,
        spineIndex: Int,
        blockIndex: Int,
        blockStartOffset: Int,
        chapterHighlights: List<EpubHighlight>,
        activeLocalRange: IntRange?,
        activeColor: Color,
        isDark: Boolean
    ): AnnotatedString {
        if (chapterHighlights.isEmpty() && activeLocalRange == null) return base
        val len = base.length
        if (len == 0) return base

        val matching = chapterHighlights.mapNotNull { h ->
            val r = localRangeOfHighlight(h, spineIndex, blockIndex, blockStartOffset, len)
            if (r != null) h to r else null
        }
        if (matching.isEmpty() && activeLocalRange == null) return base

        return buildAnnotatedString {
            append(base)
            for ((h, r) in matching) {
                addStyle(
                    style = SpanStyle(
                        background = h.color.fillFor(isDark),
                        textDecoration = if (h.hasNote) TextDecoration.Underline else null
                    ),
                    start = r.first,
                    end = r.last + 1
                )
            }
            if (activeLocalRange != null) {
                val selStart = activeLocalRange.first.coerceIn(0, len)
                val selEnd = (activeLocalRange.last + 1).coerceIn(0, len)
                if (selEnd > selStart) {
                    addStyle(
                        style = SpanStyle(background = activeColor),
                        start = selStart,
                        end = selEnd
                    )
                }
            }
        }
    }

    /**
     * Returns the inclusive local range covered by a spread-wide selection `[selStart..selEnd]`
     * inside a block slice [key] of length [sliceLength], or null if not covered.
     */
    fun localRangeForSelection(
        selStart: TextPoint,
        selEnd: TextPoint,
        key: BlockSlotKey,
        sliceLength: Int
    ): IntRange? {
        if (sliceLength <= 0) return null
        if (key < selStart.key || key > selEnd.key) return null
        val s = if (key == selStart.key) selStart.localOffset.coerceIn(0, sliceLength - 1) else 0
        val e = if (key == selEnd.key) selEnd.localOffset.coerceIn(s, sliceLength - 1) else sliceLength - 1
        return s..e
    }
}
