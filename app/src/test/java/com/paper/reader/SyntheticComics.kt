package com.paper.reader

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.RadialGradientPaint
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.TexturePaint
import java.awt.font.FontRenderContext
import java.awt.geom.AffineTransform
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.GeneralPath
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.geom.QuadCurve2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthetic comic pages for measuring [com.paper.reader.reader.comic.BubbleFinder]: every kind of
 * bubble the reader should enlarge, and things it should leave alone, on many backgrounds, with
 * several fonts and ink colours. Each page is drawn in colour on a large canvas, turned to luma with
 * the magnifier's own weights and shrunk with point-sampled bilinear filtering (as Skia does on the
 * phone), so the finder sees what it would see on the device. Every item records where it is, where
 * a reader would tap it, and the text lines an OCR engine would report.
 */
internal object SyntheticComics {
    const val CANVAS_W = 1900
    const val CANVAS_H = 2700
    const val SAMPLE_H = 1300
    private const val SCALE = SAMPLE_H.toDouble() / CANVAS_H

    enum class Kind(val positive: Boolean, val note: String) {
        OVAL(true, "oval speech bubble with a tail"),
        ROUND(true, "round bubble"),
        BOX(true, "square caption box"),
        ROUNDED_BOX(true, "rounded box"),
        CLOUD(true, "thought cloud with trailing puffs"),
        BURST(true, "spiky shout burst"),
        HEXAGON(true, "hexagon/octagon box (robot, phone)"),
        WHISPER(true, "whisper: dashed outline"),
        DOUBLE_LINE(true, "double outline"),
        SOFT(true, "soft bubble: white, no outline"),
        DARK(true, "dark bubble, light lettering"),
        GREY_FILL(true, "grey-filled bubble"),
        COLOR_FILL(true, "pastel-filled bubble, coloured lettering"),
        TONE_FILL(true, "screentone-filled bubble, white lettering"),
        JOINED(true, "two bubbles joined"),
        OVERLAP_BOXES(true, "two caption boxes overlapping"),
        CUT_BY_EDGE(true, "bubble cut by the panel edge"),
        INTO_GUTTER(true, "bubble breaking out into the gutter"),
        ELLIPSIS(true, "bubble holding only an ellipsis"),
        EXCLAIM(true, "bubble holding only ! / ?! / ?"),
        VERTICAL_JA(true, "vertical Japanese lettering"),
        TINY_TEXT(true, "small lettering"),
        LONG_TEXT(true, "long text, 5-6 lines"),
        HALO_TEXT(true, "lettering with a white halo, straight on the art"),
        NARRATION_ON_ART(false, "plain lettering on the art, no bubble"),
        SOUND_EFFECT(false, "sound effect"),
        FACE(false, "face: eyes, mouth"),
        WINDOWS(false, "building with a grid of windows"),
        TEXT_ON_WHITE_PANEL(false, "a few words in the corner of a white panel"),
    }

    enum class Background { WHITE, LIGHT_GREY, MID_GREY, DARK, GRADIENT, GLOW, DOTS_LIGHT, DOTS_DARK, CROSSHATCH, SPEED_LINES, BUSY_ART, NOISE, SKY, COLOR_GRADIENT }

    enum class Ink(val rgb: Color) {
        BLACK(Color(18, 18, 18)), DARK_GREY(Color(72, 72, 72)), RED(Color(200, 28, 30)),
        BLUE(Color(28, 58, 196)), GREEN(Color(18, 112, 44)), WHITE(Color(250, 250, 250))
    }

    /** Where a reader would tap, in sample pixels. */
    data class Tap(val x: Int, val y: Int, val where: String)

    /** One thing drawn on a page. [rect] is the bubble's box (null for things that aren't bubbles). */
    data class Item(
        val id: String,
        val kind: Kind,
        val background: Background,
        val ink: Ink,
        val font: String,
        val rect: Rectangle?,
        val taps: List<Tap>,
        /** Text lines an OCR engine could report, in sample pixels, with the text and whether it is vertical CJK. */
        val lines: List<TextLine>,
    )

    data class TextLine(val box: Rectangle, val text: String, val vertical: Boolean, val heightPx: Int)

    class Page(val name: String, val width: Int, val height: Int, val luma: IntArray, val color: BufferedImage, val items: List<Item>) {
        /** The page in colour at [exportScale] of the canvas (for OCR on the phone), when asked for. */
        var large: BufferedImage? = null
    }

    /** When above 0, each built page keeps a colour copy at this share of the canvas size in [Page.large]. */
    @Volatile var exportScale = 0.0

    /** Taps on the art itself (nothing there to enlarge). */
    data class ArtTap(val tap: Tap, val background: Background)

    class Built(val page: Page, val artTaps: List<ArtTap>)

    private val WORDS = listOf(
        "WHAT", "ARE", "YOU", "DOING", "HERE", "I", "TOLD", "YOU", "NOT", "TO", "COME", "BACK", "WAIT", "FOR", "ME",
        "THAT'S", "IMPOSSIBLE", "HE", "SAID", "SHE", "WOULD", "BE", "FINE", "LET'S", "GO", "HURRY", "UP", "THE",
        "TRAIN", "IS", "LEAVING", "SOON", "DON'T", "WORRY", "ABOUT", "IT", "WE'LL", "MANAGE", "SOMEHOW", "REALLY?",
        "NO", "WAY", "THIS", "CAN'T", "HAPPEN", "AGAIN", "PROMISE", "ME", "YOU'LL", "STAY", "THANK", "YOU", "SO", "MUCH",
        "WHERE", "DID", "EVERYONE", "GO?", "LISTEN", "CAREFULLY", "MY", "FATHER", "KNEW", "STRANGE", "ENOUGH", "BUT", "WHY"
    )
    private val JAPANESE = listOf("なにこれ", "そうだね", "ありがとう", "まって", "だいじょうぶ", "いくぞ", "ほんとう", "わかった")
    private val SFX = listOf("BOOM", "KRAK", "WHAM", "DOKI", "GRR", "SLAM", "ZOOM", "THUD")

    private class Fonts(val list: List<Pair<String, Font>>, val japanese: Font, val shout: Font)

    private val fonts: Fonts by lazy {
        // The app's fonts: from PAPER_APP_DIR, or the project this runs in.
        val root = System.getenv("PAPER_APP_DIR")?.let(::File)
            ?: generateSequence(File("").absoluteFile) { it.parentFile }.firstOrNull { File(it, "app/src/main/res/font").isDirectory }
        fun load(path: String): Font? = runCatching { Font.createFont(Font.TRUETYPE_FONT, File(path)) }.getOrNull()
        val candidates = listOf(
            "Bangers" to "${root?.path}/app/src/main/res/font/bangers_regular.ttf",
            "MontserratBold" to "/usr/share/fonts/julietaula-montserrat-fonts/Montserrat-Bold.otf",
            "MontserratXBoldItalic" to "/usr/share/fonts/julietaula-montserrat-fonts/Montserrat-ExtraBoldItalic.otf",
            "FreeSansBold" to "/usr/share/fonts/gnu-free/FreeSansBold.ttf",
            "FreeSansBoldOblique" to "/usr/share/fonts/gnu-free/FreeSansBoldOblique.ttf",
            "Carlito" to "/usr/share/fonts/google-carlito-fonts/Carlito-Regular.ttf",
            "CarlitoItalic" to "/usr/share/fonts/google-carlito-fonts/Carlito-Italic.ttf",
            "ComfortaaBold" to "/usr/share/fonts/aajohan-comfortaa-fonts/Comfortaa-Bold.otf",
        )
        val loaded = candidates.mapNotNull { (n, p) -> load(p)?.let { n to it } }
            .ifEmpty { listOf("SansBold" to Font(Font.SANS_SERIF, Font.BOLD, 10)) }
        val ja = load("/usr/share/fonts/google-droid-sans-fonts/DroidSansJapanese.ttf") ?: Font(Font.SANS_SERIF, Font.PLAIN, 10)
        val shout = loaded.firstOrNull { it.first == "Bangers" }?.second ?: loaded.first().second
        Fonts(loaded, ja, shout)
    }

    /** The whole set: every kind on every background (adjusted where a pair makes no sense). */
    fun buildAll(seed: Long = 7L, copies: Int = 3): List<Built> = plan(seed, copies).map { it() }

    /**
     * The pages to build, one builder each (a built page holds a large canvas only while it is
     * drawn): every kind on every background, [copies] times with different text, fonts and placing.
     */
    fun plan(seed: Long = 7L, copies: Int = 3): List<() -> Built> {
        val rnd = Random(seed)
        val specs = mutableListOf<Pair<Kind, Background>>()
        repeat(copies) { for (k in Kind.entries) for (b in Background.entries) specs += k to b }
        specs.shuffle(rnd)
        return specs.chunked(6).mapIndexed { i, chunk -> { buildPage("syn%03d".format(i), chunk, seed * 1000 + i) } }
    }

    fun buildPage(name: String, specs: List<Pair<Kind, Background>>, seed: Long): Built {
        val rnd = Random(seed)
        val img = BufferedImage(CANVAS_W, CANVAS_H, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = Color.WHITE
        g.fillRect(0, 0, CANVAS_W, CANVAS_H)
        val margin = 70
        val gutter = 44
        val cols = 2
        val rows = 3
        val pw = (CANVAS_W - 2 * margin - (cols - 1) * gutter) / cols
        val ph = (CANVAS_H - 2 * margin - (rows - 1) * gutter) / rows
        val items = mutableListOf<Item>()
        val artTaps = mutableListOf<ArtTap>()
        specs.forEachIndexed { idx, (kind, bg0) ->
            val col = idx % cols
            val row = idx / cols
            val panel = Rectangle(margin + col * (pw + gutter), margin + row * (ph + gutter), pw, ph)
            val bg = adjustBackground(kind, bg0)
            // Each panel has its own random numbers: changing how one kind is drawn leaves the others as they were.
            val ctx = Ctx(g, Random(seed * 7919 + idx * 104729 + kind.ordinal), panel, bg, "$name-${idx}")
            val saved = g.clip
            g.clip = panel
            paintBackground(ctx)
            val item = drawItem(ctx, kind)
            g.clip = saved
            g.color = Color(15, 15, 15)
            g.stroke = BasicStroke(6f)
            g.draw(panel)
            ctx.afterBorder?.invoke()
            items += item
            // Two taps on the art, away from the item.
            val keepOut = (item.rect ?: item.lines.fold(null as Rectangle?) { a, l -> a?.union(l.box) ?: Rectangle(l.box) })
                ?.let { Rectangle(it.x - 60, it.y - 60, it.width + 120, it.height + 120) }
            var tries = 0
            var made = 0
            // Its own random numbers, so the items drawn don't depend on where art taps landed.
            val tapRnd = Random(seed * 31 + idx)
            while (made < 2 && tries++ < 60) {
                val x = panel.x + 30 + tapRnd.nextInt(panel.width - 60)
                val y = panel.y + 30 + tapRnd.nextInt(panel.height - 60)
                val sx = (x * SCALE).toInt()
                val sy = (y * SCALE).toInt()
                if (keepOut != null && keepOut.contains(sx, sy)) continue
                if (ctx.avoid.any { it.contains(x.toDouble(), y.toDouble()) }) continue
                artTaps += ArtTap(Tap(sx, sy, "art"), bg)
                made++
            }
        }
        g.dispose()
        val sw = (CANVAS_W * SCALE).roundToInt()
        val small = BufferedImage(sw, SAMPLE_H, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(img, 0, 0, sw, SAMPLE_H, null)
            dispose()
        }
        val page = Page(name, sw, SAMPLE_H, sample(img), small, items)
        if (exportScale > 0) {
            val lw = (CANVAS_W * exportScale).roundToInt()
            val lh = (CANVAS_H * exportScale).roundToInt()
            page.large = BufferedImage(lw, lh, BufferedImage.TYPE_INT_RGB).also { big ->
                big.createGraphics().apply {
                    setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                    drawImage(img, 0, 0, lw, lh, null)
                    dispose()
                }
            }
        }
        return Built(page, artTaps)
    }

    private fun adjustBackground(kind: Kind, bg: Background): Background = when {
        // A soft bubble or a halo is invisible on white; plain text on flat white is the white-panel case.
        (kind == Kind.SOFT || kind == Kind.HALO_TEXT) && bg == Background.WHITE -> Background.MID_GREY
        // A halo only shows on art darker than paper.
        kind == Kind.HALO_TEXT && bg in setOf(Background.LIGHT_GREY, Background.DOTS_LIGHT, Background.SPEED_LINES) -> Background.DOTS_DARK
        kind == Kind.NARRATION_ON_ART && bg in setOf(Background.WHITE, Background.LIGHT_GREY) -> Background.BUSY_ART
        kind == Kind.TEXT_ON_WHITE_PANEL -> Background.WHITE
        else -> bg
    }

    private class Ctx(val g: Graphics2D, val rnd: Random, val panel: Rectangle, val bg: Background, val id: String) {
        /** Drawn after the panel border (a bubble over it). */
        var afterBorder: (() -> Unit)? = null
        /** Canvas areas art taps keep away from. */
        val avoid = mutableListOf<Shape>()
    }

    // ---- Backgrounds ----

    private fun toneTile(period: Int, radius: Double, dot: Color, paper: Color): TexturePaint {
        val t = BufferedImage(period, period, BufferedImage.TYPE_INT_RGB)
        val tg = t.createGraphics()
        tg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        tg.color = paper
        tg.fillRect(0, 0, period, period)
        tg.color = dot
        val c = period / 2.0
        tg.fill(Ellipse2D.Double(c - radius, c - radius, radius * 2, radius * 2))
        tg.dispose()
        return TexturePaint(t, Rectangle(0, 0, period, period))
    }

    private fun paintBackground(ctx: Ctx) {
        val g = ctx.g
        val p = ctx.panel
        val r = ctx.rnd
        when (ctx.bg) {
            Background.WHITE -> { g.color = Color.WHITE; g.fill(p) }
            Background.LIGHT_GREY -> { g.color = Color(214, 214, 214); g.fill(p) }
            Background.MID_GREY -> { g.color = Color(140, 140, 140); g.fill(p) }
            Background.DARK -> { g.color = Color(32, 32, 36); g.fill(p) }
            Background.GRADIENT -> {
                g.paint = GradientPaint(0f, p.y.toFloat(), Color(240, 240, 240), 0f, (p.y + p.height).toFloat(), Color(80, 80, 80))
                g.fill(p)
            }
            Background.GLOW -> {
                g.paint = RadialGradientPaint(
                    Point2D.Double(p.centerX + r.nextInt(-200, 200), p.centerY), (p.width * 0.7).toFloat(),
                    floatArrayOf(0f, 1f), arrayOf(Color(255, 255, 255), Color(70, 70, 80))
                )
                g.fill(p)
            }
            Background.DOTS_LIGHT -> { g.paint = toneTile(9, 1.9, Color(20, 20, 20), Color.WHITE); g.fill(p) }
            Background.DOTS_DARK -> { g.paint = toneTile(8, 3.3, Color(20, 20, 20), Color.WHITE); g.fill(p) }
            Background.CROSSHATCH -> {
                g.color = Color(235, 235, 235); g.fill(p)
                g.color = Color(30, 30, 30); g.stroke = BasicStroke(2.2f)
                var d = -p.height
                while (d < p.width + p.height) {
                    g.draw(Line2D.Double((p.x + d).toDouble(), p.y.toDouble(), (p.x + d + p.height).toDouble(), (p.y + p.height).toDouble()))
                    g.draw(Line2D.Double((p.x + d).toDouble(), (p.y + p.height).toDouble(), (p.x + d + p.height).toDouble(), p.y.toDouble()))
                    d += 11
                }
            }
            Background.SPEED_LINES -> {
                g.color = Color.WHITE; g.fill(p)
                val cx = p.centerX + r.nextInt(-150, 150)
                val cy = p.centerY + r.nextInt(-150, 150)
                g.color = Color(20, 20, 20)
                var a = 0.0
                while (a < 2 * PI) {
                    val w = 0.004 + r.nextDouble() * 0.012
                    val inner = 180 + r.nextInt(220)
                    val path = Path2D.Double()
                    path.moveTo(cx + cos(a) * inner, cy + sin(a) * inner)
                    path.lineTo(cx + cos(a - w) * 1600, cy + sin(a - w) * 1600)
                    path.lineTo(cx + cos(a + w) * 1600, cy + sin(a + w) * 1600)
                    path.closePath()
                    g.fill(path)
                    a += 0.03 + r.nextDouble() * 0.05
                }
            }
            Background.BUSY_ART -> {
                g.color = Color(200 + r.nextInt(40), 200 + r.nextInt(40), 200 + r.nextInt(40)); g.fill(p)
                repeat(26) {
                    val v = 60 + r.nextInt(170)
                    g.color = Color(v, (v + r.nextInt(-30, 30)).coerceIn(0, 255), (v + r.nextInt(-30, 30)).coerceIn(0, 255))
                    val poly = Path2D.Double()
                    val x0 = p.x + r.nextInt(p.width)
                    val y0 = p.y + r.nextInt(p.height)
                    poly.moveTo(x0.toDouble(), y0.toDouble())
                    repeat(5) { poly.lineTo((x0 + r.nextInt(-260, 260)).toDouble(), (y0 + r.nextInt(-260, 260)).toDouble()) }
                    poly.closePath()
                    g.fill(poly)
                }
                g.color = Color(15, 15, 15)
                repeat(60) {
                    g.stroke = BasicStroke(1.5f + r.nextFloat() * 4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    val x0 = p.x + r.nextInt(p.width).toDouble()
                    val y0 = p.y + r.nextInt(p.height).toDouble()
                    g.draw(QuadCurve2D.Double(x0, y0, x0 + r.nextInt(-200, 200), y0 + r.nextInt(-200, 200), x0 + r.nextInt(-260, 260), y0 + r.nextInt(-260, 260)))
                }
            }
            Background.NOISE -> {
                val cell = 3
                var y = p.y
                while (y < p.y + p.height) {
                    var x = p.x
                    while (x < p.x + p.width) {
                        val v = 120 + r.nextInt(90)
                        g.color = Color(v, v, v)
                        g.fillRect(x, y, cell, cell)
                        x += cell
                    }
                    y += cell
                }
            }
            Background.SKY -> { g.color = Color(135, 190, 235); g.fill(p) }
            Background.COLOR_GRADIENT -> {
                g.paint = GradientPaint(p.x.toFloat(), p.y.toFloat(), Color(255, 196, 140), (p.x + p.width).toFloat(), (p.y + p.height).toFloat(), Color(110, 70, 150))
                g.fill(p)
            }
        }
    }

    // ---- Text ----

    private class Laid(val glyphs: List<Shape>, val outline: Shape, val lines: List<Pair<Rectangle2D, String>>, val bounds: Rectangle2D, val vertical: Boolean, val size: Float)

    private val frc = FontRenderContext(null, true, true)

    private fun randomLines(r: Random, lines: Int, wordsPerLine: IntRange): List<String> =
        List(lines) { List(r.nextInt(wordsPerLine.first, wordsPerLine.last + 1)) { WORDS[r.nextInt(WORDS.size)] }.joinToString(" ") }

    private fun layout(text: List<String>, font: Font, cx: Double, cy: Double): Laid {
        val lineH = font.size2D * 1.18
        val gvs = text.map { font.createGlyphVector(frc, it) }
        val widths = gvs.map { it.visualBounds.width }
        val total = lineH * text.size
        val glyphs = mutableListOf<Shape>()
        val all = Area()
        val lineBoxes = mutableListOf<Pair<Rectangle2D, String>>()
        gvs.forEachIndexed { i, gv ->
            val vb = gv.visualBounds
            val x = cx - widths[i] / 2 - vb.x
            val baseline = cy - total / 2 + lineH * i + font.size2D * 0.86
            val o = gv.getOutline(x.toFloat(), baseline.toFloat())
            all.add(Area(o))
            for (k in 0 until gv.numGlyphs) {
                val gb = gv.getGlyphOutline(k, x.toFloat(), baseline.toFloat())
                if (!gb.bounds2D.isEmpty) glyphs += gb
            }
            lineBoxes += o.bounds2D to text[i]
        }
        return Laid(glyphs, all, lineBoxes, all.bounds2D, false, font.size2D)
    }

    private fun layoutVertical(cols: List<String>, font: Font, cx: Double, cy: Double): Laid {
        val cell = font.size2D * 1.05
        val glyphs = mutableListOf<Shape>()
        val all = Area()
        val lineBoxes = mutableListOf<Pair<Rectangle2D, String>>()
        val maxLen = cols.maxOf { it.length }
        val left = cx + cell * cols.size / 2.0
        cols.forEachIndexed { c, s ->
            val colX = left - cell * (c + 1)
            val colArea = Area()
            s.forEachIndexed { k, ch ->
                val gv = font.createGlyphVector(frc, ch.toString())
                val vb = gv.visualBounds
                val y = cy - cell * maxLen / 2.0 + cell * k
                val o = gv.getOutline((colX + (cell - vb.width) / 2 - vb.x).toFloat(), (y + (cell - vb.height) / 2 - vb.y).toFloat())
                glyphs += o
                colArea.add(Area(o))
            }
            all.add(colArea)
            lineBoxes += colArea.bounds2D to s
        }
        return Laid(glyphs, all, lineBoxes, all.bounds2D, true, font.size2D)
    }

    private fun drawText(g: Graphics2D, laid: Laid, ink: Color, halo: Color? = null, haloWidth: Float = 0f) {
        if (halo != null) {
            g.color = halo
            g.stroke = BasicStroke(haloWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(laid.outline)
        }
        g.color = ink
        g.fill(laid.outline)
    }

    // ---- Items ----

    private fun pickFont(r: Random): Pair<String, Font> = fonts.list[r.nextInt(fonts.list.size)]

    private fun pickInk(r: Random, onDark: Boolean): Ink =
        if (onDark) Ink.WHITE else listOf(Ink.BLACK, Ink.BLACK, Ink.BLACK, Ink.DARK_GREY, Ink.RED, Ink.BLUE, Ink.GREEN)[r.nextInt(7)]

    private fun s(v: Double) = (v * SCALE).roundToInt()

    private fun sampleRect(r: Rectangle2D, clip: Rectangle2D? = null): Rectangle {
        val c = if (clip != null) r.createIntersection(clip) else r
        return Rectangle(s(c.x), s(c.y), max(1, s(c.width)), max(1, s(c.height)))
    }

    private fun lineList(laid: Laid): List<TextLine> = laid.lines.map { (b, t) ->
        TextLine(sampleRect(b), t, laid.vertical, s(if (laid.vertical) laid.size.toDouble() else b.height))
    }

    /** Tap points for a bubble: on letters of the first and last line, and on its empty paper. */
    private fun bubbleTaps(laid: Laid, body: Shape, clip: Rectangle2D?): List<Tap> {
        val taps = mutableListOf<Tap>()
        val gs = laid.glyphs
        fun glyphTap(gl: Shape, where: String) {
            val b = gl.bounds2D
            // The middle of the letter's ink: its centre, or the nearest inked point to it.
            var px = b.centerX
            var py = b.centerY
            if (!gl.contains(px, py)) {
                var best = Double.MAX_VALUE
                var yy = b.minY
                while (yy <= b.maxY) {
                    var xx = b.minX
                    while (xx <= b.maxX) {
                        if (gl.contains(xx, yy)) {
                            val d = (xx - b.centerX) * (xx - b.centerX) + (yy - b.centerY) * (yy - b.centerY)
                            if (d < best) { best = d; px = xx; py = yy }
                        }
                        xx += 1.0
                    }
                    yy += 1.0
                }
            }
            if (clip == null || clip.contains(px, py)) taps += Tap(s(px), s(py), where)
        }
        if (gs.isNotEmpty()) {
            glyphTap(gs[gs.size / 2], "letter")
            if (gs.size > 2) glyphTap(gs.last(), "letter-last")
        }
        // Empty paper: left of the text, halfway to the outline.
        val tb = laid.bounds
        val y = tb.centerY
        var x = tb.minX - 2
        while (x > tb.minX - 2000 && body.contains(x, y) && (clip == null || clip.contains(x, y))) x -= 2
        val px = (tb.minX + x) / 2
        if (tb.minX - x > 24 && body.contains(px, y) && !laid.outline.contains(px, y)) taps += Tap(s(px), s(y), "paper")
        return taps
    }

    private fun ellipseAround(tb: Rectangle2D, kx: Double = 1.45, ky: Double = 1.6, pad: Double = 26.0): Ellipse2D.Double {
        val rx = tb.width / 2 * kx + pad
        val ry = tb.height / 2 * ky + pad
        return Ellipse2D.Double(tb.centerX - rx, tb.centerY - ry, rx * 2, ry * 2)
    }

    private fun tailFor(body: Rectangle2D, r: Random): Shape {
        val left = r.nextBoolean()
        val bx = body.centerX + (if (left) -1 else 1) * body.width * 0.18
        val by = body.maxY - body.height * 0.08
        val tip = Point2D.Double(bx + (if (left) -1 else 1) * (40 + r.nextInt(70)), body.maxY + 60 + r.nextInt(60))
        val p = GeneralPath()
        p.moveTo(bx - 26, by)
        p.lineTo(tip.x, tip.y)
        p.lineTo(bx + 26, by)
        p.closePath()
        return p
    }

    private fun fillAndOutline(g: Graphics2D, shape: Shape, fill: Color, line: Color?, width: Float, dashed: Boolean = false) {
        g.color = fill
        g.fill(shape)
        if (line != null) {
            g.color = line
            g.stroke = if (dashed) BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, floatArrayOf(18f, 12f), 0f)
            else BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(shape)
        }
    }

    private fun cloudShape(core: Ellipse2D, r: Random): Area {
        val a = Area(core)
        val n = 11 + r.nextInt(5)
        val cx = core.centerX
        val cy = core.centerY
        val rx = core.width / 2
        val ry = core.height / 2
        for (i in 0 until n) {
            val t = 2 * PI * i / n + r.nextDouble() * 0.15
            val rad = min(rx, ry) * (0.28 + r.nextDouble() * 0.08)
            val x = cx + cos(t) * rx * 0.92
            val y = cy + sin(t) * ry * 0.92
            a.add(Area(Ellipse2D.Double(x - rad, y - rad, rad * 2, rad * 2)))
        }
        return a
    }

    private fun burstShape(core: Ellipse2D, r: Random): Shape {
        val n = 14 + r.nextInt(8)
        val cx = core.centerX
        val cy = core.centerY
        val rx = core.width / 2
        val ry = core.height / 2
        val p = GeneralPath()
        for (i in 0 until n * 2) {
            val t = PI * i / n
            val k = if (i % 2 == 0) 1.32 + r.nextDouble() * 0.22 else 0.97
            val x = cx + cos(t) * rx * k
            val y = cy + sin(t) * ry * k
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.closePath()
        return p
    }

    private fun polygonAround(tb: Rectangle2D, sides: Int, pad: Double): Shape {
        val rx = tb.width / 2 + pad + tb.height * 0.35
        val ry = tb.height / 2 + pad
        val p = GeneralPath()
        for (i in 0 until sides) {
            val t = 2 * PI * i / sides + PI / sides
            val x = tb.centerX + cos(t) * rx / cos(PI / sides)
            val y = tb.centerY + sin(t) * ry / cos(PI / sides)
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.closePath()
        return p
    }

    private fun drawItem(ctx: Ctx, kind: Kind): Item {
        val g = ctx.g
        val r = ctx.rnd
        val p = ctx.panel
        val (fontName, baseFont) = pickFont(r)
        val size = (38 + r.nextInt(14)).toFloat()
        val font = baseFont.deriveFont(size)
        val darkBg = ctx.bg in setOf(Background.DARK, Background.DOTS_DARK, Background.MID_GREY)
        val cx = p.centerX + r.nextInt(-p.width / 8, p.width / 8 + 1)
        val cy = p.centerY + r.nextInt(-p.height / 10, p.height / 10 + 1)
        val panelClip = Rectangle2D.Double(p.x + 3.0, p.y + 3.0, p.width - 6.0, p.height - 6.0)

        fun bubble(
            text: Laid, body: Shape, fill: Color, line: Color?, ink: Ink, lineWidth: Float = 5f, dashed: Boolean = false,
            extra: Shape? = null, rectShape: Shape = body, clip: Rectangle2D? = panelClip, halo: Color? = null,
        ): Item {
            fillAndOutline(g, body, fill, line, lineWidth, dashed)
            extra?.let { fillAndOutline(g, it, fill, line, lineWidth * 0.8f) }
            drawText(g, text, ink.rgb, halo, if (halo != null) 6f else 0f)
            ctx.avoid += body
            val gt = rectShape.bounds2D.let { b -> Rectangle2D.Double(b.x - lineWidth / 2, b.y - lineWidth / 2, b.width + lineWidth, b.height + lineWidth) }
            return Item(ctx.id, kind, ctx.bg, ink, fontName, sampleRect(gt, clip), bubbleTaps(text, body, clip), lineList(text))
        }

        return when (kind) {
            Kind.OVAL, Kind.ROUND, Kind.BOX, Kind.ROUNDED_BOX, Kind.CLOUD, Kind.BURST, Kind.HEXAGON,
            Kind.WHISPER, Kind.DOUBLE_LINE, Kind.TINY_TEXT, Kind.LONG_TEXT -> {
                val f = when (kind) {
                    Kind.TINY_TEXT -> font.deriveFont(24f + r.nextInt(5))
                    Kind.BURST -> fonts.shout.deriveFont(size + 14)
                    else -> font
                }
                val lines = when (kind) {
                    Kind.LONG_TEXT -> randomLines(r, 5 + r.nextInt(2), 2..3)
                    Kind.BURST -> randomLines(r, 1 + r.nextInt(2), 1..2).map { it + "!" }
                    else -> randomLines(r, 1 + r.nextInt(3), 1..3)
                }
                val text = layout(lines, f, cx, cy)
                val ink = pickInk(r, false)
                val tb = text.bounds
                val core = ellipseAround(tb)
                when (kind) {
                    Kind.OVAL, Kind.TINY_TEXT -> {
                        val tail = tailFor(core.bounds2D, r)
                        val body = Area(core).apply { add(Area(tail)) }
                        bubble(text, body, Color.WHITE, Color(15, 15, 15), ink, 4f + r.nextInt(3), rectShape = core)
                    }
                    Kind.ROUND -> {
                        val rad = max(core.width, core.height) / 2
                        bubble(text, Ellipse2D.Double(tb.centerX - rad, tb.centerY - rad, rad * 2, rad * 2), Color.WHITE, Color(15, 15, 15), ink)
                    }
                    Kind.BOX -> {
                        val box = Rectangle2D.Double(tb.x - 34, tb.y - 30, tb.width + 68, tb.height + 60)
                        bubble(text, box, Color.WHITE, Color(15, 15, 15), ink, 4f)
                    }
                    Kind.ROUNDED_BOX, Kind.LONG_TEXT -> {
                        val box = RoundRectangle2D.Double(tb.x - 40, tb.y - 36, tb.width + 80, tb.height + 72, 60.0, 60.0)
                        bubble(text, box, Color.WHITE, Color(15, 15, 15), ink, 4f)
                    }
                    Kind.CLOUD -> {
                        val cloud = cloudShape(core, r)
                        val b = cloud.bounds2D
                        val puff1 = Ellipse2D.Double(b.maxX - 10, b.maxY + 10, 34.0, 26.0)
                        val puff2 = Ellipse2D.Double(b.maxX + 28, b.maxY + 44, 20.0, 16.0)
                        fillAndOutline(g, puff1, Color.WHITE, Color(15, 15, 15), 4f)
                        fillAndOutline(g, puff2, Color.WHITE, Color(15, 15, 15), 4f)
                        bubble(text, cloud, Color.WHITE, Color(15, 15, 15), ink, 4f)
                    }
                    Kind.BURST -> bubble(text, burstShape(core, r), Color.WHITE, Color(15, 15, 15), ink, 5f)
                    Kind.HEXAGON -> bubble(text, polygonAround(tb, if (r.nextBoolean()) 6 else 8, 34.0), Color.WHITE, Color(15, 15, 15), ink, 4f)
                    Kind.WHISPER -> bubble(text, core, Color.WHITE, Color(15, 15, 15), ink, 4f, dashed = true)
                    Kind.DOUBLE_LINE -> {
                        val item = bubble(text, core, Color.WHITE, Color(15, 15, 15), ink, 8f)
                        val inner = Ellipse2D.Double(core.x + 14, core.y + 14, core.width - 28, core.height - 28)
                        g.color = Color(15, 15, 15)
                        g.stroke = BasicStroke(2.5f)
                        g.draw(inner)
                        item
                    }
                    else -> error("unreachable")
                }
            }
            Kind.SOFT -> {
                val text = layout(randomLines(r, 1 + r.nextInt(3), 1..3), font, cx, cy)
                bubble(text, ellipseAround(text.bounds), Color.WHITE, null, pickInk(r, false))
            }
            Kind.DARK -> {
                val text = layout(randomLines(r, 1 + r.nextInt(3), 1..3), font, cx, cy)
                val fill = if (r.nextBoolean()) Color(14, 14, 16) else Color(20, 30, 92)
                val line = if (darkBg) Color(245, 245, 245) else Color(10, 10, 10)
                bubble(text, ellipseAround(text.bounds), fill, line, Ink.WHITE, 4f)
            }
            Kind.GREY_FILL -> {
                val text = layout(randomLines(r, 1 + r.nextInt(3), 1..3), font, cx, cy)
                val v = 190 + r.nextInt(30)
                bubble(text, ellipseAround(text.bounds), Color(v, v, v), Color(15, 15, 15), Ink.BLACK, 4f)
            }
            Kind.COLOR_FILL -> {
                val text = layout(randomLines(r, 1 + r.nextInt(3), 1..3), font, cx, cy)
                val fill = listOf(Color(255, 245, 170), Color(255, 205, 220), Color(200, 225, 255), Color(210, 245, 205))[r.nextInt(4)]
                val ink = listOf(Ink.BLACK, Ink.RED, Ink.BLUE, Ink.GREEN, Ink.DARK_GREY)[r.nextInt(5)]
                val shape = if (r.nextBoolean()) ellipseAround(text.bounds) else text.bounds.let { RoundRectangle2D.Double(it.x - 40, it.y - 34, it.width + 80, it.height + 68, 40.0, 40.0) }
                bubble(text, shape, fill, Color(25, 25, 25), ink, 4f)
            }
            Kind.TONE_FILL -> {
                val text = layout(randomLines(r, 1 + r.nextInt(3), 1..3), font, cx, cy)
                val body = ellipseAround(text.bounds)
                // Real tone in a ~1300 px sample is 2-3 px per dot: black dots on white paper.
                val period = 5 + r.nextInt(2)
                g.paint = toneTile(period, period * 0.42, Color(15, 15, 15), Color.WHITE)
                g.fill(body)
                g.color = Color(250, 250, 250); g.stroke = BasicStroke(9f); g.draw(body)
                g.color = Color(15, 15, 15); g.stroke = BasicStroke(3f)
                g.draw(Ellipse2D.Double(body.x - 6, body.y - 6, body.width + 12, body.height + 12))
                drawText(g, text, Ink.WHITE.rgb, Color(10, 10, 10), 7f)
                ctx.avoid += body
                val b = body.bounds2D
                Item(ctx.id, kind, ctx.bg, Ink.WHITE, fontName, sampleRect(Rectangle2D.Double(b.x - 8, b.y - 8, b.width + 16, b.height + 16), panelClip), bubbleTaps(text, body, panelClip), lineList(text))
            }
            Kind.JOINED, Kind.OVERLAP_BOXES -> {
                val f = font.deriveFont(size - 4)
                val lines1 = randomLines(r, 1 + r.nextInt(2), 1..2)
                val lines2 = randomLines(r, 1 + r.nextInt(2), 1..2)
                fun around(t: Laid): Shape = if (kind == Kind.JOINED) ellipseAround(t.bounds)
                else t.bounds.let { Rectangle2D.Double(it.x - 40, it.y - 34, it.width + 80, it.height + 68) }
                val t1 = layout(lines1, f, cx - 130.0, cy - 80.0)
                val s1 = around(t1)
                // Slide the second one in from the lower right until the two overlap by a fair share,
                // without either covering the other's text.
                val dir = if (r.nextBoolean()) 0.55 else 0.25
                fun at(d: Double) = layout(lines2, f, t1.bounds.centerX + cos(dir) * d, t1.bounds.centerY + sin(dir) * d)
                fun overlapShare(a: Shape, b: Shape): Double {
                    val i = Area(a).apply { intersect(Area(b)) }.bounds2D
                    val bb = b.bounds2D
                    return if (i.isEmpty) 0.0 else i.width * i.height / min(a.bounds2D.width * a.bounds2D.height, bb.width * bb.height)
                }
                fun covers(shape: Shape, text: Laid) = !Area(shape).apply { intersect(Area(text.bounds)) }.bounds2D.isEmpty
                var dist = 900.0
                var t2 = at(dist)
                var s2 = around(t2)
                while (dist > 60) {
                    val nt = at(dist - 10)
                    val ns = around(nt)
                    if (covers(ns, t1) || covers(s1, nt)) break
                    dist -= 10; t2 = nt; s2 = ns
                    if (overlapShare(s1, s2) > 0.08) break
                }
                val union = Area(s1).apply { add(Area(s2)) }
                g.color = Color(15, 15, 15); g.stroke = BasicStroke(5f)
                g.draw(s1); g.draw(s2)
                g.color = Color.WHITE
                g.fill(s1); g.fill(s2)
                val ink = pickInk(r, false)
                drawText(g, t1, ink.rgb); drawText(g, t2, ink.rgb)
                ctx.avoid += union
                val b = union.bounds2D
                val gt = Rectangle2D.Double(b.x - 3, b.y - 3, b.width + 6, b.height + 6)
                Item(ctx.id, kind, ctx.bg, ink, fontName, sampleRect(gt, panelClip),
                    bubbleTaps(t1, union, panelClip) + bubbleTaps(t2, union, panelClip).filter { it.where != "paper" },
                    lineList(t1) + lineList(t2))
            }
            Kind.CUT_BY_EDGE -> {
                // A bubble running off the panel's top or side edge. Letterers keep the text inside
                // the panel: it sits just inside the edge and only the bubble's rim is cut away.
                val text0 = layout(randomLines(r, 2, 1..2), font, 0.0, 0.0)
                val tw = text0.bounds.width
                val th = text0.bounds.height
                val inset = 22.0
                val (tx, ty) = when (r.nextInt(3)) {
                    0 -> p.centerX to p.y + inset + th / 2
                    1 -> p.x + inset + tw / 2 to p.centerY
                    else -> p.maxX - inset - tw / 2 to p.centerY
                }
                val text = layout(text0.lines.map { it.second }, font, tx, ty)
                bubble(text, ellipseAround(text.bounds), Color.WHITE, Color(15, 15, 15), pickInk(r, false), 4f)
            }
            Kind.INTO_GUTTER -> {
                val text = layout(randomLines(r, 2, 1..2), font, p.centerX, p.y + 10.0)
                val body = ellipseAround(text.bounds)
                val ink = pickInk(r, false)
                val gt = body.bounds2D.let { Rectangle2D.Double(it.x - 3, it.y - 3, it.width + 6, it.height + 6) }
                ctx.avoid += body
                ctx.afterBorder = {
                    fillAndOutline(g, body, Color.WHITE, Color(15, 15, 15), 4f)
                    drawText(g, text, ink.rgb)
                }
                Item(ctx.id, kind, ctx.bg, ink, fontName, sampleRect(gt, Rectangle2D.Double(0.0, 0.0, CANVAS_W.toDouble(), CANVAS_H.toDouble())), bubbleTaps(text, body, null), lineList(text))
            }
            Kind.ELLIPSIS, Kind.EXCLAIM -> {
                val str = if (kind == Kind.ELLIPSIS) listOf("…", "...", "……")[r.nextInt(3)] else listOf("!", "?!", "?", "!!")[r.nextInt(4)]
                val f = if (kind == Kind.EXCLAIM) fonts.shout.deriveFont(size + 10) else font
                val text = layout(listOf(str), f, cx, cy)
                val tb = text.bounds
                val rad = max(tb.width, tb.height) / 2 + 46
                val body = Ellipse2D.Double(tb.centerX - rad * 1.25, tb.centerY - rad, rad * 2.5, rad * 2)
                bubble(text, body, Color.WHITE, Color(15, 15, 15), Ink.BLACK, 4f)
            }
            Kind.VERTICAL_JA -> {
                val cols = List(1 + r.nextInt(3)) { JAPANESE[r.nextInt(JAPANESE.size)] }
                val text = layoutVertical(cols, fonts.japanese.deriveFont(size), cx, cy)
                val body = ellipseAround(text.bounds, 1.55, 1.3)
                bubble(text, body, Color.WHITE, Color(15, 15, 15), Ink.BLACK, 4f)
            }
            Kind.HALO_TEXT -> {
                val text = layout(randomLines(r, 2 + r.nextInt(2), 2..3), font, cx, cy)
                // White letters in a black halo only show on art lighter than the halo.
                val ink = if (r.nextInt(3) == 0 && !darkBg) Ink.WHITE else Ink.BLACK
                val halo = if (ink == Ink.WHITE) Color(10, 10, 10) else Color(252, 252, 252)
                drawText(g, text, ink.rgb, halo, 9f)
                val b = text.bounds
                ctx.avoid += Rectangle2D.Double(b.x - 10, b.y - 10, b.width + 20, b.height + 20)
                Item(ctx.id, kind, ctx.bg, ink, fontName, sampleRect(Rectangle2D.Double(b.x - 5, b.y - 5, b.width + 10, b.height + 10), panelClip),
                    bubbleTaps(text, Rectangle2D.Double(b.x - 4, b.y - 4, b.width + 8, b.height + 8), panelClip).filter { it.where != "paper" }, lineList(text))
            }
            Kind.NARRATION_ON_ART, Kind.TEXT_ON_WHITE_PANEL -> {
                val lines = if (kind == Kind.TEXT_ON_WHITE_PANEL) randomLines(r, 1 + r.nextInt(2), 1..3) else randomLines(r, 2 + r.nextInt(2), 2..3)
                val (x, y) = if (kind == Kind.TEXT_ON_WHITE_PANEL) (p.x + 260.0) to (p.y + 110.0) else cx to cy
                val text = layout(lines, font, x, y)
                val ink = pickInk(r, ctx.bg == Background.DARK)
                drawText(g, text, ink.rgb)
                ctx.avoid += text.bounds
                Item(ctx.id, kind, ctx.bg, ink, fontName, null, bubbleTaps(text, text.bounds, panelClip).filter { it.where != "paper" }, lineList(text))
            }
            Kind.SOUND_EFFECT -> {
                val word = SFX[r.nextInt(SFX.size)]
                val f = (if (r.nextBoolean()) fonts.shout else baseFont).deriveFont(110f + r.nextInt(60))
                val laid = layout(listOf(word), f, 0.0, 0.0)
                val at = AffineTransform()
                at.translate(cx, cy)
                at.rotate((r.nextDouble() - 0.5) * 0.7)
                val outline = at.createTransformedShape(laid.outline)
                val fill = if (r.nextBoolean()) Color.WHITE else Color(20, 20, 20)
                val line = if (fill == Color.WHITE) Color(15, 15, 15) else Color(250, 250, 250)
                g.color = line; g.stroke = BasicStroke(12f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND); g.draw(outline)
                g.color = fill; g.fill(outline)
                ctx.avoid += outline.bounds2D
                val glyphs = laid.glyphs.map { at.createTransformedShape(it) }
                val taps = glyphs.take(3).map { gl -> val b = gl.bounds2D; Tap(s(b.centerX), s(b.centerY), "sfx") }
                Item(ctx.id, kind, ctx.bg, Ink.BLACK, fontName, null, taps, listOf(TextLine(sampleRect(outline.bounds2D), word, false, s(laid.bounds.height))))
            }
            Kind.FACE -> {
                val hr = 230.0
                val head = Ellipse2D.Double(cx - hr * 0.85, cy - hr, hr * 1.7, hr * 2.1)
                fillAndOutline(g, head, Color(250, 232, 218), Color(20, 20, 20), 5f)
                // Hair strands.
                g.color = Color(20, 20, 20)
                repeat(22) {
                    g.stroke = BasicStroke(3f)
                    val x0 = head.x + r.nextDouble() * head.width
                    g.draw(QuadCurve2D.Double(x0, head.y - 30, x0 + r.nextInt(-40, 40), head.y + 60, x0 + r.nextInt(-60, 60), head.y + 120 + r.nextInt(60)))
                }
                val taps = mutableListOf<Tap>()
                for (side in listOf(-1, 1)) {
                    val ex = cx + side * 80.0
                    val ey = cy + 10.0
                    g.color = Color.WHITE; g.fill(Ellipse2D.Double(ex - 40, ey - 50, 80.0, 100.0))
                    g.color = Color(20, 20, 20); g.stroke = BasicStroke(4f); g.draw(Ellipse2D.Double(ex - 40, ey - 50, 80.0, 100.0))
                    g.fill(Ellipse2D.Double(ex - 26, ey - 36, 52.0, 76.0))
                    g.color = Color.WHITE; g.fill(Ellipse2D.Double(ex - 14, ey - 28, 16.0, 18.0))
                    g.color = Color(20, 20, 20); g.stroke = BasicStroke(5f)
                    g.draw(Line2D.Double(ex - 40, ey - 80, ex + 40, ey - 90 + side * 6))
                    taps += Tap(s(ex), s(ey + 10), "eye")
                }
                g.stroke = BasicStroke(4f)
                g.draw(QuadCurve2D.Double(cx - 40, cy + 120, cx, cy + 145, cx + 40, cy + 120))
                taps += Tap(s(cx), s(cy + 132), "mouth")
                // Blush hatching.
                for (side in listOf(-1, 1)) for (k in 0 until 4) {
                    val bx = cx + side * 120.0 + k * 9
                    g.draw(Line2D.Double(bx, cy + 70, bx - 8, cy + 92))
                }
                taps += Tap(s(cx + 120.0 + 13), s(cy + 81), "blush")
                ctx.avoid += head
                Item(ctx.id, kind, ctx.bg, Ink.BLACK, "-", null, taps, emptyList())
            }
            Kind.WINDOWS -> {
                val bw = 420.0
                val bh = 560.0
                val bld = Rectangle2D.Double(cx - bw / 2, cy - bh / 2, bw, bh)
                fillAndOutline(g, bld, Color(238, 238, 238), Color(20, 20, 20), 5f)
                val taps = mutableListOf<Tap>()
                for (row in 0 until 7) for (c in 0 until 5) {
                    val wx = bld.x + 30 + c * 76
                    val wy = bld.y + 30 + row * 74
                    g.color = Color(40, 40, 40)
                    g.fill(Rectangle2D.Double(wx, wy, 40.0, 46.0))
                    if (row == 3 && c in 1..3) taps += Tap(s(wx + 20), s(wy + 23), "window")
                }
                ctx.avoid += bld
                Item(ctx.id, kind, ctx.bg, Ink.BLACK, "-", null, taps, emptyList())
            }
        }
    }

    // ---- Sampling ----

    /** Luma with the magnifier's weights, shrunk by point-sampled bilinear filtering (Skia's createBitmap with filter). */
    private fun sample(img: BufferedImage): IntArray {
        val w = img.width
        val h = img.height
        val full = IntArray(w * h)
        val px = img.getRGB(0, 0, w, h, null, 0, w)
        for (i in px.indices) {
            val c = px[i]
            full[i] = (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) shr 8
        }
        val sw = (w * SCALE).roundToInt()
        val sh = SAMPLE_H
        val out = IntArray(sw * sh)
        for (y in 0 until sh) {
            val fy = ((y + 0.5) / SCALE - 0.5).coerceIn(0.0, h - 1.0)
            val y0 = floor(fy).toInt()
            val y1 = min(h - 1, y0 + 1)
            val ty = fy - y0
            for (x in 0 until sw) {
                val fx = ((x + 0.5) / SCALE - 0.5).coerceIn(0.0, w - 1.0)
                val x0 = floor(fx).toInt()
                val x1 = min(w - 1, x0 + 1)
                val tx = fx - x0
                val top = full[y0 * w + x0] * (1 - tx) + full[y0 * w + x1] * tx
                val bot = full[y1 * w + x0] * (1 - tx) + full[y1 * w + x1] * tx
                out[y * sw + x] = (top * (1 - ty) + bot * ty).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    /** Box overlap: intersection over union. */
    fun iou(a: Rectangle, l: Int, t: Int, r: Int, b: Int): Double {
        val ix = max(0, min(a.x + a.width, r) - max(a.x, l))
        val iy = max(0, min(a.y + a.height, b) - max(a.y, t))
        val inter = ix.toDouble() * iy
        val union = a.width.toDouble() * a.height + (r - l).toDouble() * (b - t) - inter
        return if (union <= 0) 0.0 else inter / union
    }
}
