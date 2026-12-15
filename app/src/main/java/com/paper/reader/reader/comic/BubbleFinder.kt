package com.paper.reader.reader.comic

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the speech bubble, thought cloud or text box under a tap on a comic page, starting from
 * its lettering. Only text inside a closed shape counts: narration over the art, titles, signs and
 * sound effects find nothing, so taps there keep their usual meaning.
 *
 * 1. The bubble's own tone is read around the tap (white, grey, or dark with light lettering:
 *    the dark case is searched on the page's negative).
 * 2. Blobs the size of letters, contrasting with that tone and ringed by it, are the lettering;
 *    the ones nearest the tap grow into one block of text with their neighbours.
 * 3. The area of that tone around the text must close within reach of it. Where the bubble
 *    breaks out of its panel into the gutter (or its outline has a small gap), the area is cut at
 *    the narrow join.
 * 4. The closed area must look like a bubble: compact, and with the text filling a fair share of
 *    it. A white panel with a word in a corner, or a gap in the art, doesn't.
 */
object BubbleFinder {
    /** Letter heights, as a share of the page height. */
    private const val MIN_LETTER = 0.004f
    private const val MAX_LETTER = 0.045f
    /** A word blob may be at most this many letter heights wide. */
    private const val MAX_WORD_WIDTH = 9f
    /** Around a letter: at least this share bubble tone or lettering (art has other tones)... */
    private const val MIN_RING_CLEAN = 0.75f
    /** ...and at least this share bubble tone. */
    private const val MIN_RING_LIGHT = 0.65f
    /** A ring of nothing but paper and ink (a letter between its neighbours) may hold less paper. */
    private const val TIGHT_RING_CLEAN = 0.97f
    private const val TIGHT_RING_LIGHT = 0.5f
    /** How far from the tap (share of the page's long side) lettering may start. */
    private const val TAP_REACH = 0.035f
    /** Neighbouring letters: gaps up to this many letter heights across, and between lines. */
    private const val GAP_ACROSS = 1.6f
    private const val GAP_LINES = 1.4f
    /** The bubble must close within this many letter heights of its text... */
    private const val OUTLINE_REACH = 9f
    /** ...or this share of the page's short side, whichever is more (an ellipsis in a big bubble). */
    private const val REACH_MIN = 0.12f
    /** An area still open there is searched again this many times further out. */
    private const val WIDER_REACH = 3
    /** Paper a bubble leaves around big lettering, in letter heights, for it to count as a shout. */
    private const val SHOUT_ROOM = 0.6f
    /** How thick a bubble's outline may be, in letter heights (it is kept with the bubble). */
    private const val OUTLINE_WIDTH = 0.35f
    /** Narrow joins (gutters, gaps in an outline) up to about twice this, in letter heights, are cut. */
    private const val NECK = 1.6f
    /** Paper narrower than about twice this (in letter heights) along the bubble is trimmed off. */
    private const val STRIP_WIDTH = 0.75f
    /** Bubbles bigger than this share of the page aren't one bubble. */
    private const val MAX_AREA = 0.25f
    /** The bubble tone: from this far below the measured tone to this far above it. */
    private const val TONE_BELOW = 38
    private const val TONE_ABOVE = 60
    /** On the negative (a dark bubble), paper is at most this far above the measured tone. */
    private const val DARK_TONE_ABOVE = 12
    /** Dark lettering needs a bubble at least this light. */
    private const val MIN_BUBBLE_TONE = 120
    /** A bubble fills at least this share of the rows and columns it spans (art leaves holes). */
    private const val MIN_SOLIDITY = 0.82f
    /** A shape filling this share of its box (a rectangle) with text covering less than this share of it is a panel. */
    private const val PANEL_FILL = 0.96f
    private const val PANEL_TEXT_SHARE = 0.1f
    /** ...and is at least this many letter heights across both ways (a tall box round "NO!!!" is narrower). */
    private const val PANEL_SIDE = 20
    /** ...or this share of the page's short side (huge lettering, a sound effect, in a panel). */
    private const val PANEL_PAGE = 0.25f
    /** The text covers at least this share of its bubble, unless the bubble is small. */
    private const val MIN_TEXT_SHARE = 0.04f
    /** A bubble's fill is flat: its tone varies by at most this (standard deviation). */
    private const val MAX_FILL_SPREAD = 16f
    /** ...and smooth: neighbouring pixels differ by at most this on average (screentone and texture do more). */
    private const val MAX_GRAIN = 2.5f
    /** A box filled with a fine texture may be this rough, when it is outlined and full of lettering. */
    private const val MAX_TEXTURED_GRAIN = 4f
    private const val TEXTURED_LETTERS = 10
    private const val TEXTURED_INKED = 0.85f
    /** ...or holding this much text, whatever its outline. */
    private const val LONG_TEXT = 30
    /** Paper this smooth may be a glow or gradient: it may spread this many times further. */
    private const val SMOOTH_GRAIN = 1.6f
    private const val GRADIENT_SPREAD = 1.5f
    /** A bubble up to this many letter heights across may hold any amount of text ("…"). */
    private const val SMALL_BUBBLE = 9f
    /** The text's middle is within this share of the bubble's size (plus half a letter) of its middle. */
    private const val CENTERED = 0.22f
    /** Of a ring just outside the text, at least this share is bubble (art runs into its edges). */
    private const val MIN_TEXT_SURROUND = 0.8f
    /** ...or, for text spanning bubbles drawn joined, this share of a ring round each letter. */
    private const val MIN_LETTER_SURROUND = 0.95f
    /** Lettering: most letters are within this size range of the typical one... */
    private const val SIZE_LOW = 0.6f
    private const val SIZE_HIGH = 1.7f
    private const val MIN_EVEN_SIZED = 0.75f
    /** ...and most sit in a line (or column) with another letter. */
    private const val MIN_IN_LINES = 0.7f
    /** Light lettering on a dark bubble: the bubble is near black (on the negative, this light)... */
    private const val MIN_DARK_BUBBLE = 200
    /** ...and very flat. */
    private const val MAX_DARK_SPREAD = 7f
    /** Round a dark bubble (on the negative), art at least this much darker than its fill counts as its edge. */
    private const val DARK_EDGE_STEP = 70
    /** A dark bubble with this many letters in two lines or more needs light round only this share of its edge. */
    private const val DARK_LINES_LETTERS = 10
    private const val DARK_LINES_INKED = 0.35f
    /** ...and is filled this flat (a dark landscape or a shadow with light specks is rougher). */
    private const val DARK_LINES_SPREAD = 3f
    /** The typical letter (or word) blob covers at most this share of its box with ink. */
    private const val MAX_LETTER_FILL = 0.74f
    /** ...and at least this much: hair strands, folds and other line art are thinner strokes. */
    private const val MIN_LETTER_FILL = 0.38f
    /** Bold lettering: with at least this many letters, they may fill this much of their boxes. */
    private const val BOLD_LETTERS = 6
    private const val MAX_BOLD_FILL = 0.82f
    /** No lettering fills more of its box than this; between the limits above and this, it is bold. */
    private const val MAX_SOLID_FILL = 0.86f
    /** A letter or word in a short text fills at most this unless it is bold. */
    private const val WORD_BLOB_FILL = 0.66f
    /** Bold text needs a clean bubble: this much outline, and paper this flat. */
    private const val BOLD_INKED = 0.85f
    private const val BOLD_SPREAD = 6f
    /** Text this long (in two lines or more) in a clean bubble may share it with drawings. */
    private const val DRAWING_TEXT = 6
    /** A drawing on a bubble's edge stays within this share of the bubble's size of it... */
    private const val DRAWING_REACH = 0.35f
    /** ...and covers at least this share of the bubble's box (smaller bits are its outline). */
    private const val DRAWING_MIN = 0.02f
    /** ...and at most this share (a figure beside the bubble is bigger). */
    private const val DRAWING_MAX = 0.3f
    /** Drawings inside a bubble need paper at least this flat. */
    private const val DRAWING_SPREAD = 10f
    /** ...and, with what it encloses, fills at least this share of its own box. */
    private const val DRAWING_SOLID = 0.35f
    /** A soft bubble: outline at most this, paper at least this flat and smooth. */
    private const val SOFT_INKED = 0.3f
    private const val SOFT_SPREAD = 2.5f
    private const val SOFT_GRAIN = 1.2f
    /** A blob this many times wider than tall is a word. */
    private const val WORD_BLOB_WIDTH = 1.8f
    /** An outline is this dark; a bubble with little text (up to [OUTLINED_LETTERS]) has one along... */
    private const val OUTLINE_INK = 100
    private const val FEW_LETTERS = 3
    /** A bubble with this few letters or fewer must have the outline below (cloth, skin and walls with a few marks don't). */
    private const val OUTLINED_LETTERS = 8
    /** ...at least this share of its edge (a gutter cut or panel border may take some). */
    private const val MIN_INKED = 0.6f
    /** A bubble of [OUTLINED_LETTERS] marks or fewer has paper at least this light, and graded at most [BOLD_SPREAD] (skin, hair and walls are greyer). */
    private const val FEW_MARKS_WHITE = 245
    /** ...unless it is tinted: paper at least this light, flatter than this, and outlined along this share of its edge. */
    private const val TINTED_PAPER = 150
    private const val TINTED_SPREAD = 1.5f
    private const val TINTED_INKED = 0.9f
    /** A bubble of this many marks or fewer holds little ink besides them ([ART_INSIDE]). */
    private const val FEW_MARKS = 4
    /** Paper outlined along less than this share of its edge, and graded more than [OPEN_SPREAD], isn't a bubble drawn round its text. */
    private const val OPEN_INKED = 0.7f
    private const val OPEN_SPREAD = 3.2f
    /** A bubble of a few marks has at most this share of its inside inked by something bigger than a letter. */
    private const val ART_INSIDE = 0.1f
    /** A letter's ink fills at least this percentage of its box (a bubble's border arcs fill less). */
    private const val LETTER_INK = 28
    /** A bubble holding only "…" needs this much outline, and may be up to [SMALL_BUBBLE] typical letters (this share of the page height) across. */
    private const val MIN_INKED_ELLIPSIS = 0.4f
    private const val TYPICAL_LETTER = 0.011f
    /** A word of three marks or fewer is at least this many typical letters tall (eyes, a mouth or a fold are less). */
    private const val LONE_MARK = 0.75f
    /** A punctuation dot is at most this share of the lettering's height across. */
    private const val DOT_SHARE = 0.55f
    /** The dots of an ellipsis are at most this share of the page height. */
    private const val DOT_MAX = 0.0065f

    /** Outlined lettering: share of the ring round a letter's ink, [HALO_WIDTH]× its height wide, that is paper. */
    private const val MIN_HALO_LIGHT = 0.8f
    private const val HALO_WIDTH = 0.12f
    /** Beyond its halo, outlined lettering is drawn over art: this share of the band at [HALO_OUTER]× the letter height isn't paper. */
    private const val HALO_OUTER = 0.6f
    private const val MIN_ART_AROUND = 0.3f
    /** Fewer letters than this must read as a word. */
    private const val HALO_LETTERS = 4
    /** Outlined marks fewer than this are a sound effect's tail or the art's, not narration. */
    private const val HALO_MIN_LETTERS = 3
    /** The halo is white: the brightest pixels near the tap reach at least this. */
    private const val MIN_HALO_TONE = 225
    private const val HALO_TONE_BELOW = 30
    /** Outlined lettering runs to at least this many letter heights across, all lines together. */
    private const val HALO_MIN_WIDTH = 5
    /** At least this share of its letters are within 3/4..4/3 of their median height. */
    private const val HALO_EVEN = 0.75f
    /** Many marks of one width (this many or more) are a pattern, not lettering. */
    private const val HALO_MANY = 8
    private const val HALO_MIXED = 0.25f
    /** This share of marks lined up in a grid is windows or dots. */
    private const val HALO_GRID = 0.6f
    /** Marks narrower than this (width over height, the median) are strokes: lashes, hatching. */
    private const val HALO_NARROW = 0.45f
    /** Share of the band just past the halo (2–3× its width out) that is art. */
    private const val HALO_EDGE = 0.66f
    /** ...or this share, for text of two lines or more. */
    private const val HALO_EDGE_LINES = 0.6f
    /** Art round a halo: this much darker than the halo's own white, or darker than paper. */
    private const val HALO_ART_BELOW = 10
    /** Outlined letters sit close, their halos running together: gaps up to this many letter heights across, and between lines. */
    private const val HALO_GAP_ACROSS = 1f
    private const val HALO_GAP_LINES = 0.7f
    /** An outlined letter fills at least 1/this of its box (hatching's cells and strokes less). */
    private const val HALO_SOLID = 4
    /** A letter at a line's end that ran into the art is still ringed this much by its halo. */
    private const val HALO_RESCUE = 0.6f
    /** Text with a wider margin of paper round it is taken when it runs to this many letters and lines, in a halo this white. */
    private const val HALO_LONG = 18
    private const val HALO_LONG_WHITE = 244
    /** More marks than this with paper round them are a pattern (dots, a print). */
    private const val HALO_LONG_MAX = 40
    private const val HALO_LONG_ROWS = 3
    /** ...or runs to this many lines (of at least [OUTLINED_LETTERS] marks). */
    private const val HALO_LINES = 4
    /** More lines than this are a pattern (windows, a grille). */
    private const val HALO_MAX_ROWS = 10
    /** A block of lettering's box is at most this many times the area of its letters' boxes. */
    private const val HALO_SPARSE = 4f

    /** A screentone-filled dark bubble: the area round the tap is mostly this dark (on the negative, at least this light)... */
    private const val SCREEN_DARK = 105
    /** ...or at least this share of it is (big white lettering takes the rest). */
    private const val SCREEN_DARK_SHARE = 0.35f
    /** ...and its lettering is cut off from the fill at the emptiest level this far below the white. */
    private const val SCREEN_GAP_MIN = 35
    private const val SCREEN_GAP_MAX = 70
    /** Nearly all its edge has light just outside it ([inkedEdge] on the negative). */
    private const val SCREEN_INKED = 0.85f
    /** Its letters' white cores fill at least this share of their boxes. */
    private const val SCREEN_MIN_FILL = 0.3f
    /** Its white line is at most this many letter heights wide, and rings this share of its edge. */
    private const val SCREEN_RING_WIDTH = 0.4f
    private const val SCREEN_RING = 0.8f
    /** It holds at least this many letters. */
    private const val SCREEN_LETTERS = 3

    /** Tenths of a block's letter widths OCR must have read for it to count as read. */
    private const val OCR_SHARE = 6
    /** A mark OCR read is at least this percentage of its line's thickness. */
    private const val OCR_MARK_SIZE = 45

    /** For tuning: describes each closed area that was considered (and whether it was kept). */
    @Volatile internal var debug: ((String) -> Unit)? = null
    /** For tuning: each stage's area (label, left, top, width, mask). */
    @Volatile internal var debugMask: ((String, Int, Int, Int, BooleanArray) -> Unit)? = null

    private class Blob(var minX: Int, var minY: Int, var maxX: Int, var maxY: Int, var count: Int) {
        /** Its pixels (page indices), kept only when asked for. */
        var pixels: IntArray? = null
        /** Its darkest level: ink is near black, shading (speed lines faded into a bubble) stays grey. */
        var darkest = 255
        val w get() = maxX - minX + 1
        val h get() = maxY - minY + 1

        fun gapTo(o: Blob): Pair<Int, Int> {
            val dx = max(0, max(o.minX - maxX, minX - o.maxX) - 1)
            val dy = max(0, max(o.minY - maxY, minY - o.maxY) - 1)
            return dx to dy
        }

        fun distanceTo(x: Int, y: Int): Int {
            val dx = max(0, max(minX - x, x - maxX))
            val dy = max(0, max(minY - y, y - maxY))
            return max(dx, dy)
        }
    }

    /** The bubble's tone range: pixels in [lo]..[hi] are bubble, darker than [lo] are lettering. */
    private class Tone(val lo: Int, val hi: Int) {
        fun isPaper(v: Int) = v in lo..hi
        fun isInk(v: Int) = v < lo
    }

    /**
     * A bubble found on the page, in sample pixels. [mask] (row-major, [rect] sized) marks the
     * bubble itself: its paper, lettering and outline, without the art around it.
     */
    class Shape(val rect: PixelRect, val mask: BooleanArray?) {
        override fun toString() = "Shape(${rect.left},${rect.top},${rect.right},${rect.bottom})"
        /** Share of the bubble's edge drawn as a dark outline (for judging bubbles with little text). */
        internal var inked = 1f
        /**
         * On the negative (a dark bubble): share of its edge with art a clear step lighter than it
         * round it. Trusted only for lines of text, as dark art (a tree, hair) is ringed the same way.
         */
        internal var inkedLoose = 1f
        /** Tone of the bubble's paper: mean and standard deviation. */
        internal var paperMean = 255f
        internal var paperSpread = 0f
        /** Lines of text (of at least three letters) in it: a sound effect has at most one. */
        internal var rows = 0
        /** Pixel-to-pixel roughness of its paper. */
        internal var grain = 0f
        /**
         * A soft bubble: no ink outline (it fades out, or speed lines start where it ends) round
         * perfectly flat, smooth paper. Faces and figures have ink lines round them.
         */
        internal val soft get() = inked <= SOFT_INKED && paperSpread <= SOFT_SPREAD && grain <= SOFT_GRAIN
        /** The flooded paper, page sized (only while it is being judged). */
        internal var paper: BooleanArray? = null
    }

    /**
     * [luma] is row-major grayscale (0..255) of a [width]×[height] sample of the page; the seed is
     * in the same pixels. Returns the bubble in sample pixels, or null when the tap isn't on one.
     */
    fun find(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int): PixelRect? =
        findShape(luma, width, height, seedX, seedY)?.rect

    /**
     * Like [find], with the bubble's outline shape. A sound effect drawn over the art
     * ([SoundEffectFinder]) gives null, unless a real bubble encloses it (a shout).
     */
    /**
     * Text an OCR engine read on the page, in sample pixels: one box per line (or column). It
     * includes text that isn't in a bubble (sound effects, signs, narration).
     *
     * Marks OCR read are taken as lettering without the checks that tell lettering from art
     * (word shape, stroke fill, how many marks, the paper's tone); the bubble round them must still
     * close and look like one. [complete]: the engine reads every kind of lettering on the page,
     * so a bubble with nothing OCR read in it is art (an engine that misses "…", a lone "!" or
     * vertical CJK must leave this off).
     */
    class TextHints(val lines: List<PixelRect>, val complete: Boolean = false)

    /** Like [findShape], helped by the page's OCR [hints] (null: no OCR ran). */
    fun findShape(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, hints: TextHints?): Shape? {
        if (hints == null) return findShape(luma, width, height, seedX, seedY)
        currentHints.set(hints)
        try {
            val found = findShape(luma, width, height, seedX, seedY) ?: return null
            if (hints.complete && hints.lines.none { overlaps(it, found.rect) }) {
                debug?.invoke("OCR read nothing in ${found.rect}")
                return null
            }
            return found
        } finally {
            currentHints.set(null)
        }
    }

    /** The short side of the page being searched. */
    private val pageShortSide = ThreadLocal<Int>()

    /** The OCR hints of the search under way, if any. */
    private val currentHints = ThreadLocal<TextHints?>()

    private fun overlaps(a: PixelRect, b: PixelRect) =
        min(a.right, b.right) > max(a.left, b.left) && min(a.bottom, b.bottom) > max(a.top, b.top)

    /**
     * The marks among [blobs] that OCR read: their middles inside a line it reported (a little
     * grown, as engines' boxes are tight). Empty when no OCR ran.
     */
    private fun readByOcr(blobs: List<Blob>): List<Blob> {
        val hints = currentHints.get() ?: return emptyList()
        if (blobs.isEmpty() || hints.lines.isEmpty()) return emptyList()
        return blobs.filter { b ->
            val cx = (b.minX + b.maxX) / 2
            val cy = (b.minY + b.maxY) / 2
            val g = max(2, b.h / 3)
            // As big as the line's letters: the holes in a sound effect's huge hollow letters lie
            // inside the line OCR read, but are much smaller than it.
            hints.lines.any {
                cx >= it.left - g && cx < it.right + g && cy >= it.top - g && cy < it.bottom + g &&
                    max(b.w, b.h) * 100 >= min(it.right - it.left, it.bottom - it.top) * OCR_MARK_SIZE
            }
        }
    }

    /** [letters] read by OCR, when it read most of them (by width: bold words are wide blobs). */
    private fun ocrLettering(letters: List<Blob>): List<Blob>? {
        val read = readByOcr(letters)
        if (read.isEmpty() || read.sumOf { it.w } * 10 < letters.sumOf { it.w } * OCR_SHARE) return null
        debug?.invoke("  OCR read ${read.size} of ${letters.size} marks")
        return read
    }

    fun findShape(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int): Shape? {
        if (width < 16 || height < 16 || luma.size < width * height) return null
        if (seedX !in 0 until width || seedY !in 0 until height) return null
        pageShortSide.set(min(width, height))
        debug?.invoke("tap $seedX,$seedY")
        findOn(luma, width, height, seedX, seedY, negative = false)?.let { return it }
        // Light lettering on a dark bubble (a black burst, a night-time caption): the same search on
        // the page's negative.
        val negative = IntArray(width * height) { 255 - luma[it] }
        findOn(negative, width, height, seedX, seedY, negative = true)?.let { return it }
        // A bubble filled with dark screentone, its white letters often in a black halo, its edge
        // a white line ("EXTERMINATE."): on the negative, a grainy pale bubble with dark letters.
        findScreened(negative, width, height, seedX, seedY)?.let { return it }
        // Outlined lettering drawn straight on shaded or dark art (thoughts, narration): no bubble
        // paper to flood, only the white halo round each letter. White letters in a black halo are
        // the same on the negative.
        return findHaloed(luma, width, height, seedX, seedY) ?: findHaloed(negative, width, height, seedX, seedY)
    }

    /**
     * A bubble filled with dark screentone or grey, with white lettering, searched on the
     * [negative]: only the white of the lettering (and of the line round the bubble) counts as
     * ink there, so the screentone's paler dots stay paper and the fill may be grainy.
     */
    private fun findScreened(negative: IntArray, width: Int, height: Int, seedX: Int, seedY: Int): Shape? {
        val reach = max(4, (max(width, height) * TAP_REACH).toInt())
        val tone = screenTone(negative, width, height, seedX, seedY, reach) ?: return null
        val text = findText(negative, width, height, seedX, seedY, tone, MAX_FILL_SPREAD, screened = true) ?: return null
        return unlessSoundEffect(negative, width, height, seedX, seedY, tone, text)
    }

    /**
     * On the [negative], the tone of a dark bubble round the tap: everything but its white
     * lettering, which is cut off at the emptiest level between the screentone's paler dots and
     * the white. Null when the tap isn't on dark art with white marks.
     */
    private fun screenTone(negative: IntArray, width: Int, height: Int, sx: Int, sy: Int, r: Int): Tone? {
        val hist = IntArray(256)
        var n = 0
        for (y in max(0, sy - r)..min(height - 1, sy + r)) {
            val row = y * width
            for (x in max(0, sx - r)..min(width - 1, sx + r)) {
                hist[negative[row + x]]++
                n++
            }
        }
        // The white (darkest on the negative) the brightest 2% reach, and a mostly dark area.
        var below = 0
        var white = 0
        while (white < 255 && (below + hist[white]) * 50 < n) below += hist[white++]
        if (white > 255 - MIN_HALO_TONE) {
            debug?.invoke("  screen: no white near the tap ($white)")
            return null
        }
        var half = 0
        var median = 0
        while (median < 255 && (half + hist[median]) * 2 < n) half += hist[median++]
        // Mostly dark round the tap: big white lettering may take up much of it, its black halos
        // and the tone the rest.
        var dark = 0
        for (v in SCREEN_DARK..255) dark += hist[v]
        if (median < SCREEN_DARK && dark < n * SCREEN_DARK_SHARE) {
            debug?.invoke("  screen: not dark round the tap (median $median, dark %.2f)".format(dark.toFloat() / n))
            return null
        }
        var best = -1
        var bestCount = Int.MAX_VALUE
        for (v in white + SCREEN_GAP_MIN..min(255, white + SCREEN_GAP_MAX)) {
            var s = 0
            for (d in -8..8) s += hist[(v + d).coerceIn(0, 255)]
            if (s < bestCount) {
                bestCount = s
                best = v
            }
        }
        return if (best < 0) null else Tone(best, 255)
    }

    /**
     * Outlined lettering at the tap: dark letters each in a white halo, over art that isn't paper.
     * The shape is the lettering with its halo.
     */
    private fun findHaloed(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int): Shape? {
        val minH = max(3, (height * MIN_LETTER).toInt())
        val maxH = max(minH + 2, (height * MAX_LETTER).toInt())
        val reach = max(4, (max(width, height) * TAP_REACH).toInt())
        // The halo's white, taken loosely, then tightly (when the art round the lettering is pale,
        // or grainy like a screentone-filled bubble).
        for (tight in listOf(false, true)) {
            val tone = haloTone(luma, width, height, seedX, seedY, reach, tight) ?: return null
            haloedText(luma, width, height, seedX, seedY, tone, minH, maxH, reach)?.let { return it }
        }
        return null
    }

    private fun haloedText(
        luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, tone: Tone, minH: Int, maxH: Int, reach: Int
    ): Shape? {
        val halo = { b: Blob -> haloed(luma, width, height, b, tone) }
        // Most taps are on art: look for an outlined letter under the finger before reading the area.
        val under = lettersAround(luma, width, height, seedX, seedY, reach + maxH, tone, minH, maxH, halo)
        if (under.none { it.distanceTo(seedX, seedY) <= max(reach, it.h * 2) }) return null
        val marks = lettersAround(luma, width, height, seedX, seedY, reach * 6, tone, 2, maxH, halo)
        // Hatching breaks into thin-walled cells and strokes that fill little of their boxes (each
        // ringed by paper like a letter); only solid marks are letters that grow the lettering.
        val letters = marks.filter { it.h >= minH && it.count * HALO_SOLID >= it.w * it.h }
        val letterSet = letters.toHashSet()
        // The letters among marks: solid, and at least half as tall as most (bits of the art
        // showing between lines, where the halos don't quite meet, are smaller).
        fun lettersOf(blobs: List<Blob>): List<Blob> {
            val tall = lettersAmong(blobs, minH).filter { it in letterSet }
            if (tall.size < 3) return tall
            val ref = tall.map { it.h }.sorted()[tall.size * 3 / 4]
            return tall.filter { it.h * 2 >= ref }
        }
        // A tap on the dots of "…" (or a comma) starts from the letters beside them.
        val nearTap = letters.filter { it.distanceTo(seedX, seedY) <= max(reach, it.h * 2) }
        val tallest = nearTap.maxOfOrNull { it.h } ?: return null
        val start = nearTap.filter { it.h * 2 >= tallest }.minByOrNull { it.distanceTo(seedX, seedY) } ?: return null
        val block = growBlock(start, letters, marks, minH, bangDots = true, across = HALO_GAP_ACROSS, lines = HALO_GAP_LINES)
        val big = lettersOf(block)
        if (big.size < 2) return null
        val blockH = big.map { it.h }.sorted()[big.size / 2]
        debug?.invoke("  outlined text ${block.minOf { it.minX }},${block.minOf { it.minY }},${block.maxOf { it.maxX }},${block.maxOf { it.maxY }} tone=${tone.lo}..${tone.hi} n=${big.size}")
        debug?.invoke("    marks " + block.take(40).joinToString(" ") { b ->
            "${b.minX},${b.minY}:${b.w}x${b.h}/%.2f${if (b in big) "" else "*"}".format(b.count.toFloat() / (b.w * b.h))
        })
        // Marks OCR read are lettering: the checks below that tell it from the art's marks are skipped.
        val ocrRead = ocrLettering(big)
        var text = ocrRead ?: letteringOf(big, start, blockH)
        var kept: List<Blob> = block
        if (text == null) {
            // Grown into the art around: grown again without crossing ink, the halo keeps to its text.
            val walled = growBlock(start, letters, marks, minH, bangDots = true, across = HALO_GAP_ACROSS, lines = HALO_GAP_LINES) { a, b ->
                clearBetween(luma, width, tone, a, b)
            }
            val walledBig = lettersOf(walled)
            if (walledBig.size >= 2 && walled.size < block.size) {
                val walledH = walledBig.map { it.h }.sorted()[walledBig.size / 2]
                text = letteringOf(walledBig, start, walledH)
                if (text != null) {
                    debug?.invoke("  outlined, walled in: ${walled.size} of ${block.size} marks")
                    kept = walled
                }
            }
        }
        if (text == null) {
            debug?.invoke("outlined: not lettering")
            return null
        }
        val keptBig = lettersOf(kept).ifEmpty { text }
        val letterH = keptBig.map { it.h }.sorted()[keptBig.size / 2]
        val textSet = text.toHashSet()
        // Punctuation is small and sits on its letters' line (a comma, a quote mark, the dots of
        // "…" one after another) or under a letter's bar (the dot of "!"). Marks further off, and
        // long strokes (a speed line's tip), are the art's: the halo pours into whatever pale
        // patch they touch.
        val candidates = kept.filter { m -> m !in textSet && m !in keptBig && m.h * 5 <= letterH * 3 && m.w * 5 <= letterH * 8 }
        fun beside(a: Blob, b: Blob) = a.gapTo(b).let { (dx, dy) -> dy == 0 && dx * 2 <= letterH }
        var step = candidates.filter { m -> text.any { t -> isDotUnder(m, t) || beside(t, m) } }
        val marksKept = (text + step).toMutableList()
        // The rest of "…" (or "!!", "”"): marks of about one size, on one level, one after another.
        repeat(2) {
            step = candidates.filter { m ->
                m !in marksKept && step.any { k ->
                    beside(k, m) && abs(m.maxY - k.maxY) <= max(1, letterH / 8) &&
                        max(m.w, m.h) * 5 >= max(k.w, k.h) * 3 && max(m.w, m.h) * 3 <= max(k.w, k.h) * 5
                }
            }
            marksKept += step
        }
        kept = marksKept
        // Letters at the line ends that ran into the art through a gap in their halo.
        val rescued = lettersAtLineEnds(luma, width, height, tone, text, letterH, minH, maxH)
        if (rescued.isNotEmpty()) {
            debug?.invoke("    letters at line ends " + rescued.joinToString(" ") { b -> "${b.minX},${b.minY}:${b.w}x${b.h}" })
            text = text + rescued
            textSet.addAll(rescued)
            kept = kept + rescued
        }
        debug?.invoke("    kept " + kept.filter { it !in textSet }.take(20).joinToString(" ") { b -> "${b.minX},${b.minY}:${b.w}x${b.h}" } + " letterH=$letterH")
        val read = ocrRead != null
        if (!read && text.size < HALO_MIN_LETTERS) {
            debug?.invoke("outlined: too few letters n=${text.size}")
            return null
        }
        if (!read && text.size < HALO_LETTERS && !looksLikeAWord(kept, text, letterH, MAX_SOLID_FILL)) {
            debug?.invoke("outlined: not a word n=${text.size}")
            return null
        }
        val fill = text.map { it.count.toFloat() / (it.w * it.h) }.sorted()[text.size / 2]
        if (!read && (fill > MAX_SOLID_FILL || fill < MIN_LETTER_FILL)) {
            debug?.invoke("outlined: not lettering fill=%.2f".format(fill))
            return null
        }
        if (!read && text.size <= FEW_LETTERS && letterH < height * TYPICAL_LETTER * LONE_MARK) return null
        // Lettering is packed: its box holds little but its letters and the gaps between them.
        val tb = box(kept)
        val letterArea = kept.sumOf { it.w.toLong() * it.h }
        if (!read && tb.width.toLong() * tb.height > letterArea * HALO_SPARSE) {
            debug?.invoke("outlined: too sparse for lettering ${tb} n=${text.size} h=$letterH")
            return null
        }
        val rows = textRows(text, letterH)
        // A short line trailing off in dots ("UH-OH…", "HMM…") is speech: sound effects and stray
        // patches of art don't trail off.
        val trailing = trailingDots(kept, text, letterH)
        if (!read) unboxedLetteringProblem(text, kept, letterH, fill)?.let { why ->
            debug?.invoke("outlined: $why")
            return null
        }
        // Narration of four lines or more is long text too, however few its (bold, joined) blobs.
        val longText = text.size <= HALO_LONG_MAX && rows >= HALO_LONG_ROWS &&
            (text.size >= HALO_LONG || (rows >= HALO_LINES && text.size >= OUTLINED_LETTERS))
        val shape = haloShape(luma, width, height, tone, kept, textSet, letterH, longText, rows) ?: run {
            debug?.invoke("outlined: no halo with art round it")
            return null
        }
        if (shape.rect.width.toLong() * shape.rect.height > width.toLong() * height * MAX_AREA) return null
        shape.rows = rows
        // Outlined letters on the art are how sound effects are drawn too; lines of text aren't one.
        if (shape.rows < 2 && !trailing && SoundEffectFinder.find(luma, width, height, seedX, seedY, tone.lo) != null) {
            debug?.invoke("outlined: a sound effect")
            return null
        }
        debug?.invoke("outlined lettering ${shape.rect} rows=${shape.rows}")
        return shape
    }

    /**
     * What keeps [text] (beside the other marks [kept], its letters filling [fill] of their boxes
     * at the median) from passing for lettering without a bubble round it, or null when nothing
     * does. Texture passes for lettering more easily there (windows, dotted cloth, hatching, a
     * music staff): it must be lines of even-height letters, of mixed widths, not lined up in a grid.
     */
    private fun unboxedLetteringProblem(text: List<Blob>, kept: List<Blob>, letterH: Int, fill: Float): String? {
        val heights = text.map { it.h }
        val widths = text.map { it.w }
        val rows = textRows(text, letterH)
        val wide = text.map { it.w.toFloat() / it.h }.sorted()[text.size / 2]
        val grid = gridShare(text, letterH)
        return when {
            rows < 1 -> "no line of letters"
            widths.sum() < letterH * HALO_MIN_WIDTH && !trailingDots(kept, text, letterH) -> "too little text"
            heights.count { it * 4 >= letterH * 3 && it * 3 <= letterH * 4 } < heights.size * HALO_EVEN ->
                "uneven heights"
            fill > MAX_LETTER_FILL -> "too solid %.2f".format(fill)
            text.size >= HALO_MANY && spread(widths) < HALO_MIXED -> "all one width %.2f".format(spread(widths))
            grid >= HALO_GRID -> "in a grid %.2f".format(grid)
            wide < HALO_NARROW -> "strokes, not letters %.2f".format(wide)
            rows > HALO_MAX_ROWS -> "too many lines: a pattern"
            else -> null
        }
    }

    /**
     * Whether [text]'s last line trails off in dots: two or more small round marks among [marks],
     * on its baseline just after its last letter, one after another.
     */
    private fun trailingDots(marks: List<Blob>, text: List<Blob>, letterH: Int): Boolean {
        val last = text.maxByOrNull { it.minY + it.maxY } ?: return false
        val line = text.filter { abs((it.minY + it.maxY) - (last.minY + last.maxY)) <= letterH }
        val end = line.maxOf { it.maxX }
        val base = line.maxOf { it.maxY }
        val textSet = text.toHashSet()
        val dots = marks.filter { m ->
            m !in textSet && max(m.w, m.h) * 10 <= letterH * 4 && m.count * 2 >= m.w * m.h &&
                abs(m.maxY - base) * 4 <= letterH && m.minX * 2 >= line.maxOf { (it.minX + it.maxX) } - 1
        }.sortedBy { it.minX }
        if (dots.size < 2 || dots[0].minX - end > letterH / 2) return false
        for (i in 1 until dots.size) if (dots[i].minX - dots[i - 1].maxX > letterH / 2) return false
        return true
    }

    /**
     * Share of [letters] lined up with another of the same size on another line, at the same left
     * and right (windows, a dotted pattern); lettering's lines don't line up letter by letter.
     */
    private fun gridShare(letters: List<Blob>, letterH: Int): Float {
        if (letters.isEmpty()) return 0f
        val tol = max(1, letterH / 8)
        val n = letters.count { a ->
            letters.any { b ->
                b !== a && abs(b.minY - a.minY) >= letterH / 2 &&
                    abs(b.minX - a.minX) <= tol && abs(b.maxX - a.maxX) <= tol && abs(b.h - a.h) <= tol
            }
        }
        return n.toFloat() / letters.size
    }

    /** Standard deviation of [v] over its mean. */
    private fun spread(v: List<Int>): Float {
        val m = v.average()
        if (m <= 0.0) return 0f
        return (kotlin.math.sqrt(v.sumOf { (it - m) * (it - m) } / v.size) / m).toFloat()
    }

    /** Paper for outlined lettering: the white of the halos near the tap, or null if there is none. */
    private fun haloTone(luma: IntArray, width: Int, height: Int, sx: Int, sy: Int, r: Int, tight: Boolean): Tone? {
        val hist = IntArray(256)
        var n = 0
        for (y in max(0, sy - r)..min(height - 1, sy + r)) {
            val row = y * width
            for (x in max(0, sx - r)..min(width - 1, sx + r)) {
                hist[luma[row + x]]++
                n++
            }
        }
        // The level the brightest 5% (tightly: 2%) reach, the halo's white. Tightly, paper is close
        // to it, so that grain or pale art round the lettering isn't taken for halo.
        val share = if (tight) 50 else 20
        var above = 0
        var v = 255
        while (v > 0 && (above + hist[v]) * share < n) above += hist[v--]
        if (v < MIN_HALO_TONE) return null
        return Tone(max(MIN_BUBBLE_TONE, v - if (tight) HALO_TONE_BELOW else TONE_BELOW + 7), 255)
    }

    /** Whether [b] (with its pixels) is ringed by paper: the halo of outlined lettering. */
    private fun haloed(luma: IntArray, width: Int, height: Int, b: Blob, tone: Tone): Boolean {
        val hw = max(1, (b.h * HALO_WIDTH + 0.5f).toInt())
        return haloShare(luma, width, height, b, tone, 1, hw) >= MIN_HALO_LIGHT
    }

    /** Share of the ring [from]..[to] pixels out from [b]'s own pixels that is paper. */
    private fun haloShare(luma: IntArray, width: Int, height: Int, b: Blob, tone: Tone, from: Int, to: Int): Float {
        val px = b.pixels ?: return 0f
        val x0 = max(0, b.minX - to)
        val y0 = max(0, b.minY - to)
        val x1 = min(width - 1, b.maxX + to)
        val y1 = min(height - 1, b.maxY + to)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val src = BooleanArray(w * h)
        for (p in px) src[(p / width - y0) * w + p % width - x0] = true
        val near = chessDistance(w, h, border = false) { src[it] }
        var light = 0
        var total = 0
        for (i in 0 until w * h) {
            val d = near[i]
            if (d < from || d > to) continue
            total++
            if (tone.isPaper(luma[(i / w + y0) * width + i % w + x0])) light++
        }
        return if (total == 0) 0f else light.toFloat() / total
    }

    /**
     * Letters at the ends of [text]'s lines whose halo touches the art, so that they ran into it
     * (the J of "JAPAN" into crosshatching): found again among only the darkest ink, where thin
     * or grey art falls away from them, when they are letter-sized, on the line, and mostly ringed
     * by the halo.
     */
    private fun lettersAtLineEnds(
        luma: IntArray, width: Int, height: Int, tone: Tone, text: List<Blob>, letterH: Int, minH: Int, maxH: Int
    ): List<Blob> {
        val textDark = text.map { it.darkest }.sorted()[text.size / 2]
        val strict = Tone(textDark + (tone.lo - textDark) / 3, 255)
        val hw = max(1, (letterH * HALO_WIDTH + 0.5f).toInt())
        val found = mutableListOf<Blob>()
        val rows = text.groupBy { row -> text.filter { abs((it.minY + it.maxY) - (row.minY + row.maxY)) <= letterH }.minOf { it.minY } }
        for (line in rows.values) {
            val top = line.minOf { it.minY }
            val bottom = line.maxOf { it.maxY }
            for (end in listOf(line.minByOrNull { it.minX }!!, line.maxByOrNull { it.maxX }!!)) {
                val left = end === line.minByOrNull { it.minX }
                val cx = if (left) end.minX - letterH / 2 else end.maxX + letterH / 2
                val near = lettersAround(luma, width, height, cx, (top + bottom) / 2, letterH, strict, minH, maxH) { b ->
                    val overlap = min(b.maxY, bottom) - max(b.minY, top) + 1
                    // Italic letters' boxes overlap their neighbours' by up to half a letter.
                    val gap = if (left) end.minX - b.maxX else b.minX - end.maxX
                    val outward = if (left) b.minX + b.maxX < end.minX + end.maxX else b.minX + b.maxX > end.minX + end.maxX
                    // Only the core of its strokes is that dark: it fills less of its box.
                    b.h * 10 >= letterH * 6 && b.h * 10 <= letterH * 15 && b.w * 10 >= b.h * 3 &&
                        b.count * 7 >= b.w * b.h && overlap * 10 >= min(b.h, bottom - top + 1) * 6 &&
                        outward && gap in -letterH / 2..letterH * 3 / 5 && text.none { t -> sharedArea(t, b) * 2 > b.w * b.h } &&
                        haloShare(luma, width, height, b, tone, 2, hw + 1) >= HALO_RESCUE
                }
                near.minByOrNull { b -> if (left) end.minX - b.maxX else b.minX - end.maxX }?.let { found += it }
            }
        }
        return found
    }

    /**
     * Outlined lettering [block] (letters [letterH] tall) with its halo, when the halo is paper and
     * the art around it isn't (text in a bubble has paper there too); else null.
     */
    private fun haloShape(
        luma: IntArray, width: Int, height: Int, tone: Tone, block: List<Blob>, letters: Set<Blob>, letterH: Int, longText: Boolean,
        rows: Int
    ): Shape? {
        val hw = max(1, (letterH * HALO_WIDTH + 0.5f).toInt())
        val outer = max(hw + 2, (letterH * HALO_OUTER + 0.5f).toInt())
        val pad = outer + 2
        val x0 = max(0, block.minOf { it.minX } - pad)
        val y0 = max(0, block.minOf { it.minY } - pad)
        val x1 = min(width - 1, block.maxOf { it.maxX } + pad)
        val y1 = min(height - 1, block.maxOf { it.maxY } + pad)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val src = BooleanArray(w * h)
        for (b in block) for (p in b.pixels ?: return null) src[(p / width - y0) * w + p % width - x0] = true
        val near = chessDistance(w, h, border = false) { src[it] }
        // The halo's own white (its median). Past the halo, anything clearly greyer is art: a pale
        // screentone passes for paper by tone, but isn't as white as the halo drawn over it.
        val haloHist = IntArray(256)
        var haloCount = 0
        for (i in 0 until w * h) if (near[i] in 1..hw) {
            haloHist[luma[(i / w + y0) * width + i % w + x0]]++
            haloCount++
        }
        var haloWhite = 255
        var above = 0
        while (haloWhite > 0 && (above + haloHist[haloWhite]) * 2 < haloCount) above += haloHist[haloWhite--]
        val artBelow = max(tone.lo, haloWhite - HALO_ART_BELOW)
        var haloLight = 0
        var haloTotal = 0
        var artDark = 0
        var artTotal = 0
        var edgeDark = 0
        var edgeTotal = 0
        for (i in 0 until w * h) {
            val d = near[i]
            val v = luma[(i / w + y0) * width + i % w + x0]
            val art = v < artBelow
            if (d in hw * 2 + 1..hw * 2 + 2) {
                edgeTotal++
                if (art) edgeDark++
            }
            if (d in 1..hw) {
                haloTotal++
                if (tone.isPaper(v)) haloLight++
            } else if (d in outer..outer + 1) {
                artTotal++
                if (art) artDark++
            }
        }
        val halo = haloLight.toFloat() / haloTotal.coerceAtLeast(1)
        val art = artDark.toFloat() / artTotal.coerceAtLeast(1)
        val edge = edgeDark.toFloat() / edgeTotal.coerceAtLeast(1)
        debug?.invoke("  halo %.2f art around %.2f edge %.2f (white $haloWhite)".format(halo, art, edge))
        // The art comes right up to an outlined letter's halo. Past a wider margin of paper the
        // marks are on pale art (hatching) or paper, where texture passes for lettering more
        // easily: only long text of several lines in a clean white halo is taken there (the gaps
        // in a pattern of stripes are greyer).
        if (halo < MIN_HALO_LIGHT || art < MIN_ART_AROUND || haloWhite < MIN_HALO_TONE) return null
        val edgeNeeded = if (rows >= 2 && haloWhite >= HALO_LONG_WHITE) HALO_EDGE_LINES else HALO_EDGE
        if (edge < edgeNeeded && !(edge >= MIN_ART_AROUND && longText && haloWhite >= HALO_LONG_WHITE)) return null
        return stickerShape(luma, width, height, tone, block, letters, letterH)
    }

    /**
     * [block]'s letters and punctuation with their halo, and the letters' halo paper a little
     * further out (not round specks of screentone kept beside the letters), like a sticker.
     * Punctuation is inked like its letters: grey specks beside them (speed lines) are the art's,
     * left out. Blobs without their pixels count the ink in their boxes.
     */
    private fun stickerShape(
        luma: IntArray, width: Int, height: Int, tone: Tone, block: List<Blob>, letters: Set<Blob>, letterH: Int,
        /** Whatever it rings is the lettering's too, however big (letters it took for art). */
        enclosed: Boolean = false
    ): Shape? {
        val hw = max(1, (letterH * HALO_WIDTH + 0.5f).toInt())
        val pad = hw * 2 + 3
        val x0 = max(0, block.minOf { it.minX } - pad)
        val y0 = max(0, block.minOf { it.minY } - pad)
        val x1 = min(width - 1, block.maxOf { it.maxX } + pad)
        val y1 = min(height - 1, block.maxOf { it.maxY } + pad)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        fun pixelsOf(b: Blob): IntArray = b.pixels ?: buildList {
            for (y in b.minY..b.maxY) for (x in b.minX..b.maxX) if (tone.isInk(luma[y * width + x])) add(y * width + x)
        }.toIntArray()
        val ofLetters = BooleanArray(w * h)
        val ofInk = BooleanArray(w * h)
        val textDark = block.filter { it in letters }.map { it.darkest }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 4] }
        for (b in block) {
            val inked = b in letters || b.darkest < (textDark + tone.lo) / 2
            for (p in pixelsOf(b)) {
                val i = (p / width - y0) * w + p % width - x0
                if (b in letters) ofLetters[i] = true
                if (inked) ofInk[i] = true
            }
        }
        val nearLetters = chessDistance(w, h, border = false) { ofLetters[it] }
        val nearInk = chessDistance(w, h, border = false) { ofInk[it] }
        val mask = BooleanArray(w * h) { i ->
            val d = nearLetters[i]
            nearInk[i] <= hw || (d <= hw * 2 + 1 && tone.isPaper(luma[(i / w + y0) * width + i % w + x0]))
        }
        // The gaps between neighbouring letters of a line are the lettering's (a hyphen, a dot
        // between them).
        val lineLetters = block.filter { it in letters }.sortedBy { it.minX }
        for ((i, a) in lineLetters.withIndex()) {
            val b = lineLetters.drop(i + 1).firstOrNull { o -> abs((o.minY + o.maxY) - (a.minY + a.maxY)) <= letterH } ?: continue
            if (b.minX - a.maxX > letterH) continue
            val top = max(a.minY, b.minY)
            val bottom = min(a.maxY, b.maxY)
            for (y in max(top, y0)..min(bottom, y1)) for (x in max(a.maxX, x0)..min(b.minX, x1)) mask[(y - y0) * w + x - x0] = true
        }
        // Gaps the halos close round between letters and lines; not art they happen to ring.
        if (enclosed) fillHoles(mask, w, h) else fillSmallHoles(mask, w, h, letterH, letterH * 2)
        var l = w
        var t = h
        var r = -1
        var bt = -1
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) {
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > bt) bt = y
        }
        if (r < 0) return null
        val cw = r - l + 1
        val ch = bt - t + 1
        val m = BooleanArray(cw * ch) { mask[(t + it / cw) * w + l + it % cw] }
        return Shape(PixelRect(x0 + l, y0 + t, x0 + r + 1, y0 + bt + 1), m).also { it.inked = 0f }
    }

    private fun findOn(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, negative: Boolean): Shape? {
        onNegative.set(negative)
        try {
            return findOnTones(luma, width, height, seedX, seedY, negative)
        } finally {
            onNegative.set(false)
        }
    }

    /** Whether the search under way is on the page's negative (a dark bubble with light lettering). */
    private val onNegative = ThreadLocal<Boolean>()

    private fun findOnTones(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, negative: Boolean): Shape? {
        for (bg in backgroundTones(luma, width, height, seedX, seedY)) {
            if (negative && bg < MIN_DARK_BUBBLE) continue
            // A dark bubble's black outline is lighter than its fill on the negative (a navy or
            // dark grey fill): it must stop the flood, not join the paper.
            val tone = Tone(max(bg - TONE_BELOW, 90), min(255, bg + if (negative) DARK_TONE_ABOVE else TONE_ABOVE))
            val text = findText(luma, width, height, seedX, seedY, tone, if (negative) MAX_DARK_SPREAD else MAX_FILL_SPREAD, negative = negative) ?: continue
            return unlessSoundEffect(luma, width, height, seedX, seedY, tone, text)
        }
        return null
    }

    /** [text] (the bubble found at the seed), or null when the tap is on a sound effect instead. */
    private fun unlessSoundEffect(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, tone: Tone, text: Shape): Shape? {
        // Lines of text in a bubble aren't a sound effect, even when the finder below takes
        // their letters for one.
        if (text.rows >= 2) return text
        val sound = SoundEffectFinder.find(luma, width, height, seedX, seedY, tone.lo) ?: return text
        val r = text.rect
        val s = sound.rect
        // A bubble beside the sound effect, not on it; or lettering that runs on far past this
        // bubble (big text across neighbouring bubbles), which isn't one sound effect in it.
        val ox = min(r.right, s.right) - max(r.left, s.left)
        val oy = min(r.bottom, s.bottom) - max(r.top, s.top)
        if (ox <= 0 || oy <= 0) return text
        if (ox.toLong() * oy < (s.right - s.left).toLong() * (s.bottom - s.top) * 0.6f) return text
        // Lettering beside the bubble taken with the bubble's own text for one sound effect: it
        // runs on well outside the bubble and covers little of it.
        val out = max(max(r.left - s.left, s.right - r.right), max(r.top - s.top, s.bottom - r.bottom))
        if (out > sound.letterSize && ox.toLong() * oy * 2 < r.width.toLong() * r.height) return text
        // Big lettering inside a real bubble is a shout. A sound effect's own outline hugs its
        // letters, so the "bubble" found around one leaves it no room.
        val room = (sound.letterSize * SHOUT_ROOM).toInt()
        val enclosed = s.left - r.left >= room && r.right - s.right >= room &&
            s.top - r.top >= room && r.bottom - s.bottom >= room
        debug?.invoke("sound effect ${s.left},${s.top},${s.right},${s.bottom} enclosed=$enclosed")
        return if (enclosed) text else null
    }

    /**
     * Likely bubble tones around the seed, most common first: the main peaks of the brightness
     * histogram near it (a grey bubble next to a white panel has two).
     */
    private fun backgroundTones(luma: IntArray, width: Int, height: Int, sx: Int, sy: Int): List<Int> {
        val r = max(8, (max(width, height) * 0.03f).toInt())
        val hist = IntArray(256)
        for (y in max(0, sy - r)..min(height - 1, sy + r)) {
            val row = y * width
            for (x in max(0, sx - r)..min(width - 1, sx + r)) hist[luma[row + x]]++
        }
        // Smooth over ±6 levels, then take local peaks.
        val smooth = IntArray(256)
        for (v in 0..255) {
            var s = 0
            for (d in -6..6) s += hist[(v + d).coerceIn(0, 255)]
            smooth[v] = s
        }
        val total = hist.sum().coerceAtLeast(1)
        val peaks = (MIN_BUBBLE_TONE..255).filter { v ->
            val s = smooth[v]
            // At least ~8% of the window within ±6 levels.
            s >= total * 0.08f &&
                (v == 255 || s >= smooth[v + 1]) && (v == MIN_BUBBLE_TONE || s > smooth[v - 1])
        }.sortedByDescending { smooth[it] }
        val out = ArrayList<Int>(2)
        for (p in peaks) {
            if (out.none { abs(it - p) < 30 }) out += p
            if (out.size == 2) break
        }
        return out
    }

    /**
     * The bubble around the text at the seed, in [tone]. [screened]: a bubble filled with
     * screentone (on the negative), whose fill may be grainy and hold its paler dots.
     */
    private fun findText(
        luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, tone: Tone, maxSpread0: Float,
        screened: Boolean = false, negative: Boolean = false
    ): Shape? {
        val minH = max(3, (height * MIN_LETTER).toInt())
        val maxH = max(minH + 2, (height * MAX_LETTER).toInt())
        val reach = max(4, (max(width, height) * TAP_REACH).toInt())
        // A screentone fill is never flat: its flatness isn't judged.
        val maxSpread = if (screened) Float.POSITIVE_INFINITY else maxSpread0

        // Only blobs near the tap are labelled first; the text block then grows from them.
        // Dots, commas and the like are smaller than letters: they join a block but don't grow it.
        val marks = lettersAround(luma, width, height, seedX, seedY, reach * 6, tone, 2, maxH)
        val letters = marks.filter { it.h >= minH }
        val nearest = letters.filter { it.distanceTo(seedX, seedY) <= max(reach, it.h * 2) }
            .minByOrNull { it.distanceTo(seedX, seedY) }
        // A bubble holding only "…". Its dots are smaller than letters (though they may pass for
        // tiny ones). Dots that end a line of text ("WELL…") are searched as that text instead.
        val dots = if (screened) null else ellipsisNear(marks, seedX, seedY, reach, max(minH, (height * DOT_MAX).toInt() + 1))
        if (dots != null && (nearest == null || nearest in dots ||
                dots.minOf { it.distanceTo(seedX, seedY) } < nearest.distanceTo(seedX, seedY))
        ) {
            ellipsisBubble(luma, width, height, tone, dots, minH, maxH, maxSpread)?.let { return it }
        }
        // A tap on a bubble's paper far from its text: the text inside the area under the finger.
        val tappedMark = nearest ?: letterInAreaAround(luma, width, height, seedX, seedY, tone, minH, maxH, maxSpread)
            ?.let { found -> letters.firstOrNull { it.minX == found.minX && it.minY == found.minY && it.maxX == found.maxX && it.maxY == found.maxY } ?: found }
            ?: return null
        // A tap on the dot of "!" or "?": the text grows from its bar.
        val start = letters.firstOrNull { it !== tappedMark && it.w * 4 >= it.h && isDotUnder(tappedMark, it) } ?: tappedMark
        // A screentone bubble's white edge line is ink: its text doesn't grow across it into the
        // white art outside.
        var block: List<Blob> = growBlock(
            start, letters, marks, minH, bangDots = true,
            linked = if (screened) { a, b -> clearBetween(luma, width, tone, a, b) } else null
        )
        // One stray letter-sized blob isn't a bubble's text, but an ellipsis ("…", three dots) is.
        if (block.size < 3 && block.sumOf { it.w } < start.h * 3 && !hasDotUnder(start, block)) return null
        debug?.invoke("  text ${block.minOf { it.minX }},${block.minOf { it.minY }},${block.maxOf { it.maxX }},${block.maxOf { it.maxY }} tone=${tone.lo}..${tone.hi}")
        // White lettering on screentone is cut off at the white, so its strokes come out thinner.
        val minFill = if (screened) SCREEN_MIN_FILL else MIN_LETTER_FILL
        var notLettering = false

        /**
         * The lettering of [b] (its letters, their height, and the ones that read as text), when
         * it is lettering: eyes, hair and folds aren't, and must not have a bubble looked for
         * round them. Punctuation dots ("?", "!", "…") are as big as small letters but aren't letters.
         */
        fun lettering(b: List<Blob>): Triple<List<Blob>, Int, List<Blob>>? {
            val all = lettersAmong(b, minH)
            // Small faint marks among a good run of dark lettering are shading (speed lines or a
            // spiky outline's grey tips), not letters.
            val dark = all.map { it.darkest }.sorted()[all.size / 4]
            val inkedOnes = all.filter { it.darkest < (dark + tone.lo) / 2 }
            val inkedH = inkedOnes.map { it.h }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
            val inked = all.filter { it in inkedOnes || it.h * 5 >= inkedH * 3 }
            val big = if (inkedOnes.size > FEW_LETTERS) inked else all
            val h = big.map { it.h }.sorted().let { it[it.size / 2] }
            debug?.invoke("  blobs " + b.take(40).joinToString(" ") { m ->
                "${m.minX},${m.minY}:${m.w}x${m.h}/%.2f${if (m in big) "" else "*"}".format(m.count.toFloat() / (m.w * m.h))
            })
            notLettering = false
            // Marks OCR read are lettering, whatever their shape.
            ocrLettering(big)?.let { read ->
                if ((b.maxOf { it.maxX } - b.minOf { it.minX } + 1).toLong() * (b.maxOf { it.maxY } - b.minOf { it.minY } + 1) >
                    width.toLong() * height * MAX_AREA
                ) return null
                return Triple(big, read.map { it.h }.sorted()[read.size / 2], read)
            }
            // White marks on dark art (stars, sparkles, highlights) only partly line up; a dark
            // bubble's lettering does as a whole, so none of it is left out there.
            val text = (if (screened) big.takeIf { looksLikeLettering(it, h) } else letteringOf(big, start, h)) ?: run {
                notLettering = true
                return null
            }
            // A word or two stands on its own, not among letter-sized marks that aren't letters (a
            // mouth among the eyes and folds of a face).
            val others = b.count { it.h >= minH && it !in big }
            if (text.size <= FEW_LETTERS && others > big.size + 3) {
                debug?.invoke("a few marks among other marks n=${text.size} others=$others")
                return null
            }
            if ((b.maxOf { it.maxX } - b.minOf { it.minX } + 1).toLong() * (b.maxOf { it.maxY } - b.minOf { it.minY } + 1) >
                width.toLong() * height * MAX_AREA
            ) return null
            val fill = text.map { it.count.toFloat() / (it.w * it.h) }.sorted()[text.size / 2]
            if (fill > MAX_SOLID_FILL || fill < minFill) {
                debug?.invoke("not lettering n=${text.size} fill=%.2f".format(fill))
                return null
            }
            if (text.size <= FEW_LETTERS && !looksLikeAWord(b.filter { it !in big || it in text }, text, h, MAX_SOLID_FILL, lonePunctuation = true)) {
                debug?.invoke("not a word n=${text.size}")
                return null
            }
            if (text.size <= FEW_LETTERS && h < height * TYPICAL_LETTER * LONE_MARK) {
                debug?.invoke("a lone mark too small for a word: h=$h")
                return null
            }
            return Triple(big, h, text)
        }

        var found = lettering(block)
        // Why the first block failed: its marks weren't lettering, or they were but failed a later
        // check (too thin, not a word: often junk from the art taken in with the text).
        val firstNotLettering = notLettering
        if (found == null) {
            // A box drawn over busy art: its text may have grown across the outline into the
            // art's marks. Grown again without crossing any ink, the box's text is left alone.
            val walled = growBlock(start, letters, marks, minH, bangDots = true) { a, b -> clearBetween(luma, width, tone, a, b) }
            // Two bold words ("COM- / PLETELY!") are as much text as three letters.
            if ((walled.size >= 3 || walled.sumOf { it.w } >= start.h * 3) && walled.size < block.size) {
                found = lettering(walled)
                // Text that failed only a later check is taken walled in when what is left is
                // plainly words (bold ones, as wide as four letters or more): a couple of marks of
                // a face are not.
                if (found != null && !firstNotLettering && letterCount(found.third, found.second) < FEW_LETTERS + 1) found = null
                if (found != null) {
                    debug?.invoke("  walled in: ${walled.size} of ${block.size} marks")
                    block = walled
                }
            }
        }
        val (_, blockH, blockText) = found ?: return null
        val textLeft = block.minOf { it.minX }
        val textTop = block.minOf { it.minY }
        val textRight = block.maxOf { it.maxX }
        val textBottom = block.maxOf { it.maxY }
        val blockFill = blockText.map { it.count.toFloat() / (it.w * it.h) }.sorted()[blockText.size / 2]
        // Bold lettering (letters run together into solid words) passes here; the bubble around
        // it must then be a clean one.
        var bold = blockFill > maxFillFor(blockText.size) ||
            (blockText.size <= FEW_LETTERS && blockText.any { it.count.toFloat() / (it.w * it.h) > WORD_BLOB_FILL })

        // The bubble is flooded from the paper around the tapped letter only: the text block may
        // have picked up a mark outside the bubble (a sparkle, a line of the art), and flooding
        // from there would pour out of it.
        val shape = closedBubbleAround(
            luma, width, height, tone,
            textLeft, textTop, textRight, textBottom,
            start.minX - 1, start.minY - 1, start.maxX + 1, start.maxY + 1,
            reach = max((blockH * OUTLINE_REACH).toInt(), (min(width, height) * REACH_MIN).toInt()).coerceAtLeast(4),
            neck = max(1, (blockH * NECK).toInt()),
            outline = max(2, (blockH * OUTLINE_WIDTH).toInt()),
            strip = max(2, (blockH * STRIP_WIDTH).toInt()),
            hole = maxH,
            maxSpread = maxSpread
        ) ?: return null
        val rect = shape.rect
        if (rect.width.toLong() * rect.height > width.toLong() * height * MAX_AREA) {
            debug?.invoke("too big for a bubble: $rect")
            return null
        }
        val mask = shape.mask ?: return null

        // All the lettering in the bubble. Two boxes drawn overlapping, or two bubbles joined by a
        // bridge, hold a block of text each. A letter belongs to it when it is drawn on its paper
        // (not inside another box the bubble's area happens to surround).
        val inside = marksIn(luma, width, height, tone, shape, maxH) ?: return null
        val big = lettersAmong(inside, minH)
        val bigSet = big.toHashSet()
        val tapped = inside.firstOrNull { it.minX == start.minX && it.minY == start.minY && it.maxX == start.maxX && it.maxY == start.maxY }
        if (tapped == null || big.isEmpty()) {
            debug?.invoke("tapped letter isn't in the bubble")
            return null
        }
        val letterH = big.map { it.h }.sorted()[big.size / 2]
        val blocks = textBlocks(big, inside, minH)
        val mine = blocks.firstOrNull { tapped in it }
            ?: blocks.minByOrNull { b -> b.minOf { it.distanceTo((tapped.minX + tapped.maxX) / 2, (tapped.minY + tapped.maxY) / 2) } }
            ?: return null
        // Text OCR read is lettering: the checks below that tell lettering from art are skipped.
        val ocrMine = ocrLettering(mine.filter { it in bigSet })
        val read = ocrMine != null
        val mineBig = ocrMine ?: letteringOf(mine.filter { it in bigSet }, tapped, letterH) ?: return null
        // A dark bubble holding lines of text may sit on mid-grey art, with no light ring round it.
        if (negative && mineBig.size >= DARK_LINES_LETTERS && textRows(mineBig, letterH) >= 2 && shape.paperSpread <= DARK_LINES_SPREAD) {
            shape.inked = max(shape.inked, shape.inkedLoose)
        }
        // A few marks on their own (a sparkle, a fold) must read as one word, as before the flood.
        val cleanBubble = shape.inked >= BOLD_INKED && shape.paperSpread <= BOLD_SPREAD && shape.grain <= MAX_GRAIN
        if (!read && mineBig.size <= FEW_LETTERS && !looksLikeAWord(mine.filter { it !in bigSet || it in mineBig }, mineBig, letterH, MAX_SOLID_FILL, lonePunctuation = cleanBubble)) {
            debug?.invoke("tapped text isn't a word in its bubble")
            return null
        }
        if (!read && mineBig.size <= FEW_LETTERS && mineBig.map { it.h }.sorted()[mineBig.size / 2] < height * TYPICAL_LETTER * LONE_MARK) {
            debug?.invoke("tapped text is a lone mark too small for a word")
            return null
        }
        // Lettering is drawn in strokes: a letter (or word) leaves most of its box as paper. Solid
        // dark shapes (eyes, hair, shadows) don't, and speckled texture leaves many tiny marks. Bold
        // lettering fills more of its box; many letters in lines are lettering all the same.
        val fill = big.map { it.count.toFloat() / (it.w * it.h) }.sorted()[big.size / 2]
        val specks = inside.size - big.size
        val stats = "n=${big.size} blocks=${blocks.size} specks=$specks fill=%.2f".format(fill)
        // A screentone fill leaves its dots as specks: there they aren't texture in the art.
        if ((!read && (fill > MAX_SOLID_FILL || fill < minFill)) || (!screened && specks > big.size * 2 + 3)) {
            debug?.invoke("not lettering $stats")
            return null
        }
        if (screened) {
            // A dark bubble drawn with a white line round it: a thin light band nearly all round,
            // with dark right behind it (a panel's white gutter, or the page round dark art, stays
            // light further out). Dark inside (on the negative, light), and holding one block of
            // text: dark art with white marks in it (a cover's title, signs, highlights) holds more.
            val ring = thinLightRing(luma, width, height, tone, shape, max(3, (letterH * SCREEN_RING_WIDTH).toInt()))
            debug?.invoke("  screened: ring=%.2f".format(ring))
            if (blocks.size != 1 || big.size < SCREEN_LETTERS || ring < SCREEN_RING ||
                shape.inked < SCREEN_INKED || shape.paperMean < SCREEN_DARK
            ) {
                debug?.invoke("screened: not a dark bubble in a white line: ring=%.2f inked=%.2f fill=%.0f $stats".format(ring, shape.inked, shape.paperMean))
                return null
            }
        } else {
            bold = bold || fill > maxFillFor(big.size) ||
                (mineBig.size <= FEW_LETTERS && mineBig.any { it.count.toFloat() / (it.w * it.h) > WORD_BLOB_FILL })
            if (!read && bold && !shape.soft && (shape.inked < BOLD_INKED || shape.paperSpread > BOLD_SPREAD || shape.grain > MAX_GRAIN)) {
                debug?.invoke("bold marks in a bubble that isn't clean: inked=%.2f paper±%.1f $stats".format(shape.inked, shape.paperSpread))
                return null
            }
            if (shape.grain > MAX_GRAIN && (big.size < TEXTURED_LETTERS ||
                    (shape.inked < TEXTURED_INKED && (big.size < LONG_TEXT || shape.paperSpread > DRAWING_SPREAD)))
            ) {
                debug?.invoke("fill too rough for its text: grain=%.2f inked=%.2f $stats".format(shape.grain, shape.inked))
                return null
            }
        }
        // The other blocks must be lettering too; marks in the art the bubble runs into aren't.
        val judged = blocks.map { b ->
            if (b === mine) mineBig else b.filter { it in bigSet }.let { bb ->
                // Another block OCR read is text too.
                ocrLettering(bb)?.let { return@map it }
                // Another bubble's text runs to a few words at least; a couple of marks beside the
                // tapped text (eyes, folds of cloth) aren't text of their own.
                // Unless they read as a word ("OK!", "BIRTHDAY, OKAY?!").
                val text = letteringOf(bb, bb.first(), letterH)
                val wordFill = if (shape.inked >= BOLD_INKED && shape.paperSpread <= BOLD_SPREAD) MAX_SOLID_FILL else WORD_BLOB_FILL
                if (text == null || (text.size <= FEW_LETTERS && !looksLikeAWord(b.filter { it !in bigSet || it in text }, text, letterH, wordFill))) emptyList() else text
            }
        }
        // Little else is drawn in a bubble: a face or a figure the area runs over holds marks
        // (eyes, blush, folds) that are no one's text.
        val textCount = judged.sumOf { it.size }
        val stray = big.size - textCount
        // A few letters allow one stray mark, or two around a whole word in a clean bubble (a burst
        // with sweat drops).
        val textH = judged.flatten().map { it.h }.sorted().let { if (it.isEmpty()) letterH else it[it.size / 2] }
        val clean = (shape.inked >= BOLD_INKED && shape.paperSpread <= BOLD_SPREAD) || shape.soft
        val wordWide = judged.flatten().sumOf { it.w } >= textH * 4 && clean
        // Real text in a clean bubble may share it with drawings (a small face, sparkles, notes).
        val drawingsAllowed = textCount >= DRAWING_TEXT && textRows(judged.flatten(), letterH) >= 2 &&
            (clean || (shape.inked >= BOLD_INKED && shape.paperSpread <= DRAWING_SPREAD))
        val strayLimit = when {
            drawingsAllowed -> textCount * 2
            textCount <= FEW_LETTERS -> if (wordWide) 2 else 1
            else -> max(2, textCount / 2)
        }
        if (!read && stray > strayLimit) {
            debug?.invoke("art in the bubble: $stray marks besides $textCount letters")
            return null
        }
        // One mark alone passes for a word only in a bubble drawn round it, as a lone "!" does: in
        // a light patch of the art with little outline it is an eye, a mouth or a fold.
        if (!read && textCount <= 1 && !cleanBubble) {
            debug?.invoke("a lone mark in a bubble that isn't clean: inked=%.2f paper±%.1f".format(shape.inked, shape.paperSpread))
            return null
        }
        // A few marks on grey or shaded paper are a face (eyes, a mouth, blush), hair, or a sound
        // effect on a door or a wall: a bubble's few words are on white, flat paper.
        // A tinted bubble (grey, or a pastel colour in a coloured comic) is as flat as white
        // paper and outlined nearly all round; skin and walls are shaded, or not outlined round
        // their marks.
        val tinted = shape.paperMean >= TINTED_PAPER && shape.paperSpread <= TINTED_SPREAD &&
            shape.grain <= SOFT_GRAIN && shape.inked >= TINTED_INKED && textCount >= 2
        if (!read && !screened && textCount <= OUTLINED_LETTERS && !tinted && (shape.paperMean < FEW_MARKS_WHITE || shape.paperSpread > BOLD_SPREAD)) {
            debug?.invoke("a few marks on grey or shaded paper: paper=%.0f±%.1f".format(shape.paperMean, shape.paperSpread))
            return null
        }
        // Dark art (hair, a tree, a shadow) with light specks in it is far commoner than a dark
        // bubble, which has light nearly all round it (on the negative, an inked edge).
        // Lines of letters are a dark bubble's all the same, even where it sits on busy art and
        // its outline is dark against dark (highlights in hair never line up into words).
        val manyLines = textCount >= DARK_LINES_LETTERS && textRows(judged.flatten(), letterH) >= 2 && shape.paperSpread <= DARK_LINES_SPREAD
        if (negative && shape.inked < BOLD_INKED && !(manyLines && shape.inked >= DARK_LINES_INKED)) {
            debug?.invoke("dark, but not light all round: inked=%.2f".format(shape.inked))
            return null
        }
        shape.rows = textRows(judged.flatten(), letterH)
        shape.paper = null
        val bubble = judgeBubble(shape, judged, blocks.indexOf(mine), letterH, stats)?.also { it.rows = shape.rows } ?: return null
        if (screened) return bubble
        // Paper that is neither outlined nor flat isn't a bubble drawn round the text: it runs on
        // into faded art (a see-through cloud) or a panel's drawing. Lines of plain lettering are
        // still shown, on their own.
        if (shape.inked < OPEN_INKED && shape.paperSpread > OPEN_SPREAD) {
            debug?.invoke("open and uneven: inked=%.2f paper±%.1f".format(shape.inked, shape.paperSpread))
            return letteringOnly(luma, width, height, tone, mine, mineBig, minH)
        }
        // A word or two beside a drawing (a panel with a figure in it, a sign) is the art's
        // lettering: a bubble holds little ink besides its text.
        if (!read && textCount <= FEW_MARKS) {
            val art = artInside(luma, width, tone, bubble, judged.flatten(), inside, letterH)
            if (art > ART_INSIDE) {
                debug?.invoke("a few marks beside a drawing: art inside %.3f".format(art))
                return null
            }
        }
        return withDrawingsOnIt(luma, width, height, tone, bubble)
    }

    /**
     * The tapped text on its own, like outlined lettering, when the paper round it isn't a bubble
     * drawn round it (a see-through cloud over faded art, a panel with a drawing beside its text):
     * only for lines of plain lettering ([letters] in [block]); fewer marks are likelier the art's.
     */
    private fun letteringOnly(luma: IntArray, width: Int, height: Int, tone: Tone, block: List<Blob>, letters: List<Blob>, minH: Int): Shape? {
        // The lettering is the block's marks of its letters' height, each beside another; the
        // rest (bits of a cloud's border, the art the paper ran into) is left out, as long as it
        // is the lesser part.
        val ownH = letters.map { it.h }.sorted()[letters.size / 2]
        // Inked like the letters, too: a see-through cloud's border is grey.
        val dark = letters.map { it.darkest }.sorted()[letters.size / 4]
        val even = block.filter {
            it.h >= minH && it.h * 4 >= ownH * 3 && it.h * 3 <= ownH * 4 && it.count * 100 >= it.w * it.h * LETTER_INK &&
                it.darkest < (dark + tone.lo) / 2
        }
        fun near(a: Blob, b: Blob) = a.gapTo(b).let { (dx, dy) -> dx * 5 <= ownH * 4 && dy * 5 <= ownH * 3 }
        val text = even.filter { a -> even.any { b -> b !== a && near(a, b) } }
        val rows = if (text.isEmpty()) 0 else textRows(text, ownH)
        // Letters run together into words count as the letters they hold.
        val count = letterCount(text, ownH)
        if (count < OUTLINED_LETTERS || count * 5 < letterCount(letters, ownH) * 3 || rows < 2) {
            debug?.invoke("lettering only: too little even text n=$count/${letterCount(letters, ownH)} rows=$rows")
            return null
        }
        val letterH = text.map { it.h }.sorted()[text.size / 2]
        val textSet = text.toHashSet()
        // Punctuation is small and close beside its letters (or under one), or after another
        // mark of it ("…").
        val small = block.filter { m -> m !in textSet && m.h * 5 <= letterH * 3 && m.w * 5 <= letterH * 8 }
        fun close(a: Blob, m: Blob) = a.gapTo(m).let { (dx, dy) -> dx * 2 <= letterH && dy * 2 <= letterH }
        val kept = text.toMutableList()
        var step: List<Blob> = text
        repeat(3) {
            step = small.filter { m -> m !in kept && step.any { close(it, m) } }
            kept += step
        }
        val fill = text.map { it.count.toFloat() / (it.w * it.h) }.sorted()[text.size / 2]
        unboxedLetteringProblem(text, kept, letterH, fill)?.let { why ->
            debug?.invoke("lettering only: $why")
            return null
        }
        val shape = stickerShape(luma, width, height, tone, kept, textSet, letterH, enclosed = true) ?: return null
        shape.rows = rows
        debug?.invoke("lettering only ${shape.rect} rows=$rows")
        return shape
    }

    /**
     * The share of [shape]'s inside that is ink of something bigger than a letter: a drawing.
     * Its edge (where the outline is) and [letters] with the paper round them are left out, and
     * so is every letter-sized mark among [marks].
     */
    private fun artInside(luma: IntArray, width: Int, tone: Tone, shape: Shape, letters: List<Blob>, marks: List<Blob>, letterH: Int): Float {
        val mask = shape.mask ?: return 0f
        val r = shape.rect
        val w = r.width
        val h = r.height
        val inside = BooleanArray(w * h)
        val margin = max(2, letterH / 2)
        for (b in letters) for (y in max(0, b.minY - margin - r.top)..min(h - 1, b.maxY + margin - r.top)) {
            for (x in max(0, b.minX - margin - r.left)..min(w - 1, b.maxX + margin - r.left)) inside[y * w + x] = true
        }
        for (b in marks) for (y in max(0, b.minY - 1 - r.top)..min(h - 1, b.maxY + 1 - r.top)) {
            for (x in max(0, b.minX - 1 - r.left)..min(w - 1, b.maxX + 1 - r.left)) inside[y * w + x] = true
        }
        val fromEdge = chessDistance(w, h, border = true) { !mask[it] }
        var n = 0
        var ink = 0
        for (i in 0 until w * h) {
            if (!mask[i] || inside[i] || fromEdge[i] <= margin) continue
            n++
            if (tone.isInk(luma[(r.top + i / w) * width + r.left + i % w])) ink++
        }
        return if (n == 0) 0f else ink.toFloat() / n
    }

    /**
     * [bubble] with the drawings that overlap its edge (a small face or figure drawn on the
     * bubble's border): ink touching it that stays close to it, with what that ink encloses. Art
     * that runs on (hair, a body, the panel) reaches further and is left out.
     */
    private fun withDrawingsOnIt(luma: IntArray, width: Int, height: Int, tone: Tone, bubble: Shape): Shape {
        // A drawing overlaps a bubble's outline; without one, the ink beside it is the art's.
        if (bubble.inked < MIN_INKED) return bubble
        val mask = bubble.mask ?: return bubble
        val r = bubble.rect
        val padX = (r.width * DRAWING_REACH).toInt()
        val padY = (r.height * DRAWING_REACH).toInt()
        val x0 = max(0, r.left - padX)
        val y0 = max(0, r.top - padY)
        val x1 = min(width, r.right + padX)
        val y1 = min(height, r.bottom + padY)
        val w = x1 - x0
        val h = y1 - y0
        fun inBubble(x: Int, y: Int): Boolean {
            val mx = x - r.left
            val my = y - r.top
            return mx in 0 until r.width && my in 0 until r.height && mask[my * r.width + mx]
        }
        val taken = BooleanArray(w * h)
        val add = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val pixels = IntArray(w * h)
        var added = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (taken[i] || inBubble(x + x0, y + y0) || !tone.isInk(luma[(y + y0) * width + x + x0])) continue
            // Ink next to the bubble only.
            val touches = (x > 0 && inBubble(x + x0 - 1, y + y0)) || (x < w - 1 && inBubble(x + x0 + 1, y + y0)) ||
                (y > 0 && inBubble(x + x0, y + y0 - 1)) || (y < h - 1 && inBubble(x + x0, y + y0 + 1))
            if (!touches) continue
            var top = 0
            var n = 0
            stack[top++] = i
            taken[i] = true
            var runsOn = false
            var minX = x; var maxX = x; var minY = y; var maxY = y
            while (top > 0) {
                val p = stack[--top]
                pixels[n++] = p
                val px = p % w
                val py = p / w
                if (px == 0 || py == 0 || px == w - 1 || py == h - 1) runsOn = true
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
                for (dy in -1..1) for (dx in -1..1) {
                    val qx = px + dx
                    val qy = py + dy
                    if (qx !in 0 until w || qy !in 0 until h) continue
                    val q = qy * w + qx
                    if (taken[q] || inBubble(qx + x0, qy + y0) || !tone.isInk(luma[(qy + y0) * width + qx + x0])) continue
                    taken[q] = true
                    stack[top++] = q
                }
            }
            // Bits of the outline itself are tiny; a drawing is a fair size, and must not run on.
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            if (runsOn || bw * bh < r.width * r.height * DRAWING_MIN || bw * bh > r.width * r.height * DRAWING_MAX) continue
            // A drawing is a solid thing (ink round a face, say), not a strand of hair or a line.
            val own = BooleanArray(bw * bh)
            for (k in 0 until n) own[(pixels[k] / w - minY) * bw + pixels[k] % w - minX] = true
            fillHoles(own, bw, bh)
            if (own.count { it } < bw * bh * DRAWING_SOLID) continue
            for (k in 0 until n) add[pixels[k]] = true
            added += n
        }
        if (added == 0) return bubble
        // The drawings with what they enclose (a face's paper), joined to the bubble.
        val all = BooleanArray(w * h) { add[it] || inBubble(it % w + x0, it / w + y0) }
        fillHoles(all, w, h)
        var l = w; var t = h; var rr = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) if (all[y * w + x]) {
            if (x < l) l = x
            if (x > rr) rr = x
            if (y < t) t = y
            if (y > b) b = y
        }
        val cw = rr - l + 1
        val ch = b - t + 1
        val out = BooleanArray(cw * ch) { all[(t + it / cw) * w + l + it % cw] }
        debug?.invoke("with drawings on it: ${x0 + l},${y0 + t},${x0 + rr + 1},${y0 + b + 1}")
        return Shape(PixelRect(x0 + l, y0 + t, x0 + rr + 1, y0 + b + 1), out).also {
            it.inked = bubble.inked
            it.paperMean = bubble.paperMean
            it.paperSpread = bubble.paperSpread
            it.grain = bubble.grain
            it.rows = bubble.rows
        }
    }

    /**
     * The marks (letters, dots) drawn on [shape]'s own paper: inside it, and ringed by the paper
     * that was flooded (not inside another box the area happens to surround).
     */
    private fun marksIn(luma: IntArray, width: Int, height: Int, tone: Tone, shape: Shape, maxH: Int): List<Blob>? {
        val paper = shape.paper ?: return null
        val mask = shape.mask ?: return null
        val rect = shape.rect
        fun inShape(b: Blob): Boolean {
            val cx = (b.minX + b.maxX) / 2 - rect.left
            val cy = (b.minY + b.maxY) / 2 - rect.top
            if (cx !in 0 until rect.width || cy !in 0 until rect.height || !mask[cy * rect.width + cx]) return false
            val d = max(1, b.h / 4)
            var ring = 0
            var on = 0
            fun at(x: Int, y: Int) {
                if (x < 0 || y < 0 || x >= width || y >= height) return
                ring++
                if (paper[y * width + x]) on++
            }
            for (x in b.minX - d..b.maxX + d) {
                at(x, b.minY - d)
                at(x, b.maxY + d)
            }
            for (y in b.minY - d + 1 until b.maxY + d) {
                at(b.minX - d, y)
                at(b.maxX + d, y)
            }
            return on * 2 >= ring
        }
        return lettersAround(
            luma, width, height, (rect.left + rect.right) / 2, (rect.top + rect.bottom) / 2,
            max(rect.width, rect.height) / 2 + 1, tone, 2, maxH
        ).filter(::inShape)
    }

    /**
     * For a tap on bubble paper with no lettering near it: the area of that paper around the tap,
     * if it closes, and the letter in it nearest the tap. Null when there is none.
     */
    private fun letterInAreaAround(
        luma: IntArray, width: Int, height: Int, sx: Int, sy: Int, tone: Tone, minH: Int, maxH: Int, maxSpread: Float
    ): Blob? {
        if (!tone.isPaper(luma[sy * width + sx])) return null
        val letterH = max(minH * 2, (height * TYPICAL_LETTER).toInt())
        debug?.invoke("  no text near the tap: looking in the area around it")
        val area = closedBubbleAround(
            luma, width, height, tone, sx, sy, sx, sy, sx, sy, sx, sy,
            reach = max((letterH * OUTLINE_REACH).toInt(), (min(width, height) * REACH_MIN).toInt()).coerceAtLeast(4),
            neck = max(1, (letterH * NECK).toInt()),
            outline = max(2, (letterH * OUTLINE_WIDTH).toInt()),
            strip = max(2, (letterH * STRIP_WIDTH).toInt()),
            hole = maxH,
            maxSpread = maxSpread
        ) ?: return null
        if (area.rect.width.toLong() * area.rect.height > width.toLong() * height * MAX_AREA) return null
        val inside = marksIn(luma, width, height, tone, area, maxH) ?: return null
        return inside.filter { it.h >= minH }.minByOrNull { it.distanceTo(sx, sy) }
    }

    /**
     * A row of 3 to 9 dots near the tap ("…", "……"), each smaller than a letter, about one size,
     * evenly in one line; null when there is none.
     */
    private fun ellipsisNear(marks: List<Blob>, sx: Int, sy: Int, reach: Int, dotMax: Int): List<Blob>? {
        val dots = marks.filter { it.h < dotMax && it.w < dotMax && it.w * 2 >= it.h && it.h * 2 >= it.w && it.count * 2 >= it.w * it.h }
        for (d in dots.filter { it.distanceTo(sx, sy) <= reach }.sortedBy { it.distanceTo(sx, sy) }) {
            val size = max(d.w, d.h)
            for (vertical in listOf(false, true)) {
                val row = mutableListOf(d)
                var grew = true
                while (grew && row.size <= 9) {
                    grew = false
                    for (o in dots) {
                        if (o in row) continue
                        val os = max(o.w, o.h)
                        if (os * 10 < size * 6 || os * 10 > size * 16) continue
                        val joins = row.any { r ->
                            val (dx, dy) = r.gapTo(o)
                            if (vertical) dx == 0 && dy <= size * 3 && abs((r.minX + r.maxX) - (o.minX + o.maxX)) <= size
                            else dy == 0 && dx <= size * 3 && abs((r.minY + r.maxY) - (o.minY + o.maxY)) <= size
                        }
                        if (joins) {
                            row += o
                            grew = true
                        }
                    }
                }
                if (row.size in 3..9) return row
            }
        }
        return null
    }

    /**
     * The bubble around an ellipsis ([dots]): closed, outlined, flat, and holding nothing but the
     * dots (a dotted line in the art or screentone holds more, or isn't closed).
     */
    private fun ellipsisBubble(
        luma: IntArray, width: Int, height: Int, tone: Tone, dots: List<Blob>, minH: Int, maxH: Int, maxSpread: Float
    ): Shape? {
        val l = dots.minOf { it.minX }
        val t = dots.minOf { it.minY }
        val r = dots.maxOf { it.maxX }
        val b = dots.maxOf { it.maxY }
        debug?.invoke("  ellipsis $l,$t,$r,$b dots=${dots.size} tone=${tone.lo}..${tone.hi}")
        // About the height of the lettering it stands for (a typical letter on the page).
        val letterH = max(max(minH * 2, (height * TYPICAL_LETTER).toInt()), (max(r - l, b - t) + 1) * 4 / 5)
        val shape = closedBubbleAround(
            luma, width, height, tone, l, t, r, b, l - 1, t - 1, r + 1, b + 1,
            reach = max((letterH * OUTLINE_REACH).toInt(), (min(width, height) * REACH_MIN).toInt()).coerceAtLeast(4),
            neck = max(1, (letterH * NECK).toInt()),
            outline = max(2, (letterH * OUTLINE_WIDTH).toInt()),
            strip = max(2, (letterH * STRIP_WIDTH).toInt()),
            hole = maxH,
            maxSpread = maxSpread
        ) ?: return null
        if (shape.grain > MAX_GRAIN) return null
        val inside = marksIn(luma, width, height, tone, shape, maxH) ?: return null
        shape.paper = null
        val isDot = { b: Blob -> dots.any { it.minX == b.minX && it.minY == b.minY && it.maxX == b.maxX && it.maxY == b.maxY } }
        val letters = inside.count { it.h >= minH && !isDot(it) }
        val others = inside.count { !isDot(it) }
        if (letters > 0 || others > 2) {
            debug?.invoke("ellipsis bubble holds more: letters=$letters marks=$others")
            return null
        }
        val mask = shape.mask ?: return null
        val box = PixelRect(l, t, r + 1, b + 1)
        // Only dots inside and closed all round: a fainter outline will do than for a few letters.
        return shape.takeIf {
            it.inked >= MIN_INKED_ELLIPSIS &&
                looksLikeBubble(mask, shape.rect, box, listOf(box), letterH, false, shape, "ellipsis", "n=0 dots=${dots.size}")
        }
    }

    /**
     * The letters among [blobs]: letter-sized ones, less the punctuation dots ("?", "!", "…", ".")
     * which may be as tall as small letters but are much smaller than the lettering around them.
     */
    private fun lettersAmong(blobs: List<Blob>, minH: Int): List<Blob> {
        var tall = blobs.filter { it.h >= minH }
        if (tall.size < 2) return tall
        // Thin or nearly empty strokes taller than the lettering are art (a box's side, speed
        // lines round a soft bubble), not letters.
        fun stroke(b: Blob) = b.w * 3 <= b.h || b.count * 5 < b.w * b.h
        val solid = tall.filter { !stroke(it) }.ifEmpty { tall }
        val ref0 = solid.map { it.h }.sorted()[solid.size / 2]
        tall = tall.filter { !(stroke(it) && max(it.w, it.h) >= ref0 * 1.3f) }.ifEmpty { tall }
        if (tall.size < 2) return tall
        val ref = tall.map { it.h }.sorted()[tall.size * 3 / 4]
        return tall.filter { !isPunctuationDot(it, ref) }.ifEmpty { tall }
    }

    private fun isPunctuationDot(b: Blob, letterH: Int) =
        max(b.w, b.h) <= letterH * DOT_SHARE && b.count * 2 >= b.w * b.h

    private fun maxFillFor(letters: Int) = if (letters >= BOLD_LETTERS) MAX_BOLD_FILL else MAX_LETTER_FILL

    /** [letters] (one block of text holding [tapped]) when they are lettering, else null. */
    /**
     * Marks drawn beside the lettering (sweat drops, sparkles) don't sit in its lines: left out,
     * the rest may still be lettering (what is left out and lies in the bubble then counts as art
     * in it).
     */
    private fun letteringOf(letters: List<Blob>, tapped: Blob, letterH: Int): List<Blob>? {
        if (looksLikeLettering(letters, letterH)) return letters
        val lined = linedLetters(letters, letterH)
        if (tapped !in lined || (lined.size < 2 && lined.sumOf { it.w } < letterH * 3) ||
            lined.sumOf { it.w } * 2 < letters.sumOf { it.w } || !looksLikeLettering(lined, letterH)
        ) return null
        debug?.invoke("left out ${letters.size - lined.size} marks beside the lettering")
        return lined
    }

    /** The text block around [start]: neighbours of similar size, close across or between lines, and the small marks among them. */
    private fun growBlock(
        start: Blob, letters: List<Blob>, marks: List<Blob>, minH: Int,
        bangDots: Boolean = false, across: Float = GAP_ACROSS, lines: Float = GAP_LINES,
        linked: ((Blob, Blob) -> Boolean)? = null
    ): MutableList<Blob> {
        val block = mutableListOf(start)
        val inBlock = HashSet<Blob>().apply { add(start) }
        var i = 0
        while (i < block.size) {
            val a = block[i++]
            for (b in letters) {
                if (b in inBlock) continue
                val ref = max(a.h, b.h).toFloat()
                if (min(a.h, b.h) < ref * 0.4f) continue
                val (dx, dy) = a.gapTo(b)
                val sameLine = dy == 0 && dx <= ref * across
                val nextLine = dy <= ref * lines && dx <= ref * across
                if ((sameLine || nextLine) && (linked == null || linked(a, b))) {
                    inBlock += b
                    block += b
                }
            }
        }
        val lineH = block.maxOf { it.h }.toFloat()
        val letterSet = letters.toHashSet()
        for (m in marks) {
            if (m in inBlock) continue
            // A letter-sized blob too small to grow the block may still be its punctuation (the
            // dot of "!", a full stop).
            if (m in letterSet) {
                if (!bangDots || max(m.w, m.h) * 2 > lineH) continue
                val besideALetter = block.any { b ->
                    b.h * 10 >= lineH * 6 && b.gapTo(m).let { (dx, dy) -> dx * 2 <= lineH && dy * 2 <= lineH }
                }
                if (!besideALetter) continue
            }
            if (block.any { b ->
                    val (dx, dy) = b.gapTo(m)
                    dx <= lineH * across && dy <= lineH * lines && (linked == null || linked(b, m))
                }
            ) {
                inBlock += m
                block += m
            }
        }
        return block
    }

    /**
     * No ink between [a] and [b]: the straight way across the gap between their boxes is all paper
     * (a bubble's outline between them isn't).
     */
    private fun clearBetween(luma: IntArray, width: Int, tone: Tone, a: Blob, b: Blob): Boolean {
        fun ends(aMin: Int, aMax: Int, bMin: Int, bMax: Int): Pair<Int, Int> = when {
            aMax < bMin -> aMax to bMin
            bMax < aMin -> aMin to bMax
            else -> ((max(aMin, bMin) + min(aMax, bMax)) / 2).let { it to it }
        }
        val (x1, x2) = ends(a.minX, a.maxX, b.minX, b.maxX)
        val (y1, y2) = ends(a.minY, a.maxY, b.minY, b.maxY)
        val steps = max(abs(x2 - x1), abs(y2 - y1))
        for (i in 1 until steps) {
            val x = x1 + (x2 - x1) * i / steps
            val y = y1 + (y2 - y1) * i / steps
            val inA = x in a.minX..a.maxX && y in a.minY..a.maxY
            val inB = x in b.minX..b.maxX && y in b.minY..b.maxY
            if (!inA && !inB && tone.isInk(luma[y * width + x])) return false
        }
        return true
    }

    /** Splits the lettering of one bubble into its blocks of text (each with its small marks). */
    private fun textBlocks(big: List<Blob>, all: List<Blob>, minH: Int): List<List<Blob>> {
        val left = big.toMutableSet()
        val out = mutableListOf<List<Blob>>()
        val taken = HashSet<Blob>()
        for (b in big) {
            if (b !in left) continue
            val block = growBlock(b, left.toList(), all.filter { it !in taken }, minH)
            left -= block.toSet()
            taken += block
            out += block
        }
        return out
    }

    /**
     * Whether [shape] is a bubble around its text ([blocks] of letters; [mine] holds the tapped
     * one). Judged whole first. Several bubbles or boxes drawn joined are then judged one by one,
     * each taking the part of the area nearest its own text: all of them good gives the whole
     * shape, only the tapped one good gives just its part.
     */
    private fun judgeBubble(shape: Shape, blocks: List<List<Blob>>, mine: Int, letterH: Int, stats: String): Shape? {
        val mask = shape.mask ?: return null
        val rect = shape.rect
        val all = blocks.flatten()
        val few = all.size <= OUTLINED_LETTERS
        val boxes = blocks.filter { it.isNotEmpty() }.map(::box)
        if (looksLikeBubble(mask, rect, box(all), boxes, letterH, few, shape, "bubble", stats, letters = all)) return shape
        val parts = blocks.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val w = rect.width
        val owner = IntArray(mask.size) { -1 }
        for (y in 0 until rect.height) for (x in 0 until w) {
            if (!mask[y * w + x]) continue
            val px = x + rect.left
            val py = y + rect.top
            var best = Int.MAX_VALUE
            for ((k, bx) in boxes.withIndex()) {
                val d = max(max(0, max(bx.left - px, px - bx.right + 1)), max(0, max(bx.top - py, py - bx.bottom + 1)))
                if (d < best) {
                    best = d
                    owner[y * w + x] = k
                }
            }
        }
        val mineIdx = parts.indexOf(blocks[mine])
        val ok = parts.indices.map { k ->
            val part = BooleanArray(mask.size) { owner[it] == k }
            looksLikeBubble(part, rect, boxes[k], listOf(boxes[k]), letterH, parts[k].size <= OUTLINED_LETTERS, shape, "part $k", stats, ringMask = mask, letters = parts[k])
        }
        if (ok.all { it }) return shape
        if (mineIdx < 0 || !ok[mineIdx]) return null
        return crop(shape, BooleanArray(mask.size) { owner[it] == mineIdx })
    }

    /**
     * How many letters [blobs] hold: bold lettering runs letters together into words, counted by
     * their widths when they are word-shaped (as tall as the letters, at least 2.5 times as wide,
     * and filled like lettering); any other mark (an eye, a mouth's line, a nose) is one.
     */
    private fun letterCount(blobs: List<Blob>, letterH: Int) = blobs.sumOf { b ->
        val word = b.h * 5 >= letterH * 4 && b.h * 4 <= letterH * 5 && b.w * 2 >= b.h * 5 &&
            b.count.toFloat() / (b.w * b.h) in MIN_LETTER_FILL..MAX_LETTER_FILL
        if (word) max(1, (b.w * 5 + letterH * 2) / (letterH * 4)) else 1
    }

    /** Area of the overlap of [a]'s and [b]'s boxes. */
    private fun sharedArea(a: Blob, b: Blob) =
        max(0, min(a.maxX, b.maxX) - max(a.minX, b.minX) + 1) * max(0, min(a.maxY, b.maxY) - max(a.minY, b.minY) + 1)

    /** The text box around [blobs], right and bottom exclusive. */
    private fun box(blobs: List<Blob>) = PixelRect(blobs.minOf { it.minX }, blobs.minOf { it.minY }, blobs.maxOf { it.maxX } + 1, blobs.maxOf { it.maxY } + 1)

    /** [shape] cut down to the pixels of [part] (over the same rectangle). */
    private fun crop(shape: Shape, part: BooleanArray): Shape? {
        val w = shape.rect.width
        val h = shape.rect.height
        var l = w
        var t = h
        var r = -1
        var b = -1
        for (y in 0 until h) for (x in 0 until w) if (part[y * w + x]) {
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
        }
        if (r < 0) return null
        val cw = r - l + 1
        val ch = b - t + 1
        val m = BooleanArray(cw * ch) { part[(t + it / cw) * w + l + it % cw] }
        return Shape(PixelRect(shape.rect.left + l, shape.rect.top + t, shape.rect.left + r + 1, shape.rect.top + b + 1), m).also {
            it.inked = shape.inked
            it.paperMean = shape.paperMean
            it.paperSpread = shape.paperSpread
            it.grain = shape.grain
            it.rows = shape.rows
        }
    }

    /**
     * A bubble is compact (it fills most of each row and column it spans; art and panels leave
     * notches) and its text ([text], right and bottom exclusive) takes a fair share of it, unless it is small.
     */
    private fun looksLikeBubble(
        mask: BooleanArray, rect: PixelRect, text: PixelRect, blocks: List<PixelRect>, letterH: Int, fewLetters: Boolean,
        shape: Shape, label: String, stats: String, ringMask: BooleanArray = mask, letters: List<Blob> = emptyList()
    ): Boolean {
        val tl = text.left
        val tt = text.top
        val tr = text.right
        val tb = text.bottom
        val w = rect.width
        val h = rect.height
        var area = 0
        var rowSpan = 0
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        for (y in 0 until h) {
            var a = -1
            var b = -1
            for (x in 0 until w) if (mask[y * w + x]) {
                area++
                if (a < 0) a = x
                b = x
            }
            if (a >= 0) {
                rowSpan += b - a + 1
                if (a < minX) minX = a
                if (b > maxX) maxX = b
                if (y < minY) minY = y
                maxY = y
            }
        }
        if (area == 0) return false
        var colSpan = 0
        for (x in 0 until w) {
            var a = -1
            var b = -1
            for (y in 0 until h) if (mask[y * w + x]) {
                if (a < 0) a = y
                b = y
            }
            if (a >= 0) colSpan += b - a + 1
        }
        val solidity = area.toFloat() / max(1, max(rowSpan, colSpan))
        val textShare = (tr - tl).toFloat() * (tb - tt) / max(1, area)
        val pw = maxX - minX + 1
        val ph = maxY - minY + 1
        val small = max(pw, ph) <= letterH * SMALL_BUBBLE
        // The text sits in the middle of its bubble (measured from the bubble's centre of mass, so
        // a tail hardly moves it).
        var sx = 0L
        var sy = 0L
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) {
            sx += x
            sy += y
        }
        val cx = rect.left + sx.toFloat() / area
        val cy = rect.top + sy.toFloat() / area
        val offX = abs((tl + tr) / 2f - cx)
        val offY = abs((tt + tb) / 2f - cy)
        val centered = offX <= pw * CENTERED + letterH * 0.5f && offY <= ph * CENTERED + letterH * 0.5f
        // Bubble all round each block of text: a ring just outside it is inside the (whole) shape.
        val d = max(2, (letterH * 0.35f).toInt())
        var surround = 1f
        for (block in blocks) {
            var ring = 0
            var ringIn = 0
            fun ringAt(x: Int, y: Int) {
                ring++
                val mx = x - rect.left
                val my = y - rect.top
                if (mx in 0 until w && my in 0 until h && ringMask[my * w + mx]) ringIn++
            }
            for (x in block.left - d until block.right + d) {
                ringAt(x, block.top - d)
                ringAt(x, block.bottom - 1 + d)
            }
            for (y in block.top - d + 1 until block.bottom - 1 + d) {
                ringAt(block.left - d, y)
                ringAt(block.right - 1 + d, y)
            }
            surround = min(surround, ringIn.toFloat() / max(1, ring))
        }
        // Text running across two bubbles drawn joined has their notch inside its box, and a word
        // written down the page leans out of its box in a narrow burst: then each letter must
        // have bubble all round it instead.
        var letterRing = 0f
        if (surround < MIN_TEXT_SURROUND && letters.size >= 2) {
            var ring = 0
            var ringIn = 0
            for (b in letters) {
                for (x in b.minX - d..b.maxX + d) for (y in intArrayOf(b.minY - d, b.maxY + d)) {
                    ring++
                    val mx = x - rect.left
                    val my = y - rect.top
                    if (mx in 0 until w && my in 0 until h && ringMask[my * w + mx]) ringIn++
                }
                for (y in b.minY - d + 1 until b.maxY + d) for (x in intArrayOf(b.minX - d, b.maxX + d)) {
                    ring++
                    val mx = x - rect.left
                    val my = y - rect.top
                    if (mx in 0 until w && my in 0 until h && ringMask[my * w + mx]) ringIn++
                }
            }
            letterRing = ringIn.toFloat() / max(1, ring)
            if (letterRing >= MIN_LETTER_SURROUND) surround = letterRing
        }
        // A whole panel of flat colour fills its box like a caption box does, but a box is drawn
        // round its text: a panel leaves it a small share. Open, uneven paper is left to show its
        // lettering only (a see-through cloud over faded art), never the area, so it isn't vetoed.
        val open = shape.inked < OPEN_INKED && shape.paperSpread > OPEN_SPREAD
        val panel = !open && area >= pw.toLong() * ph * PANEL_FILL && textShare < PANEL_TEXT_SHARE &&
            min(pw, ph) >= min(letterH * PANEL_SIDE, ((pageShortSide.get() ?: Int.MAX_VALUE) * PANEL_PAGE).toInt())
        val ok = solidity >= MIN_SOLIDITY && (textShare >= MIN_TEXT_SHARE || small) && !panel &&
            centered && surround >= MIN_TEXT_SURROUND && (!fewLetters || shape.inked >= MIN_INKED || shape.soft)
        debug?.invoke(
            "$label ${rect.left + minX},${rect.top + minY},${rect.left + maxX + 1},${rect.top + maxY + 1} " +
                "solidity=%.2f text=%.2f small=$small panel=$panel centered=$centered surround=%.2f (letters %.2f) inked=%.2f paper=%.0f±%.1f letter=$letterH $stats ok=$ok"
                    .format(solidity, textShare, surround, letterRing, shape.inked, shape.paperMean, shape.paperSpread)
        )
        return ok
    }

    /** How many lines of at least three letters' width [letters] make (letters whose middles share a height). */
    private fun textRows(letters: List<Blob>, letterH: Int): Int {
        var rows = 0
        val left = letters.sortedBy { it.minY + it.maxY }.toMutableList()
        while (left.isNotEmpty()) {
            val c = (left[0].minY + left[0].maxY) / 2f
            val row = left.filter { abs((it.minY + it.maxY) / 2f - c) <= letterH * 0.45f }
            // Three letters, or bold words running as wide.
            if (row.size >= 3 || row.sumOf { it.w } >= letterH * 3) rows++
            left.removeAll(row.toSet())
        }
        return rows
    }

    /** The letters sharing a line (or, for vertical text, a column) with another, whichever holds more. */
    private fun linedLetters(letters: List<Blob>, letterH: Int): List<Blob> {
        fun lined(vertical: Boolean) = letters.filter { a ->
            letters.any { b ->
                b !== a && if (vertical) {
                    val ac = (a.minX + a.maxX) / 2f
                    val bc = (b.minX + b.maxX) / 2f
                    abs(ac - bc) <= letterH * 0.6f && max(0, max(b.minY - a.maxY, a.minY - b.maxY)) <= letterH * GAP_ACROSS
                } else {
                    val ac = (a.minY + a.maxY) / 2f
                    val bc = (b.minY + b.maxY) / 2f
                    abs(ac - bc) <= letterH * 0.45f && max(0, max(b.minX - a.maxX, a.minX - b.maxX)) <= letterH * GAP_ACROSS
                }
            }
        }
        // A word alone on its line (bubble text is often one word per line) is a line of text.
        val words = letters.filter { it.w >= it.h * WORD_BLOB_WIDTH && it.count * 10 >= it.w * it.h * 4 }
        val across = (lined(false) + words).distinct()
        val down = lined(true)
        return if (down.size > across.size) down else across
    }

    /**
     * Lettering, not marks in the art: letters of about one size, most of them sharing a line (or,
     * for vertical text, a column) with another.
     */
    private fun looksLikeLettering(letters: List<Blob>, letterH: Int): Boolean {
        if (letters.size <= 2) return true // An ellipsis, "?!", one short word: judged by its bubble.
        val even = letters.count { it.h >= letterH * SIZE_LOW && it.h <= letterH * SIZE_HIGH }
        if (even < letters.size * MIN_EVEN_SIZED) {
            debug?.invoke("uneven letters $even/${letters.size}")
            return false
        }
        val lined = linedLetters(letters, letterH).size.toFloat() / letters.size
        if (lined < MIN_IN_LINES) debug?.invoke("letters not in lines %.2f".format(lined))
        return lined >= MIN_IN_LINES
    }

    /**
     * A few blobs ("HEY!", "N…", "?!") must read as one word: on one line, close together, with
     * at least one blob shaped like lettering. Two eyes, a fold or a strand of hair don't.
     */
    private fun looksLikeAWord(
        block: List<Blob>, big: List<Blob>, letterH: Int, maxBlobFill: Float = WORD_BLOB_FILL,
        lonePunctuation: Boolean = false
    ): Boolean {
        // A bubble holding just "!" or "?": one mark with its dot under it. Only in a clean bubble;
        // in the art a stroke with a speck under it is too common.
        if (lonePunctuation && big.size == 1) {
            val b = big[0]
            // A comic font's "!" may be a fat wedge, as wide as it is tall.
            if (b.h >= b.w && hasDotUnder(b, block) && b.count.toFloat() / (b.w * b.h) <= 0.9f &&
                block.none { it !== b && !isDotUnder(it, b) && max(it.w, it.h) * 4 > b.h }
            ) return true
        }
        val line = big.maxOf { it.maxY } - big.minOf { it.minY } + 1
        if (line > letterH * 1.5f) {
            // Written down the page: letters one under another ("G / A / H / !").
            if (verticalWord(big, letterH, maxBlobFill)) return true
            // Stacked: two or three words, one under the other and centred ("SO / PLEASE.").
            val words = big.filter { it.w * 10 >= it.h * 12 }
            if (words.size >= 2 && words.size + 1 >= big.size) {
                val centre = (words[0].minX + words[0].maxX) / 2f
                val rows = words.sortedBy { it.minY }
                return words.all { abs((it.minX + it.maxX) / 2f - centre) <= letterH * 1.2f } &&
                    (1 until rows.size).all { rows[it].minY - rows[it - 1].maxY <= letterH } &&
                    words.all { it.count.toFloat() / (it.w * it.h) <= maxBlobFill }
            }
            // Or lines of separate letters ("AMAZ- / ING…"), each line a word.
            return stackedLines(block, big, letterH, maxBlobFill)
        }
        val sorted = block.sortedBy { it.minX }
        for (i in 1 until sorted.size) {
            val gap = sorted[i].minX - sorted.subList(0, i).maxOf { it.maxX }
            if (gap > letterH * 0.8f) return false
        }
        val width = block.maxOf { it.maxX } - block.minOf { it.minX } + 1
        if (width < letterH * 1.2f) return false // One mark alone, not even "N…" or "?!".
        // Letters are about as wide as tall or wider (words); not long thin strokes, except an
        // exclamation mark (a bar with its dot under it).
        return big.all { b ->
            val bang = b.h >= b.w * 2 && hasDotUnder(b, block)
            (b.w * 10 >= b.h * 4 || bang) && b.count.toFloat() / (b.w * b.h) <= if (bang) 0.9f else maxBlobFill
        }
    }

    /**
     * Letters written down the page: two or more of even height, each under the last (a slant is
     * fine), shaped like letters (not strokes), close together.
     */
    private fun verticalWord(big: List<Blob>, letterH: Int, maxBlobFill: Float): Boolean {
        if (big.size < 2) return false
        val column = big.sortedBy { it.minY }
        for ((i, b) in column.withIndex()) {
            if (b.h < letterH * 0.6f || b.h > letterH * 1.5f || b.w * 10 < b.h * 4) return false
            if (b.count.toFloat() / (b.w * b.h) > maxBlobFill) return false
            if (i == 0) continue
            val a = column[i - 1]
            if (b.minY - a.maxY - 1 > letterH * 0.8f) return false
            if (abs((a.minX + a.maxX) - (b.minX + b.maxX)) > letterH * 1.2f) return false
            // One under another, not side by side.
            if (min(a.maxY, b.maxY) - max(a.minY, b.minY) > min(a.h, b.h) / 3) return false
        }
        return true
    }

    /**
     * Two or three short lines one under the other, centred, each one reading as a word: letters
     * of even height side by side ("I" may be a bare bar), the line at least a word wide.
     */
    private fun stackedLines(block: List<Blob>, big: List<Blob>, letterH: Int, maxBlobFill: Float): Boolean {
        if (big.any { it.h < letterH * 0.6f || it.h > letterH * 1.5f }) return false
        val lines = ArrayList<MutableList<Blob>>()
        for (b in big.sortedBy { it.minY }) {
            val mid = (b.minY + b.maxY) / 2
            val line = lines.lastOrNull()
            if (line != null && mid <= line.maxOf { it.maxY }) line += b else lines += mutableListOf(b)
        }
        if (lines.size !in 2..3) return false
        // Small marks (dots, commas, a hyphen) go with the line they sit on.
        for (m in block) {
            if (m in big) continue
            val mid = (m.minY + m.maxY) / 2
            val line = lines.firstOrNull { l -> mid >= l.minOf { it.minY } - 1 && mid <= l.maxOf { it.maxY } + 1 } ?: return false
            line += m
        }
        val centre = lines[0].let { (it.minOf { b -> b.minX } + it.maxOf { b -> b.maxX }) / 2f }
        for ((i, line) in lines.withIndex()) {
            val sorted = line.sortedBy { it.minX }
            var right = sorted[0].maxX
            for (b in sorted.drop(1)) {
                if (b.minX - right > letterH * 0.8f) return false
                right = max(right, b.maxX)
            }
            val left = sorted[0].minX
            if (right - left + 1 < letterH * 1.2f) return false
            if (abs((left + right) / 2f - centre) > letterH * 1.2f) return false
            if (i > 0 && line.minOf { it.minY } - lines[i - 1].maxOf { it.maxY } > letterH) return false
            val letters = line.filter { it in big }
            val shaped = letters.filter { it.w * 10 >= it.h * 4 }
            if (shaped.isEmpty() || shaped.any { it.count.toFloat() / (it.w * it.h) > maxBlobFill }) return false
            // A bare bar ("I") at most once per line.
            if (letters.size - shaped.size > 1) return false
        }
        return true
    }

    /** [d] is the dot of "!" or "?" drawn under [b]. */
    private fun isDotUnder(d: Blob, b: Blob): Boolean =
        d !== b && d.minY > b.maxY && d.minY - b.maxY <= max(2, b.h / 2) &&
            abs((d.minX + d.maxX) - (b.minX + b.maxX)) <= max(b.w, d.w) * 2 && max(d.w, d.h) <= b.h / 2

    private fun hasDotUnder(b: Blob, block: List<Blob>): Boolean = block.any { isDotUnder(it, b) }

    /** Letter-sized blobs darker than the bubble tone, ringed by it, within [radius] of the seed. */
    private fun lettersAround(
        luma: IntArray, width: Int, height: Int, sx: Int, sy: Int, radius: Int,
        tone: Tone, minH: Int, maxH: Int,
        /** Replaces the paper-ring test; blobs then keep their pixels. */
        accept: ((Blob) -> Boolean)? = null
    ): List<Blob> {
        val x0 = (sx - radius).coerceAtLeast(0)
        val x1 = (sx + radius).coerceAtMost(width - 1)
        val y0 = (sy - radius).coerceAtLeast(0)
        val y1 = (sy + radius).coerceAtMost(height - 1)
        // Blobs are followed at most this far past the window: anything bigger is art anyway.
        val margin = (maxH * MAX_WORD_WIDTH).toInt() + 2
        val fx0 = (x0 - margin).coerceAtLeast(0)
        val fx1 = (x1 + margin).coerceAtMost(width - 1)
        val fy0 = (y0 - margin).coerceAtLeast(0)
        val fy1 = (y1 + margin).coerceAtMost(height - 1)
        val seen = BooleanArray(width * height)
        val stack = IntArray(width * height)
        val out = mutableListOf<Blob>()
        val squeezed = mutableListOf<Blob>()
        val pixels = if (accept != null) IntArray(maxH * (maxH * MAX_WORD_WIDTH).toInt() + 16) else null
        for (y in y0..y1) {
            for (x in x0..x1) {
                val start = y * width + x
                if (seen[start] || !tone.isInk(luma[start])) continue
                // 8-connected fill of one dark blob (it may extend past the window).
                var top = 0
                stack[top++] = start
                seen[start] = true
                val blob = Blob(x, y, x, y, 0)
                var tooBig = false
                while (top > 0) {
                    val p = stack[--top]
                    val px = p % width
                    val py = p / width
                    if (pixels != null && blob.count < pixels.size) pixels[blob.count] = p
                    if (luma[p] < blob.darkest) blob.darkest = luma[p]
                    blob.count++
                    if (px < blob.minX) blob.minX = px
                    if (px > blob.maxX) blob.maxX = px
                    if (py < blob.minY) blob.minY = py
                    if (py > blob.maxY) blob.maxY = py
                    if (blob.h > maxH || blob.w > maxH * MAX_WORD_WIDTH) {
                        // Art: stop following it here (its other pixels stay unseen and unused).
                        tooBig = true
                        break
                    }
                    for (dy in -1..1) {
                        val ny = py + dy
                        if (ny < fy0 || ny > fy1) continue
                        for (dx in -1..1) {
                            val nx = px + dx
                            if (nx < fx0 || nx > fx1) continue
                            val q = ny * width + nx
                            if (!seen[q] && tone.isInk(luma[q])) {
                                seen[q] = true
                                stack[top++] = q
                            }
                        }
                    }
                }
                if (tooBig) {
                    // Mark the rest of this dark area seen so it isn't started again from inside the
                    // window (only there can a blob start; parts it reaches only from outside
                    // start again, and are found too big again).
                    markArea(luma, width, stack, top, seen, tone, x0, y0, x1, y1)
                    continue
                }
                if (blob.h < minH) continue
                if (blob.w > blob.h * MAX_WORD_WIDTH) continue
                if (pixels != null && accept != null) {
                    blob.pixels = pixels.copyOf(min(blob.count, pixels.size))
                    if (accept(blob)) out += blob
                    continue
                }
                if (!onPaper(luma, width, height, blob, tone)) {
                    if (onPaper(luma, width, height, blob, tone, tight = true)) squeezed += blob
                    continue
                }
                out += blob
            }
        }
        // A letter squeezed between two letters of its line ("I N G"), or between the lines above
        // and below it in tightly set bold lettering ("FOR A" between "SMART" and "TALKING"), is
        // lettering too. It is shaped like one: hatching (blush, shading) is thin slanted strokes
        // side by side.
        for (b in squeezed) {
            if (b.w * 2 < b.h || b.count.toFloat() / (b.w * b.h) < MIN_LETTER_FILL) continue
            fun beside(o: Blob, left: Boolean): Boolean {
                val overlap = min(o.maxY, b.maxY) - max(o.minY, b.minY) + 1
                if (overlap < min(o.h, b.h) * 0.6f || o.h < b.h * 0.6f || o.h > b.h * 1.6f) return false
                val gap = if (left) b.minX - o.maxX else o.minX - b.maxX
                return gap in 1..max(2, b.h / 2)
            }
            fun stacked(o: Blob, above: Boolean): Boolean {
                val overlap = min(o.maxX, b.maxX) - max(o.minX, b.minX) + 1
                if (overlap < min(o.w, b.w) / 2 || o.h < b.h * 0.6f || o.h > b.h * 1.6f) return false
                val gap = if (above) b.minY - o.maxY else o.minY - b.maxY
                return gap in 1..max(2, b.h / 2)
            }
            if ((out.any { beside(it, true) } && out.any { beside(it, false) }) ||
                (out.any { stacked(it, true) } && out.any { stacked(it, false) })
            ) out += b
        }
        return out
    }

    /** Finishes flooding a dark area whose fill was cut short (its pending pixels are on [stack]). */
    private fun markArea(
        luma: IntArray, width: Int, stack: IntArray, startTop: Int, seen: BooleanArray, tone: Tone,
        fx0: Int, fy0: Int, fx1: Int, fy1: Int
    ) {
        var top = startTop
        while (top > 0) {
            val p = stack[--top]
            val px = p % width
            val py = p / width
            for (dy in -1..1) {
                val ny = py + dy
                if (ny < fy0 || ny > fy1) continue
                for (dx in -1..1) {
                    val nx = px + dx
                    if (nx < fx0 || nx > fx1) continue
                    val q = ny * width + nx
                    if (!seen[q] && tone.isInk(luma[q])) {
                        seen[q] = true
                        stack[top++] = q
                    }
                }
            }
        }
    }

    /**
     * Whether a blob sits in a bubble: the ring a little outside its box is bubble tone or other
     * lettering, not the mixed tones of shaded or coloured art, and at least partly bubble tone.
     */
    private fun onPaper(luma: IntArray, width: Int, height: Int, b: Blob, tone: Tone, tight: Boolean = false): Boolean {
        val d = max(1, b.h / 4)
        var light = 0
        var ink = 0
        var total = 0
        fun at(x: Int, y: Int) {
            if (x < 0 || y < 0 || x >= width || y >= height) return
            total++
            val v = luma[y * width + x]
            if (tone.isPaper(v)) light++ else if (tone.isInk(v)) ink++
        }
        for (x in b.minX - d..b.maxX + d) {
            at(x, b.minY - d)
            at(x, b.maxY + d)
        }
        for (y in b.minY - d + 1 until b.maxY + d) {
            at(b.minX - d, y)
            at(b.maxX + d, y)
        }
        if (total == 0) return false
        val clean = (light + ink).toFloat() / total
        // A letter set tight between its neighbours ("I N G") has their ink on its ring, but no
        // mid tones: only paper and ink.
        val minLight = if (tight && clean >= TIGHT_RING_CLEAN) TIGHT_RING_LIGHT else MIN_RING_LIGHT
        return clean >= MIN_RING_CLEAN && light.toFloat() / total >= minLight
    }

    /**
     * The area of bubble tone flooded from the paper in the seed box ([sl]..[sb], the tapped
     * letter), when it closes within [reach] of the text box ([l]..[b]). Where it runs on through
     * a join no wider than about 2×[neck] (a gutter the bubble breaks into, a gap in its outline),
     * it is cut there; dark marks up to [hole] tall inside it (lettering) count as bubble for that.
     * Null when it stays open (sky, a white panel).
     */
    private fun closedBubbleAround(
        luma: IntArray, width: Int, height: Int, tone: Tone,
        l: Int, t: Int, r: Int, b: Int, sl: Int, st: Int, sr: Int, sb: Int,
        reach: Int, neck: Int, outline: Int, strip: Int, hole: Int, maxSpread: Float, retry: Boolean = true
    ): Shape? {
        val x0 = (l - reach).coerceAtLeast(0)
        val y0 = (t - reach).coerceAtLeast(0)
        val x1 = (r + reach).coerceAtMost(width - 1)
        val y1 = (b + reach).coerceAtMost(height - 1)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        // Window edges that aren't the page's own: reaching one means the area runs on.
        val openL = x0 > 0
        val openT = y0 > 0
        val openR = x1 < width - 1
        val openB = y1 < height - 1
        fun atOpenEdge(x: Int, y: Int) = (openL && x == 0) || (openT && y == 0) || (openR && x == w - 1) || (openB && y == h - 1)

        // Flood the bubble tone from the paper between the letters.
        val region = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        for (y in max(st, y0)..min(sb, y1)) for (x in max(sl, x0)..min(sr, x1)) {
            val i = (y - y0) * w + (x - x0)
            if (!region[i] && tone.isPaper(luma[y * width + x])) {
                region[i] = true
                stack[top++] = i
            }
        }
        if (top == 0) {
            debug?.invoke("no bubble tone between the letters")
            return null
        }
        var open = false
        while (top > 0) {
            val p = stack[--top]
            val px = p % w
            val py = p / w
            if (atOpenEdge(px, py)) open = true
            if (px > 0) top = pushTone(p - 1, px - 1, py, x0, y0, width, luma, tone, region, stack, top)
            if (px < w - 1) top = pushTone(p + 1, px + 1, py, x0, y0, width, luma, tone, region, stack, top)
            if (py > 0) top = pushTone(p - w, px, py - 1, x0, y0, width, luma, tone, region, stack, top)
            if (py < h - 1) top = pushTone(p + w, px, py + 1, x0, y0, width, luma, tone, region, stack, top)
        }
        debugMask?.invoke("flood open=$open", x0, y0, w, region)
        if (open && retry && (openL || openT || openR || openB)) {
            // Boxes or bubbles drawn joined run further than one block of text reaches: look
            // wider before cutting the area at a narrow join.
            return closedBubbleAround(
                luma, width, height, tone, l, t, r, b, sl, st, sr, sb,
                reach * WIDER_REACH, neck, outline, strip, hole, maxSpread, retry = false
            )
        }
        val inside = if (!open) region else cutAtNeck(
            region, w, h, neck, hole, sl - x0, st - y0, sr - x0, sb - y0, openL, openT, openR, openB, ::atOpenEdge
        )
        if (inside == null) {
            debug?.invoke("stays open past a neck of $neck")
            return null
        }
        if (open) debugMask?.invoke("cut", x0, y0, w, inside)
        val fill = flatFill(luma, width, inside, w, h, x0, y0, maxSpread)
        val (mean, spread, grain) = fill ?: return null
        val page = BooleanArray(width * height)
        var minX = sr
        var minY = sb
        var maxX = sl
        var maxY = st
        for (y in 0 until h) for (x in 0 until w) if (inside[y * w + x]) {
            page[(y + y0) * width + x + x0] = true
            if (x + x0 < minX) minX = x + x0
            if (x + x0 > maxX) maxX = x + x0
            if (y + y0 < minY) minY = y + y0
            if (y + y0 > maxY) maxY = y + y0
        }
        minX = max(0, min(minX, sl)); minY = max(0, min(minY, st))
        maxX = min(width - 1, max(maxX, sr)); maxY = min(height - 1, max(maxY, sb))
        // Narrow parts of the area are trimmed away except round the text (all of it: a word
        // written down a narrow burst has narrow paper round each letter).
        return bubbleShape(luma, width, height, tone, page, minX, minY, maxX, maxY, outline, strip,
            min(l, sl - (sb - st)), min(t, st - (sb - st)), max(r, sr + (sb - st)), max(b, sb + (sb - st)))
            .also {
                // On the negative (a dark bubble), the art round it is "ink" when it is lighter than
                // the bubble by a clear step: a dark bubble on mid-grey art has no light ring round it.
                it.inked = inkedEdge(luma, width, inside, w, h, x0, y0, outline + 1)
                it.inkedLoose = if (onNegative.get() == true) {
                    inkedEdge(luma, width, inside, w, h, x0, y0, outline + 1, max(OUTLINE_INK, mean.toInt() - DARK_EDGE_STEP))
                } else it.inked
                it.paper = page
                it.paperMean = mean.toFloat()
                it.paperSpread = spread
                it.grain = grain
            }
    }

    /**
     * Mean and spread of the paper in [inside] when it is filled flat (a bubble is; shaded art and
     * textures that pass for its tone aren't), else null. Pixels touching the lettering or
     * outline are left out (anti-aliasing greys them). A soft gradient (a glowing bubble) is
     * allowed some spread, but not pixel-to-pixel grain.
     */
    private fun flatFill(luma: IntArray, width: Int, inside: BooleanArray, w: Int, h: Int, x0: Int, y0: Int, maxSpread: Float): Triple<Double, Float, Float>? {
        var n = 0
        var sum = 0.0
        var sumSq = 0.0
        var rough = 0L
        for (y in 1 until h - 1) for (x in 1 until w - 1) if (inside[y * w + x] && inside[y * w + x - 1] &&
            inside[y * w + x + 1] && inside[(y - 1) * w + x] && inside[(y + 1) * w + x]
        ) {
            val at = (y + y0) * width + x + x0
            val v = luma[at]
            n++
            sum += v
            sumSq += v.toDouble() * v
            rough += abs(v - luma[at + 1]) + abs(v - luma[at + width])
        }
        if (n == 0) return null
        val mean = sum / n
        val spread = kotlin.math.sqrt(max(0.0, sumSq / n - mean * mean)).toFloat()
        val grain = rough.toFloat() / (2 * n)
        val spreadLimit = if (grain <= SMOOTH_GRAIN) maxSpread * GRADIENT_SPREAD else maxSpread
        // An unlimited spread (a screentone fill) isn't held to any flatness.
        if (maxSpread.isFinite() && (spread > spreadLimit || grain > MAX_TEXTURED_GRAIN)) {
            debug?.invoke("fill too uneven: spread=%.1f grain=%.2f".format(spread, grain))
            return null
        }
        return Triple(mean, spread, grain)
    }

    /**
     * Share of the pixels round [shape]'s flooded paper (lettering filled in) that are a thin band
     * of ink with paper again within [depth] behind it. On the negative of a dark bubble that is
     * the white line round it, with its black line or the art right behind; a panel's white
     * gutter, or the page round dark art, is wider. Paper right at the edge (where the area was
     * cut from what it runs into) isn't a ring.
     */
    private fun thinLightRing(luma: IntArray, width: Int, height: Int, tone: Tone, shape: Shape, depth: Int): Float {
        val paper = shape.paper ?: return 0f
        val r = shape.rect
        val pad = depth + 2
        val x0 = max(0, r.left - pad)
        val y0 = max(0, r.top - pad)
        val x1 = min(width - 1, r.right - 1 + pad)
        val y1 = min(height - 1, r.bottom - 1 + pad)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val filled = BooleanArray(w * h) { paper[(it / w + y0) * width + it % w + x0] }
        fillHoles(filled, w, h)
        val near = chessDistance(w, h, border = false) { filled[it] }
        val behind = chessDistance(w, h, border = false) {
            near[it] >= 2 && tone.isPaper(luma[(it / w + y0) * width + it % w + x0])
        }
        var edge = 0
        var ringed = 0
        for (i in 0 until w * h) {
            if (near[i] != 1) continue
            edge++
            if (!tone.isPaper(luma[(i / w + y0) * width + i % w + x0]) && behind[i] <= depth) ringed++
        }
        return if (edge == 0) 0f else ringed.toFloat() / edge
    }

    /**
     * How much of the edge of [inside] (letters filled in) is a dark outline: for each step off its
     * edge, whether a near-black pixel lies within [depth] further out.
     */
    private fun inkedEdge(luma: IntArray, width: Int, inside: BooleanArray, w: Int, h: Int, x0: Int, y0: Int, depth: Int, inkBelow: Int = OUTLINE_INK): Float {
        val filled = inside.copyOf()
        fillHoles(filled, w, h)
        var edges = 0
        var dark = 0
        val dirs = intArrayOf(-1, 0, 1, 0, 0, -1, 0, 1)
        for (y in 0 until h) for (x in 0 until w) {
            if (!filled[y * w + x]) continue
            for (k in 0 until 4) {
                val dx = dirs[k * 2]
                val dy = dirs[k * 2 + 1]
                val nx = x + dx
                val ny = y + dy
                if (nx !in 0 until w || ny !in 0 until h || filled[ny * w + nx]) continue
                edges++
                for (d in 1..depth) {
                    val px = x + dx * d
                    val py = y + dy * d
                    if (px !in 0 until w || py !in 0 until h) break
                    if (luma[(py + y0) * width + px + x0] < inkBelow) {
                        dark++
                        break
                    }
                }
            }
        }
        return if (edges == 0) 0f else dark.toFloat() / edges
    }

    private fun pushTone(
        q: Int, qx: Int, qy: Int, x0: Int, y0: Int, width: Int, luma: IntArray, tone: Tone,
        region: BooleanArray, stack: IntArray, top: Int
    ): Int {
        if (region[q] || !tone.isPaper(luma[(qy + y0) * width + qx + x0])) return top
        region[q] = true
        stack[top] = q
        return top + 1
    }

    /**
     * Separates the bubble from what it runs into: finds the least shrinking of [region] (up to
     * [neck]) after which the part around the text no longer reaches an open edge, then grows that
     * part back inside [region]. Null when even [neck] doesn't close it.
     */
    private fun cutAtNeck(
        region: BooleanArray, w: Int, h: Int, neck: Int, hole: Int,
        tl: Int, tt: Int, tr: Int, tb: Int,
        openL: Boolean, openT: Boolean, openR: Boolean, openB: Boolean,
        atOpenEdge: (Int, Int) -> Boolean
    ): BooleanArray? {
        // Lettering leaves holes in the paper; filled in, the paper between lines of text isn't
        // taken for a narrow join.
        val filled = region.copyOf()
        fillSmallHoles(filled, w, h, hole, hole * MAX_WORD_WIDTH.toInt())
        val dist = distanceInside(filled, w, h, openL, openT, openR, openB)
        val core = BooleanArray(w * h)
        val stack = IntArray(w * h)

        /** Floods the part around the text shrunk by [rad]; true when it stays closed. */
        fun closesAt(rad: Int): Boolean? {
            core.fill(false)
            var top = 0
            val m = rad + 2
            for (y in max(0, tt - m)..min(h - 1, tb + m)) for (x in max(0, tl - m)..min(w - 1, tr + m)) {
                val i = y * w + x
                if (dist[i] > rad && !core[i]) {
                    core[i] = true
                    stack[top++] = i
                }
            }
            if (top == 0) return null // The margin is thinner than the join: can't tell them apart.
            while (top > 0) {
                val p = stack[--top]
                val px = p % w
                val py = p / w
                if (atOpenEdge(px, py)) return false
                if (px > 0 && !core[p - 1] && dist[p - 1] > rad) { core[p - 1] = true; stack[top++] = p - 1 }
                if (px < w - 1 && !core[p + 1] && dist[p + 1] > rad) { core[p + 1] = true; stack[top++] = p + 1 }
                if (py > 0 && !core[p - w] && dist[p - w] > rad) { core[p - w] = true; stack[top++] = p - w }
                if (py < h - 1 && !core[p + w] && dist[p + w] > rad) { core[p + w] = true; stack[top++] = p + w }
            }
            return true
        }

        // Shrinking more only ever separates more, so the least width that closes is found by halving.
        if (closesAt(neck) != true) return null
        var lo = 1
        var hi = neck
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (closesAt(mid) == true) hi = mid else lo = mid + 1
        }
        val rad = lo
        closesAt(rad)
        // Grow back inside the region, a little further than it shrank (keeps a tail's stub).
        val back = IntArray(w * h) { -1 }
        var head = 0
        var tail = 0
        for (i in core.indices) if (core[i]) {
            back[i] = 0
            stack[tail++] = i
        }
        val limit = rad + 1
        while (head < tail) {
            val p = stack[head++]
            val d = back[p]
            if (d >= limit) continue
            val px = p % w
            val py = p / w
            if (px > 0 && filled[p - 1] && back[p - 1] < 0) { back[p - 1] = d + 1; stack[tail++] = p - 1 }
            if (px < w - 1 && filled[p + 1] && back[p + 1] < 0) { back[p + 1] = d + 1; stack[tail++] = p + 1 }
            if (py > 0 && filled[p - w] && back[p - w] < 0) { back[p - w] = d + 1; stack[tail++] = p - w }
            if (py < h - 1 && filled[p + w] && back[p + w] < 0) { back[p + w] = d + 1; stack[tail++] = p + w }
        }
        return BooleanArray(w * h) { back[it] >= 0 && region[it] }
    }

    /**
     * Marks as part of [mask] each enclosed area outside it no bigger than [maxH]×[maxW] (letters
     * inside the paper); bigger ones (a bubble's outline ringed by paper, art) stay out.
     */
    private fun fillSmallHoles(mask: BooleanArray, w: Int, h: Int, maxH: Int, maxW: Int) {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val pixels = IntArray(w * h)
        for (start in mask.indices) {
            if (mask[start] || seen[start]) continue
            var top = 0
            var n = 0
            stack[top++] = start
            seen[start] = true
            var minX = w; var maxX = -1; var minY = h; var maxY = -1
            var edge = false
            while (top > 0) {
                val p = stack[--top]
                pixels[n++] = p
                val px = p % w
                val py = p / w
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
                if (px == 0 || py == 0 || px == w - 1 || py == h - 1) edge = true
                if (px > 0 && !mask[p - 1] && !seen[p - 1]) { seen[p - 1] = true; stack[top++] = p - 1 }
                if (px < w - 1 && !mask[p + 1] && !seen[p + 1]) { seen[p + 1] = true; stack[top++] = p + 1 }
                if (py > 0 && !mask[p - w] && !seen[p - w]) { seen[p - w] = true; stack[top++] = p - w }
                if (py < h - 1 && !mask[p + w] && !seen[p + w]) { seen[p + w] = true; stack[top++] = p + w }
            }
            if (!edge && maxY - minY < maxH && maxX - minX < maxW) for (k in 0 until n) mask[pixels[k]] = true
        }
    }

    /**
     * City-block distance from each [region] pixel to the nearest pixel outside it (0 outside).
     * Beyond an open window edge the area may go on, so that edge doesn't count as its border.
     */
    private fun distanceInside(
        region: BooleanArray, w: Int, h: Int,
        openL: Boolean, openT: Boolean, openR: Boolean, openB: Boolean
    ): IntArray {
        val big = w + h
        val d = IntArray(w * h) { if (region[it]) big else 0 }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (d[i] == 0) continue
            val up = if (y > 0) d[i - w] else if (openT) big else 0
            val left = if (x > 0) d[i - 1] else if (openL) big else 0
            d[i] = min(d[i], min(up, left) + 1)
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x
            if (d[i] == 0) continue
            val down = if (y < h - 1) d[i + w] else if (openB) big else 0
            val right = if (x < w - 1) d[i + 1] else if (openR) big else 0
            d[i] = min(d[i], min(down, right) + 1)
        }
        return d
    }

    /**
     * Cuts the bubble out: the filled area ([inside]), everything it encloses (the lettering),
     * then [outline] steps outward over darker pixels (the outline stroke) and one more for
     * smooth edges.
     */
    private fun bubbleShape(
        luma: IntArray, width: Int, height: Int, tone: Tone, inside: BooleanArray,
        minX: Int, minY: Int, maxX: Int, maxY: Int, outline: Int,
        strip: Int, textL: Int, textT: Int, textR: Int, textB: Int
    ): Shape {
        val grow = outline + 1
        val x0 = (minX - grow - 1).coerceAtLeast(0)
        val y0 = (minY - grow - 1).coerceAtLeast(0)
        val x1 = (maxX + grow + 1).coerceAtMost(width - 1)
        val y1 = (maxY + grow + 1).coerceAtMost(height - 1)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        var mask = BooleanArray(w * h) { inside[(y0 + it / w) * width + x0 + it % w] }
        // Lettering first (so the paper between lines of text isn't mistaken for a narrow strip),
        // then the gutters the bubble opens into are trimmed, and anything enclosed filled again.
        fillHoles(mask, w, h)
        mask = withoutStrips(mask, w, h, strip, textL - x0, textT - y0, textR - x0, textB - y0)
        fillHoles(mask, w, h)

        // Take in the outline: grow over darker pixels, then once more over anything.
        for (step in 0..outline) {
            val last = step == outline
            val next = mask.copyOf()
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (mask[i]) continue
                if (!last && !tone.isInk(luma[(y0 + y) * width + x0 + x])) continue
                if ((x > 0 && mask[i - 1]) || (x < w - 1 && mask[i + 1]) ||
                    (y > 0 && mask[i - w]) || (y < h - 1 && mask[i + w])
                ) next[i] = true
            }
            mask = next
        }

        var l = w
        var t = h
        var r = -1
        var b = -1
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) {
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
        }
        val cw = r - l + 1
        val ch = b - t + 1
        val cropped = BooleanArray(cw * ch) { mask[(t + it / cw) * w + l + it % cw] }
        return Shape(PixelRect(x0 + l, y0 + t, x0 + r + 1, y0 + b + 1), cropped)
    }

    /** Marks whatever the outside of [mask] can't reach as part of it (enclosed lettering). */
    private fun fillHoles(mask: BooleanArray, w: Int, h: Int) {
        val outside = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        fun seed(i: Int) {
            if (!mask[i] && !outside[i]) {
                outside[i] = true
                stack[top++] = i
            }
        }
        for (x in 0 until w) {
            seed(x)
            seed((h - 1) * w + x)
        }
        for (y in 0 until h) {
            seed(y * w)
            seed(y * w + w - 1)
        }
        while (top > 0) {
            val p = stack[--top]
            val px = p % w
            val py = p / w
            if (px > 0) seed(p - 1)
            if (px < w - 1) seed(p + 1)
            if (py > 0) seed(p - w)
            if (py < h - 1) seed(p + w)
        }
        for (i in mask.indices) if (!outside[i]) mask[i] = true
    }

    /**
     * Trims narrow runs of paper (gutters the bubble opens into) off [mask]: shrinks it by
     * [strip], keeps the part around the text, and grows that back a little further than it
     * shrank, so a bubble's tail keeps a stub.
     */
    private fun withoutStrips(mask: BooleanArray, w: Int, h: Int, strip: Int, tl: Int, tt: Int, tr: Int, tb: Int): BooleanArray {
        // Shrinking by [strip] 8-neighbour steps keeps the pixels more than [strip] from the outside
        // (the image border counts as outside).
        val toOutside = chessDistance(w, h, border = true) { !mask[it] }
        val core = BooleanArray(w * h) { toOutside[it] > strip }
        // The shrunk part touching the text (letters leave holes, so look over the whole text box).
        val keep = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        for (y in tt.coerceAtLeast(0)..tb.coerceAtMost(h - 1)) for (x in tl.coerceAtLeast(0)..tr.coerceAtMost(w - 1)) {
            val i = y * w + x
            if (core[i] && !keep[i]) {
                keep[i] = true
                stack[top++] = i
            }
        }
        if (top == 0) return mask // Too thin to tell bubble from gutter: leave it as it is.
        while (top > 0) {
            val p = stack[--top]
            val px = p % w
            val py = p / w
            for (q in intArrayOf(if (px > 0) p - 1 else -1, if (px < w - 1) p + 1 else -1, if (py > 0) p - w else -1, if (py < h - 1) p + w else -1)) {
                if (q >= 0 && core[q] && !keep[q]) {
                    keep[q] = true
                    stack[top++] = q
                }
            }
        }
        val grow = strip + strip / 2 + 1
        val toKeep = chessDistance(w, h, border = false) { keep[it] }
        // The paper right round the text is the bubble's, however narrow (a tall thin burst
        // round a word written down the page).
        return BooleanArray(w * h) {
            val x = it % w
            val y = it / w
            mask[it] && (toKeep[it] <= grow || (x in tl - strip..tr + strip && y in tt - strip..tb + strip))
        }
    }

    /**
     * Chessboard (8-neighbour) distance from every pixel to the nearest [source] pixel, in two
     * passes. With [border], the area outside the image counts as a source too.
     */
    private inline fun chessDistance(w: Int, h: Int, border: Boolean, source: (Int) -> Boolean): IntArray {
        val far = w + h + 2
        val d = IntArray(w * h) { if (source(it)) 0 else far }
        val edge = if (border) 1 else far
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (d[i] == 0) continue
            var best = d[i]
            val up = y > 0
            val left = x > 0
            val right = x < w - 1
            best = min(best, (if (left) d[i - 1] + 1 else edge))
            best = min(best, (if (up) d[i - w] + 1 else edge))
            best = min(best, (if (up && left) d[i - w - 1] + 1 else edge))
            best = min(best, (if (up && right) d[i - w + 1] + 1 else edge))
            d[i] = best
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x
            if (d[i] == 0) continue
            var best = d[i]
            val down = y < h - 1
            val left = x > 0
            val right = x < w - 1
            best = min(best, (if (right) d[i + 1] + 1 else edge))
            best = min(best, (if (down) d[i + w] + 1 else edge))
            best = min(best, (if (down && right) d[i + w + 1] + 1 else edge))
            best = min(best, (if (down && left) d[i + w - 1] + 1 else edge))
            d[i] = best
        }
        return d
    }
}
