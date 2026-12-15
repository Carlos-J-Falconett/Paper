package com.paper.reader

import com.paper.reader.reader.comic.BubbleFinder
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/**
 * Opt-in tool: runs [BubbleFinder] over real page samples and draws what a tap finds.
 *
 * Set BUBBLE_DIR to a folder of `<name>_<w>x<h>.gray` files (8-bit luma, the magnifier's sample).
 * For every page it taps a grid, keeps each distinct result, and writes `out/<name>.png`: closed
 * bubbles (with an outline shape) tinted green, anything else orange. `out/summary.tsv` lists the
 * results per page. BUBBLE_ONLY limits the run to names containing that text.
 */
class BubbleHarness {
    @Test
    fun run() {
        val dir = System.getenv("BUBBLE_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val only = System.getenv("BUBBLE_ONLY")
        val out = File(System.getenv("BUBBLE_OUT") ?: File(dir, "out").path).apply { mkdirs() }
        val files = dir!!.listFiles { f -> f.name.endsWith(".gray") && (only == null || only.split(',').any { f.name.contains(it) }) }!!
            .sortedBy { it.name }
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val done = AtomicInteger()
        val log = ThreadLocal.withInitial { mutableListOf<String>() }
        BubbleFinder.debug = { log.get() += it }
        val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
        files.toList().parallelStream().forEach { f ->
            val m = Regex("""_(\d+)x(\d+)\.gray$""").find(f.name) ?: return@forEach
            val w = m.groupValues[1].toInt()
            val h = m.groupValues[2].toInt()
            val bytes = f.readBytes()
            val luma = IntArray(w * h) { bytes[it].toInt() and 0xFF }
            val step = maxOf(6, w / 45)
            val found = LinkedHashMap<String, Pair<BubbleFinder.Shape, Int>>()
            val started = System.nanoTime()
            var taps = 0
            for (y in step / 2 until h step step) for (x in step / 2 until w step step) {
                // A tap inside something already found finds the same thing again.
                if (found.values.any { (s, _) -> x >= s.rect.left && x < s.rect.right && y >= s.rect.top && y < s.rect.bottom }) continue
                taps++
                val s = BubbleFinder.findShape(luma, w, h, x, y) ?: continue
                val key = "${s.rect.left},${s.rect.top},${s.rect.right},${s.rect.bottom}"
                found[key] = s to ((found[key]?.second ?: 0) + 1)
            }
            logs += log.get().joinToString("\n") { "${f.name}\t$it" }
            log.get().clear()
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            for (i in 0 until w * h) { val v = luma[i]; img.setRGB(i % w, i / w, (v shl 16) or (v shl 8) or v) }
            val g = img.createGraphics()
            for ((s, _) in found.values) {
                val r = s.rect
                val mask = s.mask
                if (mask != null) {
                    for (yy in 0 until r.height) for (xx in 0 until r.width) if (mask[yy * r.width + xx]) {
                        val px = r.left + xx
                        val py = r.top + yy
                        val v = luma[py * w + px]
                        img.setRGB(px, py, ((v * 0.55).toInt() shl 16) or ((v * 0.55 + 110).toInt().coerceAtMost(255) shl 8) or (v * 0.55).toInt())
                    }
                    g.color = Color(0, 150, 0)
                } else {
                    g.color = Color(255, 110, 0)
                }
                g.stroke = BasicStroke(3f)
                g.drawRect(r.left, r.top, r.width - 1, r.height - 1)
            }
            g.dispose()
            ImageIO.write(img, "png", File(out, f.name.removeSuffix(".gray") + ".png"))
            val closed = found.values.count { it.first.mask != null }
            val msPerTap = (System.nanoTime() - started) / 1e6 / taps.coerceAtLeast(1)
            lines += "${f.name}\t${found.size}\t$closed\t${found.size - closed}\t" +
                found.values.joinToString(";") { (s, n) -> "${s.rect.left},${s.rect.top},${s.rect.right},${s.rect.bottom},${if (s.mask != null) "C" else "O"},$n" } +
                "\t%.1f ms/tap".format(msPerTap)
            done.incrementAndGet()
        }
        File(out, "summary.tsv").writeText(lines.sorted().joinToString("\n"))
        File(out, "debug.tsv").writeText(logs.joinToString("\n"))
        BubbleFinder.debug = null
        println("pages: ${done.get()}")
    }
}
