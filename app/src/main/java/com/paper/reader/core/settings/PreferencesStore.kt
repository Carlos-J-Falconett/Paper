package com.paper.reader.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.paper.reader.BuildConfig
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.ComicDisplayPrefs
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.NightLightMode
import com.paper.reader.core.model.NightLightSchedule
import com.paper.reader.core.model.PageFlipStyle
import com.paper.reader.core.model.PageLayoutMode
import com.paper.reader.core.model.PageMarginPreset
import com.paper.reader.core.model.PageTurnInput
import com.paper.reader.core.model.PdfFitMode
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.ui.PaperThemes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * DataStore-backed non-secret settings and sync cursors matching 02-architecture-and-data.md §3.
 */
class PreferencesStore(
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        /** No built-in server: set yours in Settings, or bake it into your builds with paper.local.properties. */
        const val FALLBACK_MEDIA_SERVER_URL = ""
        val DEFAULT_MEDIA_SERVER_URL: String =
            BuildConfig.DEFAULT_SERVER_URL.trim().trimEnd('/').ifBlank { FALLBACK_MEDIA_SERVER_URL }
        const val CURRENT_CATALOG_VERSION = 2

        val KEY_MEDIA_SERVER_URL = stringPreferencesKey("mediaServerURL")
        val KEY_CURSOR_BOOKS = longPreferencesKey("serverCursor.books")
        val KEY_CURSOR_MANGA = longPreferencesKey("serverCursor.manga")
        val KEY_CATALOG_VERSION = intPreferencesKey("serverCatalogVersion")
        val KEY_FOLLOWED_SERIES = stringSetPreferencesKey("followedSeries")
        val KEY_PDF_READING_MODE = stringPreferencesKey("pdfReadingMode")
        val KEY_MANGA_DIRECTION = stringPreferencesKey("mangaDirection")
        val KEY_NIGHT_LIGHT_ENABLED = booleanPreferencesKey("nightLightEnabled")
        val KEY_NIGHT_LIGHT_STRENGTH = floatPreferencesKey("nightLightStrength")
        val KEY_NIGHT_LIGHT_SCHEDULE_ENABLED = booleanPreferencesKey("nightLightScheduleEnabled")
        val KEY_NIGHT_LIGHT_START_MINUTES = intPreferencesKey("nightLightStartMinutes")
        val KEY_NIGHT_LIGHT_END_MINUTES = intPreferencesKey("nightLightEndMinutes")
        val KEY_TEXT_SCALE = floatPreferencesKey("textScale")
        val KEY_LONG_STRIP_AUTO = booleanPreferencesKey("longStripAutoDetect")
        val KEY_PAGE_SPREADS = booleanPreferencesKey("pageSpreads")
        val KEY_FULL_COLOR_COVERS = booleanPreferencesKey("fullColorCovers")
        val KEY_ENHANCE_PAGES = booleanPreferencesKey("enhanceLowQualityPages")
        val KEY_APP_THEME = stringPreferencesKey("appTheme")
        val KEY_TAP_TO_TURN = booleanPreferencesKey("tapToTurn")
        val KEY_SWIPE_TO_TURN = booleanPreferencesKey("swipeToTurn")
        val KEY_TURN_ARROWS = booleanPreferencesKey("showTurnArrows")
        val KEY_BOOK_PAGING = stringPreferencesKey("bookPaging")
        val KEY_PAGE_FLIP_STYLE = stringPreferencesKey("pageFlipStyle")
        val KEY_FONT_FAMILY = stringPreferencesKey("readerFontFamily")
        val KEY_LINE_SPACING = stringPreferencesKey("readerLineSpacing")
        val KEY_PAGE_MARGINS = stringPreferencesKey("readerPageMargins")
        val KEY_TEXT_ALIGN = stringPreferencesKey("readerTextAlign")
        val KEY_PDF_FIT_MODE = stringPreferencesKey("pdfFitMode")
        val KEY_PDF_INVERT_DARK = booleanPreferencesKey("pdfInvertInDark")
        val KEY_KEEP_SCREEN_AWAKE = booleanPreferencesKey("keepScreenAwake")
        val KEY_SOURCE_ACCOUNTS = stringPreferencesKey("sourceAccounts")
        val KEY_ONLINE_COVERS = booleanPreferencesKey("findCoversOnline")
        val KEY_OUTER_SCREEN_COVER = booleanPreferencesKey("outerScreenCover")
        val KEY_COMIC_DISPLAY = stringPreferencesKey("comicDisplay")
        val KEY_READER_BRIGHTNESS = floatPreferencesKey("readerBrightness")
        val KEY_SKIP_PROMO_PAGES = booleanPreferencesKey("skipPromoPages")

        fun create(context: Context): PreferencesStore {
            val file = File(context.applicationContext.filesDir, "datastore/paper_preferences.preferences_pb")
            file.parentFile?.mkdirs()
            val store = PreferenceDataStoreFactory.create(produceFile = { file })
            return PreferencesStore(store)
        }
    }

    val readerSettingsFlow: Flow<ReaderSettings> = dataStore.data.map { prefs ->
        val legacyLayout = PageLayoutMode.fromWire(prefs[KEY_PDF_READING_MODE])
        val rawPaging = prefs[KEY_BOOK_PAGING]
        val resolvedPaging = when {
            rawPaging != null -> BookPaging.fromWire(rawPaging)
            legacyLayout == PageLayoutMode.VERTICAL -> BookPaging.SCROLL
            else -> BookPaging.SWIPE
        }
        val resolvedFlipStyle = PageFlipStyle.fromWire(prefs[KEY_PAGE_FLIP_STYLE])
            ?: if (resolvedPaging == BookPaging.PAGE_FLIP) PageFlipStyle.BOOK_FLIP else PageFlipStyle.SLIDE
        // Mutually exclusive Swipe vs Tap (legacy prefs with both enabled default cleanly to Swipe).
        val isTapMode = prefs[KEY_SWIPE_TO_TURN] == false && prefs[KEY_TAP_TO_TURN] == true
        ReaderSettings(
            pageLayoutMode = legacyLayout,
            mangaDirection = MangaDirection.fromWire(prefs[KEY_MANGA_DIRECTION]),
            nightLightEnabled = prefs[KEY_NIGHT_LIGHT_ENABLED] ?: false,
            nightLightStrength = (prefs[KEY_NIGHT_LIGHT_STRENGTH] ?: ReaderSettings.DEFAULT_NIGHT_LIGHT)
                .coerceIn(ReaderSettings.MIN_NIGHT_LIGHT, ReaderSettings.MAX_NIGHT_LIGHT),
            nightLightScheduleEnabled = prefs[KEY_NIGHT_LIGHT_SCHEDULE_ENABLED] ?: false,
            nightLightStartMinutes = NightLightSchedule.normalizeMinutes(
                prefs[KEY_NIGHT_LIGHT_START_MINUTES] ?: ReaderSettings.DEFAULT_NIGHT_LIGHT_START_MINUTES
            ),
            nightLightEndMinutes = NightLightSchedule.normalizeMinutes(
                prefs[KEY_NIGHT_LIGHT_END_MINUTES] ?: ReaderSettings.DEFAULT_NIGHT_LIGHT_END_MINUTES
            ),
            textScale = (prefs[KEY_TEXT_SCALE] ?: ReaderSettings.DEFAULT_TEXT_SCALE)
                .coerceIn(ReaderSettings.MIN_TEXT_SCALE, ReaderSettings.MAX_TEXT_SCALE),
            longStripAutoDetect = prefs[KEY_LONG_STRIP_AUTO] ?: true,
            pageSpreads = prefs[KEY_PAGE_SPREADS] ?: true,
            tapToTurn = isTapMode,
            swipeToTurn = !isTapMode,
            showTurnArrows = prefs[KEY_TURN_ARROWS] ?: true,
            bookPaging = resolvedPaging,
            pageFlipStyle = resolvedFlipStyle,
            fontFamily = ReaderFontFamily.fromWire(prefs[KEY_FONT_FAMILY]),
            lineSpacing = LineSpacingPreset.fromWire(prefs[KEY_LINE_SPACING]),
            pageMargins = PageMarginPreset.fromWire(prefs[KEY_PAGE_MARGINS]),
            textAlign = ReaderTextAlign.fromWire(prefs[KEY_TEXT_ALIGN]),
            pdfFitMode = PdfFitMode.fromWire(prefs[KEY_PDF_FIT_MODE]),
            pdfInvertInDark = prefs[KEY_PDF_INVERT_DARK] ?: true,
            keepScreenAwake = prefs[KEY_KEEP_SCREEN_AWAKE] ?: true,
            readerBrightness = run {
                val raw = prefs[KEY_READER_BRIGHTNESS] ?: ReaderSettings.BRIGHTNESS_SYSTEM
                if (raw < 0f || !raw.isFinite()) ReaderSettings.BRIGHTNESS_SYSTEM
                else raw.coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
            },
            skipPromoPages = prefs[KEY_SKIP_PROMO_PAGES] ?: true
        )
    }

    val mediaServerUrlFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_MEDIA_SERVER_URL] ?: DEFAULT_MEDIA_SERVER_URL
    }

    val followedSeriesFlow: Flow<Set<String>> = dataStore.data.map { prefs ->
        prefs[KEY_FOLLOWED_SERIES] ?: emptySet()
    }

    /** Added servers (Komga, Plex…) as JSON; secrets are kept in the token store. */
    val sourceAccountsJsonFlow: Flow<String> = dataStore.data.map { it[KEY_SOURCE_ACCOUNTS].orEmpty() }

    suspend fun setSourceAccountsJson(json: String) {
        dataStore.edit { it[KEY_SOURCE_ACCOUNTS] = json }
    }

    suspend fun getConfiguredServerUrl(): String {
        val raw = dataStore.data.first()[KEY_MEDIA_SERVER_URL].orEmpty().trim()
        return normalizeBaseUrl(raw)
    }

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        return if (trimmed.isBlank()) DEFAULT_MEDIA_SERVER_URL else trimmed
    }

    suspend fun setMediaServerUrl(url: String) {
        dataStore.edit { it[KEY_MEDIA_SERVER_URL] = url.trim() }
    }

    suspend fun getCursor(library: ServerLibrary): Long {
        val prefs = dataStore.data.first()
        return prefs[cursorKey(library)] ?: 0L
    }

    suspend fun setCursor(library: ServerLibrary, cursor: Long) {
        dataStore.edit { it[cursorKey(library)] = cursor }
    }

    /**
     * Checks serverCatalogVersion; if it differs from CURRENT_CATALOG_VERSION,
     * resets all cursors once without deleting any reading progress (03-server-integration.md §2).
     */
    suspend fun ensureCatalogSchemaVersion(): Boolean {
        var didReset = false
        dataStore.edit { prefs ->
            val stored = prefs[KEY_CATALOG_VERSION]
            if (stored != CURRENT_CATALOG_VERSION) {
                prefs[KEY_CURSOR_BOOKS] = 0L
                prefs[KEY_CURSOR_MANGA] = 0L
                prefs[KEY_CATALOG_VERSION] = CURRENT_CATALOG_VERSION
                didReset = true
            }
        }
        return didReset
    }

    suspend fun resetAllCursors() {
        dataStore.edit { prefs ->
            prefs[KEY_CURSOR_BOOKS] = 0L
            prefs[KEY_CURSOR_MANGA] = 0L
        }
    }

    suspend fun getFollowedSeries(): Set<String> =
        dataStore.data.first()[KEY_FOLLOWED_SERIES] ?: emptySet()

    suspend fun setSeriesFollowed(seriesId: String, followed: Boolean) {
        dataStore.edit { prefs ->
            val current = (prefs[KEY_FOLLOWED_SERIES] ?: emptySet()).toMutableSet()
            if (followed) current.add(seriesId) else current.remove(seriesId)
            prefs[KEY_FOLLOWED_SERIES] = current
        }
    }

    suspend fun setPageLayoutMode(mode: PageLayoutMode) {
        dataStore.edit {
            it[KEY_PDF_READING_MODE] = mode.wireName
            if (mode == PageLayoutMode.VERTICAL) {
                it[KEY_BOOK_PAGING] = BookPaging.SCROLL.wireName
            } else if (it[KEY_BOOK_PAGING] == BookPaging.SCROLL.wireName) {
                it[KEY_BOOK_PAGING] = BookPaging.SWIPE.wireName
            }
        }
    }

    suspend fun setMangaDirection(direction: MangaDirection) {
        dataStore.edit { it[KEY_MANGA_DIRECTION] = direction.wireName }
    }

    /** false = Paper's muted e-ink cover treatment on shelves (default); true = original artwork colors. */
    val fullColorCoversFlow: Flow<Boolean> = dataStore.data.map { it[KEY_FULL_COLOR_COVERS] ?: false }

    suspend fun setFullColorCovers(enabled: Boolean) {
        dataStore.edit { it[KEY_FULL_COLOR_COVERS] = enabled }
    }

    /** Look up real covers on Open Library, MangaDex and AniList (on by default). */
    val onlineCoversFlow: Flow<Boolean> = dataStore.data.map { it[KEY_ONLINE_COVERS] ?: true }

    suspend fun setOnlineCovers(enabled: Boolean) {
        dataStore.edit { it[KEY_ONLINE_COVERS] = enabled }
    }

    /** While reading unfolded, show the cover on a foldable's outer screen (off by default). */
    val outerScreenCoverFlow: Flow<Boolean> = dataStore.data.map { it[KEY_OUTER_SCREEN_COVER] ?: false }

    suspend fun setOuterScreenCover(enabled: Boolean) {
        dataStore.edit { it[KEY_OUTER_SCREEN_COVER] = enabled }
    }

    /** Upscale, sharpen and de-fade low-quality comic/manga pages (on by default). */
    val enhancePagesFlow: Flow<Boolean> = dataStore.data.map { it[KEY_ENHANCE_PAGES] ?: true }

    suspend fun setEnhancePages(enabled: Boolean) {
        dataStore.edit { it[KEY_ENHANCE_PAGES] = enabled }
    }

    /** Comic page shaping and image adjustments: global, plus titles with their own. */
    val comicDisplayFlow: Flow<ComicDisplayPrefs> = dataStore.data.map { ComicDisplayPrefs.decode(it[KEY_COMIC_DISPLAY]) }

    suspend fun updateComicDisplay(transform: (ComicDisplayPrefs) -> ComicDisplayPrefs) {
        dataStore.edit { prefs ->
            prefs[KEY_COMIC_DISPLAY] = transform(ComicDisplayPrefs.decode(prefs[KEY_COMIC_DISPLAY])).encode()
        }
    }

    /** Theme id from [com.paper.reader.core.ui.PaperThemes]; "system" follows the phone. */
    val appThemeFlow: Flow<String> = dataStore.data.map { it[KEY_APP_THEME] ?: PaperThemes.SYSTEM_ID }

    suspend fun setAppTheme(themeId: String) {
        dataStore.edit { it[KEY_APP_THEME] = themeId }
    }

    suspend fun setPageTurnInput(input: PageTurnInput) {
        dataStore.edit {
            val isTap = input == PageTurnInput.TAP
            it[KEY_TAP_TO_TURN] = isTap
            it[KEY_SWIPE_TO_TURN] = !isTap
            if (it[KEY_BOOK_PAGING] == BookPaging.SCROLL.wireName) {
                it[KEY_BOOK_PAGING] = BookPaging.SWIPE.wireName
                it[KEY_PDF_READING_MODE] = PageLayoutMode.PAGE_FLIP.wireName
            }
        }
    }

    suspend fun setTapToTurn(enabled: Boolean) {
        dataStore.edit {
            it[KEY_TAP_TO_TURN] = enabled
            it[KEY_SWIPE_TO_TURN] = !enabled
        }
    }

    suspend fun setSwipeToTurn(enabled: Boolean) {
        dataStore.edit {
            it[KEY_SWIPE_TO_TURN] = enabled
            it[KEY_TAP_TO_TURN] = !enabled
        }
    }

    suspend fun setShowTurnArrows(enabled: Boolean) {
        dataStore.edit { it[KEY_TURN_ARROWS] = enabled }
    }

    suspend fun setBookPaging(paging: BookPaging) {
        dataStore.edit {
            it[KEY_BOOK_PAGING] = paging.wireName
            it[KEY_PDF_READING_MODE] = if (paging == BookPaging.SCROLL) {
                PageLayoutMode.VERTICAL.wireName
            } else {
                PageLayoutMode.PAGE_FLIP.wireName
            }
        }
    }

    suspend fun setPageFlipStyle(style: PageFlipStyle) {
        dataStore.edit {
            it[KEY_PAGE_FLIP_STYLE] = style.wireName
        }
    }

    suspend fun setFontFamily(family: ReaderFontFamily) {
        dataStore.edit { it[KEY_FONT_FAMILY] = family.wireName }
    }

    suspend fun setLineSpacing(preset: LineSpacingPreset) {
        dataStore.edit { it[KEY_LINE_SPACING] = preset.wireName }
    }

    suspend fun setPageMargins(preset: PageMarginPreset) {
        dataStore.edit { it[KEY_PAGE_MARGINS] = preset.wireName }
    }

    suspend fun setTextAlign(align: ReaderTextAlign) {
        dataStore.edit { it[KEY_TEXT_ALIGN] = align.wireName }
    }

    suspend fun setPdfFitMode(mode: PdfFitMode) {
        dataStore.edit { it[KEY_PDF_FIT_MODE] = mode.wireName }
    }

    suspend fun setPdfInvertInDark(enabled: Boolean) {
        dataStore.edit { it[KEY_PDF_INVERT_DARK] = enabled }
    }

    suspend fun setKeepScreenAwake(enabled: Boolean) {
        dataStore.edit { it[KEY_KEEP_SCREEN_AWAKE] = enabled }
    }

    suspend fun setReaderBrightness(brightness: Float) {
        val stored = if (brightness < 0f || !brightness.isFinite()) {
            ReaderSettings.BRIGHTNESS_SYSTEM
        } else {
            brightness.coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
        }
        dataStore.edit { it[KEY_READER_BRIGHTNESS] = stored }
    }

    suspend fun setSkipPromoPages(enabled: Boolean) {
        dataStore.edit { it[KEY_SKIP_PROMO_PAGES] = enabled }
    }

    suspend fun setLongStripAutoDetect(enabled: Boolean) {
        dataStore.edit { it[KEY_LONG_STRIP_AUTO] = enabled }
    }

    suspend fun setPageSpreads(enabled: Boolean) {
        dataStore.edit { it[KEY_PAGE_SPREADS] = enabled }
    }

    suspend fun setNightLightEnabled(enabled: Boolean) {
        dataStore.edit {
            it[KEY_NIGHT_LIGHT_ENABLED] = enabled
            if (enabled) it[KEY_NIGHT_LIGHT_SCHEDULE_ENABLED] = false
        }
    }

    suspend fun setNightLightMode(mode: NightLightMode) {
        dataStore.edit {
            when (mode) {
                NightLightMode.OFF -> {
                    it[KEY_NIGHT_LIGHT_ENABLED] = false
                    it[KEY_NIGHT_LIGHT_SCHEDULE_ENABLED] = false
                }
                NightLightMode.ON -> {
                    it[KEY_NIGHT_LIGHT_ENABLED] = true
                    it[KEY_NIGHT_LIGHT_SCHEDULE_ENABLED] = false
                }
                NightLightMode.TIMER -> {
                    it[KEY_NIGHT_LIGHT_ENABLED] = false
                    it[KEY_NIGHT_LIGHT_SCHEDULE_ENABLED] = true
                }
            }
        }
    }

    suspend fun setNightLightScheduleEnabled(enabled: Boolean) {
        dataStore.edit {
            it[KEY_NIGHT_LIGHT_SCHEDULE_ENABLED] = enabled
            if (enabled) it[KEY_NIGHT_LIGHT_ENABLED] = false
        }
    }

    suspend fun setNightLightSchedule(startMinutes: Int, endMinutes: Int) {
        dataStore.edit {
            it[KEY_NIGHT_LIGHT_START_MINUTES] = NightLightSchedule.normalizeMinutes(startMinutes)
            it[KEY_NIGHT_LIGHT_END_MINUTES] = NightLightSchedule.normalizeMinutes(endMinutes)
        }
    }

    suspend fun setNightLightStrength(strength: Float) {
        val clamped = strength.coerceIn(ReaderSettings.MIN_NIGHT_LIGHT, ReaderSettings.MAX_NIGHT_LIGHT)
        dataStore.edit { it[KEY_NIGHT_LIGHT_STRENGTH] = clamped }
    }

    suspend fun setTextScale(scale: Float) {
        val clamped = scale.coerceIn(ReaderSettings.MIN_TEXT_SCALE, ReaderSettings.MAX_TEXT_SCALE)
        dataStore.edit { it[KEY_TEXT_SCALE] = clamped }
    }

    private fun cursorKey(library: ServerLibrary): Preferences.Key<Long> = when (library) {
        ServerLibrary.BOOKS -> KEY_CURSOR_BOOKS
        ServerLibrary.MANGA -> KEY_CURSOR_MANGA
    }
}
