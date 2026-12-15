package com.paper.reader

import com.paper.reader.reader.comic.BubbleFinder
import com.paper.reader.reader.comic.PixelRect
import kotlin.random.Random

/**
 * Text-line boxes standing in for an OCR engine's output on a synthetic page, in sample pixels.
 *
 * - `oracle`: every text line on the page, exactly where it is (the best any engine could do). It
 *   includes text that isn't in a bubble (sound effects, narration), as a real engine reads those too.
 * - `engine`: what an on-device Latin OCR engine such as ML Kit typically reports. Lines are
 *   missed when the engine can't read them: vertical Japanese, a bubble holding only punctuation
 *   ("…", "!", "?!"), text under 9 sample pixels tall, and about one line in ten at random.
 *   Boxes are a little off (±2 px).
 *
 * `oracle-strict` / `engine-strict`: the same, telling the finder the engine reads every kind of
 * lettering ([BubbleFinder.TextHints.complete]), so a bubble with nothing read in it is dropped.
 *
 * Neither is a real engine. They bound what OCR can add before it is measured with ML Kit on the phone.
 */
internal object OcrHints {
    fun forPage(built: SyntheticComics.Built, mode: String): BubbleFinder.TextHints? {
        if (mode == "none") return null
        val oracle = mode.startsWith("oracle")
        val rnd = Random(built.page.name.hashCode())
        val lines = built.page.items.flatMap { it.lines }.filter { line ->
            oracle || (
                !line.vertical &&
                    line.text.any { it.isLetterOrDigit() } &&
                    line.heightPx >= 9 &&
                    rnd.nextInt(10) != 0
                )
        }.map { l ->
            val j = if (oracle) 0 else 2
            fun d() = if (j == 0) 0 else rnd.nextInt(-j, j + 1)
            PixelRect(l.box.x + d(), l.box.y + d(), l.box.x + l.box.width + d(), l.box.y + l.box.height + d())
        }
        return BubbleFinder.TextHints(lines, complete = mode.endsWith("-strict"))
    }
}
