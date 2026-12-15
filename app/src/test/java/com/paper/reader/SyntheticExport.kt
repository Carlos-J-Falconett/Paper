package com.paper.reader

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Opt-in: writes the synthetic pages for the on-device OCR bench (`BubbleOcrDeviceBench`):
 * `<name>.jpg` (colour, 3/4 of the canvas: what OCR sees) and `truth.tsv` (every tap, in sample
 * pixels of a 1300 px tall sample, with the bubble's box when it is one).
 * Run: `BUBBLE_EXPORT=<dir> ./gradlew :app:testDebugUnitTest --tests '*SyntheticExport*' --rerun`
 */
class SyntheticExport {
    @Test
    fun export() {
        val out = System.getenv("BUBBLE_EXPORT")?.let(::File)
        assumeTrue(out != null)
        out!!.mkdirs()
        SyntheticComics.exportScale = 0.75
        try {
            File(out, "truth.tsv").printWriter().use { w ->
                w.println("page\titem\tkind\tpositive\trect\tx\ty\twhere")
                for (build in SyntheticComics.plan()) {
                    val built = build()
                    val page = built.page
                    ImageIO.write(page.large, "jpg", File(out, "${page.name}.jpg"))
                    for (item in page.items) for (t in item.taps) {
                        val r = item.rect?.let { "${it.x},${it.y},${it.x + it.width},${it.y + it.height}" } ?: "-"
                        w.println("${page.name}\t${item.id}\t${item.kind}\t${if (item.kind.positive) 1 else 0}\t$r\t${t.x}\t${t.y}\t${t.where}")
                    }
                    for (a in built.artTaps) w.println("${page.name}\tart\tART\t0\t-\t${a.tap.x}\t${a.tap.y}\tart")
                }
            }
        } finally {
            SyntheticComics.exportScale = 0.0
        }
    }
}
