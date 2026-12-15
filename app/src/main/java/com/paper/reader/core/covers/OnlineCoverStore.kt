package com.paper.reader.core.covers

import com.paper.reader.core.storage.StoragePaths
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class OnlineCoverEntry(
    /** [STATUS_FOUND], [STATUS_MISSING] (looked, nothing matched) or [STATUS_DECLINED] (user kept the original). */
    val status: String,
    /** Key of the stored image; chapters of one volume share their volume's image. */
    val fileKey: String? = null,
    val provider: String? = null,
    val matchedTitle: String? = null,
    val checkedAtEpochMillis: Long = 0L
) {
    companion object {
        const val STATUS_FOUND = "found"
        const val STATUS_MISSING = "missing"
        const val STATUS_DECLINED = "declined"
    }
}

/**
 * Covers found online, kept apart from server and file covers so "Use Original Cover" is just
 * removing an entry. Keys are cover keys: `s:<server item>`, `c:<local chapter>`, `ms:<server
 * series>`, `ml:<local series>`.
 */
class OnlineCoverStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    // v2: v1 could record "no cover" for titles looked up while offline.
    private val indexFile get() = File(dir, "index-v2.json")
    private val entries = ConcurrentHashMap<String, OnlineCoverEntry>()
    @Volatile
    private var loaded = false
    private val existingFiles = ConcurrentHashMap.newKeySet<String>()

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            dir.mkdirs()
            runCatching {
                if (indexFile.exists()) {
                    entries.putAll(json.decodeFromString<Map<String, OnlineCoverEntry>>(indexFile.readText()))
                }
            }
            File(dir, "index.json").delete()
            dir.listFiles()?.forEach { if (it.name.endsWith(".jpg")) existingFiles.add(it.name) }
            loaded = true
        }
    }

    fun entry(key: String): OnlineCoverEntry? {
        ensureLoaded()
        return entries[key]
    }

    /** The image key to show for [key], or null when it has no usable online cover. */
    fun fileKeyFor(key: String): String? {
        ensureLoaded()
        val entry = entries[key] ?: return null
        if (entry.status != OnlineCoverEntry.STATUS_FOUND) return null
        val fileKey = entry.fileKey ?: return null
        return fileKey.takeIf { fileName(it) in existingFiles }
    }

    fun imageFile(fileKey: String): File = File(dir, fileName(fileKey))

    fun hasImage(fileKey: String): Boolean {
        ensureLoaded()
        return fileName(fileKey) in existingFiles
    }

    fun saveImage(fileKey: String, bytes: ByteArray) {
        ensureLoaded()
        val file = imageFile(fileKey)
        val tmp = File(dir, "${file.name}.tmp")
        FileOutputStream(tmp).use { it.write(bytes) }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        existingFiles.add(file.name)
    }

    fun put(key: String, entry: OnlineCoverEntry) {
        ensureLoaded()
        entries[key] = entry
    }

    fun remove(key: String) {
        ensureLoaded()
        entries.remove(key)
    }

    fun keys(): Set<String> {
        ensureLoaded()
        return entries.keys.toSet()
    }

    fun foundCount(): Int {
        ensureLoaded()
        return entries.values.count { it.status == OnlineCoverEntry.STATUS_FOUND }
    }

    /** Writes the index; images no entry points at any more are deleted. */
    @Synchronized
    fun flush() {
        ensureLoaded()
        runCatching {
            val tmp = File(dir, "${indexFile.name}.tmp")
            tmp.writeText(json.encodeToString(entries.toMap()))
            if (!tmp.renameTo(indexFile)) {
                tmp.copyTo(indexFile, overwrite = true)
                tmp.delete()
            }
        }
        val used = entries.values.mapNotNull { it.fileKey }.map(::fileName).toSet()
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".jpg") && file.name !in used) {
                file.delete()
                existingFiles.remove(file.name)
            }
        }
    }

    fun totalBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    private fun fileName(fileKey: String) = "${StoragePaths.sha256Hex(fileKey)}.jpg"
}
