package com.paper.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.reader.comic.CbzPageSource
import com.paper.reader.reader.comic.FilePageSource
import com.paper.reader.reader.comic.StripDecoding
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Real-decoder checks for webtoon/manhwa long strips: full-width decode, GPU-safe tiling,
 * exact heights, and long-strip detection from probed sizes.
 */
@RunWith(AndroidJUnit4::class)
class LongStripInstrumentedTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(context.cacheDir, "long-strip-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun stripJpeg(width: Int, height: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint()
        // Alternating bands so a wrong decode would be obvious when inspected.
        var y = 0
        var i = 0
        while (y < height) {
            paint.color = if (i % 2 == 0) Color.WHITE else Color.DKGRAY
            canvas.drawRect(0f, y.toFloat(), width.toFloat(), (y + 500).toFloat(), paint)
            y += 500
            i++
        }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun tallStrip_decodesAtFullWidthInGpuSafeTiles() = runBlocking {
        val file = File(dir, "001.jpg").apply { writeBytes(stripJpeg(800, 12_000)) }
        FilePageSource(listOf(file)).use { source ->
            assertEquals(800f / 12_000f, source.probeAspectRatio(0)!!, 0.001f)

            val page = source.stripImage(0, targetWidthPx = 1080)
            assertNotNull(page)
            page!!
            // Never upscaled, never squashed: the old decoder produced a ~100 px wide image here.
            assertEquals(800, page.width)
            assertEquals(12_000, page.height)
            assertTrue(page.tiles.size >= 6)
            page.tiles.forEach { tile ->
                assertEquals(800, tile.width)
                assertTrue(tile.height <= StripDecoding.MAX_TILE_HEIGHT_PX)
            }
        }
    }

    @Test
    fun wideSourceStrip_downscalesToViewportWidthWithExactTotalHeight() = runBlocking {
        val cbz = File(dir, "chapter.cbz")
        ZipOutputStream(FileOutputStream(cbz)).use { zos ->
            listOf("p1.jpg", "p2.jpg", "p3.jpg").forEach { name ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(stripJpeg(1600, 9_000))
                zos.closeEntry()
            }
        }
        CbzPageSource(cbz).use { source ->
            val ratios = (0 until source.pageCount).mapNotNull { source.probeAspectRatio(it) }
            assertTrue(StripDecoding.looksLikeLongStrip(ratios))

            val page = source.stripImage(1, targetWidthPx = 1080)!!
            assertEquals(1080, page.width)
            assertEquals(6075, page.height) // 9000 * 1080 / 1600
            assertEquals(page.height, page.tiles.sumOf { it.height })
        }
    }

    @Test
    fun ordinaryMangaPage_isNotDetectedAsLongStrip() = runBlocking {
        val file = File(dir, "page.jpg").apply { writeBytes(stripJpeg(1200, 1700)) }
        FilePageSource(listOf(file, file, file)).use { source ->
            val ratios = (0 until 3).mapNotNull { source.probeAspectRatio(it) }
            assertTrue(!StripDecoding.looksLikeLongStrip(ratios))
            val paged = source.image(0, 1080)!!
            // Paged decode keeps enough detail for zoom instead of shrinking to the screen width.
            assertEquals(1200, paged.width)
        }
    }
}
