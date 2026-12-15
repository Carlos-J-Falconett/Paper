package com.paper.reader.core.sources.connectors

import com.paper.reader.core.network.ServerException
import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnector
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.TitleNumbers
import org.w3c.dom.Element
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * OPDS 1.x catalogs (Calibre, Calibre-Web, Stump, Ubooquity, COPS, Codex…), plus Kavita, whose
 * OPDS feed lives at `/api/opds/<api key>`. Comic pages stream through the OPDS Page Streaming
 * Extension when the server offers it; everything else is read from the downloaded file.
 */
class OpdsConnector(
    account: SourceAccount,
    secret: String,
    transport: SourceTransport,
    private val kavita: Boolean = false
) : SourceConnector(account, secret, transport) {

    override suspend fun authHeaders(): Map<String, String> = if (kavita) emptyMap() else basicAuth()

    private fun rootUrl(): String = when {
        !kavita -> base
        "/api/opds/" in base -> base
        secret.isBlank() -> throw ServerException.SourceUnavailable(account.id, "Enter your Kavita API key.")
        else -> "$base/api/opds/${secret.trim()}"
    }

    override suspend fun test(): String {
        requireBase()
        val feed = fetchFeed(rootUrl())
        return feed.title?.let { "Catalog “$it”" } ?: "Catalog found"
    }

    override suspend fun fetchCatalog(): List<ExternalEntry> {
        requireBase()
        val rootUrl = rootUrl()
        val root = fetchFeed(rootUrl)
        val start = chooseStart(root)
        val found = LinkedHashMap<String, ExternalEntry>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<Visit>()
        if (start == null) {
            visited += rootUrl
            collect(root, Visit(rootUrl, emptyList(), StartKind.UNKNOWN), found, queue, visited)
        } else {
            queue += Visit(start.second, emptyList(), start.first)
        }
        var fetched = 0
        while (queue.isNotEmpty() && fetched < MAX_FEEDS) {
            val visit = queue.removeFirst()
            if (!visited.add(visit.url)) continue
            val feed = try {
                fetchFeed(visit.url)
            } catch (e: ServerException.SourceUnavailable) {
                throw e
            } catch (_: ServerException) {
                continue
            }
            fetched++
            collect(feed, visit, found, queue, visited)
        }
        return found.values.toList()
    }

    private fun collect(
        feed: Feed,
        visit: Visit,
        found: MutableMap<String, ExternalEntry>,
        queue: ArrayDeque<Visit>,
        visited: Set<String>
    ) {
        feed.next?.let { if (it !in visited) queue.addFirst(visit.copy(url = it)) }
        for (entry in feed.entries) {
            val book = entry.toExternal(visit)
            if (book != null) {
                found.putIfAbsent(book.remoteId, book)
            } else if (entry.navigation != null && visit.trail.size < MAX_DEPTH && entry.navigation !in visited) {
                queue += Visit(entry.navigation, visit.trail + entry.title, visit.kind)
            }
        }
    }

    private fun Entry.toExternal(visit: Visit): ExternalEntry? {
        val acquisition = acquisitions.minByOrNull { FORMAT_PRIORITY.indexOf(it.format).let { i -> if (i < 0) 99 else i } }
        if (acquisition == null && pseTemplate == null) return null
        val format = when {
            acquisition != null && pseTemplate != null && acquisition.format == "epub" -> "epub"
            acquisition != null -> acquisition.format
            else -> "cbz"
        }
        val (seriesFromContent, numberFromContent) = calibreSeries(content)
        val seriesName = seriesFromContent ?: visit.seriesName()
        val numbers = TitleNumbers.parse(title)
        return ExternalEntry(
            remoteId = id ?: acquisition?.href ?: pseTemplate!!,
            title = title,
            format = format,
            author = author,
            seriesRemoteId = seriesName?.let { "series:" + it.lowercase() },
            seriesName = seriesName,
            number = numberFromContent ?: numbers.number,
            numberType = numbers.numberType,
            volume = numbers.volume,
            pageCount = pseCount,
            size = acquisition?.length ?: 0L,
            fileUrl = acquisition?.href,
            pageUrlTemplate = pseTemplate,
            coverUrl = image,
            shelfNames = visit.libraryName()?.let(::listOf).orEmpty()
        )
    }

    private suspend fun fetchFeed(url: String): Feed = parseFeed(getText(url), url, name)

    // ---- Start point ------------------------------------------------------------------------

    private enum class StartKind { LIBRARIES, SERIES, BOOKS, UNKNOWN }

    private data class Visit(val url: String, val trail: List<String>, val kind: StartKind) {
        fun seriesName(): String? = when (kind) {
            StartKind.LIBRARIES -> trail.getOrNull(1)
            StartKind.SERIES -> trail.getOrNull(0)?.takeUnless { it.length == 1 } ?: trail.getOrNull(1)
            StartKind.BOOKS -> null
            StartKind.UNKNOWN -> if (trail.size >= 2) trail.last() else null
        }

        fun libraryName(): String? = if (kind == StartKind.LIBRARIES || kind == StartKind.UNKNOWN) trail.firstOrNull() else null
    }

    /** Picks the root link that lists everything once, skipping facets like "On Deck" or "Authors". */
    private fun chooseStart(root: Feed): Pair<StartKind, String>? {
        if (root.entries.any { it.acquisitions.isNotEmpty() || it.pseTemplate != null }) return null
        var best: Triple<Int, StartKind, String>? = null
        for (e in root.entries) {
            val nav = e.navigation ?: continue
            val t = e.title.lowercase().trim()
            val scored = when {
                t == "libraries" || t == "all libraries" || t == "library" -> 10 to StartKind.LIBRARIES
                t == "all series" -> 9 to StartKind.SERIES
                t in setOf("all books", "books", "by title", "title", "all", "browse") -> 8 to StartKind.BOOKS
                t.contains("by newest") || t == "newest" || t == "recently added" || t == "new" || t == "latest books" -> 6 to StartKind.BOOKS
                t == "series" || t == "by series" -> 5 to StartKind.SERIES
                t == "folders" -> 4 to StartKind.UNKNOWN
                else -> continue
            }
            if (best == null || scored.first > best.first) best = Triple(scored.first, scored.second, nav)
        }
        return best?.let { it.second to it.third }
    }

    // ---- Feed parsing -----------------------------------------------------------------------

    data class Acquisition(val href: String, val format: String, val length: Long?)

    data class Entry(
        val id: String?,
        val title: String,
        val author: String?,
        val content: String?,
        val acquisitions: List<Acquisition>,
        val pseTemplate: String?,
        val pseCount: Int?,
        val image: String?,
        val navigation: String?
    )

    data class Feed(val title: String?, val entries: List<Entry>, val next: String?)

    companion object {
        private const val MAX_FEEDS = 1_500
        private const val MAX_DEPTH = 5
        private const val PSE_NS = "http://vaemendis.net/opds-pse/ns"
        private val FORMAT_PRIORITY = listOf("epub", "cbz", "pdf", "cbr", "cb7", "txt", "mobi", "azw3")
        private val CALIBRE_SERIES = Regex("""(?i)series:\s*([^<\[\n]+?)\s*\[(\d+(?:\.\d+)?)]""")

        fun calibreSeries(content: String?): Pair<String?, Double?> {
            val m = content?.let { CALIBRE_SERIES.find(it) } ?: return null to null
            return m.groupValues[1].trim() to m.groupValues[2].toDoubleOrNull()
        }

        fun formatForType(type: String?, href: String): String {
            val t = type.orEmpty().lowercase()
            return when {
                "epub" in t -> "epub"
                "pdf" in t -> "pdf"
                "cbz" in t || "comicbook+zip" in t || t == "application/zip" -> "cbz"
                "cbr" in t || "comicbook-rar" in t || "rar" in t -> "cbr"
                "cb7" in t || "7z" in t -> "cb7"
                "mobipocket" in t -> "mobi"
                "azw3" in t || "kf8" in t -> "azw3"
                t.startsWith("text/plain") -> "txt"
                else -> href.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "")
                    .lowercase().takeIf { it.length in 2..5 } ?: "bin"
            }
        }

        fun parseFeed(xml: String, feedUrl: String, sourceName: String): Feed {
            val doc = try {
                val factory = DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = true
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                    runCatching { isExpandEntityReferences = false }
                }
                factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            } catch (e: Exception) {
                throw ServerException.InvalidResponse("$sourceName didn't send an OPDS catalog.", e)
            }
            val root = doc.documentElement
            if (root?.localName != "feed") throw ServerException.InvalidResponse("$sourceName didn't send an OPDS catalog.")
            fun resolve(href: String?): String? = href?.takeIf { it.isNotBlank() }?.let { resolveHref(feedUrl, it) }
            val next = root.children("link").firstOrNull { it.getAttribute("rel") == "next" }?.let { resolve(it.getAttribute("href")) }
            val entries = root.children("entry").map { e ->
                val links = e.children("link")
                val acquisitions = links.filter { l ->
                    val rel = l.getAttribute("rel")
                    rel.startsWith("http://opds-spec.org/acquisition") &&
                        !rel.endsWith("/buy") && !rel.endsWith("/borrow") && !rel.endsWith("/sample") && !rel.endsWith("/subscribe")
                }.mapNotNull { l ->
                    val href = resolve(l.getAttribute("href")) ?: return@mapNotNull null
                    Acquisition(href, formatForType(l.getAttribute("type"), href), l.getAttribute("length").toLongOrNull())
                }
                val pse = links.firstOrNull { it.getAttribute("rel") == "http://vaemendis.net/opds-pse/stream" }
                val pseCount = pse?.let {
                    (it.getAttributeNS(PSE_NS, "count").ifBlank { it.getAttribute("pse:count") }).toIntOrNull()
                }
                val image = (links.firstOrNull { it.getAttribute("rel") == "http://opds-spec.org/image" }
                    ?: links.firstOrNull { it.getAttribute("rel").startsWith("http://opds-spec.org/image") }
                    ?: links.firstOrNull { it.getAttribute("rel") == "http://opds-spec.org/cover" })
                    ?.let { resolve(it.getAttribute("href")) }
                val navigation = links.firstOrNull { l ->
                    val type = l.getAttribute("type")
                    val rel = l.getAttribute("rel")
                    "atom+xml" in type && !rel.startsWith("http://opds-spec.org/acquisition") &&
                        !rel.startsWith("http://opds-spec.org/image") && rel != "alternate"
                }?.let { resolve(it.getAttribute("href")) }
                Entry(
                    id = e.children("id").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotBlank() },
                    title = e.children("title").firstOrNull()?.textContent?.trim().orEmpty().ifBlank { "Untitled" },
                    author = e.children("author").firstOrNull()?.children("name")?.firstOrNull()?.textContent?.trim(),
                    content = (e.children("content") + e.children("summary")).joinToString("\n") { it.textContent.orEmpty() }
                        .takeIf { it.isNotBlank() },
                    acquisitions = acquisitions,
                    pseTemplate = pse?.getAttribute("href")?.takeIf { it.isNotBlank() }?.let { href ->
                        resolveHref(feedUrl, href.replace("{pageNumber}", PAGE_TOKEN).replace("{maxWidth}", WIDTH_TOKEN))
                            ?.replace(PAGE_TOKEN, "{page0}")?.replace(WIDTH_TOKEN, "{width}")
                    },
                    pseCount = pseCount,
                    image = image,
                    navigation = navigation
                )
            }
            val title = root.children("title").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotBlank() }
            return Feed(title, entries, next)
        }

        // OPDS-PSE marks the 0-based page as `{pageNumber}` and the width as `{maxWidth}`. Braces
        // aren't legal in a URI, so they are swapped for plain tokens while the link is resolved.
        private const val PAGE_TOKEN = "PAPERPAGETOKEN"
        private const val WIDTH_TOKEN = "PAPERWIDTHTOKEN"

        fun resolveHref(feedUrl: String, href: String): String? {
            val h = href.trim()
            if (h.startsWith("https://", true) || h.startsWith("http://", true)) return h
            return runCatching { URI(feedUrl).resolve(h.replace(" ", "%20")).toString() }.getOrNull()
        }

        private fun Element.children(localName: String): List<Element> {
            val out = ArrayList<Element>()
            val nodes = childNodes
            for (i in 0 until nodes.length) {
                val n = nodes.item(i)
                if (n is Element && (n.localName ?: n.nodeName.substringAfter(':')) == localName) out += n
            }
            return out
        }
    }
}
