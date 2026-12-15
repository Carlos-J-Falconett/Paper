package com.paper.reader

import com.paper.reader.core.domain.LibraryFolderMover
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.storage.EmbeddedTitle
import com.paper.reader.core.storage.StoragePaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Books kept in the shared Paper folder: paths, names, and lookups across both library roots. */
class PaperFolderTests {
    @get:Rule val tmp = TemporaryFolder()

    private fun paths(shared: File?) = StoragePaths(
        File(tmp.root, "files").apply { mkdirs() },
        File(tmp.root, "cache").apply { mkdirs() }
    ) { shared?.apply { mkdirs() } }

    @Test
    fun downloadsUseTheServerFoldersWithNoBooksOrMangaSplit() {
        fun item(library: ServerLibrary, relPath: String, format: String) = ServerItemModel(
            id = "x", library = library, kind = MediaType.COMIC, relPath = relPath, title = "x", format = format
        )
        assertEquals("Noblesse/Chapter 17.cbz", item(ServerLibrary.MANGA, "/Noblesse/Chapter 17.cbz", "cbz").localRelativeStoragePath)
        assertEquals("86/86 Vol 9.epub", item(ServerLibrary.BOOKS, "86/86 Vol 9.epub", "epub").localRelativeStoragePath)
        assertEquals("Berserk/Ch 1.cbz", item(ServerLibrary.MANGA, "Berserk/Ch 1", "images").localRelativeStoragePath)
    }

    @Test
    fun oldDownloadPathsLoseOnlyTheLibraryPrefix() {
        assertEquals("Noblesse/c1.cbz", LibraryFolderMover.serverRelativePath("manga/Noblesse/c1.cbz"))
        assertEquals("Dune.epub", LibraryFolderMover.serverRelativePath("books/Dune.epub"))
        assertEquals("mangaka/x.cbz", LibraryFolderMover.serverRelativePath("mangaka/x.cbz"))
        assertEquals("Noblesse/c1.cbz", LibraryFolderMover.serverRelativePath("Noblesse/c1.cbz"))
    }

    @Test
    fun namesKeepNonLatinTextButDropCharactersStorageRejects() {
        assertEquals("Re Zero: x".let { StoragePaths.safeName(it) }, "Re Zero x")
        assertEquals("ノブレス", StoragePaths.safeName("ノブレス"))
        assertEquals("a b", StoragePaths.safeName("a/b"))
        assertEquals("Untitled", StoragePaths.safeName(" ... "))
        assertEquals(120, StoragePaths.safeName("x".repeat(300)).length)
    }

    @Test
    fun newBooksGoToThePaperFolderWhenAllowed() {
        val shared = File(tmp.root, "sdcard/Paper")
        assertEquals(shared.canonicalPath, paths(shared).libraryFile("S/a.cbz").parentFile!!.parentFile!!.canonicalPath)
        val private = paths(null)
        assertEquals(private.privateLibraryDir.canonicalPath, private.libraryFile("S/a.cbz").parentFile!!.parentFile!!.canonicalPath)
    }

    @Test
    fun booksStillInPrivateStorageAreFoundUntilMoved() {
        val shared = File(tmp.root, "sdcard/Paper")
        val p = paths(shared)
        val old = File(p.privateLibraryDir, "manga/S/a.cbz").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals(old.canonicalPath, p.libraryFile("manga/S/a.cbz").canonicalPath)
        assertEquals(p.privateLibraryDir.canonicalPath, p.libraryRootOf(old)!!.canonicalPath)
        // A half-finished download keeps resuming where it started.
        File(p.privateLibraryDir, "S/b.cbz.part").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals(File(p.privateLibraryDir, "S/b.cbz").canonicalPath, p.libraryFile("S/b.cbz").canonicalPath)
    }

    @Test
    fun takenNamesGetANumberInsteadOfOverwriting() {
        val shared = File(tmp.root, "sdcard/Paper")
        val p = paths(shared)
        assertEquals("Noblesse/Ch 1.cbz", p.freeLibraryPath("Noblesse", "Ch 1.cbz"))
        File(shared, "Noblesse/Ch 1.cbz").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals("Noblesse/Ch 1 (2).cbz", p.freeLibraryPath("Noblesse", "Ch 1.cbz"))
        // A same-named file still in private storage counts too.
        File(p.privateLibraryDir, "Dune.epub").writeText("x")
        assertEquals("Dune (2).epub", p.freeLibraryPath(null, "Dune.epub"))
        File(shared, "Pages").mkdirs()
        assertEquals("Pages (2)", p.freeLibraryPath(null, "Pages"))
    }

    @Test
    fun bookTitlesSkipPlaceholdersAndFileNames() {
        assertEquals("Dune", EmbeddedTitle.clean("  Dune "))
        assertEquals("The Hobbit", EmbeddedTitle.clean("Microsoft Word - The Hobbit"))
        assertNull(EmbeddedTitle.clean("Untitled"))
        assertNull(EmbeddedTitle.clean("unknown"))
        assertNull(EmbeddedTitle.clean("dune_v2_final.docx"))
        assertNull(EmbeddedTitle.clean("0012"))
        assertNull(EmbeddedTitle.clean(" "))
    }

    @Test
    fun comicInfoTitleIsRead() {
        val xml = "<?xml version=\"1.0\"?><ComicInfo><Series>Berserk</Series><Title> The Black Swordsman &amp; Co </Title></ComicInfo>"
        assertEquals("The Black Swordsman & Co", EmbeddedTitle.comicInfoTitle(xml))
        assertNull(EmbeddedTitle.comicInfoTitle("<ComicInfo><Series>X</Series></ComicInfo>"))
    }

    @Test
    fun serverTitlesThatAreFilePathsFallBackToTheFileName() {
        val bad = "C:\\Users\\Gavin\\Downloads\\vol15\\Cover15-Full.jpg"
        assertEquals(
            "Overlord Vol. 15 - The Half-Elf God-kin Part I",
            EmbeddedTitle.forServerItem(bad, "Overlord/Overlord Vol. 15 - The Half-Elf God-kin Part I.epub")
        )
        assertNull(EmbeddedTitle.authorForServerItem("Gavin", bad))
        assertEquals("Kugane Maruyama", EmbeddedTitle.authorForServerItem("Kugane Maruyama", bad))
        assertEquals("Ch 1.5", EmbeddedTitle.forServerItem("cover.png", "Berserk/Ch 1.5"))
        assertEquals("Overlord Vol. 1", EmbeddedTitle.forServerItem("Overlord Vol. 1", "Overlord/x.epub"))
        assertEquals("Gavin", EmbeddedTitle.authorForServerItem("Gavin", "Overlord Vol. 1"))
        assertEquals("86—EIGHTY-SIX, Vol. 9", EmbeddedTitle.forServerItem("86—EIGHTY-SIX, Vol. 9", "86/86 Vol 9.epub"))
    }
}
