package com.paper.reader

import com.paper.reader.core.domain.ClassificationInput
import com.paper.reader.core.domain.MediaClassifier
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.TitleMetadataRepository
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.GenreCatalog
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.MetadataKeys
import com.paper.reader.core.model.PageLayout
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.model.TitleMetadataModel
import com.paper.reader.feature.shelf.categories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaClassifierAndMetadataTests {

    private fun comicSeries(title: String, vararg chapterTitles: String = arrayOf("Chapter 1")) =
        chapterTitles.mapIndexed { i, ch ->
            ServerItemModel(
                id = "$title-$i", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "$title/$ch", title = ch, format = "images", seriesId = title,
                seriesName = title, number = (i + 1).toDouble(), numberType = "chapter",
                readMode = ReadMode.PAGES
            )
        }

    private fun bookSeries(title: String, format: String, vararg fileTitles: String, volumes: Boolean = false) =
        fileTitles.mapIndexed { i, t ->
            ServerItemModel(
                id = "$title-$i", library = ServerLibrary.BOOKS, kind = MediaType.BOOK,
                relPath = "$title/$t.$format", title = t, format = format, seriesId = title,
                seriesName = title, volume = if (volumes) (i + 1).toDouble() else null,
                numberType = if (volumes) "volume" else null
            )
        }

    private fun categoryOf(title: String, items: List<ServerItemModel>): ContentCategory =
        MediaClassifier.classify(MediaClassifier.forRemoteSeries(title, items)).category

    @Test
    fun books_volumeNumberedSeriesAreLightNovels() {
        listOf("86", "Danmachi", "Overlord", "The Apothecary Diaries", "7th Time Loop").forEach { t ->
            assertEquals(t, ContentCategory.LIGHT_NOVEL, categoryOf(t, bookSeries(t, "pdf", "$t Vol. 1", "$t Vol. 2", volumes = true)))
        }
        val shorts = bookSeries(
            "7th Time Loop Short Stories", "epub",
            "7th Time Loop: The Villainess Enjoys a Carefree Life Married to Her Worst Enemy! Short Story Collection"
        )
        assertEquals(ContentCategory.LIGHT_NOVEL, categoryOf("7th Time Loop Short Stories", shorts))
    }

    @Test
    fun books_singleProgressionFantasyEpubsAreWebNovels() {
        assertEquals(
            ContentCategory.WEB_NOVEL,
            categoryOf("A regressor's tale of Cultivation", bookSeries("A regressor's tale of Cultivation", "epub", "A Regressor’s Tale of Cultivation"))
        )
        assertEquals(
            ContentCategory.WEB_NOVEL,
            categoryOf("SSS-Class Revival Hunter", bookSeries("SSS-Class Revival Hunter", "epub", "SSS-Class Revival Hunter"))
        )
    }

    @Test
    fun books_plainTitlesStayBooks_andChapterCountMakesWebNovel() {
        assertEquals(ContentCategory.BOOK, MediaClassifier.classify(ClassificationInput("Pride and Prejudice", isComic = false, formats = setOf("epub"))).category)
        assertEquals(
            ContentCategory.WEB_NOVEL,
            MediaClassifier.classify(ClassificationInput("Some Long Story", isComic = false, formats = setOf("epub"), chapterCount = 400)).category
        )
    }

    @Test
    fun comics_japaneseMangaStaysManga_evenWithScanlatorTags() {
        listOf("BERSERK", "ONE PIECE", "DEATH NOTE", "VINLAND SAGA", "Witch Hat Atelier", "Dr.STONE", "Kaguya-sama꞉ Love is War", "Delicious in Dungeon")
            .forEach { t ->
                assertEquals(t, ContentCategory.MANGA, categoryOf(t, comicSeries(t, "Chapter 1 [DeadPool]", "Chapter 2 [Gamma]")))
            }
    }

    @Test
    fun comics_knownKoreanTitlesAreManhwa() {
        listOf(
            "Ag-ui Deunggyo", "Hardcore Leveling Warrior", "Omniscient Reader", "The Remarried Empress",
            "The Legend of the Northern Blade", "The Lone Necromancer", "The God of High School", "Player"
        ).forEach { t -> assertEquals(t, ContentCategory.MANHWA, categoryOf(t, comicSeries(t))) }
    }

    @Test
    fun comics_chineseAndWesternCues() {
        assertEquals(ContentCategory.MANHUA, categoryOf("Martial Peak", comicSeries("Martial Peak")))
        assertEquals(ContentCategory.MANHUA, categoryOf("Wu Dong Qian Kun", comicSeries("Wu Dong Qian Kun")))
        assertEquals(ContentCategory.COMIC, categoryOf("Batman", comicSeries("Batman", "Batman #1", "Batman #2")))
        assertEquals(ContentCategory.COMIC, categoryOf("Invincible", comicSeries("Invincible")))
    }

    @Test
    fun cleanTitle_stripsScanlatorTagsAndExtensions() {
        assertEquals("Chapter 1", MediaClassifier.cleanTitle("Chapter 1 [DeadPool]"))
        assertEquals("Demon Slayer: Kimetsu no Yaiba", MediaClassifier.cleanTitle("Demon Slayer꞉ Kimetsu no Yaiba.cbz"))
    }

    @Test
    fun genres_areInferredAndCapped() {
        assertTrue("Romance" in MediaClassifier.inferGenres("The Remarried Empress", ContentCategory.MANHWA))
        assertTrue("Cultivation" in MediaClassifier.inferGenres("A Regressor's Tale of Cultivation", ContentCategory.WEB_NOVEL))
        assertTrue("Sports" in MediaClassifier.inferGenres("The Boxer", ContentCategory.MANHWA))
        assertTrue(MediaClassifier.inferGenres("Hardcore Leveling Warrior Dungeon Love Ghost School", ContentCategory.MANHWA).size <= 3)
    }

    @Test
    fun genreCatalog_normalizesCaseAndDuplicates() {
        assertEquals(listOf("Romance", "Space Opera"), GenreCatalog.normalizeAll(listOf(" romance", "ROMANCE", "space   opera", "")))
    }

    @Test
    fun defaultDirections_followTheType() {
        assertEquals(MangaDirection.RIGHT_TO_LEFT, ContentCategory.MANGA.defaultDirection)
        assertEquals(MangaDirection.LEFT_TO_RIGHT, ContentCategory.COMIC.defaultDirection)
        assertEquals(MangaDirection.TOP_TO_BOTTOM, ContentCategory.MANHWA.defaultDirection)
        assertEquals(MangaDirection.TOP_TO_BOTTOM, ContentCategory.MANHUA.defaultDirection)
        ContentCategory.bookFamily.forEach { assertEquals(MangaDirection.LEFT_TO_RIGHT, it.defaultDirection) }
    }

    @Test
    fun resolve_userChoicesBeatAutomaticOnes() {
        val key = MetadataKeys.remoteSeries("s")
        val auto = ResolvedTitleMetadata.resolve(key, ContentCategory.MANGA, listOf("Action"), stored = null)
        assertEquals(ContentCategory.MANGA, auto.category)
        assertEquals(MangaDirection.RIGHT_TO_LEFT, auto.effectiveDirection)

        // A refinement learned while reading replaces the guess...
        val learned = ResolvedTitleMetadata.resolve(key, ContentCategory.MANGA, emptyList(), TitleMetadataModel(key, autoCategory = ContentCategory.MANHWA))
        assertEquals(ContentCategory.MANHWA, learned.category)
        assertEquals(MangaDirection.TOP_TO_BOTTOM, learned.effectiveDirection)

        // ...but never what the user picked, and a direction override beats the type's default.
        val user = TitleMetadataModel(
            key, category = ContentCategory.COMIC, categoryUserSet = true, autoCategory = ContentCategory.MANHWA,
            genres = listOf("Horror"), genresUserSet = true, directionOverride = MangaDirection.RIGHT_TO_LEFT
        )
        val resolved = ResolvedTitleMetadata.resolve(key, ContentCategory.MANGA, listOf("Action"), user)
        assertEquals(ContentCategory.COMIC, resolved.category)
        assertEquals(ContentCategory.MANHWA, resolved.autoCategory)
        assertEquals(listOf("Horror"), resolved.genres)
        assertEquals(MangaDirection.RIGHT_TO_LEFT, resolved.effectiveDirection)

        // Clearing the override restores the type default.
        assertEquals(MangaDirection.LEFT_TO_RIGHT, resolved.copy(directionOverride = null).effectiveDirection)
    }

    @Test
    fun resolve_ignoresStoredAutoCategoryFromTheOtherFamily() {
        val key = "si:x"
        val r = ResolvedTitleMetadata.resolve(key, ContentCategory.BOOK, emptyList(), TitleMetadataModel(key, autoCategory = ContentCategory.MANHWA))
        assertEquals(ContentCategory.BOOK, r.category)
    }

    @Test
    fun metadataKeys_seriesShareOneKey() {
        val items = comicSeries("The Remarried Empress", "Chapter 1", "Chapter 2")
        assertEquals("rs:The Remarried Empress", MetadataKeys.forReaderItem(null, items[0]))
        assertEquals(MetadataKeys.forReaderItem(null, items[0]), MetadataKeys.forReaderItem(null, items[1]))
        assertNull(MetadataKeys.forReaderItem(null, null))
    }

    @Test
    fun shelf_carriesMetadataAndFiltersByTypeAndGenre() {
        val items = comicSeries("BERSERK") + comicSeries("The Remarried Empress") +
            bookSeries("86", "pdf", "86 Vol. 1", volumes = true)
        fun build(category: ContentCategory? = null, genre: String? = null, stored: Map<String, TitleMetadataModel> = emptyMap()) =
            ShelfDomainBuilder.buildGroups(
                localSeries = emptyList(), localChapters = emptyList(), serverItems = items,
                filter = ShelfFilter.ALL, serverReachable = true,
                titleMetadata = stored, categoryFilter = category, genreFilter = genre
            )

        val all = build().flatMap { it.books }
        assertEquals(3, all.size)
        assertEquals(ContentCategory.LIGHT_NOVEL, all.first { it.title.startsWith("86") }.metadata?.category)

        val manhwa = build(category = ContentCategory.MANHWA).flatMap { it.books }
        assertEquals(listOf("The Remarried Empress"), manhwa.map { it.title })

        val romance = build(genre = "romance").flatMap { it.books }
        assertEquals(listOf("The Remarried Empress"), romance.map { it.title })

        // A user retag moves BERSERK under Comic.
        val key = MetadataKeys.remoteSeries("BERSERK")
        val retagged = build(
            category = ContentCategory.COMIC,
            stored = mapOf(key to TitleMetadataModel(key, category = ContentCategory.COMIC, categoryUserSet = true))
        ).flatMap { it.books }
        assertEquals(listOf("BERSERK"), retagged.map { it.title })
    }
}

class PageLayoutTests {
    // Ratios (width / height) measured from cached pages of the real library.
    private val berserk = List(53) { if (it % 20 == 7) 1.43f else 0.68f }
    private val noragamiCh1 = List(71) { if (it % 25 == 3) 1.33f else 0.67f }
    private val theBreaker = List(33) { if (it == 12) 1.46f else 0.67f }
    private val remarriedEmpress = listOf(0.13f, 0.18f, 0.16f, 0.2f, 0.87f, 0.15f)

    @Test
    fun classify_printedPagesArePaged_evenInLongChapters() {
        assertEquals(PageLayout.PAGED, PageLayout.classify(berserk, berserk.size))
        assertEquals(PageLayout.PAGED, PageLayout.classify(noragamiCh1, noragamiCh1.size))
        assertEquals(PageLayout.PAGED, PageLayout.classify(theBreaker, theBreaker.size))
        assertEquals(PageLayout.PAGED, PageLayout.classify(List(140) { 1.4f }, 140))
    }

    @Test
    fun classify_tallOrSlicedStripsAreStrips() {
        assertEquals(PageLayout.STRIP, PageLayout.classify(remarriedEmpress, 19))
        assertEquals(PageLayout.STRIP, PageLayout.classify(List(140) { 0.55f }, 140))
        val unevenSlices = List(120) { 0.62f + (it % 5) * 0.04f }
        assertEquals(PageLayout.STRIP, PageLayout.classify(unevenSlices, unevenSlices.size))
        assertNull(PageLayout.classify(emptyList(), 0))
    }

    @Test
    fun pagedManhwaReadsRightToLeft_stripsScroll_comicsStayLeftToRight() {
        assertEquals(MangaDirection.RIGHT_TO_LEFT, ContentCategory.MANHWA.defaultDirectionFor(PageLayout.PAGED))
        assertEquals(MangaDirection.RIGHT_TO_LEFT, ContentCategory.MANHUA.defaultDirectionFor(PageLayout.PAGED))
        assertEquals(MangaDirection.TOP_TO_BOTTOM, ContentCategory.MANHWA.defaultDirectionFor(PageLayout.STRIP))
        assertEquals(MangaDirection.TOP_TO_BOTTOM, ContentCategory.MANGA.defaultDirectionFor(PageLayout.STRIP))
        assertEquals(MangaDirection.LEFT_TO_RIGHT, ContentCategory.COMIC.defaultDirectionFor(PageLayout.PAGED))
        assertEquals(MangaDirection.TOP_TO_BOTTOM, ContentCategory.MANHWA.defaultDirectionFor(null))
        assertEquals(MangaDirection.LEFT_TO_RIGHT, ContentCategory.LIGHT_NOVEL.defaultDirectionFor(PageLayout.STRIP))
    }

    @Test
    fun resolvedMetadata_usesLayout_butUserOverrideWins() {
        val key = "rs:breaker"
        val paged = TitleMetadataModel(key, autoCategory = ContentCategory.MANHWA, layout = PageLayout.PAGED)
        val r = ResolvedTitleMetadata.resolve(key, ContentCategory.MANHWA, emptyList(), paged)
        assertEquals(ContentCategory.MANHWA, r.category)
        assertEquals(MangaDirection.RIGHT_TO_LEFT, r.effectiveDirection)
        val overridden = ResolvedTitleMetadata.resolve(key, ContentCategory.MANHWA, emptyList(), paged.copy(directionOverride = MangaDirection.TOP_TO_BOTTOM))
        assertEquals(MangaDirection.TOP_TO_BOTTOM, overridden.effectiveDirection)
    }

    @Test
    fun recordingPolicy_oddChaptersDontFlipASeries() {
        assertTrue(TitleMetadataRepository.shouldRecordLayout(null, PageLayout.PAGED, 30))
        assertTrue(!TitleMetadataRepository.shouldRecordLayout(null, PageLayout.PAGED, 3))
        assertTrue(!TitleMetadataRepository.shouldRecordLayout(PageLayout.STRIP, PageLayout.PAGED, 40))
        assertTrue(TitleMetadataRepository.shouldRecordLayout(PageLayout.PAGED, PageLayout.STRIP, 2))
        assertTrue(!TitleMetadataRepository.shouldRecordLayout(PageLayout.STRIP, PageLayout.STRIP, 40))
    }
}

class EpubChapterCountTests {
    private fun epub(title: String, chapters: Int) = ServerItemModel(
        id = title, library = ServerLibrary.BOOKS, kind = MediaType.BOOK, relPath = "$title/$title.epub",
        title = title, format = "epub", seriesId = title, seriesName = title, streamPageCount = chapters
    )

    @Test
    fun streamedChapterCount_separatesWebNovelsFromShortStoryCollections() {
        fun cat(t: String, n: Int) = MediaClassifier.classify(MediaClassifier.forRemoteSeries(t, listOf(epub(t, n)))).category
        assertEquals(ContentCategory.WEB_NOVEL, cat("Some Long Serial", 400))
        assertEquals(ContentCategory.LIGHT_NOVEL, cat("7th Time Loop Short Stories", 61))
        assertEquals(ContentCategory.BOOK, cat("A Quiet Novel", 40))
    }
}

class ShelfTypeChipTests {
    @Test
    fun eachLibraryTabOffersItsOwnTypes() {
        assertEquals(
            listOf(ContentCategory.BOOK, ContentCategory.LIGHT_NOVEL, ContentCategory.WEB_NOVEL),
            ShelfFilter.BOOKS.categories()
        )
        assertEquals(
            listOf(ContentCategory.MANGA, ContentCategory.MANHWA, ContentCategory.MANHUA, ContentCategory.COMIC),
            ShelfFilter.MANGA.categories()
        )
        assertEquals(ContentCategory.entries, ShelfFilter.ALL.categories())
    }
}
