package com.paper.reader.core.covers

import com.paper.reader.core.storage.SafeZipArchive
import com.paper.reader.core.storage.StoragePaths
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Spine art: a dedicated image for a book's spine on the shelf (like the printed spine of a real
 * volume), as opposed to the strip Paper cuts from the cover. Keyed per title with the same keys
 * as online covers (`c:<chapter>`, `s:<server item>`, `ml:<local series>`, `ms:<server series>`).
 */
class SpineArtStore(private val dir: File) {
    private val known = ConcurrentHashMap<String, Boolean>()

    fun file(key: String): File = File(dir.apply { mkdirs() }, "${StoragePaths.sha256Hex(key)}.img")

    fun has(key: String): Boolean = known.getOrPut(key) { file(key).exists() }

    fun save(key: String, bytes: ByteArray) {
        val f = file(key)
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) {
            tmp.copyTo(f, overwrite = true)
            tmp.delete()
        }
        known[key] = true
    }

    fun remove(key: String) {
        file(key).delete()
        known[key] = false
    }
}

/** How spine art is recognised in files people add: an image called "spine", or "<book> spine". */
object SpineArtNames {
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif")
    private val SUFFIX = Regex("""^(.*?)[\s._\-(\[]+spine[)\]]?$""", RegexOption.IGNORE_CASE)

    fun isImageName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in IMAGE_EXT

    /**
     * For an image named like spine art, what it belongs to: "" for a bare `spine.jpg` (the
     * folder's book or series), or the book's name for `Dune spine.jpg` / `Dune.spine.png`.
     * Null when the image is not spine art.
     */
    fun targetOf(fileName: String): String? {
        if (!isImageName(fileName)) return null
        val stem = fileName.substringAfterLast('/').substringBeforeLast('.').trim()
        if (stem.equals("spine", ignoreCase = true)) return ""
        return SUFFIX.matchEntire(stem)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** A bare `spine.<image>` entry inside a CBZ/EPUB (any folder). */
    fun isEmbeddedSpineEntry(entryName: String): Boolean = targetOf(entryName) == ""

    /** The bytes of a `spine.*` image stored inside a CBZ or EPUB, if it has one. */
    fun readEmbedded(file: File): ByteArray? = runCatching {
        SafeZipArchive(file).use { zip ->
            val entry = zip.listAllSafeFileEntries()
                .filter { isEmbeddedSpineEntry(it.name) }
                .minByOrNull { it.name.count { c -> c == '/' } }
                ?: return@use null
            zip.readEntryBytes(entry.name, 8L * 1024 * 1024)
        }
    }.getOrNull()
}
