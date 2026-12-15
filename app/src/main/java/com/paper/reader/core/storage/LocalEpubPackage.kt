package com.paper.reader.core.storage

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class EpubSpineItem(
    val idRef: String,
    val href: String,          // Relative to EPUB archive root
    val mediaType: String,
    val linear: Boolean,
    val title: String? = null
)

/** One chapter entry shown in the reader's Chapter Picker for Books / Light Novels / Web Novels. */
data class EpubChapterItem(
    val spineIndex: Int,
    val title: String
)

data class EpubPackageMetadata(
    val opfPath: String,
    val title: String?,
    val author: String?,
    val spine: List<EpubSpineItem>,   // Only linear spine items
    val coverHref: String?            // Relative to EPUB archive root
) {
    /** Displayable chapter list in reading order, preferring TOC titles with clean fallbacks. */
    val chapters: List<EpubChapterItem>
        get() = spine.mapIndexed { idx, item ->
            val label = item.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallbackChapterLabel(item.href, idx)
            EpubChapterItem(spineIndex = idx, title = label)
        }
}

private fun fallbackChapterLabel(href: String, index: Int): String {
    val file = href.substringAfterLast('/').substringBeforeLast('.').lowercase()
    return when {
        file == "cover" || file.endsWith("_cover") -> "Cover"
        file == "title" || file == "titlepage" -> "Title Page"
        file == "toc" || file == "nav" || file == "contents" -> "Table of Contents"
        file == "copyright" || file == "colophon" -> "Copyright"
        else -> "Chapter ${index + 1}"
    }
}

/**
 * Thread-safe direct-from-ZIP EPUB archive reader.
 * Streams requested chapter XHTML, CSS, fonts, and images directly from the `.epub` archive
 * in <1 ms without blocking initial book open on full-archive disk extraction, while still
 * enforcing Zip-Slip path checks and entry size limits.
 */
class LocalEpubArchive(val epubFile: File) : Closeable {
    private val zipFile = ZipFile(epubFile)
    @Volatile
    private var closed = false

    private fun resolveEntry(rawRelPath: String): ZipEntry? {
        if (closed) return null
        val cleaned = rawRelPath.trimStart('/').replace('\\', '/')
        if (cleaned.isEmpty()) return null
        if (!SafeZipArchive.isSafeEntryPath(cleaned)) {
            throw SecurityException("EPUB Zip Slip rejected: $cleaned")
        }
        zipFile.getEntry(cleaned)?.takeIf { !it.isDirectory }?.let { return it }
        // Handle percent-encoded URLs (e.g. spaces as %20) from WebView requests.
        val decoded = runCatching { URLDecoder.decode(cleaned, "UTF-8") }.getOrNull()
        if (decoded != null && decoded != cleaned) {
            if (!SafeZipArchive.isSafeEntryPath(decoded)) {
                throw SecurityException("EPUB Zip Slip rejected: $decoded")
            }
            zipFile.getEntry(decoded)?.takeIf { !it.isDirectory }?.let { return it }
        }
        return null
    }

    fun openEntryStream(relPath: String): InputStream? {
        val bytes = readEntryBytesOrNull(relPath) ?: return null
        return ByteArrayInputStream(bytes)
    }

    fun readEntryBytesOrNull(relPath: String, maxBytes: Long = LocalEpubPackage.MAX_ENTRY_BYTES): ByteArray? {
        val entry = resolveEntry(relPath) ?: return null
        if (entry.size > maxBytes) {
            throw IOException("EPUB entry exceeds size limit: ${entry.name}")
        }
        zipFile.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream(entry.size.coerceIn(256L, 256L * 1024L).toInt())
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("EPUB entry decompressed beyond safety limit: ${entry.name}")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    fun readEntryBytes(relPath: String, maxBytes: Long = LocalEpubPackage.MAX_ENTRY_BYTES): ByteArray =
        readEntryBytesOrNull(relPath, maxBytes) ?: throw IOException("EPUB entry not found: $relPath")

    fun listSafeEntryNames(): List<String> {
        if (closed) return emptyList()
        val result = mutableListOf<String>()
        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (!entry.isDirectory && SafeZipArchive.isSafeEntryPath(entry.name)) {
                result.add(entry.name)
            }
        }
        return result
    }

    override fun close() {
        closed = true
        runCatching { zipFile.close() }
    }
}

/**
 * Local EPUB parser and safe extractor (04-reader-implementations.md §7):
 * - Parses META-INF/container.xml -> OPF manifest, spine, linear attribute, and cover metadata.
 * - Excludes linear="no" items.
 * - Supports instant direct-from-ZIP reading via [LocalEpubArchive] as well as safe extraction
 *   to cache/epub/<id>/ with an `.unpacked` marker.
 * - Blocks Zip Slip (absolute paths or normalized paths escaping cache root) and size bombs.
 */
object LocalEpubPackage {

    const val UNPACKED_MARKER = ".unpacked"
    const val MAX_ENTRY_BYTES = 256L * 1024L * 1024L
    const val MAX_TOTAL_EXTRACT_BYTES = 512L * 1024L * 1024L

    private val metadataCache = ConcurrentHashMap<String, EpubPackageMetadata>()

    private fun cacheKey(epubFile: File): String =
        "${runCatching { epubFile.canonicalPath }.getOrDefault(epubFile.absolutePath)}|${epubFile.lastModified()}|${epubFile.length()}"

    fun inspect(epubFile: File): EpubPackageMetadata {
        val key = cacheKey(epubFile)
        metadataCache[key]?.let { return it }
        return LocalEpubArchive(epubFile).use { archive ->
            inspect(archive)
        }
    }

    fun inspect(archive: LocalEpubArchive): EpubPackageMetadata {
        val key = cacheKey(archive.epubFile)
        metadataCache[key]?.let { return it }
        val containerBytes = archive.readEntryBytes("META-INF/container.xml")
        val opfPath = parseContainerOpfPath(containerBytes)
            ?: throw IOException("EPUB missing rootfile full-path in META-INF/container.xml")
        val opfBytes = archive.readEntryBytes(opfPath)
        val parsed = parseOpf(
            opfPath = opfPath,
            xmlBytes = opfBytes,
            archiveEntriesProvider = { archive.listSafeEntryNames() },
            entryBytesProvider = { rel -> runCatching { archive.readEntryBytesOrNull(rel) }.getOrNull() }
        )
        if (metadataCache.size > 32) metadataCache.clear()
        metadataCache[key] = parsed
        return parsed
    }

    fun extractIfNeeded(epubFile: File, extractDir: File): File {
        val marker = File(extractDir, UNPACKED_MARKER)
        if (marker.exists() && extractDir.isDirectory) {
            return extractDir
        }
        if (extractDir.exists()) {
            extractDir.deleteRecursively()
        }
        extractDir.mkdirs()

        var totalBytes = 0L
        ZipFile(epubFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (!SafeZipArchive.isSafeEntryPath(name)) {
                    throw SecurityException("EPUB Zip Slip rejected: $name")
                }
                val dest = StoragePaths.resolveWithin(extractDir, name)
                if (entry.isDirectory) {
                    dest.mkdirs()
                    continue
                }
                if (entry.size > MAX_ENTRY_BYTES) {
                    throw IOException("EPUB entry exceeds size limit: $name")
                }
                dest.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(dest).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var entryRead = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            entryRead += n
                            totalBytes += n
                            if (entryRead > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_EXTRACT_BYTES) {
                                throw IOException("EPUB extraction exceeded safety limit")
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
            }
        }
        marker.writeText("ok")
        return extractDir
    }

    fun readCoverBytes(epubFile: File): ByteArray? = runCatching {
        val meta = inspect(epubFile)
        val coverHref = meta.coverHref ?: return null
        SafeZipArchive(epubFile).use { archive ->
            archive.readEntryBytes(coverHref)
        }
    }.getOrNull()

    internal fun parseContainerOpfPath(xmlBytes: ByteArray): String? {
        val doc = newSafeXmlBuilder().parse(ByteArrayInputStream(stripUtf8Bom(xmlBytes)))
        val nodes = doc.getElementsByTagNameNS("*", "rootfile")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val fullPath = el.getAttribute("full-path").trim()
            if (fullPath.isNotEmpty()) return fullPath
        }
        val fallback = doc.getElementsByTagName("rootfile")
        for (i in 0 until fallback.length) {
            val el = fallback.item(i) as? Element ?: continue
            val fullPath = el.getAttribute("full-path").trim()
            if (fullPath.isNotEmpty()) return fullPath
        }
        return null
    }

    internal fun parseOpf(
        opfPath: String,
        xmlBytes: ByteArray,
        archiveEntries: List<String>
    ): EpubPackageMetadata = parseOpf(opfPath, xmlBytes, { archiveEntries }, null)

    internal fun parseOpf(
        opfPath: String,
        xmlBytes: ByteArray,
        archiveEntriesProvider: () -> List<String>,
        entryBytesProvider: ((String) -> ByteArray?)? = null
    ): EpubPackageMetadata {
        val opfFolder = opfPath.substringBeforeLast('/', "").let { if (it == opfPath) "" else it }
        val doc = newSafeXmlBuilder().parse(ByteArrayInputStream(stripUtf8Bom(xmlBytes)))

        val title = findFirstText(doc, "title")
        val author = findFirstText(doc, "creator")

        // Parse manifest items: id -> (resolvedHref, mediaType, properties)
        data class ManifestItem(val id: String, val href: String, val mediaType: String, val properties: String)

        val manifestById = LinkedHashMap<String, ManifestItem>()
        val itemNodes = doc.getElementsByTagNameNS("*", "item")
        val itemsList = if (itemNodes.length > 0) itemNodes else doc.getElementsByTagName("item")
        for (i in 0 until itemsList.length) {
            val el = itemsList.item(i) as? Element ?: continue
            val id = el.getAttribute("id").trim()
            val rawHref = el.getAttribute("href").trim()
            val mediaType = el.getAttribute("media-type").trim()
            val properties = el.getAttribute("properties").trim()
            if (id.isNotEmpty() && rawHref.isNotEmpty()) {
                val resolved = resolveRelativeHref(opfFolder, rawHref)
                manifestById[id] = ManifestItem(id, resolved, mediaType, properties)
            }
        }

        // Legacy <meta name="cover" content="id" />
        var legacyCoverId: String? = null
        val metaNodes = doc.getElementsByTagNameNS("*", "meta")
        val metaList = if (metaNodes.length > 0) metaNodes else doc.getElementsByTagName("meta")
        for (i in 0 until metaList.length) {
            val el = metaList.item(i) as? Element ?: continue
            if (el.getAttribute("name").equals("cover", ignoreCase = true)) {
                val content = el.getAttribute("content").trim()
                if (content.isNotEmpty()) {
                    legacyCoverId = content
                    break
                }
            }
        }

        // Cover selection per 04 §7:
        // 1. manifest item with properties containing "cover-image"
        // 2. legacy <meta name="cover" content="id">
        // 3. first archive image
        val coverFromProp = manifestById.values.firstOrNull { item ->
            item.properties.split(Regex("\\s+")).any { it == "cover-image" }
        }?.href
        val coverFromLegacy = legacyCoverId?.let { manifestById[it]?.href }
        val coverHref = coverFromProp ?: coverFromLegacy ?: archiveEntriesProvider().firstOrNull { entry ->
            !SafeZipArchive.isHiddenOrMacJunk(entry) && SafeZipArchive.isSupportedImageEntry(entry)
        }

        // Parse spine itemrefs, excluding linear="no"
        val spineEl = (doc.getElementsByTagNameNS("*", "spine").item(0)
            ?: doc.getElementsByTagName("spine").item(0)) as? Element
        val ncxId = spineEl?.getAttribute("toc")?.trim()?.takeIf { it.isNotEmpty() }
        val navHref = manifestById.values.firstOrNull { item ->
            item.properties.split(Regex("\\s+")).any { it == "nav" }
        }?.href
        val ncxHref = ncxId?.let { manifestById[it]?.href }
            ?: manifestById.values.firstOrNull {
                it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) ||
                    it.href.endsWith(".ncx", ignoreCase = true)
            }?.href
        val tocTitles = if (entryBytesProvider != null) {
            parseTocTitles(navHref, ncxHref, entryBytesProvider)
        } else {
            emptyMap()
        }

        val spine = mutableListOf<EpubSpineItem>()
        val refNodes = doc.getElementsByTagNameNS("*", "itemref")
        val refList = if (refNodes.length > 0) refNodes else doc.getElementsByTagName("itemref")
        for (i in 0 until refList.length) {
            val el = refList.item(i) as? Element ?: continue
            val idRef = el.getAttribute("idref").trim()
            val linearAttr = el.getAttribute("linear").trim()
            val isLinear = !linearAttr.equals("no", ignoreCase = true)
            if (!isLinear) continue
            val item = manifestById[idRef] ?: continue
            spine.add(
                EpubSpineItem(
                    idRef = idRef,
                    href = item.href,
                    mediaType = item.mediaType,
                    linear = true,
                    title = tocTitles[item.href]
                )
            )
        }

        return EpubPackageMetadata(
            opfPath = opfPath,
            title = title,
            author = author,
            spine = spine,
            coverHref = coverHref
        )
    }

    /** Extracts chapter titles from EPUB 3 Navigation Document (`nav`) or EPUB 2 `toc.ncx`. */
    internal fun parseTocTitles(
        navHref: String?,
        ncxHref: String?,
        entryBytesProvider: (String) -> ByteArray?
    ): Map<String, String> {
        if (!navHref.isNullOrBlank()) {
            val bytes = entryBytesProvider(navHref)
            if (bytes != null) {
                val parsed = parseNavXhtmlTitles(navHref, bytes)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        if (!ncxHref.isNullOrBlank()) {
            val bytes = entryBytesProvider(ncxHref)
            if (bytes != null) {
                val parsed = parseNcxTitles(ncxHref, bytes)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        return emptyMap()
    }

    internal fun parseNavXhtmlTitles(navHref: String, xmlBytes: ByteArray): Map<String, String> {
        val navFolder = navHref.substringBeforeLast('/', "").let { if (it == navHref) "" else it }
        val result = LinkedHashMap<String, String>()
        runCatching {
            val doc = newSafeXmlBuilder().parse(ByteArrayInputStream(stripUtf8Bom(xmlBytes)))
            val navNodes = doc.getElementsByTagNameNS("*", "nav")
            var tocNav: Element? = null
            for (i in 0 until navNodes.length) {
                val el = navNodes.item(i) as? Element ?: continue
                val typeAttr = el.getAttributeNS("http://www.idpf.org/2007/ops", "type")
                    .ifBlank { el.getAttribute("epub:type") }
                    .ifBlank { el.getAttribute("role") }
                if (typeAttr.contains("toc", ignoreCase = true)) {
                    tocNav = el
                    break
                }
            }
            val root = tocNav ?: (navNodes.item(0) as? Element) ?: return@runCatching
            val links = root.getElementsByTagNameNS("*", "a")
            for (i in 0 until links.length) {
                val a = links.item(i) as? Element ?: continue
                val rawHref = a.getAttribute("href").trim()
                val label = a.textContent?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                if (rawHref.isNotEmpty() && label.isNotEmpty()) {
                    val resolved = resolveRelativeHref(navFolder, rawHref)
                    result.putIfAbsent(resolved, label)
                }
            }
        }
        return result
    }

    internal fun parseNcxTitles(ncxHref: String, xmlBytes: ByteArray): Map<String, String> {
        val ncxFolder = ncxHref.substringBeforeLast('/', "").let { if (it == ncxHref) "" else it }
        val result = LinkedHashMap<String, String>()
        runCatching {
            val doc = newSafeXmlBuilder().parse(ByteArrayInputStream(stripUtf8Bom(xmlBytes)))
            val points = doc.getElementsByTagNameNS("*", "navPoint")
            for (i in 0 until points.length) {
                val pt = points.item(i) as? Element ?: continue
                val textEl = pt.getElementsByTagNameNS("*", "text").item(0)
                val contentEl = pt.getElementsByTagNameNS("*", "content").item(0) as? Element
                val label = textEl?.textContent?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                val src = contentEl?.getAttribute("src")?.trim().orEmpty()
                if (src.isNotEmpty() && label.isNotEmpty()) {
                    val resolved = resolveRelativeHref(ncxFolder, src)
                    result.putIfAbsent(resolved, label)
                }
            }
        }
        return result
    }

    internal fun resolveRelativeHref(opfFolder: String, rawHref: String): String {
        val withoutFragment = rawHref.substringBefore('#').substringBefore('?')
        val decoded = runCatching { URLDecoder.decode(withoutFragment, "UTF-8") }.getOrDefault(withoutFragment)
        val combined = if (opfFolder.isEmpty()) decoded else "$opfFolder/$decoded"
        val stack = ArrayDeque<String>()
        for (segment in combined.replace('\\', '/').split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return stack.joinToString("/")
    }

    private fun findFirstText(doc: org.w3c.dom.Document, localName: String): String? {
        val nodes = doc.getElementsByTagNameNS("*", localName)
        for (i in 0 until nodes.length) {
            val text = nodes.item(i)?.textContent?.trim()
            if (!text.isNullOrEmpty()) return text
        }
        return null
    }

    private fun stripUtf8Bom(bytes: ByteArray): ByteArray =
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            bytes.copyOfRange(3, bytes.size)
        } else {
            bytes
        }

    private fun newSafeXmlBuilder() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { isXIncludeAware = false }
        runCatching { isExpandEntityReferences = false }
    }.newDocumentBuilder()
}
