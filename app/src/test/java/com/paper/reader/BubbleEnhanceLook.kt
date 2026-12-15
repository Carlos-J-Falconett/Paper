package com.paper.reader

import com.paper.reader.reader.comic.PageUpscaler
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Opt-in tool: shows what the enlarged-bubble enhancement does. For each crop in BUBBLE_ENHANCE
 * (`image.png|jpg:left,top,right,bottom:scale …`) writes BUBBLE_ENHANCE_OUT/<n>.png with the plain
 * bilinear enlargement on the left and [PageUpscaler] on the right.
 */
class BubbleEnhanceLook {
    @Test
    fun look() {
        val spec = System.getenv("BUBBLE_ENHANCE")
        val out = System.getenv("BUBBLE_ENHANCE_OUT")?.let(::File)
        assumeTrue(spec != null && out != null)
        out!!.mkdirs()
        spec!!.trim().split(Regex("\\s+")).forEachIndexed { n, item ->
            val (path, box, scaleText) = item.split(':')
            val (l, t, r, b) = box.split(',').map { it.toInt() }
            val scale = scaleText.toFloat()
            val page = ImageIO.read(File(path))
            val w = r - l
            val h = b - t
            val src = IntArray(w * h)
            page.getRGB(l, t, w, h, src, 0, w)
            val ow = (w * scale).toInt()
            val oh = (h * scale).toInt()
            val plain = BufferedImage(ow, oh, BufferedImage.TYPE_INT_RGB)
            plain.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(page.getSubimage(l, t, w, h), 0, 0, ow, oh, null)
                dispose()
            }
            val enhanced = PageUpscaler.upscaleArgbPixels(src, w, h, ow, oh)
            val sheet = BufferedImage(ow * 2 + 12, oh, BufferedImage.TYPE_INT_RGB)
            sheet.createGraphics().apply {
                color = java.awt.Color.MAGENTA
                fillRect(0, 0, sheet.width, sheet.height)
                drawImage(plain, 0, 0, null)
                dispose()
            }
            sheet.setRGB(ow + 12, 0, ow, oh, enhanced, 0, ow)
            ImageIO.write(sheet, "png", File(out, "$n.png"))
        }
    }
}
