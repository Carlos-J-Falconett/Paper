package com.paper.reader.core.storage

import com.paper.reader.core.covers.CoverQueries
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.NaturalOrder

/** A file picked for import; [folder] is its path below the picked folder (empty for picked files). */
data class ImportCandidate(
    val index: Int,
    val name: String,
    val folder: List<String> = emptyList(),
    val mime: String? = null
) {
    val ext: String get() = name.substringAfterLast('.', "").lowercase()
}

data class PlannedChapter(
    val title: String,
    val kind: ChapterKind,
    /** Indexes into the candidates, in page order for image chapters. */
    val files: List<Int>
) {
    val isComic: Boolean get() = kind == ChapterKind.CBZ || kind == ChapterKind.IMAGES
}

data class PlannedSeries(val title: String, val chapters: List<PlannedChapter>)

data class ImportPlan(
    val series: List<PlannedSeries>,
    val standalone: List<PlannedChapter>,
    /** "name: reason" for files that can't be read. */
    val skipped: List<String>
) {
    val chapterCount: Int get() = standalone.size + series.sumOf { it.chapters.size }
    val fileCount: Int get() = (standalone + series.flatMap { it.chapters }).sumOf { it.files.size }
}

/**
 * Decides how picked files become books and series:
 * - a folder of images is one chapter (named after the folder);
 * - comics (CBZ/image folders) sharing a folder form a series named after that folder;
 * - other files sharing a series name (`Berserk v01`, `Berserk v02`; `Mistborn 1 - …`) form a
 *   series named after it;
 * - everything else is a standalone book.
 */
object LocalImportPlanner {
    private val UNSUPPORTED = setOf("mobi", "azw3", "azw", "cbr", "cb7", "rar", "djvu")
    private val TEXT = setOf("txt", "text", "md", "markdown")
    /** Sidecar files from comic tools and OSes: skipped silently. */
    private val IGNORED = setOf("xml", "json", "nfo", "db", "ini", "url", "opf", "nomedia", "sfv", "md5", "txt~")

    fun kindOf(ext: String, mime: String?): ChapterKind? = when {
        ext == "pdf" || mime == "application/pdf" -> ChapterKind.PDF
        ext == "epub" || mime == "application/epub+zip" -> ChapterKind.EPUB
        ext == "cbz" || ext == "zip" || mime == "application/vnd.comicbook+zip" || mime == "application/zip" -> ChapterKind.CBZ
        ext in TEXT || mime?.startsWith("text/") == true -> ChapterKind.TEXT
        else -> null
    }

    fun isImage(ext: String, mime: String?): Boolean =
        ext in SafeZipArchive.SUPPORTED_IMAGE_EXTENSIONS || mime?.startsWith("image/") == true

    /**
     * @param rootName name of the picked folder, which titles a series of comics found directly in it.
     * @param groupIntoSeries false when importing into an existing series: nothing is grouped.
     */
    fun plan(files: List<ImportCandidate>, rootName: String? = null, groupIntoSeries: Boolean = true): ImportPlan {
        val skipped = mutableListOf<String>()
        val chapters = mutableListOf<Pair<List<String>, PlannedChapter>>() // home folder → chapter

        val visible = files.filter { f -> !f.name.startsWith('.') && f.folder.none { it.startsWith('.') } }
        visible.filter { isImage(it.ext, it.mime) }
            .groupBy { it.folder }
            .forEach { (folder, images) ->
                val sorted = images.sortedWith { a, b -> NaturalOrder.compareStrings(a.name, b.name) }
                val title = folder.lastOrNull()
                    ?: rootName.takeIf { folder.isEmpty() && !it.isNullOrBlank() }
                    ?: sorted.first().name.substringBeforeLast('.').ifBlank { "Image Set" }
                chapters.add(folder.dropLast(1) to PlannedChapter(title, ChapterKind.IMAGES, sorted.map { it.index }))
            }
        visible.filterNot { isImage(it.ext, it.mime) }.forEach { file ->
            val kind = kindOf(file.ext, file.mime)
            when {
                kind != null -> chapters.add(
                    file.folder to PlannedChapter(file.name.substringBeforeLast('.').ifBlank { file.name }, kind, listOf(file.index))
                )
                file.ext in UNSUPPORTED -> skipped.add("${file.name}: ${file.ext.uppercase()} files can't be opened yet")
                file.ext in IGNORED || file.ext.isEmpty() -> Unit
                else -> skipped.add("${file.name}: not a book, comic or image")
            }
        }

        if (!groupIntoSeries) {
            return ImportPlan(emptyList(), chapters.map { it.second }.sortedByTitle(), skipped)
        }

        val series = mutableListOf<PlannedSeries>()
        val loose = mutableListOf<PlannedChapter>()
        // 1. Comics that share a folder are one series, named after the folder.
        chapters.groupBy({ it.first }, { it.second }).forEach { (folder, inFolder) ->
            val comics = inFolder.filter { it.isComic }
            val folderTitle = folder.lastOrNull() ?: rootName
            if (comics.size >= 2 && !folderTitle.isNullOrBlank()) {
                series.add(PlannedSeries(folderTitle, comics.sortedByTitle()))
                loose.addAll(inFolder - comics.toSet())
            } else {
                loose.addAll(inFolder)
            }
        }
        // 2. The rest: files sharing a series name are one series.
        val standalone = mutableListOf<PlannedChapter>()
        loose.groupBy { CoverQueries.seriesStem(it.title).lowercase() }.forEach { (stem, group) ->
            val sameFamily = group.all { it.isComic } || group.none { it.isComic }
            if (stem.isNotBlank() && group.size >= 2 && sameFamily) {
                series.add(PlannedSeries(CoverQueries.seriesStem(group.first().title), group.sortedByTitle()))
            } else {
                standalone.addAll(group)
            }
        }
        return ImportPlan(series.sortedBy { it.title.lowercase() }, standalone.sortedByTitle(), skipped)
    }

    private fun List<PlannedChapter>.sortedByTitle(): List<PlannedChapter> =
        sortedWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) }
}
