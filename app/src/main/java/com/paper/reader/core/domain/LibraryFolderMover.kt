package com.paper.reader.core.domain

import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.StoragePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps every book in the shared Paper folder, laid out the way people browse it:
 * `Paper/<Series>/<file>` for a series, `Paper/<file>` for a standalone book, and a server
 * download at the server's own path (`Paper/<Series>/Chapter 12.cbz`). There is no books/manga
 * split on disk; Paper classifies titles itself.
 *
 * [organize] is idempotent. It moves:
 * - books still in app-private storage (from before the Paper folder, or saved while all-files
 *   access was off) into the Paper folder;
 * - local books whose series changed (added to a series, series renamed) into the right folder.
 *
 * A file is copied under a temporary name, renamed into place, the chapter row re-pointed, and
 * only then is the old copy deleted, so an interruption never loses a book.
 */
class LibraryFolderMover(
    private val database: PaperDatabase,
    private val bookStorage: BookStorage,
    private val scope: CoroutineScope
) {
    data class Progress(val moved: Int, val total: Int)

    private val paths get() = bookStorage.paths
    private val chapterDao = database.chapterDao()
    private val seriesDao = database.seriesDao()
    private val mutex = Mutex()

    private val _progress = MutableStateFlow<Progress?>(null)
    /** Books moved so far while a move into the Paper folder runs; null when idle. */
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    fun launchOrganize() {
        scope.launch(Dispatchers.IO) { runCatching { organize() } }
    }

    suspend fun organize(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            val shared = paths.refreshSharedRoot() ?: return@withLock 0
            val seriesTitles = seriesDao.getAllOnce().associate { it.localId to it.title }
            val moves = chapterDao.getAllOnce().map { it.toDomain() }
                .mapNotNull { ch -> plannedMove(ch, shared, seriesTitles)?.let { ch to it } }
            if (moves.isEmpty()) return@withLock 0
            var moved = 0
            val showProgress = moves.size > 3
            if (showProgress) _progress.value = Progress(0, moves.size)
            try {
                for ((chapter, folder) in moves) {
                    if (runCatching { move(chapter, folder, shared) }.getOrDefault(false)) moved++
                    if (showProgress) _progress.value = Progress(moved, moves.size)
                }
            } finally {
                _progress.value = null
                cleanPrivateLeftovers()
            }
            moved
        }
    }

    /** Where [chapter] should live: its folder below the Paper folder ("" for the top), or null to leave it. */
    private fun plannedMove(chapter: ChapterModel, shared: File, seriesTitles: Map<String, String>): String? {
        val current = bookStorage.resolveChapterFiles(chapter)
        if (current.isEmpty() || current.none { it.exists() }) return null
        val location = if (chapter.storagePath.isNullOrBlank()) {
            // Legacy import: files/books/<id>/; stored as one folder per chapter.
            paths.chapterBookDir(chapter.id)
        } else {
            paths.libraryFile(chapter.storagePath)
        }
        val inShared = paths.libraryRootOf(location)?.canonicalPath == shared.canonicalPath
        if (chapter.remoteId != null) {
            // Server download: the server's own folders, minus the books/manga prefix older
            // versions put in front. Ones already in the Paper folder stay where they are.
            if (inShared) return null
            return serverRelativePath(chapter.storagePath ?: return null).substringBeforeLast('/', "")
        }
        val folder = chapter.seriesLocalId?.let { seriesTitles[it] }?.let { StoragePaths.safeName(it) } ?: ""
        if (inShared && chapter.storagePath!!.substringBeforeLast('/', "") == folder) return null
        return folder
    }

    /** Moves [chapter]'s file(s) into [folder] of the Paper folder and re-points its row. */
    private suspend fun move(chapter: ChapterModel, folder: String, shared: File): Boolean {
        val legacy = chapter.storagePath.isNullOrBlank()
        val source: File
        val name: String
        if (legacy) {
            val dir = paths.chapterBookDir(chapter.id)
            if (chapter.kind == ChapterKind.IMAGES) {
                source = dir
                name = StoragePaths.safeName(chapter.title)
            } else {
                source = bookStorage.resolvePrimaryFile(chapter) ?: return false
                // Old imports were often saved as "book.epub": name them after the title instead.
                val ext = source.name.substringAfterLast('.', chapter.kind.wireName)
                name = if (source.nameWithoutExtension == "book") "${StoragePaths.safeName(chapter.title)}.$ext"
                else StoragePaths.safeName(source.name)
            }
        } else {
            source = paths.libraryFile(chapter.storagePath!!)
            name = if (chapter.remoteId != null) serverRelativePath(chapter.storagePath).substringAfterLast('/')
            else source.name
        }
        if (!source.exists()) return false
        val wanted = if (folder.isEmpty()) name else "$folder/$name"
        val target = StoragePaths.resolveWithin(shared, wanted)
        val newPath = if (target.canonicalPath == source.canonicalPath) wanted
        else if (chapter.remoteId != null && target.exists() && !source.isDirectory && target.length() == source.length() &&
            chapterDao.getByStoragePath(wanted).none { it.id != chapter.id }
        ) {
            // Same download already in place (an earlier interrupted move): keep that copy.
            wanted
        } else {
            val free = paths.freeLibraryPath(folder.ifEmpty { null }, name)
            moveInto(source, StoragePaths.resolveWithin(shared, free))
            free
        }
        chapterDao.updateStoragePath(chapter.id, newPath)
        if (source.exists() && source.canonicalPath != StoragePaths.resolveWithin(shared, newPath).canonicalPath) {
            source.deleteRecursively()
        }
        val oldRoot = if (legacy) paths.booksDir else paths.libraryRootOf(source)
        if (legacy) paths.chapterBookDir(chapter.id).deleteRecursively()
        if (oldRoot != null) bookStorage.pruneEmptyParents(source.parentFile, oldRoot)
        return true
    }

    private fun moveInto(source: File, target: File) {
        target.parentFile?.mkdirs()
        if (source.renameTo(target)) return
        // Across filesystems (app-private → shared storage): copy under a temporary name first.
        val temp = File(target.parentFile, ".${target.name}.moving")
        temp.deleteRecursively()
        if (source.isDirectory) source.copyRecursively(temp, overwrite = true)
        else source.copyTo(temp, overwrite = true)
        if (!temp.renameTo(target)) {
            temp.deleteRecursively()
            throw java.io.IOException("Could not move ${source.name}")
        }
    }

    /** Partial downloads and empty folders left in app-private storage after the move. */
    private fun cleanPrivateLeftovers() {
        if (paths.sharedLibraryDir == null) return
        listOf(paths.privateLibraryDir, paths.booksDir).forEach { root ->
            root.walkBottomUp().forEach { f ->
                if (f == root) return@forEach
                if (f.isDirectory && f.list().isNullOrEmpty()) f.delete()
            }
        }
    }

    companion object {
        private val LIBRARY_PREFIXES = ServerLibrary.entries.map { it.wireName + "/" }

        /** A download path from before the Paper folder (`manga/Series/x.cbz`) without its library prefix. */
        fun serverRelativePath(storagePath: String): String {
            val prefix = LIBRARY_PREFIXES.firstOrNull { storagePath.startsWith(it) } ?: return storagePath
            return storagePath.removePrefix(prefix)
        }
    }
}
