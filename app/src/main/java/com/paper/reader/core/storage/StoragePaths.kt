package com.paper.reader.core.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import java.io.File
import java.security.MessageDigest

/**
 * Filesystem layout (02-architecture-and-data.md §4).
 *
 * Books live in the shared **Paper folder** (`<internal storage>/Paper`) whenever the app has
 * all-files access, so they are visible in Files and over USB and survive an uninstall. Without
 * that access they go to the app-private `files/library`, and [LibraryFolderMover] moves them
 * over once access is granted. A chapter's `storagePath` is relative to whichever library root
 * holds it; [libraryFile] looks in both.
 */
class StoragePaths(
    val filesRoot: File,
    val cacheRoot: File,
    /** The Paper folder when the app may write there; null keeps books private (tests). */
    private val sharedRootProvider: () -> File? = { null }
) {
    constructor(context: Context) : this(
        filesRoot = context.applicationContext.filesDir,
        cacheRoot = context.applicationContext.cacheDir,
        sharedRootProvider = { sharedLibraryRootIfAllowed(context.applicationContext) }
    )

    @Volatile private var sharedRoot: File? = sharedRootProvider()

    /** Re-reads whether the Paper folder may be used (after the user changes the permission). */
    fun refreshSharedRoot(): File? = sharedRootProvider().also { sharedRoot = it }

    /** The Paper folder, or null without all-files access. */
    val sharedLibraryDir: File? get() = sharedRoot

    /** Legacy per-chapter folders of books imported before the Paper folder (`books/<id>/`). */
    val booksDir: File get() = File(filesRoot, "books").apply { mkdirs() }
    /** App-private library root: downloads from before the Paper folder, or while it isn't allowed. */
    val privateLibraryDir: File get() = File(filesRoot, "library").apply { mkdirs() }
    /** Where new books are written: the Paper folder when allowed. */
    val libraryDir: File get() = sharedRoot ?: privateLibraryDir
    val libraryRoots: List<File> get() = listOfNotNull(sharedRoot, privateLibraryDir)
    val coversDir: File get() = File(filesRoot, "covers").apply { mkdirs() }
    val epubCacheDir: File get() = File(cacheRoot, "epub").apply { mkdirs() }
    val serverPagesCacheDir: File get() = File(cacheRoot, "server-pages").apply { mkdirs() }
    val streamedBooksCacheDir: File get() = File(cacheRoot, "streamed-books").apply { mkdirs() }
    /** The reader screen as last seen per title, for the shelf's opening animation. */
    val readerSnapshotsDir: File get() = File(cacheRoot, "reader-snapshots").apply { mkdirs() }

    fun chapterBookDir(chapterId: String): File = resolveWithin(booksDir, chapterId)

    /** The file at [storagePath] in whichever library root has it; for a new file, in [libraryDir]. */
    fun libraryFile(storagePath: String): File {
        val roots = libraryRoots
        if (roots.size > 1) {
            roots.forEach { root ->
                val f = resolveWithin(root, storagePath)
                if (f.exists() || File(f.parentFile, "${f.name}.part").exists()) return f
            }
        }
        return resolveWithin(libraryDir, storagePath)
    }

    /** The library root that [file] is in, if any. */
    fun libraryRootOf(file: File): File? {
        val path = file.canonicalPath
        return libraryRoots.firstOrNull { root ->
            val r = root.canonicalPath
            path == r || path.startsWith(r + File.separator)
        }
    }

    /**
     * A free relative path under [libraryDir] for [name] in [folder], adding " (2)", " (3)"…
     * when a file of that name is already in either library root.
     */
    fun freeLibraryPath(folder: String?, name: String): String {
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty() || it == name) "" else ".$it" }
        var n = 1
        while (true) {
            val candidate = (if (n == 1) name else "$stem ($n)$ext")
            val rel = if (folder.isNullOrBlank()) candidate else "$folder/$candidate"
            val taken = libraryRoots.any { root ->
                val f = resolveWithin(root, rel)
                f.exists() || File(f.parentFile, "${f.name}.part").exists()
            }
            if (!taken) return rel
            n++
        }
    }

    fun epubExtractDir(id: String): File = resolveWithin(epubCacheDir, id)

    fun coverImageFile(cacheKey: String): File = File(coversDir, "${sha256Hex(cacheKey)}.jpg")

    fun coverMetaFile(cacheKey: String): File = File(coversDir, "${sha256Hex(cacheKey)}.json")

    /** Persisted winning candidate key for a series cover so relaunch/offline lookup is O(1). */
    fun seriesCoverChoiceFile(seriesCacheKey: String): File = File(coversDir, "series_${sha256Hex(seriesCacheKey)}.txt")

    /** Covers found online (Open Library, MangaDex, AniList) and their index. */
    val onlineCoversDir: File get() = File(coversDir, "online").apply { mkdirs() }

    /** Ready-to-draw shelf/spine renditions, named `<id>.png` so they can be preloaded by listing. */
    val coverRenditionsDir: File get() = File(coversDir, "renditions").apply { mkdirs() }

    fun coverRenditionFile(renditionId: String): File = File(coverRenditionsDir, "$renditionId.png")

    companion object {
        /** Name of the shared folder at the top of internal storage. */
        const val SHARED_FOLDER_NAME = "Paper"

        /** True when the app may read and write anywhere in shared storage. */
        fun hasAllFilesAccess(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }

        /** `<internal storage>/Paper`, created with a `.nomedia` so pages stay out of the gallery. */
        fun sharedLibraryRootIfAllowed(context: Context): File? {
            if (!hasAllFilesAccess(context)) return null
            if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return null
            return runCatching {
                val root = File(Environment.getExternalStorageDirectory(), SHARED_FOLDER_NAME)
                root.mkdirs()
                File(root, ".nomedia").let { if (!it.exists()) it.createNewFile() }
                root.takeIf { it.isDirectory && it.canWrite() }
            }.getOrNull()
        }

        /**
         * A file or folder name as people see it in Files: keeps accents and non-Latin scripts,
         * drops characters Android/FAT storage rejects, and caps the length.
         */
        fun safeName(raw: String, fallback: String = "Untitled"): String {
            val cleaned = raw.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ")
                .replace(Regex("""\s+"""), " ").trim().trim('.').trim()
            val capped = if (cleaned.length > 120) cleaned.take(120).trim() else cleaned
            return capped.ifBlank { fallback }
        }

        /**
         * Resolves [relativePath] under [root] and throws [SecurityException] if it attempts
         * path traversal outside [root] or uses an absolute path.
         */
        fun resolveWithin(root: File, relativePath: String): File {
            val cleaned = relativePath.replace('\\', '/')
            if (cleaned.isBlank() || cleaned.startsWith("/")) {
                throw SecurityException("Rejected unsafe absolute or blank path: $relativePath")
            }
            val rootCanonical = root.canonicalFile
            val target = File(rootCanonical, cleaned).canonicalFile
            val rootPath = rootCanonical.path
            val targetPath = target.path
            if (targetPath != rootPath && !targetPath.startsWith(rootPath + File.separator)) {
                throw SecurityException("Path escapes storage root: $relativePath")
            }
            return target
        }

        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (b in digest) {
                    val v = b.toInt() and 0xFF
                    append("0123456789abcdef"[v ushr 4])
                    append("0123456789abcdef"[v and 0x0F])
                }
            }
        }
    }
}
