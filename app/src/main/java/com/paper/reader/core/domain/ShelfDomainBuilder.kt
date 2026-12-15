package com.paper.reader.core.domain

import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.MetadataKeys
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.model.SpineStyle
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.core.model.TitleMetadataModel
import com.paper.reader.core.model.formatNumber
import com.paper.reader.core.model.resolveServerItemOpenTarget
import kotlinx.serialization.Serializable

/** How books and manga/comics are ordered on a bookshelf. */
@Serializable
enum class ShelfSortMode(val displayName: String, val shortLabel: String) {
    /** Books & light novels first (A–Z), followed by Manga, Manhwa, Manhua, and Comics sections. */
    BY_TYPE("By Type", "By Type"),
    /** Everything mixed together in one A–Z alphabetical run (books, light novels, manga, comics). */
    ALPHABETICAL_MIXED("A–Z (Mixed)", "A–Z"),
    /** Most recently opened titles first. */
    RECENTLY_READ("Recently Read", "Recent"),
    /** Most recently added / synced titles first. */
    RECENTLY_ADDED("Newest Added", "Newest"),
    /** Grouped & sorted by author name A–Z (unattributed last). */
    AUTHOR("Author A–Z", "Author"),
    /** Highest reading progress first. */
    PROGRESS("Progress", "Progress"),
    /** Longest series / thickest volumes first. */
    LENGTH("Size / Length", "Length")
}

/**
 * Immutable UI representation of a single book or manga spine on the shelf.
 */
data class ShelfBook(
    val id: String,
    val title: String,
    val spineTitle: String,
    val author: String? = null,
    val isManga: Boolean,
    val progress: Float? = null,
    val style: SpineStyle,
    val pageCount: Int = 0,
    val chapterCount: Int = 0,
    val rangeLabel: String? = null,
    val subtitleMeta: String? = null,
    val coverSource: CoverSource? = null,
    val openTarget: OpenTarget,
    val isServerOnly: Boolean = false,
    val localChapterId: String? = null,
    val serverItemId: String? = null,
    val localSeriesId: String? = null,
    val remoteSeriesId: String? = null,
    val seriesName: String? = null,
    val seriesIndex: Int? = null,
    val seriesTotal: Int? = null,
    val isStreamable: Boolean = false,
    val isLocallySupported: Boolean = true,
    val isRemoteServerDownload: Boolean = false,
    val isFlagged: Boolean = false,
    val flagReason: String? = null,
    val flaggedChapterCount: Int = 0,
    /** Type, genres and reading direction; shared by every book of a series. */
    val metadata: ResolvedTitleMetadata? = null,
    /** Format of the file on this device, when there is one (e.g. PDF can be converted to EPUB). */
    val localKind: ChapterKind? = null,
    /** Title of the main series this book is a spin-off of (see [SpinOffs]); null for main books. */
    val spinOffOf: String? = null,
    /** Shelf id of that main series (its group id, or its manga spine id). */
    val spinOffParentKey: String? = null,
    /** This spin-off's own series key, used to separate it from (or put it back with) the main series. */
    val spinOffKey: String? = null,
    /** Set when the user separated this spin-off: the main series' title, to offer putting it back. */
    val separatedFrom: String? = null,
    /** The spin-off's own name ("Sword Oratoria", "7th Time Loop Short Stories"). */
    val spinOffName: String? = null,
    /** Latest open timestamp (ms) across this book or comic series, for Recently Read sorting. */
    val lastOpenedEpochMillis: Long? = null,
    /** Added / server-seq timestamp for Newest Added sorting. */
    val addedAtEpochMillis: Long = 0L
) {
    val isSpinOff: Boolean get() = spinOffOf != null
}

data class ShelfGroup(
    val id: String,
    val title: String,
    val plateLabel: String?,
    val isMangaSection: Boolean = false,
    val remoteSeriesId: String? = null,
    val localSeriesId: String? = null,
    val books: List<ShelfBook>,
    /** Spin-off series shelved with this one (their books come after the main books). */
    val spinOffCount: Int = 0
)

/** A run of one group's books on one shelf, with its name plate. */
data class ShelfRowSegment(
    val groupId: String,
    val plateLabel: String?,
    val books: List<ShelfBook>,
    val isContinuation: Boolean = false,
    /** Books inside this segment displayed cover-face-out instead of spine-out. */
    val faceOutIds: Set<String> = emptySet(),
    /** Density scale applied to spine/cover widths (0.82 compact, 1.0 standard, 1.18 showcase). */
    val densityScale: Float = 1f
) {
    /** Width of one book on this shelf, honoring density scaling and face-out display. */
    fun displayWidthDp(book: ShelfBook): Int =
        ShelfDomainBuilder.bookDisplayWidthDp(book, book.id in faceOutIds, densityScale)

    /** Width on the shelf: every spine/face-out cover plus the gaps between them. */
    val widthDp: Int
        get() = books.sumOf { displayWidthDp(it) } +
            (books.size - 1).coerceAtLeast(0) * ShelfDomainBuilder.SPINE_GAP_DP
}

/** A series' name plate under a shelf: [startDp] from the shelf's left end, [widthDp] wide. */
data class ShelfPlate(val groupId: String, val startDp: Int, val widthDp: Int, val label: String?)

/** What stands along a shelf, left to right, with every gap spelled out as [Space]. */
sealed interface ShelfItem {
    val widthDp: Int

    data class Books(val segment: ShelfRowSegment) : ShelfItem {
        override val widthDp: Int get() = segment.widthDp
    }

    /** Short horizontal stack of 2–3 flat books lying on top of one another as a display break. */
    data class Stack(
        val groupId: String,
        val books: List<ShelfBook>,
        override val widthDp: Int
    ) : ShelfItem

    data class Divider(
        val divider: ShelfDivider,
        val displayWidthDp: Int = divider.widthDp,
        /** How far it reaches past its room on each side: books come into its (empty) edges. */
        val trimDp: Int = 0
    ) : ShelfItem {
        override val widthDp: Int get() = (displayWidthDp - 2 * trimDp).coerceAtLeast(1)
    }

    data class Space(override val widthDp: Int) : ShelfItem
}

/** A picture or 3D object standing in front of a shelf's books, [startDp] from the shelf's left end. */
data class InFrontDivider(val divider: ShelfDivider, val startDp: Int, val displayWidthDp: Int)

data class ShelfRow(
    val rowIndex: Int,
    val items: List<ShelfItem>,
    val showAddSlot: Boolean = false,
    /** Objects standing in front of the books, taking no room on the shelf. */
    val inFront: List<InFrontDivider> = emptyList()
) {
    val segments: List<ShelfRowSegment> get() = items.mapNotNull { (it as? ShelfItem.Books)?.segment }

    /** All books appearing on this shelf row (both upright and horizontally stacked). */
    val allBooks: List<ShelfBook>
        get() = items.flatMap {
            when (it) {
                is ShelfItem.Books -> it.segment.books
                is ShelfItem.Stack -> it.books
                else -> emptyList()
            }
        }

    /** Short engraved index label for the shelf plank (e.g. "A – D", "MANGA", or "ROW 1"). */
    val rowIndexLabel: String?
        get() {
            val books = allBooks
            if (books.isEmpty()) return null
            val firstSeg = segments.firstOrNull()
            if (firstSeg != null && segments.all { it.groupId == firstSeg.groupId } && firstSeg.groupId.startsWith("section:")) {
                return firstSeg.plateLabel?.substringBefore(" (")?.uppercase()
            }
            fun initialOf(b: ShelfBook): Char? {
                val raw = (b.seriesName ?: b.title).trim()
                val ch = raw.firstOrNull { it.isLetterOrDigit() } ?: return null
                return if (ch.isDigit()) '#' else ch.uppercaseChar()
            }
            val firstChar = initialOf(books.first())
            val lastChar = initialOf(books.last())
            return when {
                firstChar == null -> "ROW ${rowIndex + 1}"
                lastChar == null || firstChar == lastChar -> "$firstChar"
                else -> "$firstChar – $lastChar"
            }
        }

    /** Width taken from the left end up to the last thing on the shelf. */
    val usedWidthDp: Int get() = items.sumOf { it.widthDp }

    /**
     * The book standing nearest [xDp] (from the shelf's left end), with its center; null on a
     * shelf without books. For reading names by sliding a finger along the shelf.
     */
    fun bookAt(xDp: Float): Pair<ShelfBook, Float>? {
        var x = 0
        var best: Pair<ShelfBook, Float>? = null
        var bestDistance = Float.MAX_VALUE
        for (item in items) {
            when (item) {
                is ShelfItem.Books -> {
                    var bx = x
                    for (book in item.segment.books) {
                        val bw = item.segment.displayWidthDp(book)
                        val center = bx + bw / 2f
                        val d = kotlin.math.abs(center - xDp)
                        if (d < bestDistance) {
                            bestDistance = d
                            best = book to center
                        }
                        bx += bw + ShelfDomainBuilder.SPINE_GAP_DP
                    }
                }
                is ShelfItem.Stack -> {
                    val top = item.books.lastOrNull()
                    if (top != null) {
                        val center = x + item.widthDp / 2f
                        val d = kotlin.math.abs(center - xDp)
                        if (d < bestDistance) {
                            bestDistance = d
                            best = top to center
                        }
                    }
                }
                else -> Unit
            }
            x += item.widthDp
        }
        return best
    }

    /**
     * The name plates under this shelf. A series stays one run under its name even when dividers
     * stand among its books: the plate spans from its first book here to its last, dividers and
     * all, so a divider never cuts the series' name short.
     */
    val plates: List<ShelfPlate>
        get() {
            val out = mutableListOf<ShelfPlate>()
            var x = 0
            var open: ShelfPlate? = null
            var openGroup: String? = null
            for (item in items) {
                if (item is ShelfItem.Books) {
                    val seg = item.segment
                    val o = open
                    open = if (o != null && openGroup == seg.groupId) {
                        o.copy(widthDp = x + item.widthDp - o.startDp, label = o.label ?: seg.plateLabel)
                    } else {
                        o?.let { out += it }
                        openGroup = seg.groupId
                        ShelfPlate(seg.groupId, x, item.widthDp, seg.plateLabel)
                    }
                }
                x += item.widthDp
            }
            open?.let { out += it }
            return out
        }

    /** Left edge of a book on this shelf, or null if it isn't here. */
    fun offsetOf(bookId: String): Int? {
        var x = 0
        for (item in items) {
            when (item) {
                is ShelfItem.Books -> {
                    var bx = x
                    for (book in item.segment.books) {
                        if (book.id == bookId) return bx
                        bx += item.segment.displayWidthDp(book) + ShelfDomainBuilder.SPINE_GAP_DP
                    }
                    x += item.widthDp
                }
                is ShelfItem.Stack -> {
                    if (item.books.any { it.id == bookId }) return x
                    x += item.widthDp
                }
                else -> x += item.widthDp
            }
        }
        return null
    }
}

/**
 * Pure domain transformation building shelf groups & physical bookcase rows.
 */
object ShelfDomainBuilder {

    const val MIN_SHELF_ROWS = 3
    const val ADD_SLOT_WIDTH_DP = 40
    const val GROUP_GAP_DP = 14
    const val SPINE_GAP_DP = 2
    const val FACE_OUT_WIDTH_DP = 76
    const val STACK_WIDTH_DP = 86

    fun bookDisplayWidthDp(book: ShelfBook, isFaceOut: Boolean, densityScale: Float = 1f): Int {
        val base = if (isFaceOut) FACE_OUT_WIDTH_DP else book.style.widthDp
        return (base * densityScale).toInt().coerceAtLeast(12)
    }

    /**
     * [buildGroups] for the shelf screen, remembering its last few results. The shelf is rebuilt
     * from scratch each time it is shown again (back from a book), with the very same library
     * lists as before: those are matched by identity (a changed library is a new list), the
     * small settings by value.
     */
    fun buildGroupsRemembered(
        localSeries: List<SeriesModel>,
        localChapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        filter: ShelfFilter,
        serverReachable: Boolean,
        titleMetadata: Map<String, TitleMetadataModel>,
        separatedSpinOffs: Set<String>,
        sortMode: ShelfSortMode,
        groupAcrossTypes: Boolean
    ): List<ShelfGroup> = synchronized(rememberedGroups) {
        val hit = rememberedGroups.firstOrNull { r ->
            r.localSeries === localSeries && r.localChapters === localChapters && r.serverItems === serverItems &&
                r.titleMetadata === titleMetadata && r.filter == filter && r.serverReachable == serverReachable &&
                r.separatedSpinOffs == separatedSpinOffs && r.sortMode == sortMode && r.groupAcrossTypes == groupAcrossTypes
        }
        if (hit != null) return hit.groups
        val groups = buildGroups(
            localSeries = localSeries,
            localChapters = localChapters,
            serverItems = serverItems,
            filter = filter,
            serverReachable = serverReachable,
            titleMetadata = titleMetadata,
            separatedSpinOffs = separatedSpinOffs,
            sortMode = sortMode,
            groupAcrossTypes = groupAcrossTypes
        )
        rememberedGroups.add(0, RememberedGroups(
            localSeries, localChapters, serverItems, titleMetadata, filter, serverReachable,
            separatedSpinOffs, sortMode, groupAcrossTypes, groups
        ))
        while (rememberedGroups.size > REMEMBERED_GROUP_SETS) rememberedGroups.removeAt(rememberedGroups.lastIndex)
        groups
    }

    private class RememberedGroups(
        val localSeries: List<SeriesModel>,
        val localChapters: List<ChapterModel>,
        val serverItems: List<ServerItemModel>,
        val titleMetadata: Map<String, TitleMetadataModel>,
        val filter: ShelfFilter,
        val serverReachable: Boolean,
        val separatedSpinOffs: Set<String>,
        val sortMode: ShelfSortMode,
        val groupAcrossTypes: Boolean,
        val groups: List<ShelfGroup>
    )

    /** One per sort and grouping a bookshelf uses, for the current library. */
    private const val REMEMBERED_GROUP_SETS = 4
    private val rememberedGroups = ArrayList<RememberedGroups>()

    fun buildGroups(
        localSeries: List<SeriesModel>,
        localChapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        filter: ShelfFilter,
        serverReachable: Boolean,
        titleMetadata: Map<String, TitleMetadataModel> = emptyMap(),
        categoryFilter: ContentCategory? = null,
        genreFilter: String? = null,
        /** Spin-off keys the user chose to keep apart from their main series. */
        separatedSpinOffs: Set<String> = emptySet(),
        /** Ordering mode: grouped by media type or all titles mixed together A–Z. */
        sortMode: ShelfSortMode = ShelfSortMode.BY_TYPE,
        /**
         * When true (default in All Types view), books, light novels, manga, and comics belonging
         * to the same series are grouped together into one shelf group so tapping any of them
         * pulls out the entire franchise. Automatically disabled when filtered to a single type.
         */
        groupAcrossTypes: Boolean = true
    ): List<ShelfGroup> {
        val activeServerItems = serverItems.filter { !it.deleted }
        fun meta(key: String, input: ClassificationInput) =
            MediaClassifier.resolve(key, input, titleMetadata[key])

        val downloadedByRemoteId = localChapters
            .filter { it.remoteId != null }
            .associateBy { it.remoteId!! }

        val chaptersByLocalSeriesId = localChapters
            .filter { it.seriesLocalId != null }
            .groupBy { it.seriesLocalId!! }
            .mapValues { (_, list) -> list.sortedBy { it.sortOrder } }

        val remoteSeriesIds = activeServerItems
            .mapNotNull { it.seriesId }
            .toSet()

        val proseGroups = mutableListOf<ShelfGroup>()
        val mangaBooks = mutableListOf<ShelfBook>()

        // Group catalog items by non-null series_id
        val serverBySeries = activeServerItems
            .filter { it.seriesId != null }
            .groupBy { it.seriesId!! }

        for ((seriesId, rawItems) in serverBySeries) {
            val sortedItems = rawItems.sortedWith(NaturalOrder.serverItemComparator)
            if (sortedItems.isEmpty()) continue
            val first = sortedItems.first()
            val seriesTitle = sortedItems.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) }
                ?: first.title
            val isComicSeries = sortedItems.any { it.kind == MediaType.COMIC }
            val matchingLocalSeries = localSeries.firstOrNull { it.remoteId == seriesId }
            val seriesMeta = meta(MetadataKeys.remoteSeries(seriesId), MediaClassifier.forRemoteSeries(seriesTitle, sortedItems))

            if (isComicSeries) {
                val downloadedItems = sortedItems.filter { downloadedByRemoteId.containsKey(it.id) }
                val anyDownloaded = downloadedItems.isNotEmpty()
                if (!serverReachable && !anyDownloaded) continue
                val visibleItems = if (serverReachable) sortedItems else downloadedItems
                val rangeLabel = computeNumberRangeLabel(visibleItems)
                val coverCandidates = buildSeriesCoverCandidates(sortedItems, downloadedByRemoteId)
                val avgProgress = computeAverageServerSeriesProgress(visibleItems, downloadedByRemoteId)
                val flaggedCount = visibleItems.count { it.flagged }
                val book = ShelfBook(
                    id = "ms:$seriesId",
                    title = seriesTitle,
                    spineTitle = seriesTitle,
                    author = sortedItems.firstNotNullOfOrNull { it.author?.takeIf(String::isNotBlank) },
                    isManga = true,
                    progress = avgProgress,
                    style = SpineStyleGenerator.forTitle(
                        title = seriesTitle,
                        chapterCount = sortedItems.size,
                        isManga = true
                    ),
                    chapterCount = visibleItems.size,
                    rangeLabel = rangeLabel,
                    subtitleMeta = buildString {
                        append("${visibleItems.size} ")
                        append(if (visibleItems.size == 1) "chapter" else "chapters")
                        if (!serverReachable && visibleItems.size < sortedItems.size) {
                            append(" downloaded")
                        }
                        if (!rangeLabel.isNullOrBlank()) append(" · $rangeLabel")
                    },
                    coverSource = coverCandidates.takeIf { it.isNotEmpty() }?.let {
                        CoverSource.SeriesFallback("ms:$seriesId", it)
                    },
                    openTarget = OpenTarget.MangaContents(seriesKey = seriesId, isRemote = true),
                    isServerOnly = !anyDownloaded,
                    localSeriesId = matchingLocalSeries?.localId,
                    remoteSeriesId = seriesId,
                    seriesName = seriesTitle,
                    isFlagged = flaggedCount > 0,
                    flaggedChapterCount = flaggedCount,
                    metadata = seriesMeta,
                    lastOpenedEpochMillis = visibleItems.mapNotNull { it ->
                        downloadedByRemoteId[it.id]?.lastOpenedEpochMillis ?: it.streamOpenedEpochMillis
                    }.maxOrNull(),
                    addedAtEpochMillis = visibleItems.maxOfOrNull { it ->
                        downloadedByRemoteId[it.id]?.addedAtEpochMillis ?: it.seq
                    } ?: 0L
                )
                mangaBooks.add(book)
            } else {
                val builtGroups = sideSeriesGroups(
                    groupId = "gs:$seriesId",
                    seriesTitle = seriesTitle,
                    names = sortedItems.map { it.relPath },
                    separated = separatedSpinOffs,
                    remoteSeriesId = seriesId,
                    localSeriesId = matchingLocalSeries?.localId
                ) { idx, name, index, total ->
                    val item = sortedItems[idx]
                    buildProseItemBook(
                        item = item,
                        downloaded = downloadedByRemoteId[item.id],
                        seriesName = name,
                        seriesIndex = index,
                        seriesTotal = total,
                        localSeriesId = matchingLocalSeries?.localId,
                        remoteSeriesId = seriesId,
                        serverReachable = serverReachable
                    ).copy(metadata = seriesMeta)
                }
                if (serverReachable) {
                    proseGroups += builtGroups
                } else {
                    proseGroups += builtGroups.mapNotNull { group ->
                        val localBooks = group.books.filterNot { it.isServerOnly }
                        if (localBooks.isEmpty()) null else group.copy(books = localBooks)
                    }
                }
            }
        }

        // Local series that do NOT mirror an active server series
        for (series in localSeries) {
            if (series.remoteId != null && series.remoteId in remoteSeriesIds) continue
            val chapters = chaptersByLocalSeriesId[series.localId].orEmpty()
            if (chapters.isEmpty() && series.remoteId != null) continue

            val isComicSeries = chapters.isNotEmpty() && chapters.all { it.isMangaLike }
            val seriesMeta = meta(MetadataKeys.localSeries(series.localId), MediaClassifier.forLocalSeries(series, chapters))
            if (isComicSeries) {
                val coverCandidates = chapters.map { CoverSource.LocalChapter(it.id) }
                val avgProgress = computeAverageLocalProgress(chapters)
                val rangeLabel = if (chapters.size > 1) "1–${chapters.size}" else null
                mangaBooks.add(
                    ShelfBook(
                        id = "ml:${series.localId}",
                        title = series.title,
                        spineTitle = series.title,
                        isManga = true,
                        progress = avgProgress,
                        style = SpineStyleGenerator.forTitle(
                            title = series.title,
                            chapterCount = chapters.size,
                            isManga = true
                        ),
                        chapterCount = chapters.size,
                        rangeLabel = rangeLabel,
                        subtitleMeta = "${chapters.size} ${if (chapters.size == 1) "chapter" else "chapters"}",
                        coverSource = coverCandidates.takeIf { it.isNotEmpty() }?.let {
                            CoverSource.SeriesFallback("ml:${series.localId}", it)
                        },
                        openTarget = OpenTarget.MangaContents(seriesKey = series.localId, isRemote = false),
                        isServerOnly = false,
                        localSeriesId = series.localId,
                        seriesName = series.title,
                        metadata = seriesMeta,
                        lastOpenedEpochMillis = chapters.mapNotNull { it.lastOpenedEpochMillis }.maxOrNull(),
                        addedAtEpochMillis = chapters.maxOfOrNull { it.addedAtEpochMillis } ?: 0L
                    )
                )
            } else if (chapters.isNotEmpty()) {
                proseGroups += sideSeriesGroups(
                    groupId = "gl:${series.localId}",
                    seriesTitle = series.title,
                    names = chapters.map { it.storagePath?.substringAfterLast('/') ?: it.title },
                    separated = separatedSpinOffs,
                    localSeriesId = series.localId
                ) { idx, name, index, total ->
                    buildLocalChapterBook(
                        chapter = chapters[idx],
                        seriesName = name,
                        seriesIndex = index,
                        seriesTotal = total
                    ).copy(metadata = seriesMeta)
                }
            }
        }

        // Standalone local chapters
        val serverItemsById = activeServerItems.associateBy { it.id }
        val chaptersAlreadyInServerSeries = localChapters
            .filter { ch ->
                val rid = ch.remoteId ?: return@filter false
                val item = serverItemsById[rid]
                item != null && item.seriesId != null
            }
            .map { it.id }
            .toSet()

        for (chapter in localChapters) {
            if (chapter.seriesLocalId != null) continue
            if (chapter.id in chaptersAlreadyInServerSeries) continue

            val matchingServerItem = chapter.remoteId?.let { serverItemsById[it] }
            val chapterMeta = meta(
                matchingServerItem?.let { MetadataKeys.serverItem(it.id) } ?: MetadataKeys.localChapter(chapter.id),
                MediaClassifier.forLocalChapter(chapter, matchingServerItem)
            )
            val chapterCover = if (matchingServerItem != null) {
                CoverSource.SeriesFallback(
                    cacheKey = "b:${matchingServerItem.id}",
                    candidates = listOf(
                        CoverSource.LocalChapter(chapter.id),
                        CoverSource.RemoteItem(matchingServerItem.id, matchingServerItem.library)
                    )
                )
            } else {
                CoverSource.LocalChapter(chapter.id)
            }
            if (chapter.isMangaLike) {
                mangaBooks.add(
                    ShelfBook(
                        id = "mc:${chapter.id}",
                        title = matchingServerItem?.title ?: chapter.title,
                        spineTitle = matchingServerItem?.title ?: chapter.title,
                        author = matchingServerItem?.author,
                        isManga = true,
                        progress = chapter.progress,
                        style = SpineStyleGenerator.forTitle(
                            title = matchingServerItem?.title ?: chapter.title,
                            pageCount = chapter.pageCount,
                            chapterCount = 1,
                            isManga = true
                        ),
                        pageCount = chapter.pageCount,
                        chapterCount = 1,
                        subtitleMeta = buildStandaloneMeta(chapter.kind.wireName.uppercase(), chapter.pageCount),
                        coverSource = chapterCover,
                        openTarget = OpenTarget.LocalChapter(chapter.id),
                        isServerOnly = false,
                        localChapterId = chapter.id,
                        serverItemId = chapter.remoteId,
                        isRemoteServerDownload = chapter.isServerDownload,
                        localKind = chapter.kind,
                        isFlagged = matchingServerItem?.flagged == true,
                        flagReason = matchingServerItem?.flagReason,
                        metadata = chapterMeta,
                        lastOpenedEpochMillis = chapter.lastOpenedEpochMillis ?: matchingServerItem?.streamOpenedEpochMillis,
                        addedAtEpochMillis = chapter.addedAtEpochMillis
                    )
                )
            } else {
                val book = buildLocalChapterBook(
                    chapter = chapter,
                    authorOverride = matchingServerItem?.author,
                    titleOverride = matchingServerItem?.title,
                    coverSourceOverride = chapterCover,
                    isFlagged = matchingServerItem?.flagged == true,
                    flagReason = matchingServerItem?.flagReason
                ).copy(metadata = chapterMeta)
                proseGroups.add(
                    ShelfGroup(
                        id = "gc:${chapter.id}",
                        title = book.title,
                        plateLabel = null,
                        isMangaSection = false,
                        books = listOf(book)
                    )
                )
            }
        }

        // Standalone server items NOT already downloaded (shown only when connected to a server)
        if (serverReachable) {
            for (item in activeServerItems) {
                if (item.seriesId != null) continue
                if (downloadedByRemoteId.containsKey(item.id)) continue
                val itemMeta = meta(MetadataKeys.serverItem(item.id), MediaClassifier.forServerItem(item))

                if (item.kind == MediaType.COMIC) {
                    val target = resolveServerItemOpenTarget(item, null, serverReachable)
                    mangaBooks.add(
                        ShelfBook(
                            id = "mi:${item.id}",
                            title = item.title,
                            spineTitle = item.title,
                            author = item.author,
                            isManga = true,
                            progress = item.streamProgress,
                            style = SpineStyleGenerator.forTitle(
                                title = item.title,
                                pageCount = item.effectivePageCount,
                                chapterCount = 1,
                                isManga = true
                            ),
                            pageCount = item.effectivePageCount,
                            chapterCount = 1,
                            subtitleMeta = buildStandaloneMeta(item.format.uppercase(), item.effectivePageCount),
                            coverSource = CoverSource.RemoteItem(item.id, item.library),
                            openTarget = target,
                            isServerOnly = true,
                            serverItemId = item.id,
                            isStreamable = item.isStreamable,
                            isLocallySupported = item.isLocallySupported,
                            isFlagged = item.flagged,
                            flagReason = item.flagReason,
                            metadata = itemMeta,
                            lastOpenedEpochMillis = item.streamOpenedEpochMillis,
                            addedAtEpochMillis = item.seq
                        )
                    )
                } else {
                    val book = buildProseItemBook(
                        item = item,
                        downloaded = null,
                        seriesName = null,
                        seriesIndex = null,
                        seriesTotal = null,
                        localSeriesId = null,
                        remoteSeriesId = null,
                        serverReachable = serverReachable
                    ).copy(metadata = itemMeta)
                    proseGroups.add(
                        ShelfGroup(
                            id = "gi:${item.id}",
                            title = book.title,
                            plateLabel = null,
                            isMangaSection = false,
                            books = listOf(book)
                        )
                    )
                }
            }
        }

        val filteredProse = shelveProseSpinOffs(proseGroups, separatedSpinOffs)
            .filter { matchesFilter(isManga = false, filter = filter) }
            .sortedWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) }

        val filteredManga = shelveMangaSpinOffs(
            mangaBooks
                .filter { matchesFilter(isManga = true, filter = filter) }
                .sortedWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) },
            separatedSpinOffs
        )

        val shouldMergeCrossMedia = groupAcrossTypes && filter == ShelfFilter.ALL && categoryFilter == null
        val (mergedProse, remainingManga) = if (shouldMergeCrossMedia) {
            mergeCrossMediaSeries(filteredProse, filteredManga, separatedSpinOffs)
        } else {
            filteredProse to filteredManga
        }

        val result = when (sortMode) {
            ShelfSortMode.BY_TYPE -> buildList {
                addAll(mergedProse)
                addAll(comicSections(remainingManga))
            }
            ShelfSortMode.ALPHABETICAL_MIXED -> (mergedProse + mixedMangaGroups(remainingManga))
                .sortedWith { a, b -> compareGroupsByTitle(a, b) }
            ShelfSortMode.RECENTLY_READ -> (mergedProse + mixedMangaGroups(remainingManga))
                .sortedWith { a, b ->
                    val aTime = a.books.mapNotNull { it.lastOpenedEpochMillis }.maxOrNull() ?: Long.MIN_VALUE
                    val bTime = b.books.mapNotNull { it.lastOpenedEpochMillis }.maxOrNull() ?: Long.MIN_VALUE
                    if (aTime != bTime) return@sortedWith bTime.compareTo(aTime)
                    compareGroupsByTitle(a, b)
                }
            ShelfSortMode.RECENTLY_ADDED -> (mergedProse + mixedMangaGroups(remainingManga))
                .sortedWith { a, b ->
                    val aAdd = a.books.maxOfOrNull { it.addedAtEpochMillis } ?: 0L
                    val bAdd = b.books.maxOfOrNull { it.addedAtEpochMillis } ?: 0L
                    if (aAdd != bAdd) return@sortedWith bAdd.compareTo(aAdd)
                    compareGroupsByTitle(a, b)
                }
            ShelfSortMode.AUTHOR -> (mergedProse + mixedMangaGroups(remainingManga))
                .sortedWith { a, b ->
                    val aAuth = a.books.firstNotNullOfOrNull { it.author?.trim()?.takeIf(String::isNotBlank) }
                    val bAuth = b.books.firstNotNullOfOrNull { it.author?.trim()?.takeIf(String::isNotBlank) }
                    when {
                        aAuth == null && bAuth == null -> compareGroupsByTitle(a, b)
                        aAuth == null -> 1
                        bAuth == null -> -1
                        else -> {
                            val c = NaturalOrder.compareStrings(aAuth, bAuth)
                            if (c != 0) c else compareGroupsByTitle(a, b)
                        }
                    }
                }
            ShelfSortMode.PROGRESS -> (mergedProse + mixedMangaGroups(remainingManga))
                .sortedWith { a, b ->
                    val aProg = a.books.mapNotNull { it.progress }.average().takeIf { !it.isNaN() } ?: -1.0
                    val bProg = b.books.mapNotNull { it.progress }.average().takeIf { !it.isNaN() } ?: -1.0
                    if (aProg != bProg) return@sortedWith bProg.compareTo(aProg)
                    compareGroupsByTitle(a, b)
                }
            ShelfSortMode.LENGTH -> (mergedProse + mixedMangaGroups(remainingManga))
                .sortedWith { a, b ->
                    val aSize = a.books.sumOf { maxOf(1, if (it.isManga) it.chapterCount else it.pageCount.coerceAtLeast(1)) }
                    val bSize = b.books.sumOf { maxOf(1, if (it.isManga) it.chapterCount else it.pageCount.coerceAtLeast(1)) }
                    if (aSize != bSize) return@sortedWith bSize.compareTo(aSize)
                    compareGroupsByTitle(a, b)
                }
        }
        return filterByMetadata(result, categoryFilter, genreFilter)
    }

    private fun compareGroupsByTitle(a: ShelfGroup, b: ShelfGroup): Int {
        val byTitle = NaturalOrder.compareStrings(a.title, b.title)
        if (byTitle != 0) return byTitle
        val aIsManga = a.books.firstOrNull()?.isManga == true
        val bIsManga = b.books.firstOrNull()?.isManga == true
        if (aIsManga != bIsManga) return if (aIsManga) 1 else -1
        return a.id.compareTo(b.id)
    }

    /**
     * Applies a bookshelf's smart collection rule ([smartFilter]), optional per-shelf [genreFilter],
     * [favoriteBookIds], and [pinnedGroupIds] (for [BookshelfSmartFilter.CUSTOM_PICKED]).
     */
    fun applySmartFilter(
        groups: List<ShelfGroup>,
        smartFilter: BookshelfSmartFilter,
        genreFilter: String? = null,
        favoriteBookIds: Set<String> = emptySet(),
        pinnedGroupIds: Set<String> = emptySet()
    ): List<ShelfGroup> {
        val byGenre = if (genreFilter.isNullOrBlank()) groups else filterByMetadata(groups, null, genreFilter)
        if (smartFilter == BookshelfSmartFilter.ALL) return byGenre
        return byGenre.mapNotNull { group ->
            if (smartFilter == BookshelfSmartFilter.CUSTOM_PICKED) {
                val kept = if (group.id in pinnedGroupIds) group.books
                else group.books.filter { it.id in pinnedGroupIds || it.remoteSeriesId in pinnedGroupIds || it.localSeriesId in pinnedGroupIds }
                return@mapNotNull if (kept.isEmpty()) null else group.copy(books = kept)
            }
            val kept = group.books.filter { book ->
                val p = book.progress
                when (smartFilter) {
                    BookshelfSmartFilter.ALL -> true
                    BookshelfSmartFilter.CURRENTLY_READING -> p != null && p > 0f && p < 0.99f
                    BookshelfSmartFilter.UNREAD -> p == null || p <= 0f
                    BookshelfSmartFilter.FINISHED -> p != null && p >= 0.99f
                    BookshelfSmartFilter.DOWNLOADED -> !book.isServerOnly
                    BookshelfSmartFilter.FAVORITES ->
                        book.id in favoriteBookIds ||
                            (book.remoteSeriesId != null && "ms:${book.remoteSeriesId}" in favoriteBookIds) ||
                            (book.localSeriesId != null && "ml:${book.localSeriesId}" in favoriteBookIds)
                    BookshelfSmartFilter.CUSTOM_PICKED -> true
                }
            }
            if (kept.isEmpty()) null else group.copy(books = kept)
        }
    }

    /**
     * Groups books/light novels and manga/comics belonging to the same series (same normalized
     * title or cross-media spin-off) into one shared [ShelfGroup] so they stand together on the
     * shelf and pull out together when tapped in All Types view.
     */
    private fun mergeCrossMediaSeries(
        proseGroups: List<ShelfGroup>,
        mangaBooks: List<ShelfBook>,
        separated: Set<String>
    ): Pair<List<ShelfGroup>, List<ShelfBook>> {
        if (proseGroups.isEmpty() || mangaBooks.isEmpty()) return proseGroups to mangaBooks
        val mangaFamilies = mixedMangaGroups(mangaBooks)

        fun proseCandidate(g: ShelfGroup) = SpinOffs.Candidate(
            key = g.id,
            title = g.title,
            author = g.books.firstNotNullOfOrNull { it.author },
            isSeries = true
        )
        fun mangaCandidate(m: ShelfGroup) = SpinOffs.Candidate(
            key = m.id,
            title = m.title,
            author = m.books.firstNotNullOfOrNull { it.author },
            isSeries = m.books.firstOrNull()?.let { it.id.startsWith("ms:") || it.id.startsWith("ml:") } == true
        )
        fun mediaLabelOf(book: ShelfBook): String =
            book.metadata?.category?.displayName ?: if (book.isManga) "Manga" else "Book"

        val proseCandidates = proseGroups.associate { it.id to proseCandidate(it) }
        val mangaCandidates = mangaFamilies.associate { it.id to mangaCandidate(it) }

        val attachedMangaToProse = HashMap<String, MutableList<Pair<ShelfGroup, Boolean>>>()
        val consumedMangaIds = HashSet<String>()

        // Pass 1: Match each manga/comic family to a prose group (same title or spin-off of prose).
        for (mf in mangaFamilies) {
            val sepKey = "xm:${mf.id}"
            if (sepKey in separated) continue
            val mc = mangaCandidates.getValue(mf.id)
            val exactMatch = proseGroups.firstOrNull { pg ->
                SpinOffs.isSameSeries(proseCandidates.getValue(pg.id), mc)
            }
            if (exactMatch != null) {
                attachedMangaToProse.getOrPut(exactMatch.id) { mutableListOf() }.add(mf to true)
                consumedMangaIds.add(mf.id)
                continue
            }
            val spinOffMatch = proseGroups
                .filter { pg -> SpinOffs.isSpinOff(proseCandidates.getValue(pg.id), mc) }
                .maxByOrNull { SpinOffs.titleWords(it.title).size }
            if (spinOffMatch != null) {
                attachedMangaToProse.getOrPut(spinOffMatch.id) { mutableListOf() }.add(mf to false)
                consumedMangaIds.add(mf.id)
            }
        }

        // Pass 2: Match any remaining prose spin-off to an unmatched manga/comic family
        // (e.g. "Tokyo Ghoul: Days" Light Novel joining "Tokyo Ghoul" Manga).
        val attachedProseToManga = HashMap<String, MutableList<ShelfGroup>>()
        val consumedProseIds = HashSet<String>()
        val unmatchedManga = mangaFamilies.filter { it.id !in consumedMangaIds }
        for (pg in proseGroups) {
            if (pg.id in attachedMangaToProse) continue
            val sepKey = "xm:${pg.id}"
            if (sepKey in separated) continue
            val pc = proseCandidates.getValue(pg.id)
            val parentManga = unmatchedManga
                .filter { mf -> SpinOffs.isSpinOff(mangaCandidates.getValue(mf.id), pc) }
                .maxByOrNull { SpinOffs.titleWords(it.title).size }
                ?: continue
            attachedProseToManga.getOrPut(parentManga.id) { mutableListOf() }.add(pg)
            consumedProseIds.add(pg.id)
            consumedMangaIds.add(parentManga.id)
        }

        if (attachedMangaToProse.isEmpty() && attachedProseToManga.isEmpty()) {
            return proseGroups to mangaBooks
        }

        val combined = ArrayList<ShelfGroup>(proseGroups.size + attachedProseToManga.size)

        // Emit prose groups (with any attached manga/comic families appended).
        for (pg in proseGroups) {
            if (pg.id in consumedProseIds) continue
            val extras = attachedMangaToProse[pg.id]
            if (extras.isNullOrEmpty()) {
                combined.add(pg)
            } else {
                val attachedBooks = ArrayList<ShelfBook>()
                val extraKeys = HashSet<String>()
                for ((mf, isSameTitle) in extras) {
                    mf.books.forEach { b ->
                        val media = mediaLabelOf(b)
                        val key = b.spinOffKey ?: "xm:${mf.id}:${b.id}"
                        extraKeys.add(key)
                        val label = if (isSameTitle && !b.isSpinOff) {
                            media
                        } else {
                            val raw = b.spinOffName?.takeIf { it.isNotBlank() } ?: b.title
                            if (raw.contains(media, ignoreCase = true)) raw else "$raw ($media)"
                        }
                        attachedBooks.add(
                            b.copy(
                                spinOffOf = pg.title,
                                spinOffParentKey = pg.id,
                                spinOffKey = key,
                                spinOffName = label
                            )
                        )
                    }
                }
                combined.add(
                    pg.copy(
                        plateLabel = pg.plateLabel ?: pg.title,
                        books = pg.books + attachedBooks,
                        spinOffCount = pg.spinOffCount + extraKeys.size
                    )
                )
            }
        }

        // Emit manga families that absorbed prose spin-offs as combined series groups.
        for (mf in mangaFamilies) {
            val proseExtras = attachedProseToManga[mf.id] ?: continue
            val attachedBooks = ArrayList<ShelfBook>()
            for (pg in proseExtras) {
                pg.books.forEach { b ->
                    val media = mediaLabelOf(b)
                    val key = b.spinOffKey ?: "xm:${pg.id}"
                    val raw = b.spinOffName?.takeIf { it.isNotBlank() } ?: pg.title
                    val label = if (raw.contains(media, ignoreCase = true)) raw else "$raw ($media)"
                    attachedBooks.add(
                        b.copy(
                            spinOffOf = mf.title,
                            spinOffParentKey = mf.id,
                            spinOffKey = key,
                            spinOffName = label
                        )
                    )
                }
            }
            combined.add(
                mf.copy(
                    plateLabel = mf.title,
                    isMangaSection = false,
                    books = mf.books + attachedBooks,
                    spinOffCount = mf.spinOffCount + proseExtras.size
                )
            )
        }

        combined.sortWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) }
        val remainingMangaBooks = mangaFamilies
            .filter { it.id !in consumedMangaIds }
            .flatMap { it.books }
        return combined to remainingMangaBooks
    }

    /**
     * Converts manga/comic titles (with any attached spin-offs right after their parent) into
     * individual [ShelfGroup]s so they can be interleaved alphabetically with prose books & series.
     */
    internal fun mixedMangaGroups(books: List<ShelfBook>): List<ShelfGroup> {
        if (books.isEmpty()) return emptyList()
        val out = ArrayList<ShelfGroup>()
        var i = 0
        while (i < books.size) {
            val root = books[i]
            val family = ArrayList<ShelfBook>()
            family.add(root)
            var j = i + 1
            while (j < books.size && books[j].spinOffParentKey == root.id) {
                family.add(books[j])
                j++
            }
            val spinOffCount = family.count { it.isSpinOff }
            out.add(
                ShelfGroup(
                    id = "mg:${root.id}",
                    title = root.title,
                    plateLabel = if (family.size > 1) root.title else null,
                    isMangaSection = false,
                    remoteSeriesId = root.remoteSeriesId,
                    localSeriesId = root.localSeriesId,
                    books = family,
                    spinOffCount = spinOffCount
                )
            )
            i = j
        }
        return out
    }

    /**
     * One prose series folder on the shelf: its main books first, then each side series kept in the
     * same folder ([SpinOffs.sideSeriesLabels]) as a spin-off of it. A side series the user
     * separated gets its own group. [build] makes the book for item `idx`, numbered within its own
     * (side) series.
     */
    private fun sideSeriesGroups(
        groupId: String,
        seriesTitle: String,
        names: List<String>,
        separated: Set<String>,
        remoteSeriesId: String? = null,
        localSeriesId: String? = null,
        build: (idx: Int, seriesName: String, index: Int, total: Int) -> ShelfBook
    ): List<ShelfGroup> {
        val labels = SpinOffs.sideSeriesLabels(seriesTitle, names)
        val mainIdx = names.indices.filter { labels[it] == null }
        val sides = names.indices.filter { labels[it] != null }
            .groupBy { labels[it]!! }
            .toList()
            .sortedWith { a, b -> NaturalOrder.compareStrings(a.first, b.first) }
        val mainBooks = mainIdx.mapIndexed { n, idx -> build(idx, seriesTitle, n + 1, mainIdx.size) }
        val attached = ArrayList<ShelfBook>()
        val apart = ArrayList<ShelfGroup>()
        var attachedCount = 0
        for ((label, idxs) in sides) {
            val key = "$groupId#$label"
            val name = "$seriesTitle: $label"
            val books = idxs.mapIndexed { n, idx -> build(idx, name, n + 1, idxs.size) }
            if (key in separated && mainBooks.isNotEmpty()) {
                apart += ShelfGroup(
                    id = key, title = name, plateLabel = name, isMangaSection = false,
                    remoteSeriesId = remoteSeriesId, localSeriesId = localSeriesId,
                    books = books.map { it.copy(spinOffKey = key, separatedFrom = seriesTitle, spinOffName = label) }
                )
            } else {
                attachedCount++
                attached += books.map {
                    it.copy(spinOffOf = seriesTitle, spinOffParentKey = groupId, spinOffKey = key, spinOffName = label)
                }
            }
        }
        val main = ShelfGroup(
            id = groupId, title = seriesTitle, plateLabel = seriesTitle, isMangaSection = false,
            remoteSeriesId = remoteSeriesId, localSeriesId = localSeriesId,
            books = if (mainBooks.isEmpty()) attached.map { it.copy(spinOffOf = null, spinOffParentKey = null, spinOffKey = null) } else mainBooks + attached,
            spinOffCount = if (mainBooks.isEmpty()) 0 else attachedCount
        )
        return listOf(main) + apart
    }

    /**
     * Book spin-offs join their main series' group, after its own books, so the shelf shows them
     * under one label.
     */
    private fun shelveProseSpinOffs(groups: List<ShelfGroup>, separated: Set<String>): List<ShelfGroup> {
        val candidates = groups.map { g ->
            SpinOffs.Candidate(g.id, g.title, g.books.firstNotNullOfOrNull { it.author }, isSeries = g.plateLabel != null)
        }
        val parents = SpinOffs.parents(candidates, separated)
        val apart = SpinOffs.separatedParents(candidates, separated)
        if (parents.isEmpty() && apart.isEmpty()) return groups
        val byId = groups.associateBy { it.id }
        return groups.filter { it.id !in parents }.map { main ->
            val spinOffs = groups.filter { parents[it.id] == main.id }
                .sortedWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) }
            val ownBooks = apart[main.id]?.let { parentId ->
                main.books.map { if (it.isSpinOff) it else it.copy(spinOffKey = main.id, separatedFrom = byId[parentId]?.title, spinOffName = main.title) }
            } ?: main.books
            main.copy(
                books = ownBooks + spinOffs.flatMap { so ->
                    so.books.map {
                        it.copy(spinOffOf = main.title, spinOffParentKey = main.id, spinOffKey = it.spinOffKey ?: so.id, spinOffName = it.spinOffName ?: so.title)
                    }
                },
                spinOffCount = main.spinOffCount + spinOffs.sumOf { maxOf(1, it.spinOffCount + 1) }
            )
        }
    }

    /** Manga spin-offs keep their own spine, placed right after their main series. */
    private fun shelveMangaSpinOffs(books: List<ShelfBook>, separated: Set<String>): List<ShelfBook> {
        val candidates = books.map { b ->
            SpinOffs.Candidate(b.id, b.title, b.author, isSeries = b.id.startsWith("ms:") || b.id.startsWith("ml:"))
        }
        val parents = SpinOffs.parents(candidates, separated)
        val apart = SpinOffs.separatedParents(candidates, separated)
        if (parents.isEmpty() && apart.isEmpty()) return books
        val byId = books.associateBy { it.id }
        val out = ArrayList<ShelfBook>(books.size)
        for (book in books) {
            if (book.id in parents) continue
            out.add(apart[book.id]?.let { book.copy(spinOffKey = book.id, separatedFrom = byId[it]?.title, spinOffName = book.title) } ?: book)
            books.filter { parents[it.id] == book.id }.forEach { so ->
                out.add(so.copy(spinOffOf = book.title, spinOffParentKey = book.id, spinOffKey = so.id, spinOffName = so.title))
            }
        }
        return out
    }

    /** Keeps only books tagged [categoryFilter] and/or [genreFilter]; drops groups left empty. */
    fun filterByMetadata(
        groups: List<ShelfGroup>,
        categoryFilter: ContentCategory?,
        genreFilter: String?
    ): List<ShelfGroup> {
        if (categoryFilter == null && genreFilter == null) return groups
        val sectionLabel = categoryFilter?.takeIf { !it.isBookFamily }?.displayName
        return groups.mapNotNull { group ->
            val kept = group.books.filter { matchesMetadata(it.metadata, categoryFilter, genreFilter) }
            when {
                kept.isEmpty() -> null
                group.isMangaSection && sectionLabel != null ->
                    group.copy(title = sectionLabel, plateLabel = sectionLabel.uppercase(), books = kept)
                // If filtering dropped the original main books (leaving only attached spin-offs/adaptations),
                // promote the first remaining key to main so pull-out & headers stay clean without duplicates.
                kept.all { it.isSpinOff } -> {
                    val primaryKey = kept.first().spinOffKey
                    val normalized = kept.map { b ->
                        if (b.spinOffKey == primaryKey) b.copy(spinOffOf = null, spinOffParentKey = null)
                        else b
                    }
                    group.copy(
                        books = normalized,
                        spinOffCount = normalized.filter { it.isSpinOff }.mapNotNull { it.spinOffKey }.distinct().size
                    )
                }
                else -> group.copy(
                    books = kept,
                    spinOffCount = kept.filter { it.isSpinOff }.mapNotNull { it.spinOffKey }.distinct().size
                )
            }
        }
    }

    /**
     * Manga, manhwa, manhua and comics each get their own section on the shelf, in that order,
     * each with its own name plate. A spin-off stays in its main series' section; titles with no
     * type (or a prose type) go with manga.
     */
    fun comicSections(books: List<ShelfBook>): List<ShelfGroup> {
        if (books.isEmpty()) return emptyList()
        val byId = books.associateBy { it.id }
        fun typeOf(book: ShelfBook): ContentCategory {
            val owner = book.spinOffParentKey?.let { byId[it] } ?: book
            return owner.metadata?.category?.takeIf { !it.isBookFamily } ?: ContentCategory.MANGA
        }
        val byType = books.groupBy(::typeOf)
        return ContentCategory.entries.filter { !it.isBookFamily && it in byType }.map { type ->
            val name = when (type) {
                ContentCategory.COMIC -> "Comics"
                else -> type.displayName
            }
            ShelfGroup(
                id = "section:${type.wireName}",
                title = name,
                plateLabel = name.uppercase(),
                isMangaSection = true,
                books = byType.getValue(type)
            )
        }
    }

    /** Room left between a divider and the books next to it, unless the reader sets their own. */
    const val DIVIDER_GAP_DP = DEFAULT_DIVIDER_SPACING_DP

    /** Tallest object a shelf of [bayHeightDp] holds: the bay, plus what it hangs over the shelf. */
    fun maxObjectHeightDp(bayHeightDp: Int, divider: ShelfDivider): Int =
        (bayHeightDp - 4).coerceAtLeast(MIN_DIVIDER_HEIGHT_DP) + divider.effectiveOverhangDp

    /**
     * Fills the shelves like a real bookcase: books follow one another from shelf to shelf, the
     * next series starting right where the last one ends (a small gap between them), a series
     * running on to the next shelf when it doesn't fit. [dividers] stand where the reader put
     * them (shelf and distance from its left end); books fill up to a divider and go on after it.
     */
    fun packIntoShelfRows(
        groups: List<ShelfGroup>,
        availableRowWidthDp: Int,
        includeAddSlot: Boolean = true,
        dividers: List<ShelfDivider> = emptyList(),
        density: BookshelfDensity = BookshelfDensity.STANDARD,
        faceOutIds: Set<String> = emptySet(),
        faceOutMode: ShelfFaceOutMode = ShelfFaceOutMode.SELECTED_ONLY,
        horizontalStacks: Boolean = false,
        bookScale: Float = 1f,
        objectScale: Float = 1f
    ): List<ShelfRow> {
        val usableWidth = availableRowWidthDp.coerceAtLeast(160)
        val scale = (density.scale * bookScale.coerceIn(MIN_BOOK_SCALE, MAX_BOOK_SCALE)).coerceIn(0.55f, 1.65f)
        val bayHeight = (146f * scale).toInt().coerceIn(84, 240)
        fun dividerDisplayWidth(d: ShelfDivider): Int =
            d.scaledSizeDp(objectScale, maxObjectHeightDp(bayHeight, d)).first.coerceAtMost(usableWidth)
        // The room a divider keeps beside the books (≥ 0), and how far books reach into its edges.
        fun gapBeside(d: ShelfDivider): Int = d.effectiveSpacingDp(dividerDisplayWidth(d)).coerceAtLeast(0)
        fun trimOf(d: ShelfDivider): Int = (-d.effectiveSpacingDp(dividerDisplayWidth(d))).coerceAtLeast(0)
        fun gapAfter(item: ShelfItem): Int = if (item is ShelfItem.Divider) gapBeside(item.divider) else GROUP_GAP_DP
        // Objects in front of the books take no room: they only need a place.
        val inFrontByShelf = dividers
            .filter { it.shelf >= 0 && it.standsInFront }
            .groupBy { it.shelf }
            .mapValues { (_, list) ->
                list.map {
                    val dw = dividerDisplayWidth(it)
                    InFrontDivider(it, it.offsetDp.coerceIn(0, (usableWidth - dw).coerceAtLeast(0)), dw)
                }
            }
        // Each shelf's dividers left to right, kept on the shelf (a narrower screen pulls them in).
        val dividersByShelf = dividers
            .filter { it.shelf >= 0 && !it.standsInFront }
            .groupBy { it.shelf }
            .mapValues { (_, list) ->
                list.map {
                    val dw = dividerDisplayWidth(it)
                    it to it.offsetDp.coerceIn(0, (usableWidth - dw).coerceAtLeast(0))
                }
                    .sortedBy { it.second }
            }

        val rows = mutableListOf<List<ShelfItem>>()
        var items = mutableListOf<ShelfItem>()
        var cursor = 0
        var pending = ArrayDeque(dividersByShelf[0].orEmpty())

        // The run of books being laid down, and the group it belongs to.
        var runBooks = mutableListOf<ShelfBook>()
        var runFaceOutIds = mutableSetOf<String>()
        var runGroup: ShelfGroup? = null
        var runPlate: String? = null
        var runContinuation = false
        // Whether the group's plate has already been shown (on this or an earlier shelf).
        var groupPlated = false
        var groupOnThisShelf = false

        fun closeRun() {
            val g = runGroup ?: return
            if (runBooks.isEmpty()) return
            items.add(
                ShelfItem.Books(
                    ShelfRowSegment(
                        groupId = g.id,
                        plateLabel = runPlate,
                        books = runBooks,
                        isContinuation = runContinuation,
                        faceOutIds = runFaceOutIds.toSet(),
                        densityScale = scale
                    )
                )
            )
            runBooks = mutableListOf()
            runFaceOutIds = mutableSetOf()
        }

        /**
         * Stands the next divider at its place (or just right of what's already there). One with
         * its own spacing set, between books ([besideBooks]: the books before it stopped for it,
         * more follow), stands right after them that far away, rather than wherever the last book
         * that fit ended. One with the standard spacing stays exactly where it was put.
         */
        fun placeDivider(besideBooks: Boolean = false) {
            val (divider, x) = pending.removeFirst()
            closeRun()
            val dw = dividerDisplayWidth(divider)
            val trim = trimOf(divider)
            val last = items.lastOrNull()
            val earliest = when (last) {
                null -> 0
                is ShelfItem.Divider -> cursor + maxOf(gapBeside(last.divider), gapBeside(divider))
                else -> cursor + gapBeside(divider)
            }
            val snug = besideBooks && divider.spacingDp != null && (last is ShelfItem.Books || last is ShelfItem.Stack)
            // Its room starts [trim] inside the object's own left edge (x).
            val at = if (snug) earliest else maxOf(x + trim, earliest)
            if (at > cursor) items.add(ShelfItem.Space(at - cursor))
            val item = ShelfItem.Divider(divider, dw, trim)
            items.add(item)
            cursor = at + item.widthDp
        }

        /**
         * Whether the next divider stands where something [w] wide starting at [start] would go
         * (counting the space it keeps from the books, when the reader set one).
         */
        fun dividerInTheWay(start: Int, w: Int): Boolean {
            val (d, x) = pending.firstOrNull() ?: return false
            val keep = if (d.spacingDp == null) 0 else gapBeside(d)
            return x + trimOf(d) < start + w + keep
        }

        fun nextShelf() {
            closeRun()
            // Dividers further along this shelf than the books reached still stand there.
            while (pending.isNotEmpty()) placeDivider()
            rows.add(items)
            items = mutableListOf()
            cursor = 0
            pending = ArrayDeque(dividersByShelf[rows.size].orEmpty())
            groupOnThisShelf = false
        }

        fun placeHorizontalStack(stackGroupId: String, stackBooks: List<ShelfBook>) {
            closeRun()
            val stackW = (STACK_WIDTH_DP * scale).toInt().coerceAtLeast(52)
            while (true) {
                val gap = if (items.isEmpty()) 0 else gapAfter(items.last())
                val start = cursor + gap
                when {
                    dividerInTheWay(start, stackW) -> placeDivider(besideBooks = true)
                    start + stackW > usableWidth && items.isNotEmpty() -> nextShelf()
                    else -> {
                        if (gap > 0) items.add(ShelfItem.Space(gap))
                        items.add(ShelfItem.Stack(stackGroupId, stackBooks, stackW))
                        cursor = start + stackW
                        break
                    }
                }
            }
        }

        fun isFaceOut(book: ShelfBook, isFirstMainBook: Boolean): Boolean = when (faceOutMode) {
            ShelfFaceOutMode.ALL_COVERS -> true
            ShelfFaceOutMode.FIRST_OF_SERIES -> isFirstMainBook || book.id in faceOutIds
            ShelfFaceOutMode.SELECTED_ONLY -> book.id in faceOutIds
        }

        // Optionally fold runs of 2–3 consecutive standalone books into flat horizontal stacks.
        var gIdx = 0
        while (gIdx < groups.size) {
            val group = groups[gIdx]
            if (group.books.isEmpty()) {
                gIdx++
                continue
            }
            if (horizontalStacks && !group.isMangaSection && group.books.size == 1 &&
                !isFaceOut(group.books.first(), isFirstMainBook = true)
            ) {
                val stackable = mutableListOf<ShelfGroup>()
                var k = gIdx
                while (k < groups.size && stackable.size < 3) {
                    val cand = groups[k]
                    if (!cand.isMangaSection && cand.books.size == 1 &&
                        !isFaceOut(cand.books.first(), isFirstMainBook = true)
                    ) {
                        stackable.add(cand)
                        k++
                    } else break
                }
                if (stackable.size >= 2) {
                    placeHorizontalStack("stack:${stackable.first().id}", stackable.map { it.books.first() })
                    gIdx = k
                    continue
                }
            }

            closeRun()
            runGroup = group
            groupPlated = false
            groupOnThisShelf = false
            val firstMainId = group.books.firstOrNull { !it.isSpinOff }?.id ?: group.books.first().id
            for (book in group.books) {
                val faceOut = isFaceOut(book, isFirstMainBook = !group.isMangaSection && book.id == firstMainId)
                val w = bookDisplayWidthDp(book, faceOut, scale)
                while (true) {
                    val gap = when {
                        runBooks.isNotEmpty() -> SPINE_GAP_DP
                        items.isEmpty() -> 0
                        else -> gapAfter(items.last())
                    }
                    val start = cursor + gap
                    when {
                        // A divider stands where this book would go: books continue after it.
                        dividerInTheWay(start, w) -> placeDivider(besideBooks = true)
                        // No room left on this shelf.
                        start + w > usableWidth && (items.isNotEmpty() || runBooks.isNotEmpty()) -> nextShelf()
                        else -> {
                            if (runBooks.isEmpty()) {
                                if (gap > 0) items.add(ShelfItem.Space(gap))
                                // A new run: the group's plate the first time, "(cont.)" on a
                                // later shelf, nothing after a divider on the same shelf.
                                runContinuation = groupPlated
                                runPlate = when {
                                    !groupPlated -> group.plateLabel
                                    !groupOnThisShelf -> "${group.plateLabel ?: group.title} (cont.)"
                                    else -> null
                                }
                                groupPlated = true
                                groupOnThisShelf = true
                            }
                            runBooks.add(book)
                            if (faceOut) runFaceOutIds.add(book.id)
                            cursor = start + w
                            break
                        }
                    }
                }
            }
            gIdx++
        }
        closeRun()
        while (pending.isNotEmpty()) placeDivider()
        if (items.isNotEmpty()) {
            rows.add(items)
            items = mutableListOf()
        }
        // Shelves further down that hold only dividers.
        val lastDividerShelf = (dividersByShelf.keys + inFrontByShelf.keys).maxOrNull() ?: -1
        while (rows.size <= lastDividerShelf) {
            cursor = 0
            items = mutableListOf()
            pending = ArrayDeque(dividersByShelf[rows.size].orEmpty())
            while (pending.isNotEmpty()) placeDivider()
            rows.add(items)
        }

        val mutableRows = rows.toMutableList()
        val addSlotRowIndex = if (includeAddSlot) {
            // After the last book: on its shelf if there's room, else on the next.
            val lastBookRow = mutableRows.indexOfLast { r -> r.any { it is ShelfItem.Books || it is ShelfItem.Stack } }
            if (lastBookRow < 0) {
                if (mutableRows.isEmpty()) mutableRows.add(emptyList())
                0
            } else {
                // Room after the last book (dividers further along may stand in the way).
                val r = mutableRows[lastBookRow]
                val lastBookIdx = r.indexOfLast { it is ShelfItem.Books || it is ShelfItem.Stack }
                val afterBooks = r.subList(0, lastBookIdx + 1).sumOf { it.widthDp }
                val nextDivider = r.drop(lastBookIdx + 1)
                    .let { rest -> if (rest.any { it is ShelfItem.Divider }) afterBooks + rest.takeWhile { it !is ShelfItem.Divider }.sumOf { it.widthDp } else usableWidth }
                if (afterBooks + GROUP_GAP_DP + ADD_SLOT_WIDTH_DP <= nextDivider) lastBookRow
                else {
                    if (lastBookRow + 1 >= mutableRows.size) mutableRows.add(emptyList())
                    lastBookRow + 1
                }
            }
        } else {
            -1
        }

        while (mutableRows.size < MIN_SHELF_ROWS) {
            mutableRows.add(emptyList())
        }

        return mutableRows.mapIndexed { idx, rowItems ->
            ShelfRow(
                rowIndex = idx,
                items = rowItems,
                showAddSlot = includeAddSlot && idx == addSlotRowIndex,
                inFront = inFrontByShelf[idx].orEmpty()
            )
        }
    }

    internal fun matchesFilter(isManga: Boolean, filter: ShelfFilter): Boolean = when (filter) {
        ShelfFilter.ALL -> true
        ShelfFilter.BOOKS -> !isManga
        ShelfFilter.MANGA -> isManga
    }

    internal fun matchesMetadata(
        metadata: ResolvedTitleMetadata?,
        categoryFilter: ContentCategory?,
        genreFilter: String?
    ): Boolean {
        if (categoryFilter == null && genreFilter == null) return true
        if (metadata == null) return false
        if (categoryFilter != null && metadata.category != categoryFilter) return false
        if (genreFilter != null && metadata.genres.none { it.equals(genreFilter, ignoreCase = true) }) return false
        return true
    }

    private fun buildLocalChapterBook(
        chapter: ChapterModel,
        seriesName: String? = null,
        seriesIndex: Int? = null,
        seriesTotal: Int? = null,
        authorOverride: String? = null,
        titleOverride: String? = null,
        coverSourceOverride: CoverSource? = null,
        isFlagged: Boolean = false,
        flagReason: String? = null
    ): ShelfBook {
        val displayTitle = titleOverride?.takeIf(String::isNotBlank) ?: chapter.title
        return ShelfBook(
            id = "c:${chapter.id}",
            title = displayTitle,
            spineTitle = displayTitle,
            author = authorOverride,
            isManga = chapter.isMangaLike,
            progress = chapter.progress,
            style = SpineStyleGenerator.forTitle(
                title = displayTitle,
                pageCount = chapter.pageCount,
                isManga = chapter.isMangaLike
            ),
            pageCount = chapter.pageCount,
            subtitleMeta = buildStandaloneMeta(chapter.kind.wireName.uppercase(), chapter.pageCount),
            coverSource = coverSourceOverride ?: CoverSource.LocalChapter(chapter.id),
            openTarget = OpenTarget.LocalChapter(chapter.id),
            isServerOnly = false,
            localChapterId = chapter.id,
            serverItemId = chapter.remoteId,
            localSeriesId = chapter.seriesLocalId,
            localKind = chapter.kind,
            seriesName = seriesName,
            seriesIndex = seriesIndex,
            seriesTotal = seriesTotal,
            isRemoteServerDownload = chapter.isServerDownload,
            isFlagged = isFlagged,
            flagReason = flagReason,
            lastOpenedEpochMillis = chapter.lastOpenedEpochMillis,
            addedAtEpochMillis = chapter.addedAtEpochMillis
        )
    }

    private fun buildProseItemBook(
        item: ServerItemModel,
        downloaded: ChapterModel?,
        seriesName: String?,
        seriesIndex: Int?,
        seriesTotal: Int?,
        localSeriesId: String?,
        remoteSeriesId: String?,
        serverReachable: Boolean
    ): ShelfBook {
        val isDownloaded = downloaded != null
        val pageCount = if (isDownloaded && downloaded.pageCount > 0) downloaded.pageCount else item.effectivePageCount
        val progress = if (isDownloaded) downloaded.progress ?: item.streamProgress else item.streamProgress
        val openTarget = resolveServerItemOpenTarget(item, downloaded, serverReachable)
        val coverSource = if (isDownloaded) {
            CoverSource.SeriesFallback(
                cacheKey = "b:${item.id}",
                candidates = listOf(
                    CoverSource.LocalChapter(downloaded.id),
                    CoverSource.RemoteItem(item.id, item.library)
                )
            )
        } else {
            CoverSource.RemoteItem(item.id, item.library)
        }
        return ShelfBook(
            id = if (isDownloaded) "c:${downloaded.id}" else "s:${item.id}",
            title = item.title,
            spineTitle = item.title,
            author = item.author,
            isManga = false,
            progress = progress,
            style = SpineStyleGenerator.forTitle(
                title = item.title,
                pageCount = pageCount,
                isManga = false
            ),
            pageCount = pageCount,
            subtitleMeta = buildStandaloneMeta(item.format.uppercase(), pageCount),
            coverSource = coverSource,
            openTarget = openTarget,
            isServerOnly = !isDownloaded,
            localChapterId = downloaded?.id,
            serverItemId = item.id,
            localKind = downloaded?.kind,
            localSeriesId = localSeriesId ?: downloaded?.seriesLocalId,
            remoteSeriesId = remoteSeriesId,
            seriesName = seriesName,
            seriesIndex = seriesIndex,
            seriesTotal = seriesTotal,
            isStreamable = item.isStreamable,
            isLocallySupported = item.isLocallySupported,
            isRemoteServerDownload = isDownloaded,
            isFlagged = item.flagged,
            flagReason = item.flagReason,
            lastOpenedEpochMillis = downloaded?.lastOpenedEpochMillis ?: item.streamOpenedEpochMillis,
            addedAtEpochMillis = downloaded?.addedAtEpochMillis ?: item.seq
        )
    }

    private fun buildSeriesCoverCandidates(
        sortedItems: List<ServerItemModel>,
        downloadedByRemoteId: Map<String, ChapterModel>
    ): List<CoverSource> {
        val candidates = mutableListOf<CoverSource>()
        for (item in sortedItems) {
            val local = downloadedByRemoteId[item.id]
            if (local != null) {
                candidates.add(CoverSource.LocalChapter(local.id))
            }
            candidates.add(CoverSource.RemoteItem(item.id, item.library))
        }
        return candidates
    }

    private fun computeNumberRangeLabel(items: List<ServerItemModel>): String? {
        val numbers = items.mapNotNull { it.number }
        if (numbers.size < 2) return numbers.firstOrNull()?.let { formatNumber(it) }
        val minVal = numbers.minOrNull() ?: return null
        val maxVal = numbers.maxOrNull() ?: return null
        return if (minVal == maxVal) formatNumber(minVal) else "${formatNumber(minVal)}–${formatNumber(maxVal)}"
    }

    private fun computeAverageServerSeriesProgress(
        items: List<ServerItemModel>,
        downloadedByRemoteId: Map<String, ChapterModel>
    ): Float? {
        if (items.isEmpty()) return null
        var anyStarted = false
        var total = 0f
        for (item in items) {
            val p = downloadedByRemoteId[item.id]?.progress ?: item.streamProgress
            if (p != null) {
                anyStarted = true
                total += p
            }
        }
        return if (anyStarted) (total / items.size).coerceIn(0f, 1f) else null
    }

    private fun computeAverageLocalProgress(chapters: List<ChapterModel>): Float? {
        if (chapters.isEmpty()) return null
        var anyStarted = false
        var total = 0f
        for (ch in chapters) {
            val p = ch.progress
            if (p != null) {
                anyStarted = true
                total += p
            }
        }
        return if (anyStarted) (total / chapters.size).coerceIn(0f, 1f) else null
    }

    private fun buildStandaloneMeta(formatLabel: String, pageCount: Int): String =
        if (pageCount > 0) "$formatLabel · $pageCount pages" else formatLabel
}
