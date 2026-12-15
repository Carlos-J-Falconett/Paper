package com.paper.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.paper.reader.reader.comic.BubbleFinder
import com.paper.reader.reader.comic.PixelRect
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device measurement of the bubble magnifier with and without ML Kit OCR. Opt-in: it runs only
 * when `files/bubble-bench/` (the app's private files) holds the data from the desktop, pushed to
 * `/data/local/tmp/bubble-bench` and copied in with
 * `adb shell "cd /data/local/tmp && tar cf - bubble-bench | run-as com.paper.reader tar xf - -C files"`:
 *
 * - synthetic pages: `<name>.jpg` + `truth.tsv` (from the `SyntheticExport` unit test);
 * - real page samples: `real/<name>_<w>x<h>.gray` + `real/labels.txt` (`Y|N name:x,y note`).
 *
 * Pages are sampled as the magnifier does (≤1300 px, Skia bilinear, its luma weights); OCR reads
 * the larger image (synthetic) or the sample upscaled 2× (real: only the sample was kept).
 * Results go to `bubble-bench/out/`: `taps.tsv`, `labels.tsv`, `ocr.tsv` and `summary.txt`.
 * Run with `adb shell am instrument -w -e class com.paper.reader.BubbleOcrDeviceBench
 * com.paper.reader.test/androidx.test.runner.AndroidJUnitRunner` (it never uninstalls the app).
 */
@RunWith(AndroidJUnit4::class)
class BubbleOcrDeviceBench {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private class Sample(val luma: IntArray, val width: Int, val height: Int)

    /** The magnifier's sample of [bitmap]: at most 1300 px on its long side, luma with its weights. */
    private fun sampleOf(bitmap: Bitmap): Sample {
        val scale = min(1f, 1300f / max(bitmap.width, bitmap.height))
        val small = if (scale < 1f) Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { setScale(scale, scale) }, true) else bitmap
        val px = IntArray(small.width * small.height)
        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
        for (i in px.indices) {
            val c = px[i]
            px[i] = (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) shr 8
        }
        return Sample(px, small.width, small.height)
    }

    /** ML Kit's lines on [bitmap], scaled into a sample [sw]×[sh] of it, with their text. */
    private fun ocrLines(bitmap: Bitmap, sw: Int, sh: Int): List<Pair<PixelRect, String>> {
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
        val sx = sw.toFloat() / bitmap.width
        val sy = sh.toFloat() / bitmap.height
        return result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val b = line.boundingBox ?: return@mapNotNull null
            PixelRect((b.left * sx).roundToInt(), (b.top * sy).roundToInt(), (b.right * sx).roundToInt(), (b.bottom * sy).roundToInt()) to line.text
        }
    }

    @Test
    fun run() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // App-private files (copied in with run-as): files adb pushes to shared storage belong to
        // the shell user and can't be read here.
        val dir = File(ctx.filesDir, "bubble-bench")
        assumeTrue(dir.isDirectory)
        val out = File(dir, "out").apply { mkdirs() }
        val ocrLog = StringBuilder("page\tleft\ttop\tright\tbottom\ttext\n")
        val pool = Executors.newFixedThreadPool(4)

        // Synthetic pages.
        val truth = File(dir, "truth.tsv").takeIf { it.isFile }?.readLines()?.drop(1)?.map { it.split('\t') } ?: emptyList()
        val rows = StringBuilder("page\titem\tkind\tpositive\twhere\tx\ty\tplain\tocr\tms_plain\tms_ocr\n")
        var ocrMs = 0L
        for ((name, taps) in truth.groupBy { it[0] }) {
            val bitmap = BitmapFactory.decodeFile(File(dir, "$name.jpg").path) ?: continue
            val sample = sampleOf(bitmap)
            val t0 = System.nanoTime()
            val lines = ocrLines(bitmap, sample.width, sample.height)
            ocrMs += (System.nanoTime() - t0) / 1_000_000
            lines.forEach { (r, text) -> ocrLog.append("$name\t${r.left}\t${r.top}\t${r.right}\t${r.bottom}\t${text.replace('\t', ' ').replace('\n', ' ')}\n") }
            val hints = BubbleFinder.TextHints(lines.map { it.first })
            val results = taps.map { t ->
                pool.submit(Callable {
                    val x = t[5].toInt()
                    val y = t[6].toInt()
                    val a = System.nanoTime()
                    val plain = BubbleFinder.findShape(sample.luma, sample.width, sample.height, x, y)
                    val b = System.nanoTime()
                    val read = BubbleFinder.findShape(sample.luma, sample.width, sample.height, x, y, hints)
                    val c = System.nanoTime()
                    "${t[0]}\t${t[1]}\t${t[2]}\t${t[3]}\t${t[7]}\t$x\t$y\t${outcome(t, plain?.rect)}\t${outcome(t, read?.rect)}\t${(b - a) / 1_000_000}\t${(c - b) / 1_000_000}\n"
                })
            }
            results.forEach { rows.append(it.get()) }
            bitmap.recycle()
            Log.i(TAG, "synthetic $name: ${taps.size} taps, ${lines.size} OCR lines")
        }
        File(out, "taps.tsv").writeText(rows.toString())

        // Real page samples with labelled taps.
        val realDir = File(dir, "real")
        val labels = File(realDir, "labels.txt").takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
        val labelRows = StringBuilder("expected\ttap\tplain\tocr\tnote\n")
        val files = realDir.listFiles { f -> f.name.endsWith(".gray") }?.toList() ?: emptyList()
        for ((name, group) in labels.groupBy { it.split(Regex("\\s+"))[1].substringBefore(':') }) {
            val f = files.firstOrNull { it.name.startsWith(name + "_") } ?: continue
            val m = Regex("""_(\d+)x(\d+)\.gray$""").find(f.name) ?: continue
            val w = m.groupValues[1].toInt()
            val h = m.groupValues[2].toInt()
            val bytes = f.readBytes()
            val luma = IntArray(w * h) { bytes[it].toInt() and 0xFF }
            // OCR on the sample upscaled 2× (the app would read the full page).
            val grey = Bitmap.createBitmap(IntArray(w * h) { Color.rgb(luma[it], luma[it], luma[it]) }, w, h, Bitmap.Config.ARGB_8888)
            val big = Bitmap.createScaledBitmap(grey, w * 2, h * 2, true)
            val lines = ocrLines(big, w, h)
            lines.forEach { (r, text) -> ocrLog.append("$name\t${r.left}\t${r.top}\t${r.right}\t${r.bottom}\t${text.replace('\t', ' ').replace('\n', ' ')}\n") }
            val hints = BubbleFinder.TextHints(lines.map { it.first })
            for (l in group) {
                val parts = l.split(Regex("\\s+"), limit = 3)
                val (x, y) = parts[1].substringAfter(':').split(',').map { it.toInt() }
                val plain = BubbleFinder.findShape(luma, w, h, x, y) != null
                val read = BubbleFinder.findShape(luma, w, h, x, y, hints) != null
                labelRows.append("${parts[0]}\t${parts[1]}\t${if (plain) "Y" else "N"}\t${if (read) "Y" else "N"}\t${parts.getOrElse(2) { "" }}\n")
            }
            grey.recycle()
            big.recycle()
        }
        pool.shutdown()
        File(out, "labels.tsv").writeText(labelRows.toString())
        File(out, "ocr.tsv").writeText(ocrLog.toString())
        File(out, "summary.txt").writeText("synthetic pages: ${truth.map { it[0] }.distinct().size}, OCR total ${ocrMs} ms\n")
        Log.i(TAG, "done: ${out.path}")
    }

    /** HIT/WRONG/MISS for a bubble tap, OK/FALSE for anything else. */
    private fun outcome(t: List<String>, found: PixelRect?): String {
        if (t[3] == "0") return if (found == null) "OK" else "FALSE"
        if (found == null) return "MISS"
        val (l, tp, r, b) = t[4].split(',').map { it.toInt() }
        val ix = max(0, min(r, found.right) - max(l, found.left))
        val iy = max(0, min(b, found.bottom) - max(tp, found.top))
        val inter = ix.toDouble() * iy
        val union = (r - l).toDouble() * (b - tp) + (found.right - found.left).toDouble() * (found.bottom - found.top) - inter
        return if (union > 0 && inter / union >= 0.5) "HIT" else "WRONG"
    }

    private companion object {
        const val TAG = "BubbleOcrBench"
    }
}
