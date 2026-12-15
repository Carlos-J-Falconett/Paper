package com.paper.reader.reader.comic

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Tells a sound effect (SSSH, SCREECH, WOOSH…) under a tap, so the magnifier can leave it alone:
 * only bubble text (speech, thoughts, narration) is enlarged. Sound effects are drawn over the art,
 * not in a bubble: big solid letters, each with a light outline hugging its shape, strung along a
 * line or curve with gaps of a letter or two.
 */
internal object SoundEffectFinder {
    /** Letter heights, as a share of the page width (webtoon slices vary in height, not width). */
    private const val MIN_LETTER = 0.025f
    private const val MAX_LETTER = 0.2f
    /** A blob may be at most this many heights wide (a joined-up word like SSSSH). */
    private const val MAX_WIDE = 9f
    /** ...and this many widths tall (a stacked or tall letter). */
    private const val MAX_TALL = 4f
    /** Share of its box a letter fills: strokes, not a hairline or a frame. */
    private const val MIN_FILL = 0.12f
    /** Lettering is inked: black or a strong colour. Grey shading (clouds, smoke) averages lighter. */
    private const val MAX_INK_LEVEL = 110
    /** Letters of one word are inked alike: their median tones differ by at most this. */
    private const val TONE_DIFF = 40
    /** Share of light pixels just outside a letter: its outline (or the paper). */
    private const val MIN_HALO = 0.7f
    /** Letters of one word: sizes within this ratio, gaps up to this many letter heights. */
    private const val SIZE_RATIO = 0.45f
    private const val MAX_GAP = 3f
    /** Every letter of the word is within this size range of the tapped one. */
    private const val WORD_MIN = 0.5f
    private const val WORD_MAX = 2f
    /** Sound effects are short: more letters than this (with gaps up to [MAX_GAP]) are text. */
    private const val MAX_LETTERS = 14
    /** How far from a letter a tap may land, in letter heights. */
    private const val TAP_REACH = 1.2f

    /** A sound effect: the box around its letters, and their typical size. */
    class Word(val rect: PixelRect, val letterSize: Int)

    private class Blob(
        val pixels: IntArray, val minX: Int, val minY: Int, val maxX: Int, val maxY: Int,
        /** Median luma: solid lettering is dark all through, shaded art (an eye) isn't. */
        val tone: Int
    ) {
        val w get() = maxX - minX + 1
        val h get() = maxY - minY + 1
        val size get() = max(w, h)

        fun gapTo(o: Blob): Int {
            val dx = max(0, max(o.minX - maxX, minX - o.maxX) - 1)
            val dy = max(0, max(o.minY - maxY, minY - o.maxY) - 1)
            return max(dx, dy)
        }

        fun distanceTo(x: Int, y: Int): Int =
            max(max(0, max(minX - x, x - maxX)), max(0, max(minY - y, y - maxY)))
    }

    /** The sound effect under (or right next to) the seed, if there is one. */
    fun find(luma: IntArray, width: Int, height: Int, seedX: Int, seedY: Int, lightMin: Int): Word? {
        val minH = max(4, (width * MIN_LETTER).toInt())
        val maxH = max(minH + 2, (width * MAX_LETTER).toInt())
        val letters = lettersNear(luma, width, height, seedX, seedY, lightMin, minH, maxH)
        val start = letters
            .filter { it.distanceTo(seedX, seedY) <= max(4f, it.size * TAP_REACH) }
            .minByOrNull { it.distanceTo(seedX, seedY) } ?: return null

        // Grow the word from the tapped letter. Sizes and tones are compared with the tapped letter
        // too, so the chain can't drift into art (clouds, specks, an eye) one step at a time.
        val word = mutableListOf(start)
        val inWord = HashSet<Blob>().apply { add(start) }
        var i = 0
        while (i < word.size) {
            val a = word[i++]
            for (c in letters) {
                if (c in inWord) continue
                val big = max(a.size, c.size).toFloat()
                if (min(a.size, c.size) < big * SIZE_RATIO) continue
                if (c.size < start.size * WORD_MIN || c.size > start.size * WORD_MAX) continue
                if (abs(c.tone - start.tone) > TONE_DIFF) continue
                if (a.gapTo(c) <= big * MAX_GAP) {
                    inWord += c
                    word += c
                }
            }
        }
        // One dark blob alone is a mark in the art (an eye, a button), not a sound; lines of many
        // letters are narration or dialogue.
        if (word.size < 2 || word.size > MAX_LETTERS) return null
        val sizes = word.map { it.size }.sorted()
        return Word(
            PixelRect(
                left = word.minOf { it.minX },
                top = word.minOf { it.minY },
                right = word.maxOf { it.maxX } + 1,
                bottom = word.maxOf { it.maxY } + 1
            ),
            letterSize = sizes[sizes.size / 2]
        )
    }

    /** Solid, outlined letter-sized dark blobs around the seed. */
    private fun lettersNear(
        luma: IntArray, width: Int, height: Int, sx: Int, sy: Int, lightMin: Int, minH: Int, maxH: Int
    ): List<Blob> {
        // A word can run far from where it was tapped: look over a generous window.
        val radius = maxH * 8
        val x0 = (sx - radius).coerceAtLeast(0)
        val x1 = (sx + radius).coerceAtMost(width - 1)
        val y0 = (sy - radius).coerceAtLeast(0)
        val y1 = (sy + radius).coerceAtMost(height - 1)
        val seen = BooleanArray(width * height)
        val stack = IntArray(width * height)
        val out = mutableListOf<Blob>()
        for (y in y0..y1) for (x in x0..x1) {
            val first = y * width + x
            if (seen[first] || luma[first] >= lightMin) continue
            var top = 0
            stack[top++] = first
            seen[first] = true
            var count = 0
            var inkSum = 0L
            var minX = x
            var maxX = x
            var minY = y
            var maxY = y
            var tooBig = false
            val pixels = ArrayList<Int>()
            while (top > 0) {
                val p = stack[--top]
                val px = p % width
                val py = p / width
                count++
                inkSum += luma[p]
                if (!tooBig) pixels += p
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
                if (maxY - minY >= maxH * MAX_TALL || maxX - minX >= maxH * MAX_WIDE) tooBig = true
                for (q in intArrayOf(
                    if (px > 0) p - 1 else -1, if (px < width - 1) p + 1 else -1,
                    if (py > 0) p - width else -1, if (py < height - 1) p + width else -1
                )) {
                    if (q >= 0 && !seen[q] && luma[q] < lightMin) {
                        seen[q] = true
                        stack[top++] = q
                    }
                }
            }
            if (tooBig) continue
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            val size = max(bw, bh)
            if (size < minH || size > maxH) continue
            if (bw > bh * MAX_WIDE || bh > bw * MAX_TALL) continue
            if (count < bw * bh * MIN_FILL) continue
            if (inkSum / count > MAX_INK_LEVEL) continue
            val values = IntArray(pixels.size) { luma[pixels[it]] }.apply { sort() }
            val blob = Blob(pixels.toIntArray(), minX, minY, maxX, maxY, tone = values[values.size / 2])
            if (halo(luma, width, height, blob, lightMin) < MIN_HALO) continue
            out += blob
        }
        return out
    }

    /** Share of light pixels two pixels out from the blob's edge, all around its shape. */
    private fun halo(luma: IntArray, width: Int, height: Int, blob: Blob, lightMin: Int): Float {
        val inBlob = HashSet<Int>(blob.pixels.size * 2).apply { blob.pixels.forEach { add(it) } }
        var light = 0
        var total = 0
        for (p in blob.pixels) {
            val px = p % width
            val py = p / width
            for ((dx, dy) in OFFSETS) {
                val nx = px + dx
                val ny = py + dy
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                val q = ny * width + nx
                val near = (py + dy / 2) * width + px + dx / 2
                // Only around the outside edge: skip points inside or touching the letter.
                if (q in inBlob || near in inBlob) continue
                total++
                // A thin outline (1px once the page is small) counts as well as a wide one.
                if (luma[q] >= lightMin || luma[near] >= lightMin) light++
            }
        }
        return if (total == 0) 0f else light.toFloat() / total
    }

    private val OFFSETS = listOf(2 to 0, -2 to 0, 0 to 2, 0 to -2)
}
