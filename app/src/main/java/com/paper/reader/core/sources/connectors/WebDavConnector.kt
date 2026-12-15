package com.paper.reader.core.sources.connectors

import com.paper.reader.core.network.ServerException
import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnector
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.TitleNumbers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A folder on any WebDAV share (Nextcloud, ownCloud, Synology, a NAS…). Every book or comic file
 * below the folder is listed; files in a sub-folder form a series named after that folder.
 */
class WebDavConnector(account: SourceAccount, secret: String, transport: SourceTransport) :
    SourceConnector(account, secret, transport) {

    override suspend fun authHeaders(): Map<String, String> = basicAuth()

    data class DavEntry(val url: String, val isFolder: Boolean, val size: Long)

    private suspend fun list(folderUrl: String): List<DavEntry> {
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val xml = withRelogin {
            transport.send(folderUrl, "PROPFIND", body, authHeaders() + ("Depth" to "1"), account.id, name)
        }
        return parseMultistatus(xml, folderUrl, name)
            .filter { normalize(it.url) != normalize(folderUrl) }
    }

    override suspend fun test(): String {
        requireBase()
        val entries = list(folderUrl(base))
        val folders = entries.count { it.isFolder }
        val files = entries.count { !it.isFolder && extensionOf(it.url) in READABLE }
        return "$folders folders and $files books here"
    }

    override suspend fun fetchCatalog(): List<ExternalEntry> {
        requireBase()
        val root = folderUrl(base)
        val rootPath = decodedPath(root)
        val out = ArrayList<ExternalEntry>()
        val queue = ArrayDeque(listOf(root to 0))
        val seen = HashSet<String>()
        var listed = 0
        while (queue.isNotEmpty() && listed < MAX_FOLDERS) {
            val (folder, depth) = queue.removeFirst()
            if (!seen.add(normalize(folder))) continue
            val children = try {
                list(folder)
            } catch (e: ServerException.SourceUnavailable) {
                throw e
            } catch (_: ServerException) {
                continue
            }
            listed++
            for (c in children) {
                if (c.isFolder) {
                    if (depth < MAX_DEPTH) queue += folderUrl(c.url) to depth + 1
                    continue
                }
                val ext = extensionOf(c.url)
                if (ext !in READABLE) continue
                val rel = decodedPath(c.url).removePrefix(rootPath).trimStart('/')
                val parts = rel.split('/')
                val fileName = parts.last()
                val parentRel = parts.dropLast(1).joinToString("/")
                val numbers = TitleNumbers.parse(fileName)
                out += ExternalEntry(
                    remoteId = rel,
                    title = fileName.substringBeforeLast('.'),
                    format = if (ext == "zip") "cbz" else ext,
                    seriesRemoteId = parentRel.takeIf { it.isNotBlank() }?.let { "dir:$it" },
                    seriesName = parts.getOrNull(parts.size - 2),
                    number = numbers.number,
                    numberType = numbers.numberType,
                    volume = numbers.volume,
                    size = c.size,
                    fileUrl = c.url,
                    shelfNames = listOfNotNull(parts.takeIf { it.size > 1 }?.first(), rootPath.trimEnd('/').substringAfterLast('/'))
                )
            }
        }
        return out
    }

    companion object {
        private const val MAX_FOLDERS = 3_000
        private const val MAX_DEPTH = 6
        private val READABLE = setOf("epub", "pdf", "cbz", "zip", "cbr", "cb7", "txt", "mobi", "azw3")
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"""

        private fun folderUrl(url: String) = if (url.endsWith("/")) url else "$url/"
        private fun normalize(url: String) = decodedPath(url).trimEnd('/')
        private fun extensionOf(url: String) = decodedPath(url).substringAfterLast('/').substringAfterLast('.', "").lowercase()

        fun decodedPath(url: String): String {
            val raw = runCatching { URI(url).rawPath }.getOrNull() ?: url
            return runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
        }

        fun parseMultistatus(xml: String, requestUrl: String, sourceName: String): List<DavEntry> {
            val doc = try {
                DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = true
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                }.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            } catch (e: Exception) {
                throw ServerException.InvalidResponse("$sourceName didn't send a WebDAV folder listing.", e)
            }
            val responses = doc.getElementsByTagNameNS("DAV:", "response")
            val out = ArrayList<DavEntry>()
            for (i in 0 until responses.length) {
                val r = responses.item(i) as Element
                val href = r.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
                val url = runCatching { URI(requestUrl).resolve(href.replace(" ", "%20")).toString() }.getOrNull() ?: continue
                val isFolder = r.getElementsByTagNameNS("DAV:", "collection").length > 0
                val size = r.getElementsByTagNameNS("DAV:", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull() ?: 0L
                out += DavEntry(url, isFolder, size)
            }
            return out
        }
    }
}
