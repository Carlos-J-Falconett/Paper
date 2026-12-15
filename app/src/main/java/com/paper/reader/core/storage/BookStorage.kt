package com.paper.reader.core.storage

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

sealed interface ImportResult {
    data class Success(
        val chapters: List<ChapterModel>,
        /** Series the chapters went into (new or continued). */
        val seriesTitles: List<String> = emptyList(),
        /** Files that were skipped or failed, as "name: reason". */
        val problems: List<String> = emptyList()
    ) : ImportResult {
        /**
         * The spine-art key of what was added when it is one book or one series (so the user can
         * be offered "Add Spine Art"), else null.
         */
        val singleSpineArtKey: String?
            get() {
                if (chapters.size == 1 && chapters[0].seriesLocalId == null) return "c:${chapters[0].id}"
                val series = chapters.map { it.seriesLocalId }.distinct()
                return series.singleOrNull()?.let { "ml:$it" }
            }

        /** "Added 2 series (24 chapters) and 3 books." */
        val summary: String
            get() {
                val inSeries = chapters.count { it.seriesLocalId != null }
                val books = chapters.size - inSeries
                val parts = buildList {
                    if (seriesTitles.isNotEmpty()) {
                        val s = seriesTitles.distinct().size
                        add("$s series ($inSeries ${if (inSeries == 1) "chapter" else "chapters"})")
                    }
                    if (books > 0) add("$books ${if (books == 1) "book" else "books"}")
                }
                val skipped = if (problems.isNotEmpty()) " ${problems.size} skipped." else ""
                return "Added ${parts.joinToString(" and ")}.$skipped"
            }
    }
    data class Failure(val message: String) : ImportResult
}

data class ImportProgress(val copiedFiles: Int, val totalFiles: Int)

/**
 * Local file import, resolution, and safe cleanup (01 §3, 02 §4/§5).
 * Copies every imported file into the library (the Paper folder when allowed, see [StoragePaths])
 * so document-provider permission loss never breaks imported books.
 */
class BookStorage(
    private val context: Context,
    val paths: StoragePaths
) {
    companion object {
        /** A picked folder is read up to this many files. */
        const val MAX_FOLDER_FILES = 20_000
    }

    fun resolveChapterFiles(chapter: ChapterModel): List<File> {
        val storagePath = chapter.storagePath
        if (!storagePath.isNullOrBlank()) {
            // A loose-images chapter is a folder of pages; everything else is one file.
            if (chapter.kind == ChapterKind.IMAGES) {
                val dir = paths.libraryFile(storagePath)
                return chapter.fileNames.map { name -> StoragePaths.resolveWithin(dir, name) }
            }
            return listOf(paths.libraryFile(storagePath))
        }
        val dir = paths.chapterBookDir(chapter.id)
        return chapter.fileNames.map { name -> StoragePaths.resolveWithin(dir, name) }
    }

    fun resolvePrimaryFile(chapter: ChapterModel): File? =
        resolveChapterFiles(chapter).firstOrNull()

    fun fileSizeBytes(chapter: ChapterModel): Long =
        resolveChapterFiles(chapter).sumOf { if (it.exists()) it.length() else 0L }

    fun deleteChapterFiles(chapter: ChapterModel) {
        if (!chapter.storagePath.isNullOrBlank()) {
            runCatching {
                val file = paths.libraryFile(chapter.storagePath)
                val root = paths.libraryRootOf(file)
                if (chapter.kind == ChapterKind.IMAGES && file.isDirectory) {
                    file.deleteRecursively()
                } else {
                    if (file.exists()) file.delete()
                    val part = File(file.parentFile, "${file.name}.part")
                    if (part.exists()) part.delete()
                }
                if (root != null) pruneEmptyParents(file.parentFile, root)
            }
        } else {
            runCatching {
                val dir = paths.chapterBookDir(chapter.id)
                if (dir.exists()) dir.deleteRecursively()
            }
        }
        // Always clean up unpacked EPUB cache and local cover cache for deleted chapter
        runCatching {
            val epubDir = paths.epubExtractDir(chapter.id)
            if (epubDir.exists()) epubDir.deleteRecursively()
        }
        runCatching {
            val coverKey = "c:${chapter.id}"
            paths.coverImageFile(coverKey).delete()
            paths.coverMetaFile(coverKey).delete()
        }
    }

    /** A picked file; [folder] is its path below the picked folder. */
    data class ImportSource(val uri: Uri, val name: String, val folder: List<String>, val mime: String?)

    data class ImportSelection(val rootName: String?, val sources: List<ImportSource>) {
        fun candidates(): List<ImportCandidate> =
            sources.mapIndexed { i, s -> ImportCandidate(i, s.name, s.folder, s.mime) }
    }

    fun describeUris(uris: List<Uri>): ImportSelection = ImportSelection(
        rootName = null,
        sources = uris.map { uri ->
            val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Untitled"
            ImportSource(uri, name, emptyList(), context.contentResolver.getType(uri))
        }
    )

    /** Every file under a folder picked with `OpenDocumentTree`, up to [maxDepth] folders deep. */
    suspend fun listTree(treeUri: Uri, maxDepth: Int = 4): ImportSelection = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = runCatching {
            resolver.query(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        val out = mutableListOf<ImportSource>()
        val queue = ArrayDeque(listOf(rootId to emptyList<String>()))
        while (queue.isNotEmpty() && out.size < MAX_FOLDER_FILES) {
            val (docId, folder) = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            runCatching {
                resolver.query(children, columns, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (folder.size < maxDepth && !name.startsWith('.')) queue.add(id to folder + name)
                        } else {
                            out.add(ImportSource(DocumentsContract.buildDocumentUriUsingTree(treeUri, id), name, folder, mime))
                        }
                    }
                }
            }
        }
        ImportSelection(rootName, out)
    }

    /**
     * Copies one planned chapter's files into the library, under `<series folder>/` when
     * [seriesTitle] is given: `Paper/<Series>/<file>`, or `Paper/<Series>/<Chapter>/<pages>` for
     * loose images. Throws when a file can't be read.
     */
    fun copyPlanned(
        planned: PlannedChapter,
        sources: List<ImportSource>,
        seriesLocalId: String?,
        sortOrder: Int,
        now: Long,
        seriesTitle: String? = null,
        onFileCopied: () -> Unit = {}
    ): ChapterModel {
        // A book on its own is named after the title stored inside it. Chapters of a series keep
        // their file names: those carry the volume/chapter numbers the series is sorted by.
        val useEmbeddedTitle = seriesLocalId == null
        val chapterId = UUID.randomUUID().toString()
        val folder = seriesTitle?.let { StoragePaths.safeName(it) }
        val isImages = planned.kind == ChapterKind.IMAGES
        val storagePath = if (isImages) {
            paths.freeLibraryPath(folder, StoragePaths.safeName(planned.title))
        } else {
            val source = sources[planned.files.first()]
            val ext = source.name.substringAfterLast('.', "").ifBlank { planned.kind.wireName }
            paths.freeLibraryPath(folder, StoragePaths.safeName(source.name, "${StoragePaths.safeName(planned.title)}.$ext"))
        }
        val target = StoragePaths.resolveWithin(paths.libraryDir, storagePath)
        try {
            val copiedNames = mutableListOf<String>()
            if (isImages) {
                target.mkdirs()
                planned.files.forEachIndexed { i, index ->
                    val source = sources[index]
                    val name = deduplicateName(sanitizeFilename(source.name, "page_${i + 1}.jpg"), copiedNames)
                    copyUriToFile(source.uri, StoragePaths.resolveWithin(target, name))
                    copiedNames.add(name)
                    onFileCopied()
                }
            } else {
                target.parentFile?.mkdirs()
                copyUriToFile(sources[planned.files.first()].uri, target)
                copiedNames.add(target.name)
                onFileCopied()
            }
            var title = planned.title
            var finalPath = storagePath
            var finalFile = target
            if (!isImages && useEmbeddedTitle) {
                EmbeddedTitle.read(context, planned.kind, target)?.let { embedded ->
                    title = embedded
                    val ext = target.name.substringAfterLast('.', planned.kind.wireName)
                    val renamedPath = paths.freeLibraryPath(folder, "${StoragePaths.safeName(embedded)}.$ext")
                    val renamed = StoragePaths.resolveWithin(paths.libraryDir, renamedPath)
                    if (target.renameTo(renamed)) {
                        finalPath = renamedPath
                        finalFile = renamed
                        copiedNames[0] = renamed.name
                    }
                }
            }
            val pageCount = if (isImages) copiedNames.size else probePageCount(planned.kind, finalFile)
            return ChapterModel(
                id = chapterId,
                title = title,
                sortOrder = sortOrder,
                kind = planned.kind,
                storagePath = finalPath,
                fileNames = copiedNames,
                lastPosition = 0,
                pageCount = pageCount,
                lastOpenedEpochMillis = null,
                addedAtEpochMillis = now,
                mediaType = if (planned.isComic) MediaType.COMIC else MediaType.BOOK,
                seriesLocalId = seriesLocalId
            )
        } catch (e: Exception) {
            target.deleteRecursively()
            target.parentFile?.let { parent -> paths.libraryRootOf(parent)?.let { pruneEmptyParents(parent, it) } }
            throw e
        }
    }

    /** Imports picked files into one series (or as standalone books), without grouping. */
    suspend fun importUris(
        uris: List<Uri>,
        targetSeriesLocalId: String? = null,
        startingSortOrder: Int = 0,
        seriesTitle: String? = null
    ): ImportResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportResult.Failure("No files selected.")
        val selection = describeUris(uris)
        val plan = LocalImportPlanner.plan(selection.candidates(), groupIntoSeries = false)
        val errors = plan.skipped.toMutableList()
        val now = System.currentTimeMillis()
        var nextSortOrder = startingSortOrder
        val created = plan.standalone.mapNotNull { planned ->
            runCatching { copyPlanned(planned, selection.sources, targetSeriesLocalId, nextSortOrder, now, seriesTitle) }
                .onSuccess { nextSortOrder++ }
                .onFailure { errors.add("${planned.title}: ${it.message ?: "import failed"}") }
                .getOrNull()
        }
        if (created.isEmpty()) {
            ImportResult.Failure(errors.joinToString("\n").ifBlank { "No supported files could be imported." })
        } else {
            ImportResult.Success(created)
        }
    }

    fun probePageCount(kind: ChapterKind, file: File): Int = when (kind) {
        ChapterKind.PDF -> runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            }
        }.getOrDefault(0)
        ChapterKind.CBZ -> runCatching {
            SafeZipArchive(file).use { it.imageEntryNames.size }
        }.getOrDefault(0)
        ChapterKind.EPUB -> runCatching {
            LocalEpubPackage.inspect(file).spine.size
        }.getOrDefault(0)
        ChapterKind.TEXT -> 0 // Depends on viewport/font scale; recorded when opened
        ChapterKind.IMAGES -> 1
    }

    /** The bytes behind [uri] (a picked image), up to [maxBytes]. */
    fun readBytes(uri: Uri, maxBytes: Int = 16 * 1024 * 1024): ByteArray {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Unable to open selected file")
        return input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > maxBytes) throw IOException("Image is too large")
            }
            out.toByteArray()
        }
    }

    private fun copyUriToFile(uri: Uri, destination: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open selected file")
        input.use { stream ->
            FileOutputStream(destination).use { out ->
                stream.copyTo(out, bufferSize = 32 * 1024)
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun sanitizeFilename(raw: String, fallback: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim('.')
        return cleaned.ifBlank { fallback }
    }

    private fun deduplicateName(name: String, existing: List<String>): String {
        if (name !in existing) return name
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var n = 2
        while (true) {
            val candidate = if (ext.isEmpty()) "${stem}_$n" else "${stem}_$n.$ext"
            if (candidate !in existing) return candidate
            n++
        }
    }

    /** Removes [dir] and its parents while they are empty, stopping at [stopAt]. */
    fun pruneEmptyParents(dir: File?, stopAt: File) {
        var current = dir
        val stopCanonical = stopAt.canonicalFile
        while (current != null && current.canonicalFile != stopCanonical) {
            val children = current.listFiles()
            if (children == null || children.isEmpty()) {
                current.delete()
                current = current.parentFile
            } else {
                break
            }
        }
    }
}
