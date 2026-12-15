package com.paper.reader

import com.paper.reader.core.covers.CoverHttp
import com.paper.reader.core.covers.CoverLookupBusyException
import com.paper.reader.core.covers.CoverQueries
import com.paper.reader.core.covers.CoverTitleMatcher
import com.paper.reader.core.covers.HttpReply
import com.paper.reader.core.covers.OnlineCoverLookup
import com.paper.reader.core.covers.OnlineCoverParsers
import com.paper.reader.core.covers.OnlineCoverProvider
import com.paper.reader.core.covers.OnlineCoverTarget
import com.paper.reader.core.covers.OnlineCoverTargets
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.storage.ImportCandidate
import com.paper.reader.core.storage.LocalImportPlanner
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineCoversAndLocalImportTests {

    // --- Matching ---------------------------------------------------------------------------

    @Test
    fun titleMatching_isStrictButIgnoresPunctuationAndArticles() {
        assertEquals(1f, CoverTitleMatcher.score("The Final Empire", "Final Empire"), 0f)
        assertEquals(1f, CoverTitleMatcher.score("SPY×FAMILY", "Spy x Family"), 0f)
        assertEquals(1f, CoverTitleMatcher.score("Pokémon Adventures", "Pokemon Adventures"), 0f)
        assertEquals(1f, CoverTitleMatcher.score("Kaguya-sama: Love Is War", "Kaguya sama Love is War"), 0f)
        // Another series that merely contains the word must not match.
        assertTrue(CoverTitleMatcher.score("Berserk", "Boushoku no Berserk") < CoverTitleMatcher.SERIES_THRESHOLD)
        // A "Series: Subtitle" match is good enough for books, not for manga.
        val part = CoverTitleMatcher.score("The Final Empire", "Mistborn: The Final Empire")
        assertTrue(part >= CoverTitleMatcher.BOOK_THRESHOLD && part < CoverTitleMatcher.SERIES_THRESHOLD)
    }

    @Test
    fun authorMatching_usesSurnameAndPassesWhenUnknown() {
        assertTrue(CoverTitleMatcher.authorMatches("Brandon Sanderson", listOf("Sanderson, Brandon")))
        assertFalse(CoverTitleMatcher.authorMatches("Brandon Sanderson", listOf("Robert Jordan")))
        assertTrue(CoverTitleMatcher.authorMatches(null, listOf("Robert Jordan")))
        assertTrue(CoverTitleMatcher.authorMatches("Brandon Sanderson", emptyList()))
    }

    @Test
    fun seriesStem_stripsVolumeChapterAndSubtitle() {
        assertEquals("Berserk", CoverQueries.seriesStem("Berserk v01 - The Black Swordsman.cbz"))
        assertEquals("One Piece", CoverQueries.seriesStem("One Piece 001"))
        assertEquals("Chainsaw Man", CoverQueries.seriesStem("[Group] Chainsaw Man Chapter 12 (2020)"))
        assertEquals("Mistborn", CoverQueries.seriesStem("Mistborn 1 - The Final Empire"))
        assertEquals("Solo Leveling", CoverQueries.seriesStem("Solo_Leveling_Vol.3"))
        assertEquals("", CoverQueries.seriesStem("Vol 1"))
    }

    @Test
    fun bookQueries_tryAuthorDashTitleFileNames() {
        val queries = CoverQueries.bookQueries("Brandon Sanderson - The Final Empire (2006) [epub]", null)
        assertTrue(queries.contains("The Final Empire" to "Brandon Sanderson"))
        assertEquals(listOf("Dune" to "Frank Herbert"), CoverQueries.bookQueries("Dune", "Frank Herbert"))
    }

    // --- Parsers ----------------------------------------------------------------------------

    @Test
    fun parsers_readRecordedProviderResponses() {
        val ol = OnlineCoverParsers.parseOpenLibrary(OPEN_LIBRARY_FINAL_EMPIRE)
        assertEquals(1, ol.size) // the result without cover_i is dropped
        assertEquals("https://covers.openlibrary.org/b/id/14658160-L.jpg?default=false", ol[0].imageUrl)
        assertEquals(listOf("Brandon Sanderson"), ol[0].authors)

        val md = OnlineCoverParsers.parseMangaDexSearch(MANGADEX_BERSERK)
        assertEquals("801513ba", md[0].sourceId)
        assertTrue("Berserk" in md[0].titles && "ベルセルク" in md[0].titles)
        assertEquals("https://uploads.mangadex.org/covers/801513ba/cover.jpg", md[0].imageUrl)
        assertEquals("ja", md[0].origin)

        val volumes = OnlineCoverParsers.parseMangaDexVolumeCovers(MANGADEX_COVERS, originalLanguage = "ja")
        assertEquals(mapOf("1" to "v1-ja.jpg", "2" to "v2-en.jpg"), volumes)

        val chapters = OnlineCoverParsers.parseMangaDexAggregate(MANGADEX_AGGREGATE)
        assertEquals("1", chapters["1"])
        assertEquals("1", chapters["2.5"])
        assertEquals("2", chapters["3"])
        assertNull(chapters["99"]) // chapters in "none" have no volume

        val al = OnlineCoverParsers.parseAniList(ANILIST_SOLO)
        assertEquals(OnlineCoverProvider.ANILIST, al[0].provider)
        assertTrue("Solo Leveling" in al[0].titles)
        assertEquals("KR", al[0].origin)
    }

    // --- Lookup chain -----------------------------------------------------------------------

    private class FakeHttp(private val routes: Map<String, String>) : CoverHttp {
        val calls = mutableListOf<String>()
        override suspend fun get(url: String): HttpReply {
            calls.add(url)
            val body = routes.entries.firstOrNull { url.contains(it.key) }?.value ?: return HttpReply(404, null)
            return HttpReply(200, body.toByteArray())
        }
        override suspend fun postJson(url: String, body: String): HttpReply = get(url)
    }

    @Test
    fun lookup_findsBookAndRejectsWrongAuthor() = runTest {
        val http = FakeHttp(mapOf("openlibrary.org/search.json" to OPEN_LIBRARY_FINAL_EMPIRE))
        val lookup = OnlineCoverLookup(http)
        val found = lookup.findBook("The Final Empire", "Brandon Sanderson", ContentCategory.BOOK)
        assertNotNull(found)
        assertEquals(OnlineCoverProvider.OPEN_LIBRARY, found!!.provider)
        assertNull(lookup.findBook("The Final Empire", "Robert Jordan", ContentCategory.BOOK))
    }

    @Test
    fun lookup_mangaSeriesBringsVolumeCoversAndChapterMap() = runTest {
        val http = FakeHttp(
            mapOf(
                "api.mangadex.org/manga?" to MANGADEX_BERSERK,
                "api.mangadex.org/cover?" to MANGADEX_COVERS,
                "/aggregate" to MANGADEX_AGGREGATE
            )
        )
        val covers = OnlineCoverLookup(http).findSeries("Berserk", ContentCategory.MANGA, wantVolumes = true)
        assertNotNull(covers)
        assertEquals("https://uploads.mangadex.org/covers/801513ba/v2-en.jpg", covers!!.volumeImageUrls["2"])
        assertEquals("2", covers.chapterVolumes["3"])
        // AniList is not asked when MangaDex matched.
        assertFalse(http.calls.any { it.contains("anilist") })
    }

    @Test
    fun lookup_fallsBackToAniListForManhwa() = runTest {
        val http = FakeHttp(mapOf("api.mangadex.org/manga?" to """{"data":[]}""", "graphql.anilist.co" to ANILIST_SOLO))
        val covers = OnlineCoverLookup(http).findSeries("Solo Leveling", ContentCategory.MANHWA, wantVolumes = true)
        assertEquals(OnlineCoverProvider.ANILIST, covers?.series?.provider)
        assertTrue(covers!!.series.imageUrl.endsWith("bx105398.jpg"))
    }

    @Test
    fun lookup_offlineOrBusyIsAnErrorNotAMissingCover() = runTest {
        val offline = object : CoverHttp {
            override suspend fun get(url: String): HttpReply = throw java.io.IOException("offline")
            override suspend fun postJson(url: String, body: String): HttpReply = get(url)
        }
        val offlineError = runCatching { OnlineCoverLookup(offline).findSeries("Berserk", ContentCategory.MANGA, true) }
        assertTrue(offlineError.exceptionOrNull() is java.io.IOException)

        val busy = object : CoverHttp {
            override suspend fun get(url: String) = HttpReply(503, null)
            override suspend fun postJson(url: String, body: String) = HttpReply(429, null)
        }
        val busyError = runCatching { OnlineCoverLookup(busy).findBook("Dune", "Frank Herbert", ContentCategory.BOOK) }
        assertTrue(busyError.exceptionOrNull() is CoverLookupBusyException)

        // A plain "not found" is still just no match.
        assertNull(OnlineCoverLookup(FakeHttp(emptyMap())).findBook("Dune", "Frank Herbert", ContentCategory.BOOK))
    }

    // --- Local import planning --------------------------------------------------------------

    private fun files(vararg paths: String): List<ImportCandidate> = paths.mapIndexed { i, path ->
        val parts = path.split('/')
        ImportCandidate(i, parts.last(), parts.dropLast(1))
    }

    @Test
    fun planner_folderOfChapterFoldersBecomesSeries() {
        val plan = LocalImportPlanner.plan(
            files("Ch 2/001.jpg", "Ch 2/002.jpg", "Ch 10/001.jpg", "Ch 1/002.png", "Ch 1/001.png", "Ch 1/ComicInfo.xml", ".DS_Store"),
            rootName = "Berserk"
        )
        assertEquals(1, plan.series.size)
        val series = plan.series.single()
        assertEquals("Berserk", series.title)
        assertEquals(listOf("Ch 1", "Ch 2", "Ch 10"), series.chapters.map { it.title })
        assertTrue(series.chapters.all { it.kind == ChapterKind.IMAGES })
        assertEquals(listOf(4, 3), series.chapters.first().files) // pages in natural order
        assertTrue(plan.standalone.isEmpty())
        assertTrue(plan.skipped.isEmpty()) // sidecars and hidden files are ignored quietly
    }

    @Test
    fun planner_libraryFolderSplitsIntoSeriesAndBooks() {
        val plan = LocalImportPlanner.plan(
            files(
                "Manga/Akira/Akira v01.cbz", "Manga/Akira/Akira v02.cbz",
                "Manga/Solo Leveling/c001.cbz", "Manga/Solo Leveling/c002.cbz",
                "Books/Dune.epub", "Books/Mistborn 1 - The Final Empire.epub", "Books/Mistborn 2 - The Well of Ascension.epub",
                "Books/Old.mobi", "Comics/One Shot.cbz"
            ),
            rootName = "Library"
        )
        assertEquals(listOf("Akira", "Mistborn", "Solo Leveling"), plan.series.map { it.title })
        assertEquals(listOf("Dune", "One Shot"), plan.standalone.map { it.title })
        assertEquals(1, plan.skipped.size)
        assertTrue(plan.skipped.single().startsWith("Old.mobi"))
    }

    @Test
    fun planner_pickedFilesGroupBySeriesName_andNoGroupingIntoExistingSeries() {
        val picked = files("Berserk v02.cbz", "Berserk v01.cbz", "Dune.epub", "p1.jpg", "p2.jpg")
        val plan = LocalImportPlanner.plan(picked)
        assertEquals("Berserk", plan.series.single().title)
        assertEquals(listOf("Berserk v01", "Berserk v02"), plan.series.single().chapters.map { it.title })
        assertEquals(setOf("Dune", "p1"), plan.standalone.map { it.title }.toSet()) // images make one set

        val flat = LocalImportPlanner.plan(picked, groupIntoSeries = false)
        assertTrue(flat.series.isEmpty())
        assertEquals(4, flat.chapterCount)
    }

    // --- Targets ----------------------------------------------------------------------------

    @Test
    fun targets_oneSeriesTargetWithChapterRefsAndBooksByItem() {
        val items = listOf(
            serverItem("m1", "manga/Berserk/c1.cbz", "Berserk Ch. 1", MediaType.COMIC, seriesId = "berserk", seriesName = "Berserk", number = 1.0, numberType = "chapter"),
            serverItem("m2", "manga/Berserk/v2.cbz", "Berserk Vol. 2", MediaType.COMIC, seriesId = "berserk", seriesName = "Berserk", number = 2.0, numberType = "volume"),
            serverItem("b1", "books/dune.epub", "Dune", MediaType.BOOK, author = "Frank Herbert")
        )
        val local = ChapterModel(
            id = "loc1", title = "Akira v03", sortOrder = 0, kind = ChapterKind.CBZ, fileNames = listOf("a.cbz"),
            lastPosition = 0, pageCount = 10, lastOpenedEpochMillis = null, addedAtEpochMillis = 0, mediaType = MediaType.COMIC
        )
        val targets = OnlineCoverTargets.build(emptyList<SeriesModel>(), listOf(local), items, emptyMap())

        val series = targets.filterIsInstance<OnlineCoverTarget.Series>().first { it.key == "ms:berserk" }
        assertEquals("Berserk", series.title)
        val refs = series.chapters.associateBy { it.key }
        assertEquals("1", refs.getValue("s:m1").chapter)
        assertNull(refs.getValue("s:m1").volume)
        assertEquals("2", refs.getValue("s:m2").volume)

        val book = targets.filterIsInstance<OnlineCoverTarget.Book>().single()
        assertEquals("s:b1", book.key)
        assertEquals("Frank Herbert", book.author)

        val lone = targets.filterIsInstance<OnlineCoverTarget.Series>().first { it.key == null }
        assertEquals("Akira", lone.title)
        assertEquals("3", lone.chapters.single().volume)
        assertTrue(lone.chaptersFallBackToSeries)
    }

    private fun serverItem(
        id: String, relPath: String, title: String, kind: MediaType,
        seriesId: String? = null, seriesName: String? = null, number: Double? = null,
        numberType: String? = null, author: String? = null
    ) = ServerItemModel(
        id = id,
        library = if (kind == MediaType.COMIC) ServerLibrary.MANGA else ServerLibrary.BOOKS,
        kind = kind, relPath = relPath, title = title, author = author,
        format = if (kind == MediaType.COMIC) "cbz" else "epub",
        seriesId = seriesId, seriesName = seriesName, number = number, numberType = numberType
    )

    private companion object {
        val OPEN_LIBRARY_FINAL_EMPIRE = """
            {"numFound":2,"docs":[
              {"author_name":["Brandon Sanderson"],"cover_i":14658160,"edition_count":45,"key":"/works/OL5738148W","title":"The Final Empire"},
              {"author_name":["Brandon Sanderson"],"edition_count":1,"key":"/works/OL1W","title":"The Final Empire (Box Set)"}
            ]}
        """.trimIndent()

        val MANGADEX_BERSERK = """
            {"result":"ok","data":[
              {"id":"801513ba","type":"manga","attributes":{"title":{"ja-ro":"Berserk"},
                "altTitles":[{"ja":"ベルセルク"},{"en":"Berserk"}],"originalLanguage":"ja"},
               "relationships":[{"id":"a1","type":"author"},{"id":"c1","type":"cover_art","attributes":{"fileName":"cover.jpg","volume":"41"}}]},
              {"id":"30196491","type":"manga","attributes":{"title":{"ja-ro":"Boushoku no Berserk"},"altTitles":[],"originalLanguage":"ja"},
               "relationships":[{"id":"c2","type":"cover_art","attributes":{"fileName":"other.jpg"}}]}
            ]}
        """.trimIndent()

        val MANGADEX_COVERS = """
            {"result":"ok","data":[
              {"attributes":{"volume":"1","fileName":"v1-uk.jpg","locale":"uk"}},
              {"attributes":{"volume":"01","fileName":"v1-ja.jpg","locale":"ja"}},
              {"attributes":{"volume":"2","fileName":"v2-it.jpg","locale":"it"}},
              {"attributes":{"volume":"2","fileName":"v2-en.jpg","locale":"en"}},
              {"attributes":{"volume":null,"fileName":"nv.jpg","locale":"ja"}}
            ],"limit":100,"offset":0,"total":5}
        """.trimIndent()

        val MANGADEX_AGGREGATE = """
            {"result":"ok","volumes":{
              "none":{"volume":"none","count":1,"chapters":{"99":{"chapter":"99","id":"x"}}},
              "2":{"volume":"2","count":1,"chapters":[{"chapter":"3","id":"c3"}]},
              "1":{"volume":"1","count":2,"chapters":{"1":{"chapter":"1","id":"c1"},"2.5":{"chapter":"2.5","id":"c2"}}}
            }}
        """.trimIndent()

        val ANILIST_SOLO = """
            {"data":{"Page":{"media":[
              {"id":105398,"format":"MANGA","countryOfOrigin":"KR","popularity":200000,"synonyms":["I Level Up Alone"],
               "title":{"romaji":"Na Honjaman Level Up","english":"Solo Leveling","native":"나 혼자만 레벨업"},
               "coverImage":{"extraLarge":"https://s4.anilist.co/file/anilistcdn/media/manga/cover/large/bx105398.jpg"}},
              {"id":201652,"format":"NOVEL","countryOfOrigin":"KR","popularity":100,"synonyms":[],
               "title":{"romaji":"Na Honjaman Level Up","english":"Solo Leveling","native":null},
               "coverImage":{"extraLarge":"https://example.com/novel.jpg"}}
            ]}}}
        """.trimIndent()
    }
}
