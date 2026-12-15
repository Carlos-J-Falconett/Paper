package com.paper.reader.core.domain

import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.ShelfFilter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Which titles appear on a specific bookshelf. Allows side-by-side setups such as
 * "Books & Light Novels" on the left and "Manga & Comics" on the right, or two themed
 * shelves with different sorts/styles.
 */
@Serializable
enum class BookshelfContentFilter(val displayName: String, val shortLabel: String) {
    ALL("All Titles", "All"),
    BOOKS_AND_NOVELS("Books & Light Novels", "Books"),
    COMICS_AND_MANGA("Manga & Comics", "Manga"),
    BOOK("Books Only", "Books"),
    LIGHT_NOVEL("Light Novels", "Light Novels"),
    MANGA("Manga", "Manga"),
    MANHWA("Manhwa", "Manhwa"),
    MANHUA("Manhua", "Manhua"),
    COMIC("Comics", "Comics");

    fun toShelfFilter(): ShelfFilter = when (this) {
        ALL -> ShelfFilter.ALL
        BOOKS_AND_NOVELS, BOOK, LIGHT_NOVEL -> ShelfFilter.BOOKS
        COMICS_AND_MANGA, MANGA, MANHWA, MANHUA, COMIC -> ShelfFilter.MANGA
    }

    fun specificCategory(): ContentCategory? = when (this) {
        BOOK -> ContentCategory.BOOK
        LIGHT_NOVEL -> ContentCategory.LIGHT_NOVEL
        MANGA -> ContentCategory.MANGA
        MANHWA -> ContentCategory.MANHWA
        MANHUA -> ContentCategory.MANHUA
        COMIC -> ContentCategory.COMIC
        ALL, BOOKS_AND_NOVELS, COMICS_AND_MANGA -> null
    }

    /** Narrows already-built shelf groups to match this bookshelf's content filter. */
    fun applyTo(groups: List<ShelfGroup>): List<ShelfGroup> {
        if (this == ALL) return groups
        val cat = specificCategory()
        if (cat != null) {
            return ShelfDomainBuilder.filterByMetadata(groups, categoryFilter = cat, genreFilter = null)
        }
        val wantManga = this == COMICS_AND_MANGA
        return groups.mapNotNull { g ->
            val kept = g.books.filter { it.isManga == wantManga }
            if (kept.isEmpty()) null else g.copy(books = kept)
        }
    }
}

/** Curated architectural color finishes that can tint any bookshelf style. */
enum class BookshelfColorPreset(val displayName: String, val argb: Long?) {
    DEFAULT("Style Default", null),
    IVORY("Ivory", 0xFFEAE2D0),
    WARM_HONEY("Honey", 0xFFC89B62),
    CHERRY("Cherry", 0xFF8E3F2E),
    ESPRESSO("Espresso", 0xFF422C20),
    SAGE("Sage", 0xFF6B8572),
    FOREST("Forest", 0xFF2F5143),
    TEAL("Teal", 0xFF2B6A6C),
    SLATE_BLUE("Slate", 0xFF4C647D),
    NAVY("Navy", 0xFF263650),
    BURGUNDY("Burgundy", 0xFF6E2B38),
    CHARCOAL("Charcoal", 0xFF3A3E44);

    companion object {
        fun fromArgb(argb: Long?): BookshelfColorPreset =
            entries.firstOrNull { it.argb == argb } ?: DEFAULT
    }
}

// =============================================================================
// Customization 1: Lighting & Atmosphere
// =============================================================================

@Serializable
enum class BookshelfLighting(val displayName: String) {
    AUTO("Style Default"),
    OFF("Off"),
    WARM_LAMP("Warm Lamp"),
    GALLERY_COOL("Gallery LED"),
    CANDLELIGHT("Candlelight"),
    TEAL_ACCENT("Teal Strip")
}

@Serializable
enum class BookshelfShadowDepth(val displayName: String) {
    FLAT("Flat"),
    SOFT("Soft"),
    DEEP("Deep")
}

// =============================================================================
// Customization 2: Back Wall & Cabinet Frame
// =============================================================================

@Serializable
enum class BookshelfBackWall(val displayName: String) {
    STYLE_DEFAULT("Style Default"),
    PLAIN("Plain"),
    WAINSCOT("Wainscot"),
    SHOJI("Shoji Grid"),
    BRICK("Brick"),
    CONCRETE("Concrete"),
    LINEN("Linen"),
    CHALKBOARD("Chalkboard")
}

@Serializable
enum class BookshelfCabinetFrame(val displayName: String) {
    NONE("Standard"),
    CROWN_MOLDING("Crown Molding"),
    BRASS_PLAQUE("Brass Plaque"),
    ARCHED_ALCOVE("Arched Alcove")
}

// =============================================================================
// Customization 3: Arrangement & Display Tricks
// =============================================================================

@Serializable
enum class BookshelfDensity(
    val displayName: String,
    val scale: Float,
    val bayHeightDp: Int
) {
    COMPACT("Compact", 0.82f, 122),
    STANDARD("Standard", 1.0f, 146),
    SHOWCASE("Showcase", 1.18f, 172)
}

@Serializable
enum class ShelfFaceOutMode(val displayName: String) {
    SELECTED_ONLY("Manual Only"),
    FIRST_OF_SERIES("Series Starters"),
    ALL_COVERS("All Face-Out")
}

// =============================================================================
// Customization 4: Spine Look & Reading Cues
// =============================================================================

@Serializable
enum class ShelfSpinePalette(val displayName: String) {
    CLASSIC_PAPER("Classic Paper"),
    COVER_MATCHED("Cover-Matched"),
    MONOCHROME_CREAM("Cream Cloth"),
    MONOCHROME_CHARCOAL("Charcoal Linen"),
    COLOR_BY_TYPE("Color by Type"),
    COLOR_BY_STATUS("Color by Status")
}

// =============================================================================
// Customization 5: Smart & Custom Bookshelves
// =============================================================================

@Serializable
enum class BookshelfSmartFilter(val displayName: String) {
    ALL("Everything"),
    CURRENTLY_READING("Reading"),
    UNREAD("Unread"),
    FINISHED("Finished"),
    DOWNLOADED("Downloaded"),
    FAVORITES("Favorites"),
    CUSTOM_PICKED("Custom Picks")
}

const val MIN_BOOK_SCALE = 0.60f
const val MAX_BOOK_SCALE = 1.50f

/**
 * Configuration for one user bookshelf: its name, visual style, optional custom color finish,
 * lighting, back wall, cabinet frame, display arrangement, spine styling, smart rules, sort
 * order, and content filter. Each bookshelf also owns its own independent set of dividers scoped
 * by [id] (`ShelfDivider.bookcaseId`).
 */
@Serializable
data class BookshelfConfig(
    val id: String = DEFAULT_BOOKCASE_ID,
    val name: String = "Main Shelf",
    /** Wire name of [com.paper.reader.feature.shelf.BookshelfStyle]. */
    val styleName: String = "PAPER_PRINT",
    /** Optional custom color finish (ARGB); null uses the style's native palette. */
    val customColorArgb: Long? = null,
    val sortMode: ShelfSortMode = ShelfSortMode.BY_TYPE,
    val contentFilter: BookshelfContentFilter = BookshelfContentFilter.ALL,
    // 1. Lighting & Atmosphere
    val lighting: BookshelfLighting = BookshelfLighting.AUTO,
    val shadowDepth: BookshelfShadowDepth = BookshelfShadowDepth.SOFT,
    val eveningWarmth: Boolean = false,
    // 2. Back Wall & Cabinet Frame
    val backWall: BookshelfBackWall = BookshelfBackWall.STYLE_DEFAULT,
    val cabinetFrame: BookshelfCabinetFrame = BookshelfCabinetFrame.NONE,
    // 3. Arrangement & Display Tricks
    val density: BookshelfDensity = BookshelfDensity.STANDARD,
    /** Continuous size multiplier (`0.60f..1.50f`) for all books & manga on this bookshelf. */
    val bookScale: Float = 1.0f,
    /** Legacy divider scale multiplier kept for serialization compatibility. */
    val objectScale: Float = 1.0f,
    val faceOutMode: ShelfFaceOutMode = ShelfFaceOutMode.SELECTED_ONLY,
    val faceOutBookIds: Set<String> = emptySet(),
    val naturalLean: Boolean = false,
    val horizontalStacks: Boolean = false,
    // 4. Spine Look & Reading Cues
    val spinePalette: ShelfSpinePalette = ShelfSpinePalette.CLASSIC_PAPER,
    val showReadingCues: Boolean = false,
    // 5. Smart & Custom Bookshelves + Row Labels
    val smartFilter: BookshelfSmartFilter = BookshelfSmartFilter.ALL,
    val genreFilter: String? = null,
    val pinnedGroupIds: Set<String> = emptySet(),
    val showRowLabels: Boolean = false
) {
    /** Combined book & manga display scale (density preset × user size slider). */
    val effectiveBookScale: Float
        get() = (density.scale * bookScale.coerceIn(MIN_BOOK_SCALE, MAX_BOOK_SCALE)).coerceIn(0.55f, 1.65f)

    /** Shelf bay height scaled cleanly to hold the tallest scaled book/manga spine. */
    val effectiveBayHeightDp: Int
        get() = (146f * effectiveBookScale).toInt().coerceIn(84, 240)
}

/** Top-level multi-bookshelf layout configuration persisted for the Library screen. */
@Serializable
data class MultiBookshelfSettings(
    val bookcases: List<BookshelfConfig> = listOf(BookshelfConfig()),
    /** When true, show multiple bookshelves side-by-side on unfolded foldables and tablets. */
    val sideBySideOnWide: Boolean = true
) {
    val primary: BookshelfConfig get() = bookcases.firstOrNull() ?: BookshelfConfig()

    fun byId(id: String): BookshelfConfig? = bookcases.firstOrNull { it.id == id }
}

/**
 * How many bookshelves should be displayed side-by-side at once for the current window width.
 *
 * - Normal phones / foldable cover screens (`!isWide && availableWidthDp < 600`): always 1.
 * - Unfolded foldable inner screens (`isWide`, ~520–850 dp): up to 2 side-by-side.
 * - Large tablets / landscape (`>= 860 dp`): up to 3 side-by-side.
 */
fun computeSideBySideBookcaseCount(
    availableWidthDp: Int,
    isWide: Boolean,
    bookcaseCount: Int,
    sideBySideEnabled: Boolean
): Int {
    if (!sideBySideEnabled || bookcaseCount <= 1) return 1
    if (!isWide && availableWidthDp < 600) return 1
    val capacity = when {
        availableWidthDp >= 860 -> 3
        availableWidthDp >= 520 || isWide -> 2
        else -> 1
    }
    return minOf(bookcaseCount, capacity)
}

object BookshelfConfigCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(settings: MultiBookshelfSettings): String = json.encodeToString(settings)

    fun decode(text: String?): MultiBookshelfSettings? {
        if (text.isNullOrBlank()) return null
        // Gracefully fall back if an older saved config used the removed GLASS_DOORS frame.
        val sanitized = text.replace("\"GLASS_DOORS\"", "\"NONE\"")
        val parsed = runCatching { json.decodeFromString(MultiBookshelfSettings.serializer(), sanitized) }.getOrNull()
            ?: return null
        val cleaned = parsed.bookcases
            .distinctBy { it.id }
            .map { cfg -> cfg.copy(name = cfg.name.trim().ifBlank { "Shelf" }) }
        return if (cleaned.isEmpty()) {
            parsed.copy(bookcases = listOf(BookshelfConfig()))
        } else {
            parsed.copy(bookcases = cleaned)
        }
    }
}
