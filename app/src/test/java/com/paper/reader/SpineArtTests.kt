package com.paper.reader

import com.paper.reader.core.covers.SpineArtNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which added images are spine art, and what they belong to. */
class SpineArtTests {
    @Test
    fun bareSpineImageBelongsToItsFolder() {
        assertEquals("", SpineArtNames.targetOf("spine.jpg"))
        assertEquals("", SpineArtNames.targetOf("SPINE.PNG"))
        assertEquals("", SpineArtNames.targetOf("Berserk/spine.webp"))
    }

    @Test
    fun namedSpineImageBelongsToThatBook() {
        assertEquals("Dune", SpineArtNames.targetOf("Dune spine.jpg"))
        assertEquals("Dune", SpineArtNames.targetOf("Dune.spine.png"))
        assertEquals("Berserk v01", SpineArtNames.targetOf("Berserk v01_spine.jpg"))
        assertEquals("Berserk v01", SpineArtNames.targetOf("Berserk v01 (spine).jpg"))
        assertEquals("Black Swan 1", SpineArtNames.targetOf("Black Swan 1 - spine.jpeg"))
    }

    @Test
    fun ordinaryPagesAndBooksAreNotSpineArt() {
        assertNull(SpineArtNames.targetOf("001.jpg"))
        assertNull(SpineArtNames.targetOf("spine.epub"))
        assertNull(SpineArtNames.targetOf("Spinel the Gem.jpg"))
        assertNull(SpineArtNames.targetOf("backbone.png"))
        assertNull(SpineArtNames.targetOf("cover.jpg"))
    }

    @Test
    fun onlyBareSpineEntriesInsideArchivesCount() {
        assertTrue(SpineArtNames.isEmbeddedSpineEntry("OEBPS/images/spine.jpg"))
        assertFalse(SpineArtNames.isEmbeddedSpineEntry("pages/012.jpg"))
        assertFalse(SpineArtNames.isEmbeddedSpineEntry("Dune spine.jpg"))
    }
}
