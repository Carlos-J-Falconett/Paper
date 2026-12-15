package com.paper.reader

import com.paper.reader.feature.recap.CARD_RATIO
import com.paper.reader.feature.recap.GlbCardModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CelestialCardsTests {
    private val dir = listOf(File("src/main/assets/recap/cards"), File("app/src/main/assets/recap/cards")).first { it.isDirectory }
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())

    @Test
    fun everyBundledCardModelHasArtABlankSideAndTheCardsProportions() {
        val files = dir.listFiles { f -> f.name.endsWith(".glb") }!!.sortedBy { it.name }
        assertEquals(27, files.size)
        for (f in files) {
            val m = GlbCardModel.parse(f.readBytes())
            assertTrue("${f.name} has a name", m.name.isNotBlank())
            for ((offset, length) in listOf(m.artPng(), m.blankPng())) {
                assertTrue("${f.name} side is a PNG", length > 100 && m.bytes().copyOfRange(offset, offset + 4).contentEquals(png))
            }
            assertTrue("${f.name} art and blank differ", m.artPng() != m.blankPng())
            // The layout's card shape matches the models.
            assertEquals("${f.name} aspect", CARD_RATIO, m.aspect, 0.01f)
        }
    }
}
