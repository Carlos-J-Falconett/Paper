package com.paper.reader

import com.paper.reader.reader.comic.BubbleFinder
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Opt-in tool: taps given points on `.gray` page samples and prints [BubbleFinder]'s reasoning.
 * BUBBLE_DIR = folder of samples, BUBBLE_TAPS = `name:x,y name:x,y …` (name = part of a file name).
 */
class BubbleProbe {
    @Test
    fun probe() {
        val dir = System.getenv("BUBBLE_DIR")?.let(::File)
        val taps = System.getenv("BUBBLE_TAPS")
        assumeTrue(dir != null && dir.isDirectory && taps != null)
        val files = dir!!.listFiles { f -> f.name.endsWith(".gray") }!!
        val log = mutableListOf<String>()
        BubbleFinder.debug = { log += it }
        val out = StringBuilder()
        for (tap in taps!!.trim().split(Regex("\\s+"))) {
            val (name, xy) = tap.split(':')
            val (x, y) = xy.split(',').map { it.toInt() }
            val f = files.first { it.name.contains(name) }
            val m = Regex("""_(\d+)x(\d+)\.gray$""").find(f.name)!!
            val w = m.groupValues[1].toInt()
            val h = m.groupValues[2].toInt()
            val bytes = f.readBytes()
            val luma = IntArray(w * h) { bytes[it].toInt() and 0xFF }
            log.clear()
            val masks = mutableListOf<Pair<String, IntArray>>()
            BubbleFinder.debugMask = { label, mx, my, mw, mask ->
                masks += label to intArrayOf(mx, my, mw) + IntArray(mask.size) { if (mask[it]) 1 else 0 }
            }
            val s = BubbleFinder.findShape(luma, w, h, x, y)
            val pics = System.getenv("BUBBLE_PICS")?.let(::File)?.apply { mkdirs() }
            if (pics != null) {
                val stages = masks.map { (label, a) -> Triple(label, a, true) } +
                    listOfNotNull(s?.let { sh -> Triple("final", intArrayOf(sh.rect.left, sh.rect.top, sh.rect.width) + IntArray(sh.mask!!.size) { if (sh.mask!![it]) 1 else 0 }, true) })
                stages.forEachIndexed { k, (label, a, _) ->
                    val mx = a[0]; val my = a[1]; val mw = a[2]; val n = a.size - 3; val mh = n / mw
                    val x0 = maxOf(0, mx - 20); val y0 = maxOf(0, my - 20)
                    val x1 = minOf(w, mx + mw + 20); val y1 = minOf(h, my + mh + 20)
                    val img = java.awt.image.BufferedImage(x1 - x0, y1 - y0, java.awt.image.BufferedImage.TYPE_INT_RGB)
                    for (yy in y0 until y1) for (xx in x0 until x1) {
                        val v = luma[yy * w + xx]
                        val inM = xx - mx in 0 until mw && yy - my in 0 until mh && a[3 + (yy - my) * mw + xx - mx] == 1
                        val rgb = if (inM) (((v * 0.5).toInt()) shl 16) or ((v * 0.5 + 120).toInt().coerceAtMost(255) shl 8) or (v * 0.5).toInt() else (v shl 16) or (v shl 8) or v
                        img.setRGB(xx - x0, yy - y0, rgb)
                    }
                    if (x - x0 in 0 until img.width && y - y0 in 0 until img.height) for (d in -3..3) {
                        if (x + d - x0 in 0 until img.width) img.setRGB(x + d - x0, y - y0, 0xFF0000)
                        if (y + d - y0 in 0 until img.height) img.setRGB(x - x0, y + d - y0, 0xFF0000)
                    }
                    javax.imageio.ImageIO.write(img, "png", File(pics, "${tap.replace(':', '_').replace(',', '_')}_${k}_${label.substringBefore(' ')}.png"))
                }
            }
            val repeat = System.getenv("BUBBLE_REPEAT")?.toIntOrNull() ?: 0
            val ms = if (repeat > 0) {
                val saved = BubbleFinder.debug
                val savedMask = BubbleFinder.debugMask
                BubbleFinder.debug = null
                BubbleFinder.debugMask = null
                repeat(2) { BubbleFinder.findShape(luma, w, h, x, y) }
                val t = System.nanoTime()
                repeat(repeat) { BubbleFinder.findShape(luma, w, h, x, y) }
                BubbleFinder.debug = saved
                BubbleFinder.debugMask = savedMask
                " %.1f ms".format((System.nanoTime() - t) / 1e6 / repeat)
            } else ""
            out.append("== $tap -> ${s?.rect?.let { "${it.left},${it.top},${it.right},${it.bottom}" } ?: "null"}$ms\n")
            log.forEach { out.append("   ").append(it).append('\n') }
        }
        BubbleFinder.debug = null
        BubbleFinder.debugMask = null
        File(System.getenv("BUBBLE_OUT") ?: "/dev/stdout").writeText(out.toString())
    }
}
