package com.paper.reader.feature.shelf

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Persisted set of favorited book / series IDs for the "Favorites" smart bookshelf filter.
 * Stored in `paper_ui` SharedPreferences under `"shelfFavorites"`.
 */
object ShelfFavoritesStore {
    private const val KEY = "shelfFavorites"
    @Volatile private var state: MutableStateFlow<Set<String>>? = null

    fun flow(context: Context): StateFlow<Set<String>> = state ?: synchronized(this) {
        state ?: MutableStateFlow(read(context)).also { state = it }
    }

    fun isFavorite(context: Context, bookId: String): Boolean =
        bookId in flow(context).value

    fun toggle(context: Context, bookId: String): Boolean {
        val current = flow(context).value
        val next = if (bookId in current) current - bookId else current + bookId
        prefs(context).edit().putStringSet(KEY, next).apply()
        (flow(context) as MutableStateFlow).value = next
        return bookId in next
    }

    private fun read(context: Context): Set<String> =
        prefs(context).getStringSet(KEY, emptySet())?.toSet().orEmpty()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("paper_ui", Context.MODE_PRIVATE)
}
