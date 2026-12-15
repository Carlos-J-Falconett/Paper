package com.paper.reader

import com.paper.reader.reader.comic.BubbleFinder
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in: prints [BubbleFinder]'s reasoning for chosen taps on the synthetic pages.
 * `BUBBLE_SYNTH_PROBE="syn007:120,340 syn010:400,612"` (sample pixels, as in `taps.tsv`).
 */
class SyntheticProbe {
    @Test
    fun probe() {
        val spec = System.getenv("BUBBLE_SYNTH_PROBE")
        assumeTrue(spec != null)
        val taps = spec!!.trim().split(Regex("\\s+")).map { t ->
            val (name, xy) = t.split(':')
            val (x, y) = xy.split(',').map { it.toInt() }
            Triple(name, x, y)
        }
        val plan = SyntheticComics.plan()
        for ((name, group) in taps.groupBy { it.first }) {
            val built = plan[name.removePrefix("syn").toInt()]()
            val page = built.page
            for ((_, x, y) in group) {
                val log = mutableListOf<String>()
                BubbleFinder.debug = { log += it }
                val s = BubbleFinder.findShape(page.luma, page.width, page.height, x, y)
                BubbleFinder.debug = null
                println("== $name $x,$y -> $s")
                log.forEach { println("   $it") }
            }
        }
    }
}
