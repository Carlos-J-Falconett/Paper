package com.paper.reader

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.paper.reader.core.database.SourceItemRefDao
import com.paper.reader.core.database.SourceItemRefEntity
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.CoverFetchResult
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.sources.ExternalCatalogMapper
import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.ExternalIds
import com.paper.reader.core.sources.ExternalSourceManager
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnectors
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.SourceType
import com.paper.reader.core.sources.TitleNumbers
import com.paper.reader.core.sources.connectors.AudiobookshelfConnector
import com.paper.reader.core.sources.connectors.OpdsConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

/** Fake server answering by path; records every request for header checks. */
private class FakeServer {
    val server = MockWebServer()
    val routes = LinkedHashMap<String, (RecordedRequest) -> MockResponse>()
    val requests = mutableListOf<RecordedRequest>()

    fun json(path: String, body: String) {
        routes[path] = { MockResponse().setHeader("Content-Type", "application/json").setBody(body) }
    }

    fun xml(path: String, body: String, code: Int = 200) {
        routes[path] = { MockResponse().setResponseCode(code).setHeader("Content-Type", "application/xml").setBody(body) }
    }

    fun bytes(path: String, data: ByteArray) {
        routes[path] = { MockResponse().setBody(Buffer().write(data)) }
    }

    fun start(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                val path = request.path.orEmpty()
                val route = routes[path] ?: routes[path.substringBefore('?')]
                return route?.invoke(request) ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        return server.url("/").toString().trimEnd('/')
    }

    fun requestsTo(prefix: String) = synchronized(requests) { requests.filter { it.path.orEmpty().startsWith(prefix) } }
}

class ExternalSourceTests {
    private lateinit var fake: FakeServer
    private lateinit var base: String
    private val transport = SourceTransport(OkHttpClient())

    @Before
    fun setUp() {
        fake = FakeServer()
    }

    @After
    fun tearDown() {
        runCatching { fake.server.shutdown() }
    }

    private fun account(type: SourceType, user: String = "", url: String = base) =
        SourceAccount(id = "acc1", type = type.wireName, name = type.displayName, baseUrl = url, username = user)

    // ---- Komga ------------------------------------------------------------------------------

    @Test
    fun komgaListsBooksWithSeriesPagesAndApiKey() = runBlocking {
        fake.json("/api/v1/libraries", """[{"id":"L1","name":"Manga"},{"id":"L2","name":"Novels"}]""")
        fake.routes["/api/v1/series"] = { req ->
            val page = req.requestUrl!!.queryParameter("page")
            MockResponse().setBody(
                if (page == "0") """{"content":[{"id":"S1","libraryId":"L1","name":"berserk","metadata":{"title":"Berserk"}}],"last":false}"""
                else """{"content":[{"id":"S2","libraryId":"L2","name":"Mistborn","metadata":{"title":"Mistborn"}}],"last":true}"""
            )
        }
        fake.json(
            "/api/v1/books",
            """{"content":[
              {"id":"B1","seriesId":"S1","libraryId":"L1","name":"Berserk v01","url":"/x/Berserk v01.cbz","sizeBytes":1234,
               "media":{"status":"READY","mediaType":"application/zip","pagesCount":220,"mediaProfile":"DIVINA"},
               "metadata":{"title":"Volume 1","number":"1","numberSort":1.0,"authors":[{"name":"Kentaro Miura","role":"writer"}]}},
              {"id":"B2","seriesId":"S2","libraryId":"L2","name":"The Final Empire","url":"/y/final.epub","sizeBytes":999,
               "media":{"status":"READY","mediaType":"application/epub+zip","pagesCount":0,"mediaProfile":"EPUB"},
               "metadata":{"title":"The Final Empire","numberSort":1.0}},
              {"id":"B3","seriesId":"S1","libraryId":"L1","name":"broken","media":{"status":"ERROR"},"metadata":{}}
            ],"last":true}"""
        )
        fake.json("/api/v1/books/B1/pages", """[{"number":1,"width":800,"height":1200},{"number":2,"width":800,"height":1200}]""")
        base = fake.start()

        val connector = SourceConnectors.create(account(SourceType.KOMGA), "my-key", transport)
        assertEquals("2 libraries", connector.test())
        val entries = connector.fetchCatalog()
        assertEquals(listOf("B1", "B2"), entries.map { it.remoteId })
        val berserk = entries[0]
        assertEquals("Berserk", berserk.seriesName)
        assertEquals("cbz", berserk.format)
        assertEquals(220, berserk.pageCount)
        assertEquals("Kentaro Miura", berserk.author)
        assertEquals("$base/api/v1/books/B1/pages/{page1}", berserk.pageUrlTemplate)
        val novel = entries[1]
        assertEquals("epub", novel.format)
        assertNull("EPUB text is read from the file, not page images", novel.pageUrlTemplate)
        assertEquals(2, fake.requestsTo("/api/v1/series").size)
        assertTrue(fake.requestsTo("/api/v1/").all { it.getHeader("X-API-Key") == "my-key" })

        val sizes = connector.pageSizes("B1")!!
        assertEquals(1200, sizes[1].height)

        val snapshot = ExternalCatalogMapper.snapshot(account(SourceType.KOMGA), entries)
        assertEquals(ServerLibrary.MANGA.wireName, snapshot.items[0].library)
        assertEquals("pages", snapshot.items[0].read)
        assertEquals(ServerLibrary.BOOKS.wireName, snapshot.items[1].library)
        assertEquals("epub", snapshot.items[1].read)
    }

    @Test
    fun komgaUsesBasicAuthWithUsername() = runBlocking {
        fake.json("/api/v1/libraries", "[]")
        base = fake.start()
        SourceConnectors.create(account(SourceType.KOMGA, user = "me"), "pw", transport).test()
        assertTrue(fake.requests.single().getHeader("Authorization")!!.startsWith("Basic "))
        assertNull(fake.requests.single().getHeader("X-API-Key"))
    }

    @Test
    fun rejectedSignInIsReportedForTheServerNotPapersOwn() = runBlocking {
        fake.routes["/api/v1/libraries"] = { MockResponse().setResponseCode(401) }
        base = fake.start()
        try {
            SourceConnectors.create(account(SourceType.KOMGA), "bad", transport).test()
            fail("expected an error")
        } catch (e: ServerException.SourceUnavailable) {
            assertTrue(e.unauthorized)
            assertFalse(e.affectsGlobalReachability)
            assertEquals("acc1", e.accountId)
        }
    }

    // ---- OPDS / Kavita ----------------------------------------------------------------------

    private fun feed(title: String, entries: String, next: String? = null) = """<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:pse="http://vaemendis.net/opds-pse/ns" xmlns:opds="http://opds-spec.org/2010/catalog">
  <title>$title</title>
  ${next?.let { """<link rel="next" href="$it" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>""" } ?: ""}
  $entries
</feed>"""

    private fun nav(title: String, href: String) = """<entry><title>$title</title><id>$href</id>
  <link rel="subsection" href="$href" type="application/atom+xml;profile=opds-catalog;kind=navigation"/></entry>"""

    @Test
    fun kavitaWalksLibrariesSeriesAndStreamsPages() = runBlocking {
        val root = "/api/opds/KEY"
        fake.xml(
            root,
            feed("Kavita", nav("On Deck", "$root/on-deck") + nav("Libraries", "$root/libraries") + nav("Want To Read", "$root/want"))
        )
        fake.xml("$root/libraries", feed("Libraries", nav("Manga", "$root/libraries/1")))
        fake.xml("$root/libraries/1", feed("Manga", nav("Solo Leveling", "$root/series/7")))
        val chapter = { n: Int ->
            """<entry><title>Chapter $n</title><id>kavita-ch-$n</id><author><name>Chugong</name></author>
  <link rel="http://opds-spec.org/image" href="$root/image?chapterId=$n"/>
  <link rel="http://opds-spec.org/acquisition" href="$root/download/$n" type="application/zip" length="4096"/>
  <link rel="http://vaemendis.net/opds-pse/stream" type="image/jpeg" pse:count="${40 + n}"
        href="$root/image?chapterId=$n&amp;pageNumber={pageNumber}&amp;maxWidth={maxWidth}"/></entry>"""
        }
        fake.xml("$root/series/7", feed("Solo Leveling", chapter(1), next = "$root/series/7?page=2"))
        fake.routes["$root/series/7"] = { req ->
            val body = if (req.requestUrl!!.queryParameter("page") == "2") feed("Solo Leveling", chapter(2))
            else feed("Solo Leveling", chapter(1), next = "$root/series/7?page=2")
            MockResponse().setBody(body)
        }
        base = fake.start()

        val connector = SourceConnectors.create(account(SourceType.KAVITA), "KEY", transport)
        assertEquals("Catalog “Kavita”", connector.test())
        val entries = connector.fetchCatalog()
        assertEquals(listOf("kavita-ch-1", "kavita-ch-2"), entries.map { it.remoteId })
        val ch1 = entries[0]
        assertEquals("Solo Leveling", ch1.seriesName)
        assertEquals(1.0, ch1.number)
        assertEquals("cbz", ch1.format)
        assertEquals(41, ch1.pageCount)
        assertEquals(4096L, ch1.size)
        assertEquals("$base$root/image?chapterId=1&pageNumber={page0}&maxWidth={width}", ch1.pageUrlTemplate)
        assertEquals(listOf("Manga"), ch1.shelfNames)
        assertTrue("facets like On Deck are skipped", fake.requestsTo("$root/on-deck").isEmpty())
        assertTrue(fake.requestsTo("$root/want").isEmpty())
    }

    @Test
    fun calibreCatalogReadsSeriesFromContentAndKeepsStandaloneBooks() = runBlocking {
        fake.xml(
            "/opds",
            feed("calibre", nav("By Newest", "/opds/new") + nav("By Title", "/opds/title") + nav("By Author", "/opds/author"))
        )
        val book = { id: String, title: String, content: String ->
            """<entry><title>$title</title><id>urn:uuid:$id</id>
  <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">$content</div></content>
  <link rel="http://opds-spec.org/acquisition" href="/get/epub/$id" type="application/epub+zip"/>
  <link rel="http://opds-spec.org/acquisition" href="/get/pdf/$id" type="application/pdf"/>
  <link rel="http://opds-spec.org/image/thumbnail" href="/thumb/$id"/></entry>"""
        }
        fake.xml(
            "/opds/title",
            feed(
                "By Title",
                book("1", "The Well of Ascension", "SERIES: Mistborn [2]<br/>TAGS: Fantasy") +
                    book("2", "Piranesi", "TAGS: Fantasy")
            )
        )
        base = fake.start()
        val entries = SourceConnectors.create(account(SourceType.OPDS, url = "$base/opds"), "", transport).fetchCatalog()
        assertEquals(2, entries.size)
        val well = entries.first { it.remoteId == "urn:uuid:1" }
        assertEquals("Mistborn", well.seriesName)
        assertEquals(2.0, well.number)
        assertEquals("epub", well.format)
        assertEquals("$base/get/epub/1", well.fileUrl)
        assertEquals("$base/thumb/1", well.coverUrl)
        assertNull(entries.first { it.remoteId == "urn:uuid:2" }.seriesName)
        assertTrue(fake.requestsTo("/opds/author").isEmpty())
        assertTrue(fake.requestsTo("/opds/new").isEmpty())
        assertNull("no username → no auth header", fake.requests.first().getHeader("Authorization"))
    }

    @Test
    fun nonOpdsResponseIsAClearError() = runBlocking {
        fake.xml("/opds", "<html><body>Login</body></html>")
        base = fake.start()
        try {
            SourceConnectors.create(account(SourceType.OPDS, url = "$base/opds"), "", transport).test()
            fail("expected an error")
        } catch (e: ServerException.InvalidResponse) {
            assertTrue(e.message!!.contains("OPDS"))
        }
    }

    // ---- Jellyfin / Emby --------------------------------------------------------------------

    @Test
    fun jellyfinSignsInAndListsBooksWithFolderSeries() = runBlocking {
        fake.json("/Users/AuthenticateByName", """{"AccessToken":"tok","User":{"Id":"U1"}}""")
        fake.json("/Users/U1/Views", """{"Items":[{"Id":"LIB","Name":"Books","CollectionType":"books"},{"Id":"M","Name":"Movies","CollectionType":"movies"}]}""")
        fake.routes["/Items"] = { req ->
            val body = when (req.requestUrl!!.queryParameter("IncludeItemTypes")) {
                "Folder" -> """{"Items":[{"Id":"F1","Name":"Dune Chronicles","ParentId":"LIB"}],"TotalRecordCount":1}"""
                else -> """{"Items":[
                    {"Id":"I1","Name":"Dune","Path":"/books/Dune Chronicles/Dune.epub","ParentId":"F1","MediaSources":[{"Size":5000,"Container":"epub"}]},
                    {"Id":"I2","Name":"Saga Vol. 1","Path":"/books/Saga Vol. 1.cbz","ParentId":"LIB","MediaSources":[{"Size":7000}]}
                  ],"TotalRecordCount":2}"""
            }
            MockResponse().setBody(body)
        }
        base = fake.start()
        val connector = SourceConnectors.create(account(SourceType.JELLYFIN, user = "me"), "pw", transport)
        assertEquals("Books libraries: Books", connector.test())
        val entries = connector.fetchCatalog()
        val dune = entries.first { it.remoteId == "I1" }
        assertEquals("Dune Chronicles", dune.seriesName)
        assertEquals("epub", dune.format)
        assertEquals(5000L, dune.size)
        assertEquals("$base/Items/I1/Download", dune.fileUrl)
        val saga = entries.first { it.remoteId == "I2" }
        assertNull("books at the library root stand alone", saga.seriesName)
        assertEquals("cbz", saga.format)
        assertEquals(1.0, saga.volume)
        val itemCall = fake.requestsTo("/Items").first()
        assertEquals("U1", itemCall.requestUrl!!.queryParameter("userId"))
        assertTrue(itemCall.getHeader("Authorization")!!.contains("Token=\"tok\""))
        assertEquals("tok", itemCall.getHeader("X-Emby-Token"))
        assertEquals("only one sign-in for the whole sync", 1, fake.requestsTo("/Users/AuthenticateByName").size)

        val snapshot = ExternalCatalogMapper.snapshot(account(SourceType.JELLYFIN), entries)
        val sagaRow = snapshot.items.first { it.id.endsWith(":I2") }
        assertEquals(ServerLibrary.MANGA.wireName, sagaRow.library)
        assertNull("CBZ files without page images download first", sagaRow.read)
    }

    // ---- Plex -------------------------------------------------------------------------------

    @Test
    fun plexReadsPhotoAlbumsAsSeriesAndChapters() = runBlocking {
        fake.json("/library/sections", """{"MediaContainer":{"Directory":[{"key":"3","title":"Comics","type":"photo"},{"key":"1","title":"Movies","type":"movie"}]}}""")
        fake.json(
            "/library/sections/3/all",
            """{"MediaContainer":{"Metadata":[{"ratingKey":"100","key":"/library/metadata/100/children","title":"One Piece","thumb":"/library/metadata/100/thumb/1"}]}}"""
        )
        fake.json(
            "/library/metadata/100/children",
            """{"MediaContainer":{"Metadata":[
              {"ratingKey":"101","key":"/library/metadata/101/children","title":"Chapter 2"},
              {"ratingKey":"102","key":"/library/metadata/102/children","title":"Chapter 1"}
            ]}}"""
        )
        val photos = { prefix: Int ->
            """{"MediaContainer":{"Metadata":[
              {"ratingKey":"${prefix}2","type":"photo","title":"p10","Media":[{"width":700,"height":1000,"Part":[{"key":"/library/parts/${prefix}2/file.jpg","file":"/c/10.jpg","size":300}]}]},
              {"ratingKey":"${prefix}1","type":"photo","title":"p2","Media":[{"width":700,"height":1000,"Part":[{"key":"/library/parts/${prefix}1/file.jpg","file":"/c/2.jpg","size":200}]}]}
            ]}}"""
        }
        fake.json("/library/metadata/101/children", photos(5))
        fake.json("/library/metadata/102/children", photos(6))
        base = fake.start()

        val connector = SourceConnectors.create(account(SourceType.PLEX), "plex-token", transport)
        assertEquals("Photos libraries: Comics", connector.test())
        val entries = connector.fetchCatalog().sortedBy { it.number }
        assertEquals(listOf("Chapter 1", "Chapter 2"), entries.map { it.title })
        val ch1 = entries[0]
        assertEquals("One Piece", ch1.seriesName)
        assertEquals("album:100", ch1.seriesRemoteId)
        assertEquals("images", ch1.format)
        assertEquals("pages sort naturally by file name", "$base/library/parts/61/file.jpg", ch1.pages!![0].url)
        assertEquals(1000, ch1.pages!![0].height)
        assertEquals(500L, ch1.size)
        assertTrue(fake.requests.all { it.getHeader("X-Plex-Token") == "plex-token" })
        assertTrue(fake.requests.all { it.getHeader("Accept") == "application/json" })
    }

    @Test
    fun plexFindsTheServerThroughPlexTvWhenNoAddressIsGiven() = runBlocking {
        val plexTv = FakeServer()
        plexTv.json("/api/v2/users/signin", """{"authToken":"account-token"}""")
        fake.json("/library/sections", """{"MediaContainer":{"Directory":[]}}""")
        base = fake.start()
        plexTv.json(
            "/api/v2/resources",
            """[{"name":"Player","provides":"player","connections":[]},
                {"name":"Home","provides":"server","accessToken":"server-token","connections":[
                  {"uri":"http://10.0.0.2:32400","protocol":"http","local":true},
                  {"uri":"$base","protocol":"https","local":true}]}]"""
        )
        val plexTvBase = plexTv.start()
        try {
            val manager = SourceConnectors.create(account(SourceType.PLEX, user = "me@example.com", url = ""), "pw", transport, plexTvBase)
            assertEquals("Signed in, but there's no Photos library to read comics from", manager.test())
            assertEquals(base, manager.resolvedBaseUrl)
            assertEquals("server-token", fake.requests.single().getHeader("X-Plex-Token"))
            val signIn = plexTv.requestsTo("/api/v2/users/signin").single()
            assertTrue(signIn.body.readUtf8().contains("login=me%40example.com"))
        } finally {
            plexTv.server.shutdown()
        }
    }

    // ---- Audiobookshelf ---------------------------------------------------------------------

    @Test
    fun audiobookshelfListsOnlyItemsWithEbooks() = runBlocking {
        fake.json("/login", """{"user":{"id":"u","token":"legacy","accessToken":"abs-token"}}""")
        fake.json("/api/libraries", """{"libraries":[{"id":"lib1","name":"Books","mediaType":"book"},{"id":"pod","name":"Podcasts","mediaType":"podcast"}]}""")
        fake.json(
            "/api/libraries/lib1/items",
            """{"results":[
              {"id":"a1","media":{"ebookFormat":"epub","metadata":{"title":"Mistborn","authorName":"Brandon Sanderson","seriesName":"Mistborn #1, Cosmere #3"}}},
              {"id":"a2","media":{"metadata":{"title":"Audio only"}}}
            ],"total":2}"""
        )
        base = fake.start()
        val entries = SourceConnectors.create(account(SourceType.AUDIOBOOKSHELF, user = "me"), "pw", transport).fetchCatalog()
        val book = entries.single()
        assertEquals("Mistborn", book.seriesName)
        assertEquals(1.0, book.number)
        assertEquals("Brandon Sanderson", book.author)
        assertEquals("$base/api/items/a1/ebook", book.fileUrl)
        assertTrue(fake.requestsTo("/api/").all { it.getHeader("Authorization") == "Bearer abs-token" })
        assertEquals("Stormlight Archive" to 2.5, AudiobookshelfConnector.splitSeries("Stormlight Archive #2.5"))
        assertEquals("Solo" to null, AudiobookshelfConnector.splitSeries("Solo"))
    }

    // ---- WebDAV -----------------------------------------------------------------------------

    private fun multistatus(vararg responses: Pair<String, Long?>) = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:">${responses.joinToString("") { (href, size) ->
        """<d:response><d:href>$href</d:href><d:propstat><d:prop>${
            if (size == null) "<d:resourcetype><d:collection/></d:resourcetype>" else "<d:resourcetype/><d:getcontentlength>$size</d:getcontentlength>"
        }</d:prop></d:propstat></d:response>"""
    }}</d:multistatus>"""

    @Test
    fun webDavWalksFoldersIntoSeries() = runBlocking {
        val root = "/dav/files/me/Library"
        fake.routes["$root/"] = { MockResponse().setResponseCode(207).setBody(multistatus("$root/" to null, "$root/Manga/" to null, "$root/Piranesi.epub" to 900L)) }
        fake.routes["$root/Manga/"] = { MockResponse().setResponseCode(207).setBody(multistatus("$root/Manga/" to null, "$root/Manga/Blame%21/" to null)) }
        fake.routes["$root/Manga/Blame%21/"] = {
            MockResponse().setResponseCode(207).setBody(
                multistatus("$root/Manga/Blame%21/" to null, "$root/Manga/Blame%21/Blame%21%20v02.cbz" to 2000L, "$root/Manga/Blame%21/notes.docx" to 5L)
            )
        }
        base = fake.start()
        val entries = SourceConnectors.create(account(SourceType.WEBDAV, user = "me", url = "$base$root"), "app-pw", transport).fetchCatalog()
        assertEquals(2, entries.size)
        val blame = entries.first { it.format == "cbz" }
        assertEquals("Blame!", blame.seriesName)
        assertEquals("Blame! v02", blame.title)
        assertEquals(2.0, blame.volume)
        assertEquals("Manga/Blame!/Blame! v02.cbz", blame.remoteId)
        assertTrue("Manga" in blame.shelfNames)
        assertNull(entries.first { it.format == "epub" }.seriesName)
        assertTrue(fake.requests.all { it.method == "PROPFIND" && it.getHeader("Depth") == "1" })
    }

    // ---- Mapping ----------------------------------------------------------------------------

    @Test
    fun mapperSortsTitlesIntoLibrariesAndReadModes() {
        val acc = SourceAccount("a", "opds", "Home Calibre", "https://x")
        fun e(format: String, shelf: String? = null, pages: Boolean = false, file: Boolean = true) = ExternalEntry(
            remoteId = "$format$shelf$pages$file", title = "T", format = format,
            fileUrl = if (file) "https://x/f" else null,
            pageUrlTemplate = if (pages) "https://x/p/{page0}" else null,
            shelfNames = listOfNotNull(shelf)
        )
        assertEquals(ServerLibrary.MANGA, ExternalCatalogMapper.libraryFor(e("cbz", "Books")))
        assertEquals(ServerLibrary.BOOKS, ExternalCatalogMapper.libraryFor(e("epub", "Manga")))
        assertEquals(ServerLibrary.MANGA, ExternalCatalogMapper.libraryFor(e("epub", "Manga", pages = true)))
        assertEquals(ServerLibrary.MANGA, ExternalCatalogMapper.libraryFor(e("pdf", "Comics")))
        assertEquals(ServerLibrary.BOOKS, ExternalCatalogMapper.libraryFor(e("pdf")))
        assertEquals("pages", ExternalCatalogMapper.readModeFor(e("cbr", pages = true), ServerLibrary.MANGA))
        assertEquals("epub", ExternalCatalogMapper.readModeFor(e("epub"), ServerLibrary.BOOKS))
        assertNull(ExternalCatalogMapper.readModeFor(e("cbz"), ServerLibrary.MANGA))
        assertNull(ExternalCatalogMapper.readModeFor(e("epub", file = false), ServerLibrary.BOOKS))

        val one = ExternalCatalogMapper.relPathFor(acc, ExternalEntry("1", "Ch: 1?", "cbz", seriesName = "A/B"))
        val two = ExternalCatalogMapper.relPathFor(acc, ExternalEntry("2", "Ch: 1?", "cbz", seriesName = "A/B"))
        assertTrue(one.startsWith("Home Calibre-a/A B/Ch 1"))
        assertTrue(one.endsWith(".cbz"))
        assertTrue("same names on different items never share a file", one != two)

        val snapshot = ExternalCatalogMapper.snapshot(acc, listOf(e("cbz"), e("cbz")))
        assertEquals("duplicate ids collapse", 1, snapshot.items.size)
        assertEquals(ExternalIds.item("a", "cbznullfalsetrue"), snapshot.items[0].id)
        assertEquals("a", ExternalIds.accountOf(snapshot.items[0].id))
        assertNull(ExternalIds.accountOf("plain-paper-id"))
    }

    @Test
    fun titleNumbersReadVolumesAndChapters() {
        assertEquals(TitleNumbers(3.0, 12.0, "chapter"), TitleNumbers.parse("Berserk Vol.3 Ch.12"))
        assertEquals(TitleNumbers(null, 105.5, "chapter"), TitleNumbers.parse("Chapter 105.5"))
        assertEquals(TitleNumbers(2.0, null, null), TitleNumbers.parse("Blame! v02.cbz"))
        assertEquals(TitleNumbers(null, 7.0, null), TitleNumbers.parse("Saga 007 (2012) [Digital].cbz"))
        assertEquals(TitleNumbers(null, null, null), TitleNumbers.parse("Piranesi"))
    }

    @Test
    fun calibreSeriesAndFormatsFromOpds() {
        assertEquals("Wheel of Time" to 3.0, OpdsConnector.calibreSeries("<p>Series: Wheel of Time [3]</p>"))
        assertEquals("cbz", OpdsConnector.formatForType("application/vnd.comicbook+zip", "x"))
        assertEquals("cbr", OpdsConnector.formatForType("application/x-cbr", "x"))
        assertEquals("pdf", OpdsConnector.formatForType(null, "https://h/book.PDF?x=1"))
    }

    // ---- Manager: reading and downloading through the router -------------------------------

    private class FakeRefDao : SourceItemRefDao {
        val rows = LinkedHashMap<String, SourceItemRefEntity>()
        override suspend fun getById(itemId: String) = rows[itemId]
        override suspend fun upsertAll(refs: List<SourceItemRefEntity>) { refs.forEach { rows[it.itemId] = it } }
        override suspend fun deleteByAccount(accountId: String) { rows.values.removeAll { it.accountId == accountId } }
        override suspend fun countByAccount(accountId: String) = rows.values.count { it.accountId == accountId }
    }

    @Test
    fun managerServesPagesCoversAndBuildsCbzDownloads() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9)
        fake.json("/library/sections", """{"MediaContainer":{"Directory":[]}}""")
        fake.bytes("/p/1.jpg", jpeg)
        fake.bytes("/p/2.png", png)
        fake.routes["/cover"] = { MockResponse().setResponseCode(404) }
        base = fake.start()

        val dir = Files.createTempDirectory("sources").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefs = PreferencesStore(PreferenceDataStoreFactory.create { File(dir, "p.preferences_pb") })
            val tokens = InMemoryTokenStore()
            val dao = FakeRefDao()
            val manager = ExternalSourceManager(prefs, tokens, dao, transport, scope)
            val acc = account(SourceType.PLEX)
            manager.save(acc, "plex-token")
            assertEquals(listOf(acc), manager.currentAccounts())
            assertEquals("plex-token", tokens.getSecret(acc.secretKey))

            val entry = ExternalEntry(
                remoteId = "101", title = "Chapter 1", format = "images",
                pages = listOf(
                    com.paper.reader.core.sources.ExternalPage("$base/p/1.jpg", 700, 1000),
                    com.paper.reader.core.sources.ExternalPage("$base/p/2.png", 700, 9000)
                ),
                coverUrl = "$base/cover"
            )
            val snapshot = ExternalCatalogMapper.snapshot(acc, listOf(entry))
            dao.upsertAll(snapshot.refs)
            val id = snapshot.items.single().id

            val manifest = manager.fetchManifest(id)
            assertEquals(2, manifest.resolvedPageCount)
            assertEquals(9000.0, manifest.pages!![1].height)
            assertTrue(manager.fetchPage(id, 1, 1080).contentEquals(png))
            assertEquals("a 404 cover is just missing", CoverFetchResult.NotFound, manager.fetchCover(id))
            assertTrue(manager.fetchFallbackCover(id)!!.contentEquals(jpeg))
            assertEquals(true, manager.statuses.value[acc.id]?.reachable)

            val dest = File(dir, "out/chapter.cbz")
            var lastProgress = 0L to 0L
            manager.downloadFile(id, dest, 0L) { done, total -> lastProgress = done to total }
            assertEquals(2L to 2L, lastProgress)
            ZipFile(dest).use { zip ->
                assertEquals(listOf("0001.jpg", "0002.png"), zip.entries().toList().map { it.name })
                assertTrue(zip.getInputStream(zip.getEntry("0002.png")).readBytes().contentEquals(png))
            }

            try {
                manager.fetchManifest(ExternalIds.item(acc.id, "gone"))
                fail("expected not found")
            } catch (_: ServerException.NotFound) {
            }

            manager.remove(acc.id)
            assertTrue(manager.currentAccounts().isEmpty())
            assertEquals("", tokens.getSecret(acc.secretKey))
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun managerDownloadsFilesResumablyWithAuth() = runBlocking {
        val data = ByteArray(1000) { it.toByte() }
        fake.routes["/api/items/a1/ebook"] = { req ->
            val range = req.getHeader("Range")
            if (range == "bytes=400-") {
                MockResponse().setResponseCode(206).setBody(Buffer().write(data.copyOfRange(400, 1000)))
            } else {
                MockResponse().setBody(Buffer().write(data))
            }
        }
        base = fake.start()
        val dir = Files.createTempDirectory("sources").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefs = PreferencesStore(PreferenceDataStoreFactory.create { File(dir, "p.preferences_pb") })
            val dao = FakeRefDao()
            val manager = ExternalSourceManager(prefs, InMemoryTokenStore(), dao, transport, scope)
            val acc = account(SourceType.AUDIOBOOKSHELF)
            manager.save(acc, "api-token")
            val snapshot = ExternalCatalogMapper.snapshot(
                acc, listOf(ExternalEntry("a1", "Mistborn", "epub", size = 1000, fileUrl = "$base/api/items/a1/ebook"))
            )
            dao.upsertAll(snapshot.refs)
            val id = snapshot.items.single().id
            assertEquals("epub", manager.fetchManifest(id).mode)

            val dest = File(dir, "book.epub")
            File(dir, "book.epub.part").writeBytes(data.copyOfRange(0, 400))
            manager.downloadFile(id, dest, 1000L) { _, _ -> }
            assertTrue(dest.readBytes().contentEquals(data))
            val call = fake.requests.single()
            assertEquals("Bearer api-token", call.getHeader("Authorization"))
            assertEquals("bytes=400-", call.getHeader("Range"))
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun unreachableServerIsMarkedAndTestReportsIt() = runBlocking {
        val dir = Files.createTempDirectory("sources").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefs = PreferencesStore(PreferenceDataStoreFactory.create { File(dir, "p.preferences_pb") })
            val manager = ExternalSourceManager(prefs, InMemoryTokenStore(), FakeRefDao(), transport, scope)
            val acc = SourceAccount("dead", SourceType.KOMGA.wireName, "Komga", "https://127.0.0.1:1")
            val (result, _) = manager.test(acc, "k")
            assertFalse(result.connected)
            assertTrue(result.message, result.message.contains("Komga"))
            manager.save(acc, "k")
            try {
                manager.snapshot(acc)
                fail("expected failure")
            } catch (_: ServerException.SourceUnavailable) {
            }
            assertEquals(false, manager.statuses.value["dead"]?.reachable)
            assertNotNull(manager.statuses.value["dead"]?.error)
            assertFalse(manager.anyReachable(manager.statuses.value, listOf(acc)))
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
