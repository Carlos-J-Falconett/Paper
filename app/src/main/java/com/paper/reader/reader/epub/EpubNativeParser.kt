package com.paper.reader.reader.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.storage.LocalEpubArchive
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.reader.common.PromoPageDetector
import java.net.URLDecoder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** String annotation tag attached to clickable links inside EPUB paragraphs. */
internal const val EPUB_LINK_TAG = "EPUB_LINK"

internal enum class EpubBlockAlign {
    DEFAULT,
    CENTER,
    RIGHT
}

internal sealed interface EpubBlock {
    val anchorIds: Set<String>

    data class FullImage(
        val archiveHref: String,
        val caption: String = "",
        override val anchorIds: Set<String> = emptySet()
    ) : EpubBlock

    data class InlineImage(
        val archiveHref: String,
        val alt: String = "",
        override val anchorIds: Set<String> = emptySet()
    ) : EpubBlock

    data class Heading(
        val level: Int,
        val text: AnnotatedString,
        val align: EpubBlockAlign = EpubBlockAlign.CENTER,
        override val anchorIds: Set<String> = emptySet()
    ) : EpubBlock

    data class Paragraph(
        val text: AnnotatedString,
        val align: EpubBlockAlign = EpubBlockAlign.DEFAULT,
        val isQuote: Boolean = false,
        val isListItem: Boolean = false,
        val isLinkLine: Boolean = false,
        override val anchorIds: Set<String> = emptySet()
    ) : EpubBlock

    data class SceneBreak(
        val symbol: String = "✦  ✦  ✦",
        override val anchorIds: Set<String> = emptySet()
    ) : EpubBlock
}

internal data class EpubParsedChapter(
    val spineIndex: Int,
    val href: String,
    val title: String?,
    val blocks: List<EpubBlock>,
    val isSingleImageChapter: Boolean,
    val isPromoChapter: Boolean = false
)

internal sealed interface EpubPageItem {
    data class TextBlock(
        val text: AnnotatedString,
        val style: TextStyle,
        val topSpacePx: Int,
        val bottomSpacePx: Int,
        val isQuote: Boolean = false,
        val isHeading: Boolean = false,
        /** Index of the source [EpubBlock] in the parsed chapter (for persistent highlights). */
        val blockIndex: Int = -1,
        /** Character offset of [text]`[0]` within the source block's display text. */
        val startOffset: Int = 0,
        /** Horizontal inset on the leading edge to keep clear of a left-side camera cutout. */
        val startInsetPx: Int = 0,
        /** Horizontal inset on the trailing edge to keep clear of a right-side camera cutout. */
        val endInsetPx: Int = 0
    ) : EpubPageItem

    /**
     * One visual line split across both sides of a center camera cutout on the same baseline so
     * words flow seamlessly around the camera while keeping highlights and links intact.
     */
    data class SplitLineBlock(
        val left: TextBlock?,
        val right: TextBlock?,
        val leftWidthPx: Int,
        val gapPx: Int,
        val rightWidthPx: Int,
        val topSpacePx: Int,
        val bottomSpacePx: Int
    ) : EpubPageItem

    data class ImageBlock(
        val archiveHref: String,
        val heightPx: Int,
        val topSpacePx: Int,
        val bottomSpacePx: Int
    ) : EpubPageItem

    data class BreakBlock(
        val symbol: String,
        val topSpacePx: Int,
        val bottomSpacePx: Int
    ) : EpubPageItem
}

internal sealed interface EpubPage {
    val spineIndex: Int
    val chapterTitle: String?
    val anchors: Set<String>

    data class FullImage(
        override val spineIndex: Int,
        override val chapterTitle: String?,
        val archiveHref: String,
        val caption: String = "",
        override val anchors: Set<String> = emptySet()
    ) : EpubPage

    data class Composed(
        override val spineIndex: Int,
        override val chapterTitle: String?,
        val items: List<EpubPageItem>,
        val pageInChapter: Int,
        val chapterPageCount: Int,
        override val anchors: Set<String> = emptySet()
    ) : EpubPage
}

internal data class EpubSpread(
    val spineIndex: Int,
    /** Spread index within this chapter (0..chapterSpreadCount-1). */
    val pageInChapter: Int,
    val chapterSpreadCount: Int,
    val left: EpubPage,
    val right: EpubPage?,
    /** True for 1-page full-bleed cover/illustration or single frontmatter page centered on wide screens. */
    val isSingleCentered: Boolean,
    val anchors: Set<String>
) {
    /** Words of text on this spread (both pages), for reading stats. */
    val wordCount: Int by lazy {
        fun words(page: EpubPage?): Int = (page as? EpubPage.Composed)?.items?.sumOf { item ->
            when (item) {
                is EpubPageItem.TextBlock -> countWords(item.text.text)
                is EpubPageItem.SplitLineBlock ->
                    (item.left?.let { countWords(it.text.text) } ?: 0) +
                        (item.right?.let { countWords(it.text.text) } ?: 0)
                else -> 0
            }
        } ?: 0
        words(left) + words(right)
    }

    val imageHrefs: List<String> by lazy {
        buildList {
            collectPageImages(left, this)
            if (right != null) collectPageImages(right, this)
        }
    }

    companion object {
        /** Runs of letters or digits (apostrophes and hyphens inside a word don't split it). */
        internal fun countWords(text: String): Int {
            var n = 0
            var inWord = false
            for (c in text) {
                val wordy = c.isLetterOrDigit() || (inWord && (c == '\'' || c == '’' || c == '-'))
                if (wordy && !inWord) n++
                inWord = wordy
            }
            return n
        }

        private fun collectPageImages(page: EpubPage, out: MutableList<String>) {
            when (page) {
                is EpubPage.FullImage -> out.add(page.archiveHref)
                is EpubPage.Composed -> {
                    for (item in page.items) {
                        if (item is EpubPageItem.ImageBlock) out.add(item.archiveHref)
                    }
                }
            }
        }
    }
}

/**
 * Fast, tolerant EPUB XHTML/HTML5 parser that handles both strict XHTML and real-world
 * light-novel / web-novel HTML (including unescaped `&`, named HTML entities, `<svg><image>`,
 * unclosed `<br>`/`<img>`/`<hr>`, clickable TOC links, and relative path resolution).
 */
internal object EpubXhtmlParser {

    private val SKIP_TAGS = setOf("head", "style", "script", "noscript", "title", "meta", "link")
    private val VOID_TAGS = setOf("br", "hr", "img", "image", "meta", "link", "input", "source", "wbr", "col", "area", "base")
    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "main", "header", "footer", "aside", "nav",
        "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "li", "dt", "dd", "pre",
        "figure", "figcaption", "tr", "table", "ul", "ol", "dl", "body"
    )
    private val SCENE_BREAK_REGEX = Regex("^[\\s*\\-–—=~•·◇◆✦★☆❖❧§#_]{2,20}$")

    fun parse(
        spineIndex: Int,
        chapterHref: String,
        htmlBytes: ByteArray,
        linkColor: Color,
        skipPromoPages: Boolean = false
    ): EpubParsedChapter {
        val raw = decodeHtmlBytes(htmlBytes)
        return parseInternal(spineIndex, chapterHref, raw, linkColor, skipPromoPages)
    }

    private fun parseInternal(
        spineIndex: Int,
        chapterHref: String,
        raw: String,
        linkColor: Color,
        skipPromoPages: Boolean
    ): EpubParsedChapter {
        val blocks = mutableListOf<EpubBlock>()
        var extractedTitle: String? = null

        val len = raw.length
        var i = 0
        var skipDepth = 0
        var skipTagName = ""
        var discordLinkDepth = 0
        var blockHadDiscordLink = false
        var chapterHadDiscordRemoval = false
        var inTitle = false
        val titleBuf = StringBuilder()

        data class InlineFrame(
            val tag: String,
            val href: String? = null,
            val italic: Boolean = false,
            val bold: Boolean = false,
            val underline: Boolean = false,
            val strike: Boolean = false
        )
        val inlineStack = ArrayList<InlineFrame>()
        val alignStack = ArrayList<EpubBlockAlign>()
        var quoteDepth = 0
        var listDepth = 0
        var headingLevel = 0
        var currentAlign = EpubBlockAlign.DEFAULT

        val currentAnchors = LinkedHashSet<String>()
        var curBuilder = AnnotatedString.Builder()
        var curHasLink = false
        var curNonLinkChars = 0
        var curLinkChars = 0
        var lastWasSpace = true

        fun activeSpanStyle(): SpanStyle? {
            var italic = false
            var bold = false
            var underline = false
            var strike = false
            var mono = false
            var sup = false
            var sub = false
            var isLink = false
            for (f in inlineStack) {
                if (f.italic) italic = true
                if (f.bold) bold = true
                if (f.underline) underline = true
                if (f.strike) strike = true
                when (f.tag) {
                    "em", "i", "cite", "var", "dfn" -> italic = true
                    "strong", "b" -> bold = true
                    "u", "ins" -> underline = true
                    "s", "del", "strike" -> strike = true
                    "code", "tt", "kbd", "samp" -> mono = true
                    "sup" -> sup = true
                    "sub" -> sub = true
                    "a" -> if (!f.href.isNullOrBlank()) isLink = true
                }
            }
            if (!italic && !bold && !underline && !strike && !mono && !sup && !sub && !isLink) return null
            val deco = when {
                strike && (underline || isLink) -> TextDecoration.combine(listOf(TextDecoration.LineThrough, TextDecoration.Underline))
                strike -> TextDecoration.LineThrough
                underline || isLink -> TextDecoration.Underline
                else -> null
            }
            return SpanStyle(
                color = if (isLink) linkColor else Color.Unspecified,
                fontStyle = if (italic) FontStyle.Italic else null,
                fontWeight = if (bold) FontWeight.SemiBold else null,
                fontFamily = if (mono) FontFamily.Monospace else null,
                textDecoration = deco,
                baselineShift = when {
                    sup -> BaselineShift.Superscript
                    sub -> BaselineShift.Subscript
                    else -> null
                },
                fontSize = if (sup || sub) 12.sp else androidx.compose.ui.unit.TextUnit.Unspecified
            )
        }

        fun activeLinkHref(): String? {
            for (idx in inlineStack.lastIndex downTo 0) {
                val h = inlineStack[idx].href
                if (!h.isNullOrBlank()) return h
            }
            return null
        }

        fun appendCleanText(decoded: String) {
            if (decoded.isEmpty()) return
            val style = activeSpanStyle()
            val linkHref = activeLinkHref()
            val startIdx = curBuilder.length
            var wrote = 0
            for (ch in decoded) {
                if (ch == '\u00A0' || ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                    if (!lastWasSpace) {
                        curBuilder.append(' ')
                        lastWasSpace = true
                        wrote++
                    }
                } else {
                    curBuilder.append(ch)
                    lastWasSpace = false
                    wrote++
                    if (linkHref != null) curLinkChars++ else curNonLinkChars++
                }
            }
            if (wrote > 0) {
                val endIdx = curBuilder.length
                if (style != null) {
                    curBuilder.addStyle(style, startIdx, endIdx)
                }
                if (linkHref != null) {
                    curHasLink = true
                    curBuilder.addStringAnnotation(EPUB_LINK_TAG, linkHref, startIdx, endIdx)
                }
            }
        }

        fun flushBlock() {
            var built = trimAnnotated(curBuilder.toAnnotatedString())
            val hadDiscordLink = blockHadDiscordLink
            blockHadDiscordLink = false
            val hasInlineDiscord = PromoPageDetector.containsDiscordLink(built.text)
            if (hadDiscordLink || hasInlineDiscord) {
                chapterHadDiscordRemoval = true
                if (hasInlineDiscord) {
                    built = stripDiscordLinksFromAnnotated(built)
                }
                if (PromoPageDetector.isDanglingDiscordStub(built.text)) {
                    built = AnnotatedString("")
                }
            }
            val rawStr = built.text
            if (rawStr.isNotEmpty()) {
                val anchorsCopy = if (currentAnchors.isEmpty()) emptySet() else currentAnchors.toSet()
                currentAnchors.clear()
                when {
                    headingLevel > 0 -> {
                        if (extractedTitle == null && rawStr.length in 1..120) {
                            extractedTitle = rawStr
                        }
                        blocks.add(
                            EpubBlock.Heading(
                                level = headingLevel,
                                text = built,
                                align = if (currentAlign == EpubBlockAlign.DEFAULT) EpubBlockAlign.CENTER else currentAlign,
                                anchorIds = anchorsCopy
                            )
                        )
                    }
                    SCENE_BREAK_REGEX.matches(rawStr) -> {
                        blocks.add(EpubBlock.SceneBreak(symbol = rawStr.trim(), anchorIds = anchorsCopy))
                    }
                    else -> {
                        val isPureLinkLine = curHasLink && curLinkChars > 0 && curNonLinkChars <= 6
                        blocks.add(
                            EpubBlock.Paragraph(
                                text = built,
                                align = currentAlign,
                                isQuote = quoteDepth > 0,
                                isListItem = listDepth > 0,
                                isLinkLine = isPureLinkLine,
                                anchorIds = anchorsCopy
                            )
                        )
                    }
                }
            }
            curBuilder = AnnotatedString.Builder()
            curHasLink = false
            curNonLinkChars = 0
            curLinkChars = 0
            lastWasSpace = true
        }

        while (i < len) {
            val ch = raw[i]
            if (ch == '<') {
                // Comments <!-- ... -->
                if (raw.startsWith("<!--", i)) {
                    val end = raw.indexOf("-->", i + 4)
                    i = if (end >= 0) end + 3 else len
                    continue
                }
                // CDATA <![CDATA[ ... ]]>
                if (raw.startsWith("<![CDATA[", i)) {
                    val end = raw.indexOf("]]>", i + 9)
                    val content = if (end >= 0) raw.substring(i + 9, end) else raw.substring(i + 9)
                    if (skipDepth == 0 && discordLinkDepth == 0) appendCleanText(content)
                    i = if (end >= 0) end + 3 else len
                    continue
                }
                // Processing instructions <?xml ... ?> or <!DOCTYPE ...>
                if (i + 1 < len && (raw[i + 1] == '?' || raw[i + 1] == '!')) {
                    val end = raw.indexOf('>', i + 2)
                    i = if (end >= 0) end + 1 else len
                    continue
                }

                // Find closing '>' respecting quoted attribute values
                val tagEnd = findTagEnd(raw, i + 1)
                if (tagEnd < 0) {
                    if (skipDepth == 0 && discordLinkDepth == 0) appendCleanText(decodeEntities(raw.substring(i)))
                    break
                }
                val inside = raw.substring(i + 1, tagEnd).trim()
                i = tagEnd + 1
                if (inside.isEmpty()) continue

                val isClosing = inside.startsWith("/")
                val selfClosing = !isClosing && inside.endsWith("/")
                val tagBody = inside
                    .removePrefix("/")
                    .removeSuffix("/")
                    .trim()
                val spaceIdx = tagBody.indexOfFirst { it.isWhitespace() }
                val rawTagName = (if (spaceIdx >= 0) tagBody.substring(0, spaceIdx) else tagBody).lowercase()
                val tagName = rawTagName.substringAfter(':') // handle svg:image -> image
                val attrText = if (spaceIdx >= 0) tagBody.substring(spaceIdx + 1) else ""

                // Handle skipped container tags (<head>, <style>, <script>, <title>)
                if (skipDepth > 0) {
                    if (isClosing && tagName == skipTagName) {
                        skipDepth--
                        if (tagName == "title") {
                            inTitle = false
                            val candidate = titleBuf.toString().trim()
                            if (extractedTitle == null && candidate.isNotEmpty() &&
                                !candidate.equals("Unknown", ignoreCase = true) &&
                                !candidate.endsWith(".xhtml", ignoreCase = true) &&
                                !candidate.endsWith(".html", ignoreCase = true)
                            ) {
                                extractedTitle = candidate.take(100)
                            }
                        }
                    } else if (!isClosing && !selfClosing && tagName == skipTagName) {
                        skipDepth++
                    }
                    continue
                }

                if (!isClosing && tagName in SKIP_TAGS) {
                    if (tagName == "title") {
                        inTitle = true
                        titleBuf.clear()
                    }
                    if (!selfClosing && tagName !in VOID_TAGS) {
                        skipDepth = 1
                        skipTagName = tagName
                    }
                    continue
                }

                // Strip all text and banner images inside any Discord anchor (<a href="...discord...">).
                if (discordLinkDepth > 0) {
                    if (isClosing && tagName == "a") {
                        discordLinkDepth--
                    } else if (!isClosing && !selfClosing && tagName == "a") {
                        discordLinkDepth++
                    }
                    continue
                }

                if (isClosing) {
                    when (tagName) {
                        "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            flushBlock()
                            headingLevel = 0
                            currentAlign = alignStack.removeLastOrNull() ?: EpubBlockAlign.DEFAULT
                        }
                        "blockquote" -> {
                            flushBlock()
                            quoteDepth = (quoteDepth - 1).coerceAtLeast(0)
                            currentAlign = alignStack.removeLastOrNull() ?: EpubBlockAlign.DEFAULT
                        }
                        "li" -> {
                            flushBlock()
                            listDepth = (listDepth - 1).coerceAtLeast(0)
                            currentAlign = alignStack.removeLastOrNull() ?: EpubBlockAlign.DEFAULT
                        }
                        in BLOCK_TAGS -> {
                            flushBlock()
                            currentAlign = alignStack.removeLastOrNull() ?: EpubBlockAlign.DEFAULT
                        }
                        "em", "i", "cite", "var", "dfn", "strong", "b", "u", "ins", "s", "del", "strike",
                        "code", "tt", "kbd", "samp", "sup", "sub", "a", "span" -> {
                            val idx = inlineStack.indexOfLast { it.tag == tagName }
                            if (idx >= 0) inlineStack.removeAt(idx)
                        }
                    }
                } else {
                    val attrs = if (attrText.isNotEmpty()) parseAttributes(attrText) else emptyMap()
                    attrs["id"]?.takeIf { it.isNotBlank() }?.let { currentAnchors.add(it) }
                    attrs["name"]?.takeIf { it.isNotBlank() }?.let { currentAnchors.add(it) }

                    when (tagName) {
                        "br" -> {
                            if (curBuilder.length > 0 && !curBuilder.toAnnotatedString().text.endsWith("\n")) {
                                curBuilder.append('\n')
                                lastWasSpace = true
                            }
                        }
                        "hr" -> {
                            flushBlock()
                            val anchorsCopy = if (currentAnchors.isEmpty()) emptySet() else currentAnchors.toSet()
                            currentAnchors.clear()
                            blocks.add(EpubBlock.SceneBreak(anchorIds = anchorsCopy))
                        }
                        "img", "image" -> {
                            val rawSrc = attrs["src"]
                                ?: attrs["xlink:href"]
                                ?: attrs["href"]
                                ?: attrs.entries.firstOrNull { it.key.endsWith(":href") }?.value
                            if (!rawSrc.isNullOrBlank()) {
                                val resolved = resolveRelativeHref(chapterHref, rawSrc)
                                if (resolved != null) {
                                    flushBlock()
                                    val anchorsCopy = if (currentAnchors.isEmpty()) emptySet() else currentAnchors.toSet()
                                    currentAnchors.clear()
                                    blocks.add(
                                        EpubBlock.InlineImage(
                                            archiveHref = resolved,
                                            alt = attrs["alt"].orEmpty(),
                                            anchorIds = anchorsCopy
                                        )
                                    )
                                }
                            }
                        }
                        "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            flushBlock()
                            headingLevel = tagName[1] - '0'
                            alignStack.add(currentAlign)
                            currentAlign = detectAlignment(attrs, defaultAlign = EpubBlockAlign.CENTER)
                        }
                        "blockquote" -> {
                            flushBlock()
                            quoteDepth++
                            alignStack.add(currentAlign)
                            currentAlign = detectAlignment(attrs, defaultAlign = currentAlign)
                        }
                        "li" -> {
                            flushBlock()
                            listDepth++
                            alignStack.add(currentAlign)
                            currentAlign = detectAlignment(attrs, defaultAlign = currentAlign)
                        }
                        in BLOCK_TAGS -> {
                            flushBlock()
                            if (!selfClosing) {
                                alignStack.add(currentAlign)
                                currentAlign = detectAlignment(attrs, defaultAlign = currentAlign)
                            }
                        }
                        "a" -> {
                            if (!selfClosing) {
                                val rawHref = attrs["href"]?.trim()
                                val resolvedHref = if (rawHref.isNullOrBlank()) {
                                    null
                                } else if (rawHref.startsWith("http://", true) || rawHref.startsWith("https://", true) || rawHref.startsWith("mailto:", true)) {
                                    rawHref
                                } else if (rawHref.startsWith("#")) {
                                    "$chapterHref$rawHref"
                                } else {
                                    val base = rawHref.substringBefore('#')
                                    val frag = rawHref.substringAfter('#', "")
                                    val target = resolveRelativeHref(chapterHref, base) ?: base
                                    if (frag.isNotEmpty()) "$target#$frag" else target
                                }
                                if (PromoPageDetector.isDiscordHref(rawHref) || PromoPageDetector.isDiscordHref(resolvedHref)) {
                                    blockHadDiscordLink = true
                                    chapterHadDiscordRemoval = true
                                    discordLinkDepth = 1
                                } else {
                                    inlineStack.add(InlineFrame("a", href = resolvedHref))
                                }
                            }
                        }
                        "span" -> {
                            if (!selfClosing) {
                                val styleAttr = attrs["style"]?.lowercase().orEmpty()
                                val clsAttr = attrs["class"]?.lowercase().orEmpty()
                                val isItalic = styleAttr.contains("italic") || styleAttr.contains("oblique") ||
                                    clsAttr.contains("italic") || clsAttr.contains("emph")
                                val isBold = styleAttr.contains("bold") || styleAttr.contains("700") ||
                                    styleAttr.contains("600") || clsAttr.contains("bold")
                                val isUnder = styleAttr.contains("underline") || clsAttr.contains("underline")
                                val isStrike = styleAttr.contains("line-through") || clsAttr.contains("strike")
                                inlineStack.add(
                                    InlineFrame(
                                        tag = "span",
                                        italic = isItalic,
                                        bold = isBold,
                                        underline = isUnder,
                                        strike = isStrike
                                    )
                                )
                            }
                        }
                        "em", "i", "cite", "var", "dfn", "strong", "b", "u", "ins", "s", "del", "strike",
                        "code", "tt", "kbd", "samp", "sup", "sub" -> {
                            if (!selfClosing) inlineStack.add(InlineFrame(tagName))
                        }
                    }
                }
            } else {
                val nextTag = raw.indexOf('<', i)
                val segment = if (nextTag >= 0) raw.substring(i, nextTag) else raw.substring(i)
                i = if (nextTag >= 0) nextTag else len
                if (inTitle) {
                    titleBuf.append(decodeEntities(segment))
                } else if (skipDepth == 0 && discordLinkDepth == 0) {
                    appendCleanText(decodeEntities(segment))
                }
            }
        }
        flushBlock()

        val filteredBlocks: List<EpubBlock>
        val isPromoChapter: Boolean
        if (chapterHadDiscordRemoval && blocks.isEmpty()) {
            // Entire spine file consisted only of Discord links/banners.
            filteredBlocks = emptyList()
            isPromoChapter = true
        } else if (skipPromoPages && blocks.isNotEmpty()) {
            val hasImages = blocks.any { it is EpubBlock.InlineImage || it is EpubBlock.FullImage }
            val allTexts = blocks.mapNotNull { blockTextOrNull(it) }
            if (!hasImages && PromoPageDetector.isPromoEpubChapter(allTexts)) {
                filteredBlocks = blocks
                isPromoChapter = true
            } else {
                filteredBlocks = stripBoundaryPromoBlocks(blocks)
                isPromoChapter = false
            }
        } else {
            filteredBlocks = blocks
            isPromoChapter = false
        }

        // Promote standalone full-page image chapters (covers, color inserts, full-page art plates).
        val imageBlocks = filteredBlocks.filterIsInstance<EpubBlock.InlineImage>()
        val totalTextChars = filteredBlocks.sumOf { b ->
            when (b) {
                is EpubBlock.Paragraph -> b.text.length
                is EpubBlock.Heading -> b.text.length
                else -> 0
            }
        }
        val finalBlocks: List<EpubBlock>
        val isSingleImageChapter: Boolean
        if (imageBlocks.size == 1 && totalTextChars <= 45) {
            val img = imageBlocks.first()
            val caption = filteredBlocks.mapNotNull { b ->
                when (b) {
                    is EpubBlock.Paragraph -> b.text.text
                    is EpubBlock.Heading -> b.text.text
                    else -> null
                }
            }.joinToString(" ").trim()
            val allAnchors = filteredBlocks.flatMap { it.anchorIds }.toSet()
            finalBlocks = listOf(EpubBlock.FullImage(img.archiveHref, caption, allAnchors))
            isSingleImageChapter = true
        } else if (imageBlocks.size > 1 && totalTextChars <= 20) {
            // Multiple color inserts in one XHTML file (common in light novel "Color Inserts" chapter!):
            // give EVERY insert its own full-page FullImage page!
            finalBlocks = imageBlocks.map { img ->
                EpubBlock.FullImage(img.archiveHref, img.alt, img.anchorIds)
            }
            isSingleImageChapter = false
        } else {
            finalBlocks = filteredBlocks
            isSingleImageChapter = false
        }

        return EpubParsedChapter(
            spineIndex = spineIndex,
            href = chapterHref,
            title = extractedTitle,
            blocks = finalBlocks,
            isSingleImageChapter = isSingleImageChapter,
            isPromoChapter = isPromoChapter
        )
    }

    private fun blockTextOrNull(block: EpubBlock): String? = when (block) {
        is EpubBlock.Paragraph -> block.text.text
        is EpubBlock.Heading -> block.text.text
        else -> null
    }

    /**
     * Strips short translator-credit, Discord/Patreon, recruitment, or aggregator-site blurbs at the
     * very start (first 3 blocks) or very end (last 4 blocks) of an EPUB chapter, leaving all story
     * prose completely untouched.
     */
    private fun stripBoundaryPromoBlocks(blocks: List<EpubBlock>): List<EpubBlock> {
        if (blocks.size <= 1) return blocks
        var start = 0
        var removedLeading = 0
        while (start < blocks.size - 1 && removedLeading < 3) {
            val b = blocks[start]
            val txt = blockTextOrNull(b)
            when {
                txt != null && PromoPageDetector.isPromoEpubBlock(txt) -> {
                    start++
                    removedLeading++
                }
                removedLeading > 0 && b is EpubBlock.SceneBreak -> start++
                else -> break
            }
        }
        var end = blocks.size
        var removedTrailing = 0
        while (end > start + 1 && removedTrailing < 4) {
            val b = blocks[end - 1]
            val txt = blockTextOrNull(b)
            when {
                txt != null && PromoPageDetector.isPromoEpubBlock(txt) -> {
                    end--
                    removedTrailing++
                }
                removedTrailing > 0 && b is EpubBlock.SceneBreak -> end--
                else -> break
            }
        }
        return if (start == 0 && end == blocks.size) blocks else blocks.subList(start, end)
    }

    private fun detectAlignment(attrs: Map<String, String>, defaultAlign: EpubBlockAlign): EpubBlockAlign {
        val style = attrs["style"]?.lowercase().orEmpty()
        val align = attrs["align"]?.lowercase().orEmpty()
        val cls = attrs["class"]?.lowercase().orEmpty()
        return when {
            align == "center" || style.contains("text-align:center") || style.contains("text-align: center") -> EpubBlockAlign.CENTER
            align == "right" || style.contains("text-align:right") || style.contains("text-align: right") -> EpubBlockAlign.RIGHT
            cls.contains("center") || cls.contains("centre") || cls.contains("title") || cls.contains("ornament") || cls.contains("scenebreak") -> EpubBlockAlign.CENTER
            cls.contains("right") -> EpubBlockAlign.RIGHT
            else -> defaultAlign
        }
    }

    private fun findTagEnd(s: String, start: Int): Int {
        var j = start
        var quote: Char = 0.toChar()
        while (j < s.length) {
            val c = s[j]
            if (quote != 0.toChar()) {
                if (c == quote) quote = 0.toChar()
            } else {
                if (c == '"' || c == '\'') quote = c
                else if (c == '>') return j
            }
            j++
        }
        return -1
    }

    private fun parseAttributes(attrText: String): Map<String, String> {
        val map = LinkedHashMap<String, String>(4)
        var j = 0
        val n = attrText.length
        while (j < n) {
            while (j < n && attrText[j].isWhitespace()) j++
            if (j >= n) break
            val nameStart = j
            while (j < n && !attrText[j].isWhitespace() && attrText[j] != '=' && attrText[j] != '/') j++
            val name = attrText.substring(nameStart, j).lowercase()
            while (j < n && attrText[j].isWhitespace()) j++
            if (j < n && attrText[j] == '=') {
                j++
                while (j < n && attrText[j].isWhitespace()) j++
                if (j >= n) break
                val value = if (attrText[j] == '"' || attrText[j] == '\'') {
                    val q = attrText[j++]
                    val valStart = j
                    while (j < n && attrText[j] != q) j++
                    val v = attrText.substring(valStart, j)
                    if (j < n) j++
                    v
                } else {
                    val valStart = j
                    while (j < n && !attrText[j].isWhitespace()) j++
                    attrText.substring(valStart, j)
                }
                if (name.isNotEmpty()) map[name] = decodeEntities(value)
            } else {
                if (name.isNotEmpty()) map[name] = ""
            }
        }
        return map
    }

    internal fun resolveRelativeHref(chapterHref: String, relativeTarget: String): String? {
        val clean = relativeTarget.substringBefore('#').substringBefore('?').trim()
        if (clean.isEmpty()) return null
        val decoded = runCatching { URLDecoder.decode(clean.replace("+", "%2B"), "UTF-8") }.getOrDefault(clean)
        val baseDir = chapterHref.replace('\\', '/').substringBeforeLast('/', "").let {
            if (it == chapterHref.replace('\\', '/')) "" else it
        }
        val combined = if (decoded.startsWith("/")) decoded.trimStart('/')
        else if (baseDir.isEmpty()) decoded else "$baseDir/$decoded"

        val parts = ArrayDeque<String>()
        for (seg in combined.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(seg)
            }
        }
        return parts.joinToString("/").takeIf { it.isNotEmpty() }
    }

    private fun decodeHtmlBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val utf8 = String(bytes, Charsets.UTF_8)
        return utf8.removePrefix("\uFEFF")
    }

    private fun trimAnnotated(src: AnnotatedString): AnnotatedString {
        val s = src.text
        var start = 0
        var end = s.length
        while (start < end && (s[start].isWhitespace() || s[start] == '\u00A0')) start++
        while (end > start && (s[end - 1].isWhitespace() || s[end - 1] == '\u00A0')) end--
        return if (start == 0 && end == s.length) src else src.subSequence(start, end)
    }

    /**
     * Removes inline Discord invite/server URLs from [src] while preserving all span styling
     * (italics, bold, internal links) on the surrounding story text.
     */
    private fun stripDiscordLinksFromAnnotated(src: AnnotatedString): AnnotatedString {
        val text = src.text
        val ranges = PromoPageDetector.findDiscordRemovalRanges(text)
        if (ranges.isEmpty()) return src
        val builder = AnnotatedString.Builder()
        var cursor = 0
        for (range in ranges) {
            val segEnd = range.first.coerceIn(cursor, text.length)
            if (segEnd > cursor) {
                var slice = src.subSequence(cursor, segEnd)
                if (builder.length > 0 && builder.toAnnotatedString().text.endsWith(" ") && slice.text.startsWith(" ")) {
                    slice = slice.subSequence(1, slice.length)
                }
                builder.append(slice)
            }
            cursor = (range.last + 1).coerceAtLeast(cursor)
        }
        if (cursor < text.length) {
            var tail = src.subSequence(cursor, text.length)
            val currentText = builder.toAnnotatedString().text
            if (currentText.endsWith(" ") && tail.text.startsWith(" ")) {
                tail = tail.subSequence(1, tail.length)
            }
            builder.append(tail)
        }
        return trimAnnotated(builder.toAnnotatedString())
    }

    internal fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        val n = text.length
        while (i < n) {
            if (text[i] == '&') {
                val semi = text.indexOf(';', i + 1)
                if (semi in (i + 2)..min(n - 1, i + 12)) {
                    val entity = text.substring(i + 1, semi)
                    val decoded = decodeSingleEntity(entity)
                    if (decoded != null) {
                        out.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(text[i])
            i++
        }
        return out.toString()
    }

    private fun decodeSingleEntity(entity: String): String? {
        if (entity.startsWith("#")) {
            val code = if (entity.startsWith("#x", ignoreCase = true)) {
                entity.substring(2).toIntOrNull(16)
            } else {
                entity.substring(1).toIntOrNull(10)
            } ?: return null
            return if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else null
        }
        return when (entity) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp", "ensp", "emsp", "thinsp" -> " "
            "mdash" -> "—"
            "ndash" -> "–"
            "hellip" -> "…"
            "ldquo" -> "“"
            "rdquo" -> "”"
            "lsquo" -> "‘"
            "rsquo" -> "’"
            "laquo" -> "«"
            "raquo" -> "»"
            "bull" -> "•"
            "middot" -> "·"
            "copy" -> "©"
            "reg" -> "®"
            "trade" -> "™"
            "times" -> "×"
            "divide" -> "÷"
            "deg" -> "°"
            "sect" -> "§"
            "eacute" -> "é"
            "egrave" -> "è"
            "aacute" -> "á"
            "iacute" -> "í"
            "oacute" -> "ó"
            "uacute" -> "ú"
            "ntilde" -> "ñ"
            "uuml" -> "ü"
            "ouml" -> "ö"
            "auml" -> "ä"
            "ccedil" -> "ç"
            "Eacute" -> "É"
            else -> null
        }
    }
}

/**
 * Paginates parsed EPUB chapters into crisp, book-proportioned [EpubSpread] screens using
 * Compose [TextMeasurer] and Paper's bundled `Literata` typography.
 */
internal object EpubBookPaginator {

    fun resolveFontFamily(family: ReaderFontFamily): FontFamily = when (family) {
        ReaderFontFamily.SERIF, ReaderFontFamily.PUBLISHER -> PaperFonts.Literary
        ReaderFontFamily.SANS -> PaperFonts.UiSans
        ReaderFontFamily.MONO -> FontFamily.Monospace
    }

    fun paginateChapter(
        chapter: EpubParsedChapter,
        archive: LocalEpubArchive,
        textMeasurer: TextMeasurer,
        layout: EpubLayout,
        textScale: Float,
        inkColor: Color,
        pageWidthPx: Int,
        pageHeightPx: Int,
        density: Float,
        leftCutouts: List<CutoutRectPx> = emptyList(),
        rightCutouts: List<CutoutRectPx> = emptyList()
    ): List<EpubSpread> {
        val safeW = pageWidthPx.coerceAtLeast(120)
        val safeH = pageHeightPx.coerceAtLeast(180)
        val fontFamily = resolveFontFamily(layout.fontFamily)
        // Refined book-grade base typography (16.5sp at 100% scale, comfortable on Z Fold & phones).
        val baseFontSp = (16.5f * textScale).coerceIn(11f, 36f)
        val lineHeightSp = baseFontSp * layout.lineHeight
        val defaultAlign = when (layout.textAlign) {
            ReaderTextAlign.JUSTIFY -> TextAlign.Justify
            ReaderTextAlign.LEFT -> TextAlign.Start
        }
        val hyphens = if (defaultAlign == TextAlign.Justify) Hyphens.Auto else Hyphens.None
        val bodyStyle = TextStyle(
            fontFamily = fontFamily,
            fontSize = baseFontSp.sp,
            lineHeight = lineHeightSp.sp,
            color = inkColor,
            textAlign = defaultAlign,
            hyphens = hyphens,
            lineBreak = LineBreak.Paragraph
        )

        val isScrollMode = !layout.isPaged
        val twoColumnLayout = layout.columns >= 2
        val proseGapPx = (baseFontSp * 0.34f * density).roundToInt().coerceAtLeast(5)
        val blockGapPx = (baseFontSp * 0.54f * density).roundToInt().coerceAtLeast(7)
        val indentSp = (baseFontSp * 1.45f).sp
        val linePx = (lineHeightSp * density).roundToInt().coerceAtLeast(18)
        val quotePadPx = (18f * density).roundToInt()
        val minUsableCutoutSpanPx = (baseFontSp * 4.2f * density).roundToInt().coerceIn(56, (safeW / 2).coerceAtLeast(56))

        val rawPages = mutableListOf<EpubPage>()
        val curItems = mutableListOf<EpubPageItem>()
        val curAnchors = LinkedHashSet<String>()
        var usedH = 0
        var prevWasProse = false

        fun activeCutouts(): List<CutoutRectPx> {
            if (isScrollMode) return emptyList()
            return if (twoColumnLayout) {
                if (rawPages.size % 2 == 0) leftCutouts else rightCutouts
            } else {
                leftCutouts
            }
        }

        fun measureOneLine(src: AnnotatedString, style: TextStyle, maxW: Int): Triple<AnnotatedString, Int, Int> {
            val safeMaxW = maxW.coerceAtLeast(32)
            val measured = textMeasurer.measure(
                text = src,
                style = style,
                constraints = Constraints(maxWidth = safeMaxW)
            )
            val hPx = (measured.getLineBottom(0) - measured.getLineTop(0)).roundToInt().coerceAtLeast(linePx)
            var splitOffset = measured.getLineEnd(0, visibleEnd = false).coerceIn(1, src.length)
            if (splitOffset < src.length && !src.text[splitOffset - 1].isWhitespace() && !src.text[splitOffset].isWhitespace()) {
                val backSpace = src.text.lastIndexOf(' ', splitOffset - 1)
                if (backSpace > 0) {
                    splitOffset = backSpace + 1
                }
            }
            val slice = trimEndAnnotated(src.subSequence(0, splitOffset))
            return Triple(slice, splitOffset, hPx)
        }

        fun flushPage() {
            if (curItems.isEmpty()) return
            rawPages.add(
                EpubPage.Composed(
                    spineIndex = chapter.spineIndex,
                    chapterTitle = chapter.title,
                    items = curItems.toList(),
                    pageInChapter = 0, // filled in final pass
                    chapterPageCount = 0,
                    anchors = curAnchors.toSet()
                )
            )
            curItems.clear()
            curAnchors.clear()
            usedH = 0
        }

        for ((blockIdx, block) in chapter.blocks.withIndex()) {
            when (block) {
                is EpubBlock.FullImage -> {
                    flushPage()
                    rawPages.add(
                        EpubPage.FullImage(
                            spineIndex = chapter.spineIndex,
                            chapterTitle = chapter.title,
                            archiveHref = block.archiveHref,
                            caption = block.caption,
                            anchors = block.anchorIds
                        )
                    )
                    prevWasProse = false
                }
                is EpubBlock.SceneBreak -> {
                    val topSpace = if (curItems.isEmpty()) 0 else (linePx * 0.8f).roundToInt()
                    val bottomSpace = (linePx * 0.8f).roundToInt()
                    val clearBefore = EpubCutoutFlow.clearYBelow(activeCutouts(), usedH + topSpace, usedH + topSpace + linePx)
                    val extraCutout = (clearBefore - (usedH + topSpace)).coerceAtLeast(0)
                    val totalH = topSpace + extraCutout + linePx + bottomSpace
                    if (!isScrollMode && curItems.isNotEmpty() && usedH + totalH > safeH) {
                        flushPage()
                    }
                    curAnchors.addAll(block.anchorIds)
                    val baseTop = if (curItems.isEmpty()) 0 else topSpace
                    val clearNow = EpubCutoutFlow.clearYBelow(activeCutouts(), usedH + baseTop, usedH + baseTop + linePx)
                    val adjTop = baseTop + (clearNow - (usedH + baseTop)).coerceAtLeast(0)
                    curItems.add(EpubPageItem.BreakBlock(block.symbol, adjTop, bottomSpace))
                    usedH += adjTop + linePx + bottomSpace
                    prevWasProse = false
                }
                is EpubBlock.InlineImage -> {
                    val aspect = probeArchiveImageAspect(archive, block.archiveHref) ?: 0.72f
                    val naturalH = (safeW / aspect).roundToInt()
                    val maxInlineH = (safeH * 0.62f).roundToInt()
                    if (!isScrollMode && naturalH >= (safeH * 0.78f).roundToInt() && curItems.isEmpty()) {
                        rawPages.add(
                            EpubPage.FullImage(
                                spineIndex = chapter.spineIndex,
                                chapterTitle = chapter.title,
                                archiveHref = block.archiveHref,
                                caption = block.alt,
                                anchors = block.anchorIds
                            )
                        )
                    } else {
                        val drawH = naturalH.coerceIn((80 * density).roundToInt(), maxInlineH)
                        val padV = (14 * density).roundToInt()
                        val clearBefore = EpubCutoutFlow.clearYBelow(activeCutouts(), usedH + padV, usedH + padV + drawH)
                        val extraCutout = (clearBefore - (usedH + padV)).coerceAtLeast(0)
                        if (!isScrollMode && curItems.isNotEmpty() && usedH + drawH + padV * 2 + extraCutout > safeH) {
                            flushPage()
                        }
                        curAnchors.addAll(block.anchorIds)
                        val baseTop = if (curItems.isEmpty()) 0 else padV
                        val clearNow = EpubCutoutFlow.clearYBelow(activeCutouts(), usedH + baseTop, usedH + baseTop + drawH)
                        val topPad = baseTop + (clearNow - (usedH + baseTop)).coerceAtLeast(0)
                        curItems.add(EpubPageItem.ImageBlock(block.archiveHref, drawH, topPad, padV))
                        usedH += topPad + drawH + padV
                    }
                    prevWasProse = false
                }
                is EpubBlock.Heading -> {
                    val scale = when (block.level) {
                        1 -> 1.42f
                        2 -> 1.26f
                        3 -> 1.14f
                        else -> 1.06f
                    }
                    val hSp = (baseFontSp * scale).coerceIn(14f, 42f)
                    val hStyle = TextStyle(
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = hSp.sp,
                        lineHeight = (hSp * 1.28f).sp,
                        color = inkColor,
                        textAlign = when (block.align) {
                            EpubBlockAlign.CENTER -> TextAlign.Center
                            EpubBlockAlign.RIGHT -> TextAlign.End
                            EpubBlockAlign.DEFAULT -> TextAlign.Center
                        }
                    )
                    val measured = textMeasurer.measure(
                        text = block.text,
                        style = hStyle,
                        constraints = Constraints(maxWidth = safeW)
                    )
                    val topSpace = if (curItems.isEmpty()) (linePx * 0.6f).roundToInt() else (linePx * 1.1f).roundToInt()
                    val bottomSpace = (linePx * 0.75f).roundToInt()
                    val clearBefore = EpubCutoutFlow.clearYBelow(activeCutouts(), usedH + topSpace, usedH + topSpace + measured.size.height)
                    val extraBefore = (clearBefore - (usedH + topSpace)).coerceAtLeast(0)
                    val needed = topSpace + extraBefore + measured.size.height + bottomSpace
                    // Never orphan a heading at the very bottom without room for at least 2 prose lines underneath.
                    if (curItems.isNotEmpty() && usedH + needed + linePx * 2 > safeH) {
                        flushPage()
                    }
                    curAnchors.addAll(block.anchorIds)
                    val baseTop = if (curItems.isEmpty()) (linePx * 0.5f).roundToInt() else topSpace
                    val clearNow = EpubCutoutFlow.clearYBelow(activeCutouts(), usedH + baseTop, usedH + baseTop + measured.size.height)
                    val adjTop = baseTop + (clearNow - (usedH + baseTop)).coerceAtLeast(0)
                    curItems.add(
                        EpubPageItem.TextBlock(
                            text = block.text,
                            style = hStyle,
                            topSpacePx = adjTop,
                            bottomSpacePx = bottomSpace,
                            isHeading = true,
                            blockIndex = blockIdx,
                            startOffset = 0
                        )
                    )
                    usedH += adjTop + measured.size.height + bottomSpace
                    prevWasProse = false
                }
                is EpubBlock.Paragraph -> {
                    val isProseBody = block.align == EpubBlockAlign.DEFAULT && !block.isQuote && !block.isListItem && !block.isLinkLine
                    val useIndent = isProseBody && prevWasProse
                    val pAlign = when {
                        block.align == EpubBlockAlign.CENTER -> TextAlign.Center
                        block.align == EpubBlockAlign.RIGHT -> TextAlign.End
                        block.isLinkLine -> TextAlign.Start
                        else -> defaultAlign
                    }
                    val pStyle = bodyStyle.copy(
                        textAlign = pAlign,
                        hyphens = if (pAlign == TextAlign.Justify) Hyphens.Auto else Hyphens.None,
                        fontStyle = if (block.isQuote) FontStyle.Italic else bodyStyle.fontStyle
                    )
                    val indentedStyle = if (useIndent) {
                        pStyle.copy(textIndent = TextIndent(firstLine = indentSp))
                    } else {
                        pStyle
                    }
                    val quoteStartPx = if (block.isQuote) quotePadPx else 0
                    val effWidth = (if (block.isQuote) safeW - quotePadPx * 2 else safeW).coerceAtLeast(80)
                    val displayText = if (block.isListItem) {
                        buildAnnotatedString {
                            append("•  ")
                            append(block.text)
                        }
                    } else {
                        block.text
                    }

                    val gapBottom = if (useIndent) proseGapPx else blockGapPx

                    // In continuous Scroll mode, keep every paragraph intact and chunk cleanly at
                    // paragraph boundaries so LazyColumn recycles smoothly without mid-sentence splits.
                    if (isScrollMode) {
                        if (curItems.isNotEmpty() && usedH >= safeH) {
                            flushPage()
                        }
                        curAnchors.addAll(block.anchorIds)
                        val measuredH = textMeasurer.measure(
                            text = displayText,
                            style = indentedStyle,
                            constraints = Constraints(maxWidth = effWidth)
                        ).size.height
                        curItems.add(
                            EpubPageItem.TextBlock(
                                text = displayText,
                                style = indentedStyle,
                                topSpacePx = 0,
                                bottomSpacePx = gapBottom,
                                isQuote = block.isQuote,
                                blockIndex = blockIdx,
                                startOffset = 0
                            )
                        )
                        usedH += measuredH + gapBottom
                        prevWasProse = isProseBody
                        continue
                    }

                    var remaining = displayText
                    var remainingOffset = 0
                    var firstSlice = true
                    var pendingTopSpace = 0

                    while (remaining.isNotEmpty()) {
                        val availableH = safeH - usedH - pendingTopSpace
                        if (curItems.isNotEmpty() && availableH < linePx + 4) {
                            flushPage()
                            pendingTopSpace = 0
                            continue
                        }
                        val pageCutouts = activeCutouts()
                        val yTop = usedH + pendingTopSpace
                        val hasCutoutAhead = EpubCutoutFlow.hasOverlap(pageCutouts, yTop, safeH)
                        val sliceStyle = if (firstSlice) indentedStyle else pStyle

                        if (hasCutoutAhead) {
                            val slot = EpubCutoutFlow.lineSlot(
                                columnCutouts = pageCutouts,
                                areaWidthPx = effWidth,
                                yTop = yTop,
                                yBottom = yTop + linePx,
                                minUsableSpanPx = minUsableCutoutSpanPx,
                                areaLeftInColumnPx = quoteStartPx
                            )
                            when (slot) {
                                is LineSlotLayout.SkipBelow -> {
                                    if (slot.clearY + linePx > safeH && curItems.isNotEmpty()) {
                                        flushPage()
                                        pendingTopSpace = 0
                                        continue
                                    }
                                    val nextPending = (slot.clearY - usedH).coerceAtLeast(pendingTopSpace)
                                    if (nextPending > pendingTopSpace) {
                                        pendingTopSpace = nextPending
                                        continue
                                    }
                                }
                                is LineSlotLayout.SingleSpan -> {
                                    val lineStyle = sliceStyle.copy(
                                        textAlign = if (pAlign == TextAlign.Justify) TextAlign.Start else pAlign
                                    )
                                    val (lineSlice, splitOffset, hPx) = measureOneLine(remaining, lineStyle, slot.widthPx)
                                    val afterRaw = remaining.subSequence(splitOffset, remaining.length)
                                    val afterTrim = trimStartAnnotated(afterRaw)
                                    val botGap = if (afterTrim.isEmpty()) gapBottom else 0
                                    if (lineSlice.isNotEmpty()) {
                                        if (firstSlice) curAnchors.addAll(block.anchorIds)
                                        curItems.add(
                                            EpubPageItem.TextBlock(
                                                text = lineSlice,
                                                style = lineStyle,
                                                topSpacePx = pendingTopSpace,
                                                bottomSpacePx = botGap,
                                                isQuote = block.isQuote,
                                                blockIndex = blockIdx,
                                                startOffset = remainingOffset,
                                                startInsetPx = slot.startPx,
                                                endInsetPx = (effWidth - slot.endPx).coerceAtLeast(0)
                                            )
                                        )
                                    }
                                    usedH += pendingTopSpace + hPx + botGap
                                    pendingTopSpace = 0
                                    remainingOffset += splitOffset + (afterRaw.length - afterTrim.length)
                                    remaining = afterTrim
                                    firstSlice = false
                                    continue
                                }
                                is LineSlotLayout.SplitAround -> {
                                    val leftStyle = sliceStyle.copy(textAlign = TextAlign.Start)
                                    val (leftSlice, leftSplit, leftH) = measureOneLine(remaining, leftStyle, slot.leftWidthPx)
                                    val leftBlock = if (leftSlice.isNotEmpty()) {
                                        EpubPageItem.TextBlock(
                                            text = leftSlice,
                                            style = leftStyle,
                                            topSpacePx = 0,
                                            bottomSpacePx = 0,
                                            isQuote = block.isQuote,
                                            blockIndex = blockIdx,
                                            startOffset = remainingOffset
                                        )
                                    } else null
                                    val afterLeftRaw = remaining.subSequence(leftSplit, remaining.length)
                                    val afterLeft = trimStartAnnotated(afterLeftRaw)
                                    val rightOffset = remainingOffset + leftSplit + (afterLeftRaw.length - afterLeft.length)

                                    val rightBlock: EpubPageItem.TextBlock?
                                    val rightH: Int
                                    val nextRemaining: AnnotatedString
                                    val nextOffset: Int
                                    if (afterLeft.isNotEmpty()) {
                                        val rightStyle = pStyle.copy(textAlign = TextAlign.Start)
                                        val (rightSlice, rightSplit, rH) = measureOneLine(afterLeft, rightStyle, slot.rightWidthPx)
                                        rightBlock = if (rightSlice.isNotEmpty()) {
                                            EpubPageItem.TextBlock(
                                                text = rightSlice,
                                                style = rightStyle,
                                                topSpacePx = 0,
                                                bottomSpacePx = 0,
                                                isQuote = block.isQuote,
                                                blockIndex = blockIdx,
                                                startOffset = rightOffset
                                            )
                                        } else null
                                        rightH = rH
                                        val afterRightRaw = afterLeft.subSequence(rightSplit, afterLeft.length)
                                        nextRemaining = trimStartAnnotated(afterRightRaw)
                                        nextOffset = rightOffset + rightSplit + (afterRightRaw.length - nextRemaining.length)
                                    } else {
                                        rightBlock = null
                                        rightH = 0
                                        nextRemaining = AnnotatedString("")
                                        nextOffset = rightOffset
                                    }

                                    val rowH = maxOf(leftH, rightH, linePx)
                                    val botGap = if (nextRemaining.isEmpty()) gapBottom else 0
                                    if (firstSlice) curAnchors.addAll(block.anchorIds)
                                    curItems.add(
                                        EpubPageItem.SplitLineBlock(
                                            left = leftBlock,
                                            right = rightBlock,
                                            leftWidthPx = slot.leftWidthPx,
                                            gapPx = slot.gapPx,
                                            rightWidthPx = slot.rightWidthPx,
                                            topSpacePx = pendingTopSpace,
                                            bottomSpacePx = botGap
                                        )
                                    )
                                    usedH += pendingTopSpace + rowH + botGap
                                    pendingTopSpace = 0
                                    remaining = nextRemaining
                                    remainingOffset = nextOffset
                                    firstSlice = false
                                    continue
                                }
                                is LineSlotLayout.FullWidth -> Unit // Fall through and cap height before next cutout below.
                            }
                        }

                        val nextCutoutTop = if (hasCutoutAhead) {
                            pageCutouts.filter { it.top >= yTop + linePx }.minOfOrNull { it.top } ?: safeH
                        } else {
                            safeH
                        }
                        val regionLimitY = minOf(safeH, nextCutoutTop)
                        val availNow = (regionLimitY - yTop).coerceAtLeast(linePx)
                        val measured = textMeasurer.measure(
                            text = remaining,
                            style = sliceStyle,
                            constraints = Constraints(maxWidth = effWidth)
                        )
                        if (measured.size.height <= availNow) {
                            if (firstSlice) curAnchors.addAll(block.anchorIds)
                            curItems.add(
                                EpubPageItem.TextBlock(
                                    text = remaining,
                                    style = sliceStyle,
                                    topSpacePx = pendingTopSpace,
                                    bottomSpacePx = gapBottom,
                                    isQuote = block.isQuote,
                                    blockIndex = blockIdx,
                                    startOffset = remainingOffset
                                )
                            )
                            usedH += pendingTopSpace + measured.size.height + gapBottom + 2
                            pendingTopSpace = 0
                            remaining = AnnotatedString("")
                        } else {
                            // Find the last complete line that fits in availNow.
                            var lastLine = measured.getLineForVerticalPosition(availNow.toFloat())
                            while (lastLine > 0 && measured.getLineBottom(lastLine) > availNow) {
                                lastLine--
                            }
                            if (measured.getLineBottom(lastLine) > availNow && curItems.isNotEmpty() && regionLimitY == safeH) {
                                flushPage()
                                pendingTopSpace = 0
                                continue
                            }
                            var splitOffset = measured.getLineEnd(lastLine, visibleEnd = false)
                                .coerceIn(1, remaining.length)
                            // Avoid splitting mid-word if lineBreak didn't break at whitespace.
                            if (splitOffset < remaining.length && !remaining.text[splitOffset - 1].isWhitespace() && !remaining.text[splitOffset].isWhitespace()) {
                                val backSpace = remaining.text.lastIndexOf(' ', splitOffset - 1)
                                if (backSpace > splitOffset / 3) {
                                    splitOffset = backSpace + 1
                                }
                            }
                            val slice = trimEndAnnotated(remaining.subSequence(0, splitOffset))
                            val sliceHeightPx = measured.getLineBottom(lastLine).roundToInt().coerceAtLeast(linePx)
                            if (slice.isNotEmpty()) {
                                if (firstSlice) curAnchors.addAll(block.anchorIds)
                                curItems.add(
                                    EpubPageItem.TextBlock(
                                        text = slice,
                                        style = sliceStyle,
                                        topSpacePx = pendingTopSpace,
                                        bottomSpacePx = 0,
                                        isQuote = block.isQuote,
                                        blockIndex = blockIdx,
                                        startOffset = remainingOffset
                                    )
                                )
                            }
                            val afterSplit = remaining.subSequence(splitOffset, remaining.length)
                            val trimmed = trimStartAnnotated(afterSplit)
                            remainingOffset += splitOffset + (afterSplit.length - trimmed.length)
                            remaining = trimmed
                            firstSlice = false
                            if (regionLimitY < safeH) {
                                // Stopped right above a cutout on this same page: stay on this page and flow around it!
                                usedH += pendingTopSpace + sliceHeightPx
                                pendingTopSpace = 0
                            } else {
                                flushPage()
                                pendingTopSpace = 0
                            }
                        }
                    }
                    prevWasProse = isProseBody
                }
            }
        }
        flushPage()

        if (rawPages.isEmpty()) {
            rawPages.add(
                EpubPage.Composed(
                    spineIndex = chapter.spineIndex,
                    chapterTitle = chapter.title,
                    items = emptyList(),
                    pageInChapter = 0,
                    chapterPageCount = 1,
                    anchors = emptySet()
                )
            )
        }

        // Stamp exact page numbers within chapter.
        val numberedPages = rawPages.mapIndexed { idx, p ->
            when (p) {
                is EpubPage.FullImage -> p
                is EpubPage.Composed -> p.copy(pageInChapter = idx, chapterPageCount = rawPages.size)
            }
        }

        // Pair into spreads for 2-column open book, or 1 page per spread on phones / single-column.
        val twoColumn = layout.columns >= 2
        if (!twoColumn) {
            return numberedPages.mapIndexed { idx, p ->
                EpubSpread(
                    spineIndex = chapter.spineIndex,
                    pageInChapter = idx,
                    chapterSpreadCount = numberedPages.size,
                    left = p,
                    right = null,
                    isSingleCentered = false,
                    anchors = p.anchors
                )
            }
        }

        // In 2-column open-book mode:
        // - Single-page chapter (cover, single color insert, standalone TOC/copyright): center cleanly!
        // - Multi-page chapter (prose or multi-insert gallery): pair cleanly left + right facing pages!
        if (numberedPages.size == 1) {
            val only = numberedPages.first()
            return listOf(
                EpubSpread(
                    spineIndex = chapter.spineIndex,
                    pageInChapter = 0,
                    chapterSpreadCount = 1,
                    left = only,
                    right = null,
                    isSingleCentered = true,
                    anchors = only.anchors
                )
            )
        }

        val spreads = ArrayList<EpubSpread>((numberedPages.size + 1) / 2)
        var pIdx = 0
        while (pIdx < numberedPages.size) {
            val left = numberedPages[pIdx]
            val right = numberedPages.getOrNull(pIdx + 1)
            val combinedAnchors = if (right == null) left.anchors else left.anchors + right.anchors
            spreads.add(
                EpubSpread(
                    spineIndex = chapter.spineIndex,
                    pageInChapter = spreads.size,
                    chapterSpreadCount = (numberedPages.size + 1) / 2,
                    left = left,
                    right = right,
                    isSingleCentered = false,
                    anchors = combinedAnchors
                )
            )
            pIdx += 2
        }
        return spreads
    }

    private fun probeArchiveImageAspect(archive: LocalEpubArchive, href: String): Float? {
        val bytes = runCatching { archive.readEntryBytesOrNull(href) }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return if (opts.outWidth > 0 && opts.outHeight > 0) {
            (opts.outWidth.toFloat() / opts.outHeight.toFloat()).coerceIn(0.25f, 3.0f)
        } else {
            null
        }
    }

    private fun trimStartAnnotated(src: AnnotatedString): AnnotatedString {
        var s = 0
        val text = src.text
        while (s < text.length && text[s].isWhitespace()) s++
        return if (s == 0) src else src.subSequence(s, text.length)
    }

    private fun trimEndAnnotated(src: AnnotatedString): AnnotatedString {
        var e = src.text.length
        val text = src.text
        while (e > 0 && text[e - 1].isWhitespace()) e--
        return if (e == text.length) src else src.subSequence(0, e)
    }
}

/** Decodes an EPUB archive image cleanly at display resolution in full original color. */
internal fun decodeEpubArchiveBitmap(
    archive: LocalEpubArchive,
    href: String,
    maxSidePx: Int = 2200
): Bitmap? {
    val bytes = runCatching { archive.readEntryBytesOrNull(href) }.getOrNull() ?: return null
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val longest = max(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (longest / (sample * 2) >= maxSidePx) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
}
