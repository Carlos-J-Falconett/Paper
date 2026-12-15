package com.paper.reader.core.model

enum class ChapterKind(val wireName: String) {
    PDF("pdf"),
    TEXT("text"),
    IMAGES("images"),
    CBZ("cbz"),
    EPUB("epub");

    companion object {
        fun fromWire(value: String?): ChapterKind =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: TEXT
    }
}

enum class MediaType(val wireName: String) {
    BOOK("book"),
    COMIC("comic");

    companion object {
        fun fromWire(value: String?): MediaType =
            if (value.equals("comic", ignoreCase = true)) COMIC else BOOK
    }
}

enum class ServerLibrary(val wireName: String, val displayName: String) {
    BOOKS("books", "Books"),
    MANGA("manga", "Manga");

    companion object {
        fun fromWire(value: String?): ServerLibrary =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: BOOKS
    }
}

enum class ReadMode(val wireName: String) {
    PAGES("pages"),
    EPUB("epub");

    companion object {
        fun fromWire(value: String?): ReadMode? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}

enum class ShelfFilter(val label: String) {
    ALL("All"),
    BOOKS("Books"),
    MANGA("Manga")
}

enum class PageLayoutMode(val wireName: String, val displayName: String) {
    PAGE_FLIP("pageFlip", "Sideways"),
    VERTICAL("vertical", "Top to Bottom");

    companion object {
        fun fromWire(value: String?): PageLayoutMode =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: PAGE_FLIP
    }
}

enum class MangaDirection(val wireName: String, val displayName: String) {
    RIGHT_TO_LEFT("rightToLeft", "Right to Left"),
    LEFT_TO_RIGHT("leftToRight", "Left to Right"),
    TOP_TO_BOTTOM("topToBottom", "Top to Bottom");

    companion object {
        fun fromWire(value: String?): MangaDirection =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: RIGHT_TO_LEFT
    }
}

/** How books (EPUB, PDF, and plain text) turn or scroll pages. */
enum class BookPaging(val wireName: String, val displayName: String) {
    SWIPE("swipe", "Swipe"),
    PAGE_FLIP("pageFlip", "Page Flip"),
    SCROLL("scroll", "Scroll");

    val isPaged: Boolean get() = this != SCROLL

    companion object {
        fun fromWire(value: String?): BookPaging = when (value?.trim()?.lowercase()) {
            "paged", "swipe" -> SWIPE
            "pageflip", "page_flip", "flip", "curl" -> PAGE_FLIP
            "scroll", "vertical" -> SCROLL
            else -> SWIPE
        }
    }
}

/** Visual transition animation played when swiping pages in paged mode. */
enum class PageFlipStyle(val wireName: String, val displayName: String, val description: String) {
    SLIDE("slide", "Slide", "Smooth horizontal slide across the page frame"),
    CURL("curl", "Curl", "Realistic corner-lift paper curl with mirrored page back & shadow"),
    BOOK_FLIP("bookFlip", "Flip", "3D hinged book page flip with depth lighting"),
    STACK("stack", "Cover", "Top sheet glides away to uncover the resting page");

    companion object {
        fun fromWire(value: String?): PageFlipStyle? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}

/** Primary gesture used to turn pages in paged mode: either Swipe or Tap. */
enum class PageTurnInput(val wireName: String, val displayName: String) {
    SWIPE("swipe", "Swipe"),
    TAP("tap", "Tap");

    companion object {
        fun fromWire(value: String?): PageTurnInput =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: SWIPE
    }
}

/** Font family for prose books (EPUB & plain text). */
enum class ReaderFontFamily(val wireName: String, val displayName: String) {
    SERIF("serif", "Serif"),
    SANS("sans", "Sans"),
    MONO("mono", "Mono"),
    PUBLISHER("publisher", "Book");

    companion object {
        fun fromWire(value: String?): ReaderFontFamily =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: SERIF
    }
}

/** Line height rhythm for prose books (EPUB & plain text). */
enum class LineSpacingPreset(val wireName: String, val displayName: String, val multiplier: Float) {
    COMPACT("compact", "Compact", 1.38f),
    BALANCED("balanced", "Balanced", 1.65f),
    RELAXED("relaxed", "Airy", 1.95f);

    companion object {
        fun fromWire(value: String?): LineSpacingPreset =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: BALANCED
    }
}

/** Margin scale multiplier applied on top of screen-adaptive defaults. */
enum class PageMarginPreset(val wireName: String, val displayName: String, val scale: Float) {
    NARROW("narrow", "Narrow", 0.65f),
    STANDARD("standard", "Standard", 1.0f),
    WIDE("wide", "Wide", 1.45f);

    companion object {
        fun fromWire(value: String?): PageMarginPreset =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: STANDARD
    }
}

/** Paragraph alignment for prose books (EPUB & plain text). */
enum class ReaderTextAlign(val wireName: String, val displayName: String) {
    JUSTIFY("justify", "Justified"),
    LEFT("left", "Left");

    companion object {
        fun fromWire(value: String?): ReaderTextAlign =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: JUSTIFY
    }
}

/** How PDF pages scale to the viewport in paged modes. */
enum class PdfFitMode(val wireName: String, val displayName: String) {
    FIT_PAGE("fitPage", "Fit Page"),
    STRETCH_80("stretch80", "80%"),
    FIT_WIDTH("fitWidth", "Fit Width");

    companion object {
        fun fromWire(value: String?): PdfFitMode =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: FIT_PAGE
    }
}

enum class NightLightMode(val displayName: String) {
    OFF("Off"),
    ON("On"),
    TIMER("Timer")
}

/**
 * Pure schedule math and formatting for the automatic Night Light timer.
 * Supports both overnight windows (e.g. 11:00 PM – 7:00 AM) and daytime windows (e.g. 8:00 AM – 6:00 PM).
 */
object NightLightSchedule {
    const val MINUTES_PER_DAY = 24 * 60

    fun normalizeMinutes(minutesOfDay: Int): Int =
        ((minutesOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY

    /**
     * Returns true when [nowMinutes] (0..1439) lies inside `[startMinutes, endMinutes)`.
     * When `startMinutes > endMinutes` (e.g. 23:00 to 07:00), the window wraps across midnight.
     */
    fun isWithinWindow(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        val now = normalizeMinutes(nowMinutes)
        val start = normalizeMinutes(startMinutes)
        val end = normalizeMinutes(endMinutes)
        return when {
            start == end -> true
            start < end -> now in start until end
            else -> now >= start || now < end
        }
    }

    /** Effective Night Light state at [nowMinutes] given the user's [settings]. */
    fun isActive(settings: ReaderSettings, nowMinutes: Int): Boolean =
        settings.nightLightEnabled ||
            (settings.nightLightScheduleEnabled && isWithinWindow(nowMinutes, settings.nightLightStartMinutes, settings.nightLightEndMinutes))

    /** Formats minutes since midnight (0..1439) for 12-hour (`11:00 PM`) or 24-hour (`23:00`) display. */
    fun formatTime(minutesOfDay: Int, is24Hour: Boolean = false): String {
        val normalized = normalizeMinutes(minutesOfDay)
        val hour24 = normalized / 60
        val minute = normalized % 60
        return if (is24Hour) {
            String.format(java.util.Locale.US, "%02d:%02d", hour24, minute)
        } else {
            val amPm = if (hour24 < 12) "AM" else "PM"
            val hour12 = when {
                hour24 == 0 -> 12
                hour24 > 12 -> hour24 - 12
                else -> hour24
            }
            String.format(java.util.Locale.US, "%d:%02d %s", hour12, minute, amPm)
        }
    }
}

data class ReaderSettings(
    val pageLayoutMode: PageLayoutMode = PageLayoutMode.PAGE_FLIP,
    val mangaDirection: MangaDirection = MangaDirection.RIGHT_TO_LEFT,
    val nightLightEnabled: Boolean = false,
    val nightLightStrength: Float = 0.35f,
    /** Automatically turn Night Light on and off on a daily schedule. */
    val nightLightScheduleEnabled: Boolean = false,
    /** Schedule start time in minutes from local midnight (0..1439); default 11:00 PM (1380). */
    val nightLightStartMinutes: Int = DEFAULT_NIGHT_LIGHT_START_MINUTES,
    /** Schedule end time in minutes from local midnight (0..1439); default 7:00 AM (420). */
    val nightLightEndMinutes: Int = DEFAULT_NIGHT_LIGHT_END_MINUTES,
    val textScale: Float = 1.0f,
    /** Automatically read tall webtoon/manhwa strips as a continuous vertical strip. */
    val longStripAutoDetect: Boolean = true,
    /** On a foldable's inner screen, show facing pages / two text columns like an open book. */
    val pageSpreads: Boolean = true,
    /** Tap the outer thirds of the page to turn (mutually exclusive with [swipeToTurn]). */
    val tapToTurn: Boolean = false,
    /** Swipe sideways to flip pages (mutually exclusive with [tapToTurn]). */
    val swipeToTurn: Boolean = true,
    /** Previous / next arrows in the reader's bottom bar. */
    val showTurnArrows: Boolean = true,
    val bookPaging: BookPaging = BookPaging.SWIPE,
    /** Page transition animation used in paged / swipe mode (strictly bounded to fitted images). */
    val pageFlipStyle: PageFlipStyle = PageFlipStyle.SLIDE,
    val fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val lineSpacing: LineSpacingPreset = LineSpacingPreset.BALANCED,
    val pageMargins: PageMarginPreset = PageMarginPreset.STANDARD,
    val textAlign: ReaderTextAlign = ReaderTextAlign.JUSTIFY,
    val pdfFitMode: PdfFitMode = PdfFitMode.FIT_PAGE,
    /** Softly invert bright white PDF pages when reading in Dark theme. */
    val pdfInvertInDark: Boolean = true,
    /** Prevent the screen from sleeping while reading. */
    val keepScreenAwake: Boolean = true,
    /** Manual reader-only screen brightness (0.01..1.0), or [BRIGHTNESS_SYSTEM] (-1f) to follow the device. */
    val readerBrightness: Float = BRIGHTNESS_SYSTEM,
    /** Automatically hide scanlation credit, Discord, recruitment, and promo pages at chapter boundaries. */
    val skipPromoPages: Boolean = true
) {
    val hasCustomBrightness: Boolean
        get() = readerBrightness in MIN_READER_BRIGHTNESS..MAX_READER_BRIGHTNESS

    val pageTurnInput: PageTurnInput
        get() = if (tapToTurn && !swipeToTurn) PageTurnInput.TAP else PageTurnInput.SWIPE

    val nightLightMode: NightLightMode
        get() = when {
            nightLightEnabled -> NightLightMode.ON
            nightLightScheduleEnabled -> NightLightMode.TIMER
            else -> NightLightMode.OFF
        }

    fun isNightLightActiveAt(nowMinutes: Int): Boolean =
        NightLightSchedule.isActive(this, nowMinutes)

    companion object {
        const val MIN_NIGHT_LIGHT = 0.1f
        const val MAX_NIGHT_LIGHT = 0.7f
        const val DEFAULT_NIGHT_LIGHT = 0.35f
        const val DEFAULT_NIGHT_LIGHT_START_MINUTES = 23 * 60 // 11:00 PM
        const val DEFAULT_NIGHT_LIGHT_END_MINUTES = 7 * 60    // 7:00 AM
        const val MIN_TEXT_SCALE = 0.7f
        const val MAX_TEXT_SCALE = 2.5f
        const val DEFAULT_TEXT_SCALE = 1.0f
        const val BRIGHTNESS_SYSTEM = -1f
        const val MIN_READER_BRIGHTNESS = 0.01f
        const val MAX_READER_BRIGHTNESS = 1.0f
    }
}

data class SeriesModel(
    val localId: String,
    val title: String,
    val createdAtEpochMillis: Long,
    val remoteId: String? = null
) {
    val isRemoteShell: Boolean get() = remoteId != null
}

data class ChapterModel(
    val id: String,
    val title: String,
    val sortOrder: Int,
    val kind: ChapterKind,
    val fileNames: List<String>,
    val lastPosition: Int,
    val pageCount: Int,
    val lastOpenedEpochMillis: Long?,
    val addedAtEpochMillis: Long,
    val mediaType: MediaType,
    val remoteId: String? = null,
    val storagePath: String? = null,
    val seriesLocalId: String? = null
) {
    val isServerDownload: Boolean get() = remoteId != null && !storagePath.isNullOrBlank()
    val isMangaLike: Boolean get() = mediaType == MediaType.COMIC || kind == ChapterKind.IMAGES || kind == ChapterKind.CBZ

    val progress: Float?
        get() = computeProgress(lastOpenedEpochMillis, lastPosition, pageCount)
}

data class ServerItemModel(
    val id: String,
    val library: ServerLibrary,
    val kind: MediaType,
    val relPath: String,
    val title: String,
    val author: String? = null,
    val format: String,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val number: Double? = null,
    val numberType: String? = null,
    val volume: Double? = null,
    val chapterTitle: String? = null,
    val pages: Int? = null,
    val size: Long = 0L,
    val deleted: Boolean = false,
    val renamedTo: String? = null,
    val seq: Long = 0L,
    val readMode: ReadMode? = null,
    val streamPosition: Int = 0,
    val streamPageCount: Int = 0,
    val streamOpenedEpochMillis: Long? = null,
    val flagged: Boolean = false,
    val flagReason: String? = null,
    val flaggedAtEpochMillis: Long? = null,
    val flagPendingSync: Boolean = false
) {
    val isMangaLike: Boolean get() = kind == MediaType.COMIC

    val effectivePageCount: Int
        get() = when {
            streamPageCount > 0 -> streamPageCount
            (pages ?: 0) > 0 -> pages ?: 0
            else -> 0
        }

    val streamProgress: Float?
        get() = computeProgress(streamOpenedEpochMillis, streamPosition, effectivePageCount)

    val normalizedFormat: String
        get() = format.trim().lowercase()

    val mappedChapterKind: ChapterKind?
        get() = when (normalizedFormat) {
            "images", "cbz" -> ChapterKind.CBZ
            "pdf" -> ChapterKind.PDF
            "txt", "text", "md", "markdown" -> ChapterKind.TEXT
            "epub" -> ChapterKind.EPUB
            else -> null
        }

    val isLocallySupported: Boolean
        get() = mappedChapterKind != null

    val isStreamable: Boolean
        get() = readMode == ReadMode.PAGES || readMode == ReadMode.EPUB

    /**
     * Where a download goes, relative to the library root: the server's own folders
     * (`Series/Chapter 12.cbz`), with no books/manga split; Paper tells those apart itself.
     */
    val localRelativeStoragePath: String
        get() {
            val cleanRel = relPath.trimStart('/')
            return if (normalizedFormat == "images") "$cleanRel.cbz" else cleanRel
        }

    val displayChapterLabel: String
        get() {
            val num = number
            if (num != null) {
                val formatted = formatNumber(num)
                val prefix = when (numberType?.lowercase()) {
                    "volume" -> "Vol."
                    "chapter" -> "Ch."
                    else -> if (kind == MediaType.COMIC) "Ch." else "Book"
                }
                return "$prefix $formatted"
            }
            val vol = volume
            if (vol != null) {
                return "Vol. ${formatNumber(vol)}"
            }
            return title
        }
}

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(val fraction: Float, val percent: Int) : DownloadState
    data class Failed(val message: String) : DownloadState
}

sealed interface CoverSource {
    data class LocalChapter(val chapterId: String) : CoverSource
    data class RemoteItem(val serverItemId: String, val library: ServerLibrary) : CoverSource
    data class SeriesFallback(val cacheKey: String, val candidates: List<CoverSource>) : CoverSource
}

const val NOT_CONNECTED_TO_SERVER_MESSAGE = "Not connected to server"

sealed interface OpenTarget {
    data class LocalChapter(
        val chapterId: String,
        val initialPage: Int? = null,
        val initialSubFraction: Float? = null
    ) : OpenTarget
    data class StreamPages(
        val serverItemId: String,
        val initialPage: Int? = null
    ) : OpenTarget
    data class StreamEpub(
        val serverItemId: String,
        val initialPage: Int? = null,
        val initialSubFraction: Float? = null
    ) : OpenTarget
    data class DownloadThenOpen(val serverItemId: String) : OpenTarget
    data class MangaContents(val seriesKey: String, val isRemote: Boolean) : OpenTarget
    data class Unavailable(
        val reason: String,
        val isNotConnected: Boolean = false
    ) : OpenTarget
}

fun computeProgress(lastOpenedEpochMillis: Long?, lastPosition: Int, pageCount: Int): Float? {
    if (lastOpenedEpochMillis == null || pageCount <= 0) return null
    val clampedPos = lastPosition.coerceAtLeast(0)
    return ((clampedPos + 1).toFloat() / pageCount.toFloat()).coerceIn(0f, 1f)
}

fun formatNumber(value: Double): String {
    val longVal = value.toLong()
    return if (value == longVal.toDouble()) longVal.toString() else value.toString()
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var idx = 0
    while (value >= 1024.0 && idx < units.lastIndex) {
        value /= 1024.0
        idx++
    }
    return if (idx == 0) "${bytes} B" else String.format(java.util.Locale.US, "%.1f %s", value, units[idx])
}

/**
 * Resolves the open action for a server item according to 03-server-integration.md §9.
 */
fun resolveServerItemOpenTarget(
    item: ServerItemModel,
    downloadedChapter: ChapterModel?,
    serverReachable: Boolean
): OpenTarget {
    if (downloadedChapter != null) {
        return OpenTarget.LocalChapter(downloadedChapter.id)
    }
    if (!serverReachable) {
        return OpenTarget.Unavailable(NOT_CONNECTED_TO_SERVER_MESSAGE, isNotConnected = true)
    }
    return when (item.readMode) {
        ReadMode.PAGES -> OpenTarget.StreamPages(item.id)
        ReadMode.EPUB -> OpenTarget.StreamEpub(item.id)
        null -> if (item.isLocallySupported) {
            OpenTarget.DownloadThenOpen(item.id)
        } else {
            OpenTarget.Unavailable("Unsupported format (${item.format.uppercase()})")
        }
    }
}
