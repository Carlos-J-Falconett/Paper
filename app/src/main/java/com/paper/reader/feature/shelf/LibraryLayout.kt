package com.paper.reader.feature.shelf

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How the Library shows books: spines on bookshelves, or a grid of covers like an e-reader. */
enum class LibraryLayout(val displayName: String) {
    SHELF("Bookshelf"),
    COVERS("Covers");
}

/** The chosen [LibraryLayout], kept in the `paper_ui` preferences and shared by every screen. */
object LibraryLayoutPreference {
    private const val KEY = "libraryLayout"
    @Volatile private var state: MutableStateFlow<LibraryLayout>? = null

    fun flow(context: Context): StateFlow<LibraryLayout> = state ?: synchronized(this) {
        state ?: MutableStateFlow(read(context)).also { state = it }
    }

    fun set(context: Context, layout: LibraryLayout) {
        prefs(context).edit().putString(KEY, layout.name).apply()
        (flow(context) as MutableStateFlow).value = layout
    }

    private fun read(context: Context): LibraryLayout =
        prefs(context).getString(KEY, null)
            ?.let { name -> LibraryLayout.entries.firstOrNull { it.name == name } }
            ?: LibraryLayout.SHELF

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("paper_ui", Context.MODE_PRIVATE)
}
