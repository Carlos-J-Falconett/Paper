package com.paper.reader

import com.paper.reader.SyntheticComics.Kind
import com.paper.reader.reader.comic.BubbleFinder
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Opt-in benchmark: taps every item of the synthetic pages ([SyntheticComics]) and scores what
 * [BubbleFinder] returns. A bubble tap scores a hit when the found box overlaps the bubble's box by
 * IoU ≥ 0.5; a tap on something that isn't a bubble (or on the art) must find nothing.
 *
 * Run: `BUBBLE_SYNTH=<out dir> ./gradlew :app:testDebugUnitTest --tests '*SyntheticBubbleBench*' --rerun`
 * Optional: BUBBLE_SYNTH_PAGES (how many pages), BUBBLE_SYNTH_PICS=1 (overlay PNGs),
 * BUBBLE_SYNTH_OCR=none|oracle|engine (text hints given to the finder, see [OcrHints]).
 * Writes `taps.tsv` (one row per tap) and `summary.txt`.
 */
class SyntheticBubbleBench {
    internal data class Row(
        val page: String, val item: String, val kind: Kind, val bg: SyntheticComics.Background, val ink: SyntheticComics.Ink,
        val font: String, val where: String, val x: Int, val y: Int, val outcome: String, val iou: Double, val found: String, val ms: Double,
    )

    @Test
    fun run() {
        val out = System.getenv("BUBBLE_SYNTH")?.let(::File)
        assumeTrue(out != null)
        out!!.mkdirs()
        val pics = System.getenv("BUBBLE_SYNTH_PICS") == "1"
        val ocrMode = System.getenv("BUBBLE_SYNTH_OCR") ?: "none"
        val all = SyntheticComics.plan()
        val pages = System.getenv("BUBBLE_SYNTH_PAGES")?.toIntOrNull()?.let { all.take(it) } ?: all
        val rows = Collections.synchronizedList(mutableListOf<Row>())
        val pool = Executors.newFixedThreadPool(4)
        for (build in pages) pool.execute { rows += runPage(build(), ocrMode, if (pics) out else null) }
        pool.shutdown()
        pool.awaitTermination(2, TimeUnit.HOURS)
        writeReport(out, rows.sortedWith(compareBy({ it.page }, { it.item }, { it.where })), ocrMode)
    }

    private fun runPage(built: SyntheticComics.Built, ocrMode: String, pics: File?): List<Row> {
        val page = built.page
        val hints = OcrHints.forPage(built, ocrMode)
        val rows = mutableListOf<Row>()
        val shapes = mutableListOf<Pair<BubbleFinder.Shape, Boolean>>()
        fun tap(x: Int, y: Int): Pair<BubbleFinder.Shape?, Double> {
            val t = System.nanoTime()
            val s = if (hints == null) BubbleFinder.findShape(page.luma, page.width, page.height, x, y)
            else BubbleFinder.findShape(page.luma, page.width, page.height, x, y, hints)
            return s to (System.nanoTime() - t) / 1e6
        }
        for (item in built.page.items) for (t in item.taps) {
            val (s, ms) = tap(t.x, t.y)
            val iou = if (s != null && item.rect != null) SyntheticComics.iou(item.rect, s.rect.left, s.rect.top, s.rect.right, s.rect.bottom) else 0.0
            val outcome = when {
                item.kind.positive && s == null -> "MISS"
                item.kind.positive && iou >= 0.5 -> "HIT"
                item.kind.positive -> "WRONG"
                s == null -> "OK"
                else -> "FALSE"
            }
            if (s != null) shapes += s to (outcome == "HIT")
            rows += Row(page.name, item.id, item.kind, item.background, item.ink, item.font, t.where, t.x, t.y, outcome, iou, s?.toString() ?: "-", ms)
        }
        for (a in built.artTaps) {
            val (s, ms) = tap(a.tap.x, a.tap.y)
            if (s != null) shapes += s to false
            rows += Row(page.name, "art", Kind.NARRATION_ON_ART, a.background, SyntheticComics.Ink.BLACK, "-", "art", a.tap.x, a.tap.y,
                if (s == null) "OK" else "FALSE", 0.0, s?.toString() ?: "-", ms)
        }
        if (pics != null) drawOverlay(built, shapes, rows, File(pics, "${page.name}.png"))
        return rows
    }

    private fun drawOverlay(built: SyntheticComics.Built, shapes: List<Pair<BubbleFinder.Shape, Boolean>>, rows: List<Row>, file: File) {
        val page = built.page
        val img = BufferedImage(page.width, page.height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.drawImage(page.color, 0, 0, null)
        for ((s, good) in shapes) {
            val r = s.rect
            val mask = s.mask
            val tint = if (good) 0x30C030 else 0xE03030
            if (mask != null) for (yy in 0 until r.height) for (xx in 0 until r.width) if (mask[yy * r.width + xx] && (xx + yy) % 3 == 0) {
                img.setRGB(r.left + xx, r.top + yy, tint)
            }
            g.color = Color(tint)
            g.stroke = BasicStroke(2f)
            g.drawRect(r.left, r.top, r.width - 1, r.height - 1)
        }
        g.color = Color(40, 90, 255)
        g.stroke = BasicStroke(1.5f)
        for (item in page.items) item.rect?.let { g.drawRect(it.x, it.y, it.width, it.height) }
        for (row in rows) {
            g.color = when (row.outcome) { "HIT", "OK" -> Color(0, 170, 0); "MISS" -> Color(255, 140, 0); else -> Color(230, 0, 0) }
            g.fillOval(row.x - 4, row.y - 4, 9, 9)
        }
        g.dispose()
        ImageIO.write(img, "png", file)
    }

    private fun writeReport(out: File, rows: List<Row>, ocrMode: String) {
        File(out, "taps.tsv").printWriter().use { w ->
            w.println("page\titem\tkind\tbackground\tink\tfont\twhere\tx\ty\toutcome\tiou\tfound\tms")
            for (r in rows) w.println("${r.page}\t${r.item}\t${r.kind}\t${r.bg}\t${r.ink}\t${r.font}\t${r.where}\t${r.x}\t${r.y}\t${r.outcome}\t${"%.2f".format(r.iou)}\t${r.found}\t${"%.1f".format(r.ms)}")
        }
        val sb = StringBuilder()
        val bubble = rows.filter { it.kind.positive && it.item != "art" }
        val notBubble = rows.filter { !it.kind.positive || it.item == "art" }
        fun rate(rs: List<Row>, good: String) = if (rs.isEmpty()) "-" else "%5.1f%% (%d/%d)".format(100.0 * rs.count { it.outcome == good } / rs.size, rs.count { it.outcome == good }, rs.size)
        sb.appendLine("OCR hints: $ocrMode")
        sb.appendLine("Bubble taps found correctly: ${rate(bubble, "HIT")}   missed: ${bubble.count { it.outcome == "MISS" }}   wrong shape: ${bubble.count { it.outcome == "WRONG" }}")
        sb.appendLine("Non-bubble taps left alone:  ${rate(notBubble, "OK")}")
        sb.appendLine("Median ms/tap: %.1f".format(rows.map { it.ms }.sorted().let { it[it.size / 2] }))
        sb.appendLine()
        sb.appendLine("By kind:")
        for (k in Kind.entries) {
            val rs = if (k.positive) bubble.filter { it.kind == k } else notBubble.filter { it.kind == k && it.item != "art" }
            if (rs.isEmpty()) continue
            sb.appendLine("  %-20s %s".format(k.name, rate(rs, if (k.positive) "HIT" else "OK")) +
                if (k.positive) "  miss ${rs.count { it.outcome == "MISS" }} wrong ${rs.count { it.outcome == "WRONG" }}" else "")
        }
        sb.appendLine("  %-20s %s".format("taps on art", rate(rows.filter { it.item == "art" }, "OK")))
        sb.appendLine()
        sb.appendLine("Bubbles by background:")
        for (b in SyntheticComics.Background.entries) sb.appendLine("  %-16s %s".format(b.name, rate(bubble.filter { it.bg == b }, "HIT")))
        sb.appendLine("Bubbles by ink:")
        for (i in SyntheticComics.Ink.entries) sb.appendLine("  %-16s %s".format(i.name, rate(bubble.filter { it.ink == i }, "HIT")))
        sb.appendLine("Bubbles by font:")
        for (f in bubble.map { it.font }.distinct().sorted()) sb.appendLine("  %-22s %s".format(f, rate(bubble.filter { it.font == f }, "HIT")))
        sb.appendLine("Bubbles by tap spot:")
        for (wh in bubble.map { it.where }.distinct().sorted()) sb.appendLine("  %-16s %s".format(wh, rate(bubble.filter { it.where == wh }, "HIT")))
        sb.appendLine("Non-bubbles by background (art taps included):")
        for (b in SyntheticComics.Background.entries) sb.appendLine("  %-16s %s".format(b.name, rate(notBubble.filter { it.bg == b }, "OK")))
        File(out, "summary.txt").writeText(sb.toString())
        println(sb)
    }
}
