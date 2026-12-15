package com.paper.reader

import com.paper.reader.core.storage.LocalEpubArchive
import com.paper.reader.core.storage.LocalEpubPackage
import com.paper.reader.core.storage.SafeZipArchive
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.reader.text.TextPageSlice
import com.paper.reader.reader.text.TextPaginator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StorageAndFormatsTests {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun storagePaths_rejectsTraversalAndAbsolutePaths() {
        val root = tempFolder.newFolder("root")
        try {
            StoragePaths.resolveWithin(root, "../escape.txt")
            fail("Expected SecurityException for traversal")
        } catch (_: SecurityException) {
            // Expected
        }
        try {
            StoragePaths.resolveWithin(root, "/etc/passwd")
            fail("Expected SecurityException for absolute path")
        } catch (_: SecurityException) {
            // Expected
        }
        val valid = StoragePaths.resolveWithin(root, "sub/book.pdf")
        assertTrue(valid.canonicalPath.startsWith(root.canonicalPath))
    }

    @Test
    fun safeZipArchive_skipsJunkAndSortsNaturally() {
        val cbz = tempFolder.newFile("comic.cbz")
        ZipOutputStream(FileOutputStream(cbz)).use { zos ->
            fun add(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
            add("__MACOSX/._page1.jpg", "junk")
            add(".DS_Store", "junk")
            add("notes.txt", "not an image")
            add("page10.jpg", "img10")
            add("page2.jpg", "img2")
            add("page1.png", "img1")
            add("nested/.hidden.jpg", "junk")
        }

        SafeZipArchive(cbz).use { archive ->
            assertEquals(listOf("page1.png", "page2.jpg", "page10.jpg"), archive.imageEntryNames)
            assertEquals("img2", String(archive.readEntryBytes("page2.jpg")))
        }
    }

    @Test
    fun localEpubPackage_parsesOpfSkipsNonLinearAndBlocksZipSlip() {
        val epub = tempFolder.newFile("sample.epub")
        val containerXml = """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Test Novel</dc:title>
                <dc:creator>Ada</dc:creator>
              </metadata>
              <manifest>
                <item id="cov" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
                <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="notes" href="text/notes.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine>
                <itemref idref="c1"/>
                <itemref idref="notes" linear="no"/>
                <itemref idref="c2" linear="yes"/>
              </spine>
            </package>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(epub)).use { zos ->
            fun add(name: String, body: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(body.toByteArray())
                zos.closeEntry()
            }
            add("META-INF/container.xml", containerXml)
            add("OEBPS/content.opf", opfXml)
            add("OEBPS/images/cover.jpg", "fakejpg")
            add("OEBPS/text/ch1.xhtml", "<html><body>Chapter 1</body></html>")
            add("OEBPS/text/notes.xhtml", "<html><body>Non linear</body></html>")
            add("OEBPS/text/ch2.xhtml", "<html><body>Chapter 2</body></html>")
        }

        val meta = LocalEpubPackage.inspect(epub)
        assertEquals("Test Novel", meta.title)
        assertEquals("Ada", meta.author)
        assertEquals("OEBPS/images/cover.jpg", meta.coverHref)
        assertEquals(listOf("OEBPS/text/ch1.xhtml", "OEBPS/text/ch2.xhtml"), meta.spine.map { it.href })

        // Direct-from-ZIP streaming serves chapters without unpacking to disk and blocks Zip Slip.
        LocalEpubArchive(epub).use { archive ->
            val streamedMeta = LocalEpubPackage.inspect(archive)
            assertEquals(meta, streamedMeta)
            val ch1 = archive.openEntryStream("OEBPS/text/ch1.xhtml")?.use { String(it.readBytes()) }
            assertEquals("<html><body>Chapter 1</body></html>", ch1)
            try {
                archive.openEntryStream("../outside.txt")
                fail("Expected SecurityException for Zip Slip in LocalEpubArchive")
            } catch (_: SecurityException) {
                // Expected
            }
        }

        val extractDir = File(tempFolder.root, "epub-out")
        LocalEpubPackage.extractIfNeeded(epub, extractDir)
        assertTrue(File(extractDir, LocalEpubPackage.UNPACKED_MARKER).exists())
        assertTrue(File(extractDir, "OEBPS/text/ch1.xhtml").exists())

        // Zip Slip EPUB must be rejected
        val evilEpub = tempFolder.newFile("evil.epub")
        ZipOutputStream(FileOutputStream(evilEpub)).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
        }
        try {
            LocalEpubPackage.extractIfNeeded(evilEpub, File(tempFolder.root, "evil-out"))
            fail("Expected SecurityException for Zip Slip")
        } catch (_: SecurityException) {
            // Expected
        }
    }

    @Test
    fun textPaginator_utf8AndLatin1FallbackAndAnchorOffset() {
        val utf8Bytes = "Héllo — world".toByteArray(Charsets.UTF_8)
        assertEquals("Héllo — world", TextPaginator.decodeTextBytes(utf8Bytes))

        // Invalid UTF-8 byte sequence (0xE9 = 'é' in ISO-8859-1) falls back cleanly
        val latin1Bytes = byteArrayOf(0x43, 0x61, 0x66, 0xE9.toByte()) // "Café"
        assertEquals("Café", TextPaginator.decodeTextBytes(latin1Bytes))

        val pages = listOf(
            TextPageSlice(0, 100, "p0"),
            TextPageSlice(100, 220, "p1"),
            TextPageSlice(220, 350, "p2")
        )
        assertEquals(0, TextPaginator.pageIndexForAnchorOffset(pages, 0))
        assertEquals(1, TextPaginator.pageIndexForAnchorOffset(pages, 150))
        assertEquals(2, TextPaginator.pageIndexForAnchorOffset(pages, 300))
    }
}
