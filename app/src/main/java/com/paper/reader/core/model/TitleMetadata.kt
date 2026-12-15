package com.paper.reader.core.model

/**
 * What kind of work a title is. Detected automatically (see `MediaClassifier`) and correctable
 * by the user. Each kind has its own default reading direction.
 */
enum class ContentCategory(
    val wireName: String,
    val displayName: String,
    val isBookFamily: Boolean,
    val defaultDirection: MangaDirection
) {
    BOOK("book", "Book", true, MangaDirection.LEFT_TO_RIGHT),
    LIGHT_NOVEL("lightNovel", "Light Novel", true, MangaDirection.LEFT_TO_RIGHT),
    WEB_NOVEL("webNovel", "Web Novel", true, MangaDirection.LEFT_TO_RIGHT),
    MANGA("manga", "Manga", false, MangaDirection.RIGHT_TO_LEFT),
    MANHWA("manhwa", "Manhwa", false, MangaDirection.TOP_TO_BOTTOM),
    MANHUA("manhua", "Manhua", false, MangaDirection.TOP_TO_BOTTOM),
    COMIC("comic", "Comic", false, MangaDirection.LEFT_TO_RIGHT);

    /**
     * Direction once the page layout is known: long strips scroll top to bottom whatever the type,
     * and paged comics turn sideways (right to left, except Western comics) even when tagged manhwa.
     */
    fun defaultDirectionFor(layout: PageLayout?): MangaDirection = when {
        isBookFamily || layout == null -> defaultDirection
        layout == PageLayout.STRIP -> MangaDirection.TOP_TO_BOTTOM
        this == COMIC -> MangaDirection.LEFT_TO_RIGHT
        else -> MangaDirection.RIGHT_TO_LEFT
    }

    companion object {
        val bookFamily: List<ContentCategory> get() = entries.filter { it.isBookFamily }
        val comicFamily: List<ContentCategory> get() = entries.filter { !it.isBookFamily }

        fun fromWire(value: String?): ContentCategory? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}

/** How a comic's pages are drawn: one continuous strip (webtoon) or separate printed pages. */
enum class PageLayout(val wireName: String) {
    PAGED("paged"),
    STRIP("strip");

    companion object {
        /** Pages taller than ~1:2.2 are a long strip. */
        const val TALL_STRIP_RATIO = 0.45f
        /** Chapters this long with portrait pages are webtoons cut into screen-sized slices. */
        const val SLICED_STRIP_MIN_PAGES = 70

        fun fromWire(value: String?): PageLayout? = entries.firstOrNull { it.wireName == value }

        /**
         * Classifies a chapter from a sample of page aspect ratios (width / height) and its page
         * count. Returns null when there is nothing to judge.
         */
        fun classify(sampleRatios: List<Float>, pageCount: Int): PageLayout? {
            if (sampleRatios.isEmpty()) return null
            val sorted = sampleRatios.sorted()
            val median = sorted[sorted.size / 2]
            if (median < TALL_STRIP_RATIO) return STRIP
            if (pageCount < SLICED_STRIP_MIN_PAGES || median >= 0.8f) return PAGED
            // Long chapters of portrait pages: printed manga pages share one shape (≈0.66–0.70,
            // measured on the library), while webtoon slices are narrower or cut to uneven heights.
            val portrait = sorted.filter { it < 1f }
            val spread = if (portrait.size >= 4) {
                (portrait[portrait.size * 3 / 4] - portrait[portrait.size / 4]) / median
            } else 0f
            return if (median < 0.6f || spread > 0.08f) STRIP else PAGED
        }
    }
}

/** Genre names offered in the editor. Users may also add their own. */
object GenreCatalog {
    val PRESETS: List<String> = listOf(
        "Action", "Adventure", "Comedy", "Cultivation", "Dark Fantasy", "Drama", "Fantasy",
        "Historical", "Horror", "Isekai", "Martial Arts", "Mecha", "Murim", "Mystery",
        "Psychological", "Romance", "School Life", "Sci-Fi", "Seinen", "Shojo", "Shonen",
        "Slice of Life", "Sports", "Supernatural", "Thriller", "Tragedy", "Non-Fiction"
    )

    /** Trims, collapses spaces, and title-cases a user-typed genre; matches presets case-insensitively. */
    fun normalize(raw: String): String? {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return null
        PRESETS.firstOrNull { it.equals(cleaned, ignoreCase = true) }?.let { return it }
        return cleaned.split(' ').joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }.take(40)
    }

    fun normalizeAll(genres: List<String>): List<String> =
        genres.mapNotNull(::normalize).distinctBy { it.lowercase() }
}

/**
 * Keys for [TitleMetadataModel]. A series shares one key across all its chapters/volumes, so a
 * tag or direction change applies to the whole series.
 */
object MetadataKeys {
    fun remoteSeries(seriesId: String) = "rs:$seriesId"
    fun serverItem(itemId: String) = "si:$itemId"
    fun localSeries(localId: String) = "ls:$localId"
    fun localChapter(chapterId: String) = "lc:$chapterId"

    /** The key for whatever title the reader has open: series first, then the single item. */
    fun forReaderItem(chapter: ChapterModel?, serverItem: ServerItemModel?): String? = when {
        serverItem?.seriesId != null -> remoteSeries(serverItem.seriesId)
        chapter?.seriesLocalId != null -> localSeries(chapter.seriesLocalId)
        serverItem != null -> serverItem(serverItem.id)
        chapter != null -> localChapter(chapter.id)
        else -> null
    }
}

/**
 * What is stored for a title. `null` category / empty genres with the `*UserSet` flag off mean
 * "use the automatic value". [autoCategory] remembers refinements learned while reading (e.g. a
 * chapter turned out to be a long strip), which still yield to anything the user picked.
 */
data class TitleMetadataModel(
    val key: String,
    val category: ContentCategory? = null,
    val categoryUserSet: Boolean = false,
    val autoCategory: ContentCategory? = null,
    val genres: List<String> = emptyList(),
    val genresUserSet: Boolean = false,
    val directionOverride: MangaDirection? = null,
    /** Learned from page shapes; decides strip vs paged reading for comics. */
    val layout: PageLayout? = null,
    val updatedAtEpochMillis: Long = 0L
)

/** Stored metadata merged with automatic detection; what the UI and readers use. */
data class ResolvedTitleMetadata(
    val key: String,
    val category: ContentCategory,
    val autoCategory: ContentCategory,
    val categoryUserSet: Boolean,
    val genres: List<String>,
    val autoGenres: List<String>,
    val genresUserSet: Boolean,
    val directionOverride: MangaDirection?,
    val layout: PageLayout? = null
) {
    /** The type's direction for this title's page layout, before any user override. */
    val defaultDirection: MangaDirection get() = category.defaultDirectionFor(layout)
    val effectiveDirection: MangaDirection get() = directionOverride ?: defaultDirection

    companion object {
        fun resolve(
            key: String,
            autoCategory: ContentCategory,
            autoGenres: List<String>,
            stored: TitleMetadataModel?
        ): ResolvedTitleMetadata {
            val auto = stored?.autoCategory?.takeIf { it.isBookFamily == autoCategory.isBookFamily } ?: autoCategory
            val userCategory = stored?.category?.takeIf { stored.categoryUserSet }
            val userGenres = stored?.genres?.takeIf { stored.genresUserSet }
            return ResolvedTitleMetadata(
                key = key,
                category = userCategory ?: auto,
                autoCategory = auto,
                categoryUserSet = userCategory != null,
                genres = userGenres ?: autoGenres,
                autoGenres = autoGenres,
                genresUserSet = userGenres != null,
                directionOverride = stored?.directionOverride,
                layout = stored?.layout
            )
        }
    }
}
