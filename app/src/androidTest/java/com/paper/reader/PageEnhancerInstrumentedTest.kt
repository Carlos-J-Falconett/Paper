package com.paper.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.reader.comic.PageEnhancer
import com.paper.reader.reader.comic.decodePageBitmap
import com.paper.reader.reader.comic.decodeStripPage
import com.paper.reader.reader.comic.pageSharpening
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class PageEnhancerInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun restore() {
        PageEnhancer.enabled = true
    }

    /** A small, faded scan: grey "black" ink lines on an off-white page. */
    private fun fadedLineArt(w: Int, h: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(222, 222, 220))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 70, 70); strokeWidth = 2f }
        for (i in 0 until h step 12) canvas.drawLine(0f, i.toFloat(), w.toFloat(), (i + 30).toFloat(), ink)
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun lumaRange(bmp: Bitmap): Pair<Int, Int> {
        var lo = 255
        var hi = 0
        val soft = if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
        for (y in 0 until soft.height step 3) for (x in 0 until soft.width step 3) {
            val v = Color.red(soft.getPixel(x, y))
            lo = minOf(lo, v)
            hi = maxOf(hi, v)
        }
        return lo to hi
    }

    @Test
    fun fadedPage_isRestoredToFullContrast_onlyWhenEnabled() {
        val bytes = fadedLineArt(600, 900)
        val page = decodePageBitmap(bytes, targetWidthPx = 1200)!!
        assertTrue("Low-res 600px page should upscale when enhancement is enabled, got ${page.width}", page.width >= 1000)
        val (lo, hi) = lumaRange(page)
        assertTrue("blacks should be restored, darkest was $lo", lo < 30)
        assertTrue("paper should be white, lightest was $hi", hi > 240)

        PageEnhancer.enabled = false
        val disabled = decodePageBitmap(bytes, targetWidthPx = 1200)!!
        assertEquals(600, disabled.width)
        assertTrue(lumaRange(disabled).first > 50)
    }

    @Test
    fun fadedStrip_isRestoredOnEveryTile() {
        val strip = decodeStripPage(fadedLineArt(400, 5000), targetWidthPx = 800)!!
        assertTrue("Low-res 400px strip should upscale toward 800px, got ${strip.width}", strip.width >= 750)
        assertTrue(strip.tiles.size > 1)
        strip.tiles.forEach { assertTrue(lumaRange(it).first < 30) }
    }

    @Test
    fun colorAndFullRangePages_keepTheirTones() {
        val color = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).apply { drawColor(Color.rgb(90, 160, 210)); drawRect(0f, 0f, 150f, 450f, Paint().apply { color = Color.rgb(230, 120, 60) }) }
        }
        val colorBytes = ByteArrayOutputStream().also { color.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        assertNull(PageEnhancer.levelsFor(colorBytes, 300))

        val full = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).apply { drawColor(Color.WHITE); drawRect(20f, 20f, 120f, 120f, Paint().apply { this.color = Color.BLACK }) }
        }
        val fullBytes = ByteArrayOutputStream().also { full.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        assertNull(PageEnhancer.levelsFor(fullBytes, 300))
        assertNotNull(PageEnhancer.levelsFor(fadedLineArt(300, 450), 300))
    }

    /**
     * Read-only pass over pages already cached by the app: logs decode cost, then renders a crop of
     * one page enlarged 2.5× without and with the GPU sharpening, saved to cache `enhance-shots/`.
     */
    @Test
    fun realCachedPages_beforeAfter() {
        val pages = File(context.cacheDir, "server-pages").listFiles().orEmpty()
            .filter { it.isFile && it.length() > 20_000 }
            .take(20)
        if (pages.isEmpty()) return
        pages.forEach { file ->
            val bytes = file.readBytes()
            val t0 = System.nanoTime()
            val out = decodeStripPage(bytes, 2256)
            val ms = (System.nanoTime() - t0) / 1_000_000
            Log.i("PageEnhancerTest", "${file.name} out=${out?.width}x${out?.height} levels=${PageEnhancer.levelsFor(bytes, out?.width ?: 0) != null} ${ms}ms")
        }
        // Pick the most detailed window (highest luminance variance) across a few pages.
        var crop: Bitmap? = null
        var bestVariance = -1.0
        pages.take(6).forEach { file ->
            val source = BitmapFactory.decodeFile(file.path) ?: return@forEach
            val cw = minOf(360, source.width)
            val ch = minOf(480, source.height)
            var top = 0
            while (top + ch <= source.height) {
                val left = (source.width - cw) / 2
                var sum = 0.0
                var sumSq = 0.0
                var n = 0
                for (y in top until top + ch step 4) for (x in left until left + cw step 4) {
                    val v = Color.red(source.getPixel(x, y)).toDouble()
                    sum += v; sumSq += v * v; n++
                }
                val variance = sumSq / n - (sum / n) * (sum / n)
                if (variance > bestVariance) {
                    bestVariance = variance
                    crop = Bitmap.createBitmap(source, left, top, cw, ch)
                }
                top += ch
            }
        }
        val chosen = crop ?: return
        val cropW = chosen.width
        val cropH = chosen.height
        val image = chosen.asImageBitmap()
        composeRule.setContent {
            val scale = 2.5f
            val wDp = with(LocalDensity.current) { (cropW * scale).toDp() }
            val hDp = with(LocalDensity.current) { (cropH * scale).toDp() }
            Row {
                listOf(false, true).forEach { sharpen ->
                    Image(
                        bitmap = image,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier
                            .size(wDp, hDp)
                            .then(if (sharpen) Modifier.pageSharpening(cropW, cropH) else Modifier)
                    )
                    Spacer(Modifier.width(6.dp))
                }
            }
        }
        composeRule.waitForIdle()
        val shot = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(context.cacheDir, "enhance-shots").apply { mkdirs() }
        FileOutputStream(File(dir, "before_after.png")).use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
