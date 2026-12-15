package com.paper.reader.core.storage

import com.paper.reader.core.model.NaturalOrder
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Safe, lazy ZIP/CBZ reader matching 04-reader-implementations.md §5:
 * - Skips directories, `__MACOSX/`, and dot-prefixed filenames.
 * - Accepts jpg, jpeg, png, webp, gif, heic, heif, avif, bmp.
 * - Sorts naturally (1, 2, 10).
 * - Rejects unsafe paths and entries exceeding 256 MB uncompressed (archive bomb defense).
 * - Decodes only the requested page on demand without unpacking the archive.
 */
class SafeZipArchive(val file: File) : Closeable {

    companion object {
        const val MAX_ENTRY_BYTES: Long = 256L * 1024L * 1024L

        val SUPPORTED_IMAGE_EXTENSIONS: Set<String> = setOf(
            "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp"
        )

        fun isSafeEntryPath(name: String): Boolean {
            if (name.isBlank()) return false
            val normalized = name.replace('\\', '/')
            if (normalized.startsWith("/")) return false
            val parts = normalized.split('/')
            return parts.none { it == ".." }
        }

        fun isHiddenOrMacJunk(name: String): Boolean {
            val normalized = name.replace('\\', '/').trimEnd('/')
            val parts = normalized.split('/')
            if (parts.any { it.equals("__MACOSX", ignoreCase = true) }) return true
            val last = parts.lastOrNull().orEmpty()
            return last.startsWith(".")
        }

        fun isSupportedImageEntry(name: String): Boolean {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in SUPPORTED_IMAGE_EXTENSIONS
        }
    }

    private val zipFile = ZipFile(file)

    val imageEntryNames: List<String> by lazy {
        val entries = mutableListOf<String>()
        val enum = zipFile.entries()
        while (enum.hasMoreElements()) {
            val entry = enum.nextElement()
            if (entry.isDirectory) continue
            val name = entry.name
            if (!isSafeEntryPath(name)) continue
            if (isHiddenOrMacJunk(name)) continue
            if (!isSupportedImageEntry(name)) continue
            if (entry.size > MAX_ENTRY_BYTES) continue
            // A bare "spine.jpg" is the book's spine art, not a page.
            if (com.paper.reader.core.covers.SpineArtNames.isEmbeddedSpineEntry(name)) continue
            entries.add(name)
        }
        entries.sortedWith(NaturalOrder.stringComparator)
    }

    fun getEntry(name: String): ZipEntry? {
        if (!isSafeEntryPath(name)) throw SecurityException("Unsafe ZIP entry path: $name")
        return zipFile.getEntry(name)
    }

    fun readEntryBytes(name: String, maxBytes: Long = MAX_ENTRY_BYTES): ByteArray {
        val entry = getEntry(name) ?: throw IOException("ZIP entry not found: $name")
        if (entry.size > maxBytes) {
            throw IOException("ZIP entry exceeds size limit ($maxBytes bytes): $name")
        }
        zipFile.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("ZIP entry decompressed beyond limit ($maxBytes bytes): $name")
                }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }

    fun listAllSafeFileEntries(): List<ZipEntry> {
        val result = mutableListOf<ZipEntry>()
        val enum = zipFile.entries()
        while (enum.hasMoreElements()) {
            val entry = enum.nextElement()
            if (!entry.isDirectory && isSafeEntryPath(entry.name)) {
                result.add(entry)
            }
        }
        return result
    }

    override fun close() {
        runCatching { zipFile.close() }
    }
}
