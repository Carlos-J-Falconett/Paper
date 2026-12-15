package com.paper.reader.feature.shelf

import android.content.Context
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.BookshelfConfigCodec
import com.paper.reader.core.domain.BookshelfContentFilter
import com.paper.reader.core.domain.DEFAULT_BOOKCASE_ID
import com.paper.reader.core.domain.MultiBookshelfSettings
import com.paper.reader.core.domain.ShelfSortMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Persisted multi-bookshelf configuration (names, styles, custom finishes, sort modes, content
 * filters, and side-by-side layout toggle). Stored in `paper_ui` SharedPreferences and migrated
 * seamlessly from [BookshelfStylePreference] on first read.
 */
object BookshelfStore {
    private const val KEY = "bookshelfConfigs"
    const val MAX_BOOKCASES = 6

    @Volatile private var state: MutableStateFlow<MultiBookshelfSettings>? = null

    fun flow(context: Context): StateFlow<MultiBookshelfSettings> = state ?: synchronized(this) {
        state ?: MutableStateFlow(read(context)).also { state = it }
    }

    fun addBookcase(context: Context, draft: BookshelfConfig): BookshelfConfig? {
        val current = flow(context).value
        if (current.bookcases.size >= MAX_BOOKCASES) return null
        val created = draft.copy(
            id = "shelf_${UUID.randomUUID().toString().take(8)}",
            name = draft.name.trim().ifBlank { "Shelf ${current.bookcases.size + 1}" }
        )
        save(context, current.copy(bookcases = current.bookcases + created))
        return created
    }

    fun addBookcase(
        context: Context,
        name: String,
        style: BookshelfStyle = BookshelfStyle.PAPER_PRINT,
        customColorArgb: Long? = null,
        sortMode: ShelfSortMode = ShelfSortMode.BY_TYPE,
        contentFilter: BookshelfContentFilter = BookshelfContentFilter.ALL
    ): BookshelfConfig? = addBookcase(
        context,
        BookshelfConfig(
            name = name,
            styleName = style.name,
            customColorArgb = customColorArgb,
            sortMode = sortMode,
            contentFilter = contentFilter
        )
    )

    fun updateBookcase(context: Context, updated: BookshelfConfig) {
        val current = flow(context).value
        val cleaned = updated.copy(name = updated.name.trim().ifBlank { "Shelf" })
        val next = current.bookcases.map { if (it.id == cleaned.id) cleaned else it }
        save(context, current.copy(bookcases = next))
        if (cleaned.id == current.primary.id) {
            BookshelfStylePreference.set(context, cleaned.bookshelfStyle)
        }
    }

    fun removeBookcase(context: Context, bookcaseId: String) {
        val current = flow(context).value
        if (current.bookcases.size <= 1) return
        val next = current.bookcases.filterNot { it.id == bookcaseId }
        if (next.size == current.bookcases.size) return
        save(context, current.copy(bookcases = next))
        ShelfDividerStore.removeForBookcase(context, bookcaseId)
    }

    fun moveBookcase(context: Context, bookcaseId: String, delta: Int) {
        val current = flow(context).value
        val list = current.bookcases.toMutableList()
        val idx = list.indexOfFirst { it.id == bookcaseId }
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (idx < 0 || idx == target) return
        val item = list.removeAt(idx)
        list.add(target, item)
        save(context, current.copy(bookcases = list))
    }

    fun setSideBySideOnWide(context: Context, enabled: Boolean) {
        val current = flow(context).value
        save(context, current.copy(sideBySideOnWide = enabled))
    }

    fun setStyleFor(context: Context, bookcaseId: String, style: BookshelfStyle) {
        val cfg = flow(context).value.byId(bookcaseId) ?: return
        updateBookcase(context, cfg.copy(styleName = style.name))
    }

    fun setColorFor(context: Context, bookcaseId: String, customColorArgb: Long?) {
        val cfg = flow(context).value.byId(bookcaseId) ?: return
        updateBookcase(context, cfg.copy(customColorArgb = customColorArgb))
    }

    fun setSortFor(context: Context, bookcaseId: String, sortMode: ShelfSortMode) {
        val cfg = flow(context).value.byId(bookcaseId) ?: return
        updateBookcase(context, cfg.copy(sortMode = sortMode))
    }

    fun setBookScaleFor(context: Context, bookcaseId: String, scale: Float) {
        val cfg = flow(context).value.byId(bookcaseId) ?: return
        val clamped = scale.coerceIn(
            com.paper.reader.core.domain.MIN_BOOK_SCALE,
            com.paper.reader.core.domain.MAX_BOOK_SCALE
        )
        updateBookcase(context, cfg.copy(bookScale = clamped))
    }

    fun setObjectScaleFor(context: Context, bookcaseId: String, scale: Float) {
        val cfg = flow(context).value.byId(bookcaseId) ?: return
        val clamped = scale.coerceIn(
            com.paper.reader.core.domain.MIN_OBJECT_SCALE,
            com.paper.reader.core.domain.MAX_OBJECT_SCALE
        )
        updateBookcase(context, cfg.copy(objectScale = clamped))
    }

    /** Toggles whether [bookId] is displayed cover-face-out on [bookcaseId]. */
    fun toggleFaceOut(context: Context, bookcaseId: String, bookId: String): Boolean {
        val cfg = flow(context).value.byId(bookcaseId) ?: return false
        val next = if (bookId in cfg.faceOutBookIds) cfg.faceOutBookIds - bookId else cfg.faceOutBookIds + bookId
        updateBookcase(context, cfg.copy(faceOutBookIds = next))
        return bookId in next
    }

    /** Convenience for quick-toggling primary/all sort from Settings or single-shelf view. */
    fun setPrimarySort(context: Context, sortMode: ShelfSortMode) {
        val primary = flow(context).value.primary
        setSortFor(context, primary.id, sortMode)
    }

    private fun save(context: Context, settings: MultiBookshelfSettings) {
        prefs(context).edit().putString(KEY, BookshelfConfigCodec.encode(settings)).apply()
        (flow(context) as MutableStateFlow).value = settings
    }

    private fun read(context: Context): MultiBookshelfSettings {
        val decoded = BookshelfConfigCodec.decode(prefs(context).getString(KEY, null))
        if (decoded != null) return decoded
        // Migrate existing single bookshelf style into the default primary bookshelf.
        val legacyStyle = BookshelfStylePreference.flow(context).value
        return MultiBookshelfSettings(
            bookcases = listOf(
                BookshelfConfig(
                    id = DEFAULT_BOOKCASE_ID,
                    name = "Main Shelf",
                    styleName = legacyStyle.name
                )
            ),
            sideBySideOnWide = true
        )
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("paper_ui", Context.MODE_PRIVATE)
}
