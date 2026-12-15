package com.paper.reader

import com.paper.reader.reader.comic.BubbleFinder
import com.paper.reader.reader.comic.SoundEffectFinder
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class BubbleTiming {
    @Test
    fun time() {
        val f = System.getenv("BUBBLE_TIME")?.let(::File)
        assumeTrue(f != null && f.exists())
        val m = Regex("""_(\d+)x(\d+)\.gray$""").find(f!!.name)!!
        val w = m.groupValues[1].toInt(); val h = m.groupValues[2].toInt()
        val b = f.readBytes(); val luma = IntArray(w * h) { b[it].toInt() and 0xFF }
        val rnd = java.util.Random(1)
        val taps = List(300) { rnd.nextInt(w) to rnd.nextInt(h) }
        // Sample where the time goes (top BubbleFinder/SoundEffectFinder frame).
        val main = Thread.currentThread()
        val counts = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val sampling = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (sampling.get()) {
                val frame = main.stackTrace.firstOrNull { it.className.contains("comic.") }
                if (frame != null) counts.merge("${frame.className.substringAfterLast('.')}.${frame.methodName}", 1, Int::plus)
                Thread.sleep(1)
            }
        }.apply { isDaemon = true; start() }
        repeat(2) {
            var t = System.nanoTime(); var hits = 0
            for ((x, y) in taps) if (BubbleFinder.findShape(luma, w, h, x, y) != null) hits++
            val all = (System.nanoTime() - t) / 1e6 / taps.size
            t = System.nanoTime()
            for ((x, y) in taps) SoundEffectFinder.find(luma, w, h, x, y, 200)
            val sfx = (System.nanoTime() - t) / 1e6 / taps.size
            println("TIMING ${w}x$h findShape=%.1fms sfx=%.1fms hits=$hits".format(all, sfx))
        }
        sampling.set(false)
        counts.entries.sortedByDescending { it.value }.take(12).forEach { println("TIMING   ${it.value}\t${it.key}") }
    }
}
