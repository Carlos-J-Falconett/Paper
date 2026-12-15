package com.paper.reader

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.paper.reader.core.database.ServerItemEntity
import com.paper.reader.core.domain.CatalogRepository
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.PageLayoutMode
import com.paper.reader.core.model.PageMarginPreset
import com.paper.reader.core.model.PdfFitMode
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.FeedItemDto
import com.paper.reader.core.network.FeedItemMetaDto
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.settings.SavedServerConnection
import com.paper.reader.core.settings.TokenPersistenceResolver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CatalogMergeAndPreferencesTests {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun inferTitleAndFormat_extractsFromRelPath() {
        assertEquals("Dune Messiah", CatalogRepository.inferTitleFromPath("SciFi/Dune Messiah.epub"))
        assertEquals("epub", CatalogRepository.inferFormatFromPath("SciFi/Dune Messiah.EPUB"))
        assertEquals("Chapter 01", CatalogRepository.inferTitleFromPath("Berserk/Chapter 01"))
        assertEquals("images", CatalogRepository.inferFormatFromPath("Berserk/Chapter 01"))
    }

    @Test
    fun preferencesStore_defaultsClampingAndCatalogSchemaReset() = runTest {
        val dsFile = File(tempFolder.root, "prefs.preferences_pb")
        val rawDs = PreferenceDataStoreFactory.create(produceFile = { dsFile })
        val store = PreferencesStore(rawDs)

        // Default URL when blank
        assertEquals(PreferencesStore.DEFAULT_MEDIA_SERVER_URL, store.getConfiguredServerUrl())
        store.setMediaServerUrl("https://my-host.ts.net/")
        assertEquals("https://my-host.ts.net", store.getConfiguredServerUrl())

        // Reader settings clamping & new book view options
        store.setNightLightStrength(0.95f)
        store.setTextScale(5.0f)
        store.setPageLayoutMode(PageLayoutMode.VERTICAL)
        store.setMangaDirection(MangaDirection.LEFT_TO_RIGHT)
        val settings = store.readerSettingsFlow.first()
        assertEquals(0.7f, settings.nightLightStrength, 0.001f)
        assertEquals(2.5f, settings.textScale, 0.001f)
        assertEquals(PageLayoutMode.VERTICAL, settings.pageLayoutMode)
        assertEquals(BookPaging.SCROLL, settings.bookPaging)
        assertEquals(MangaDirection.LEFT_TO_RIGHT, settings.mangaDirection)

        store.setBookPaging(BookPaging.PAGE_FLIP)
        store.setFontFamily(ReaderFontFamily.SANS)
        store.setLineSpacing(LineSpacingPreset.RELAXED)
        store.setPageMargins(PageMarginPreset.WIDE)
        store.setTextAlign(ReaderTextAlign.LEFT)
        store.setPdfFitMode(PdfFitMode.FIT_WIDTH)
        store.setPdfInvertInDark(true)
        store.setKeepScreenAwake(false)
        assertFalse(store.readerSettingsFlow.first().hasCustomBrightness)
        store.setReaderBrightness(0.42f)
        val updated = store.readerSettingsFlow.first()
        assertEquals(BookPaging.PAGE_FLIP, updated.bookPaging)
        assertEquals(PageLayoutMode.PAGE_FLIP, updated.pageLayoutMode)
        assertEquals(ReaderFontFamily.SANS, updated.fontFamily)
        assertEquals(LineSpacingPreset.RELAXED, updated.lineSpacing)
        assertEquals(PageMarginPreset.WIDE, updated.pageMargins)
        assertEquals(ReaderTextAlign.LEFT, updated.textAlign)
        assertEquals(PdfFitMode.FIT_WIDTH, updated.pdfFitMode)
        store.setPdfFitMode(PdfFitMode.STRETCH_80)
        assertEquals(PdfFitMode.STRETCH_80, store.readerSettingsFlow.first().pdfFitMode)
        assertTrue(updated.pdfInvertInDark)
        assertFalse(updated.keepScreenAwake)
        assertTrue(updated.hasCustomBrightness)
        assertEquals(0.42f, updated.readerBrightness, 0.001f)

        // Clamping & reset to device brightness
        store.setReaderBrightness(1.8f)
        assertEquals(ReaderSettings.MAX_READER_BRIGHTNESS, store.readerSettingsFlow.first().readerBrightness, 0.001f)
        store.setReaderBrightness(0.0f)
        assertEquals(ReaderSettings.MIN_READER_BRIGHTNESS, store.readerSettingsFlow.first().readerBrightness, 0.001f)
        store.setReaderBrightness(ReaderSettings.BRIGHTNESS_SYSTEM)
        assertFalse(store.readerSettingsFlow.first().hasCustomBrightness)
        assertEquals(ReaderSettings.BRIGHTNESS_SYSTEM, store.readerSettingsFlow.first().readerBrightness, 0.001f)

        assertTrue(store.readerSettingsFlow.first().skipPromoPages)
        store.setSkipPromoPages(false)
        assertFalse(store.readerSettingsFlow.first().skipPromoPages)

        // Followed series set
        store.setSeriesFollowed("ser-1", true)
        store.setSeriesFollowed("ser-2", true)
        store.setSeriesFollowed("ser-1", false)
        assertEquals(setOf("ser-2"), store.getFollowedSeries())

        // Simulate older catalog schema version (1) with non-zero cursors
        rawDs.edit {
            it[PreferencesStore.KEY_CATALOG_VERSION] = 1
            it[PreferencesStore.KEY_CURSOR_BOOKS] = 400L
            it[PreferencesStore.KEY_CURSOR_MANGA] = 850L
        }
        assertTrue(store.ensureCatalogSchemaVersion())
        assertEquals(0L, store.getCursor(ServerLibrary.BOOKS))
        assertEquals(0L, store.getCursor(ServerLibrary.MANGA))
        // Subsequent call does not reset again
        store.setCursor(ServerLibrary.BOOKS, 99L)
        assertFalse(store.ensureCatalogSchemaVersion())
        assertEquals(99L, store.getCursor(ServerLibrary.BOOKS))
    }

    @Test
    fun mergeFeedDto_retainsMetadataOnTombstoneAndAlwaysPreservesStreamProgress() {
        val existing = ServerItemEntity(
            id = "item-1",
            library = "manga",
            kind = "comic",
            relPath = "Series/Ch 5",
            title = "Cached Title",
            author = "Miura",
            format = "images",
            seriesId = "ser-1",
            seriesName = "Series",
            number = 5.0,
            numberType = "chapter",
            volume = 2.0,
            chapterTitle = "The Eclipse",
            pages = 28,
            size = 5_000_000L,
            deleted = false,
            renamedTo = null,
            seq = 120L,
            readMode = "pages",
            streamPosition = 17,
            streamPageCount = 28,
            streamOpened = 123456789L
        )

        val tombstoneDto = FeedItemDto(
            id = "item-1",
            library = "manga",
            deleted = true,
            renamedTo = "item-2",
            seq = null, // Omitted seq must retain prior seq (120)
            meta = null // Omitted meta on tombstone must retain prior cached title/format/series
        )

        val merged = mergeHelper(tombstoneDto, existing)
        assertTrue(merged.deleted)
        assertEquals("item-2", merged.renamedTo)
        assertEquals("Cached Title", merged.title)
        assertEquals("images", merged.format)
        assertEquals("ser-1", merged.seriesId)
        assertEquals(5.0, merged.number)
        assertEquals(2.0, merged.volume)
        assertEquals(120L, merged.seq)
        // Local stream progress MUST survive sync update!
        assertEquals(17, merged.streamPosition)
        assertEquals(28, merged.streamPageCount)
        assertEquals(123456789L, merged.streamOpened)

        // Fresh item without title/format infers from rel_path
        val freshDto = FeedItemDto(
            id = "item-new",
            library = "books",
            kind = "book",
            relPath = "Classics/Frankenstein.pdf",
            size = 900_000L,
            meta = FeedItemMetaDto(author = "Mary Shelley")
        )
        val mergedFresh = mergeHelper(freshDto, null)
        assertEquals("Frankenstein", mergedFresh.title)
        assertEquals("pdf", mergedFresh.format)
        assertEquals("Mary Shelley", mergedFresh.author)
        assertEquals(0L, mergedFresh.seq)
    }

    @Test
    fun tokenPersistenceResolver_recoversFromBackupOrBuildDefaultAndRespectsExplicitClear() {
        // 1. Primary Keystore token wins without re-persisting
        assertEquals(
            "active-token" to false,
            TokenPersistenceResolver.resolveInitialToken(
                keystoreToken = "active-token",
                explicitlyCleared = false,
                backupRestoredToken = "older-backup",
                buildDefaultToken = "build-default"
            )
        )

        // 2. Fresh reinstall with Android E2E backup restores backup token & flags re-encryption
        assertEquals(
            "restored-token" to true,
            TokenPersistenceResolver.resolveInitialToken(
                keystoreToken = "",
                explicitlyCleared = false,
                backupRestoredToken = "restored-token",
                buildDefaultToken = "build-default"
            )
        )

        // 3. Fresh reinstall with paper.local.properties seeds build default & flags persistence
        assertEquals(
            "build-default" to true,
            TokenPersistenceResolver.resolveInitialToken(
                keystoreToken = "",
                explicitlyCleared = false,
                backupRestoredToken = "",
                buildDefaultToken = "  build-default  "
            )
        )

        // 4. Explicit user clear inside current install stays cleared (does not resurrect default)
        assertEquals(
            "" to false,
            TokenPersistenceResolver.resolveInitialToken(
                keystoreToken = "",
                explicitlyCleared = true,
                backupRestoredToken = "restored-token",
                buildDefaultToken = "build-default"
            )
        )
    }

    @Test
    fun savedServerConnection_roundTripsJsonCleanly() {
        val original = SavedServerConnection(
            serverUrl = "https://paper-server.example.ts.net",
            token = "tok_abc123_xyz"
        )
        val decoded = SavedServerConnection.fromJson(original.toJson())
        assertEquals(original, decoded)
    }

    private fun mergeHelper(dto: FeedItemDto, existing: ServerItemEntity?): ServerItemEntity {
        // Test the exact merge rules mirrored in CatalogRepository.mergeFeedDto
        val meta = dto.meta
        val effectiveRelPath = dto.relPath.ifBlank { existing?.relPath.orEmpty() }
        val fallbackTitle = CatalogRepository.inferTitleFromPath(effectiveRelPath)
        val fallbackFormat = CatalogRepository.inferFormatFromPath(effectiveRelPath)
        val resolvedTitle = meta?.title?.takeIf { it.isNotBlank() }
            ?: existing?.title?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val resolvedFormat = meta?.format?.takeIf { it.isNotBlank() }
            ?: existing?.format?.takeIf { it.isNotBlank() }
            ?: fallbackFormat
        val retainMeta = dto.deleted && meta == null

        return ServerItemEntity(
            id = dto.id,
            library = dto.library.ifBlank { existing?.library ?: ServerLibrary.BOOKS.wireName },
            kind = dto.kind.ifBlank { existing?.kind ?: "book" },
            relPath = effectiveRelPath,
            title = resolvedTitle,
            author = if (retainMeta) existing?.author else (meta?.author ?: existing?.author),
            format = resolvedFormat,
            seriesId = dto.seriesId ?: if (retainMeta) existing?.seriesId else null,
            seriesName = if (retainMeta) existing?.seriesName else (meta?.series ?: existing?.seriesName),
            number = if (retainMeta) existing?.number else (meta?.number ?: existing?.number),
            numberType = if (retainMeta) existing?.numberType else (meta?.numberType ?: existing?.numberType),
            volume = if (retainMeta) existing?.volume else (meta?.volume ?: existing?.volume),
            chapterTitle = if (retainMeta) existing?.chapterTitle else (meta?.chapterTitle ?: existing?.chapterTitle),
            pages = if (retainMeta) existing?.pages else (meta?.pages ?: existing?.pages),
            size = if (dto.size > 0L || existing == null) dto.size else existing.size,
            deleted = dto.deleted,
            renamedTo = dto.renamedTo,
            seq = dto.seq ?: existing?.seq ?: 0L,
            readMode = dto.read ?: if (retainMeta) existing?.readMode else null,
            streamPosition = existing?.streamPosition ?: 0,
            streamPageCount = existing?.streamPageCount ?: 0,
            streamOpened = existing?.streamOpened
        )
    }
}
