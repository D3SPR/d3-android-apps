package dev.d3spr.darkfield.garage.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CodeBookTest {
    private val book = CodeBook.parse(
        table = "# comment\nP0171\tToo lean, bank 1\nP0172\tToo rich, bank 1\nP0301\tCylinder 1 misfire\n",
        hints = "p0171\tPCV diaphragm\nP1101\tIntake air leak\n",
    )

    @Test fun `hints attach to codes, and hint-only codes get a row`() {
        assertEquals("PCV diaphragm", book.lookup("p0171").hint)
        assertTrue(book.known("P1101"))
        assertEquals(4, book.size)
    }

    @Test fun `unknown codes still say something`() {
        assertFalse(book.known("P0420"))
        assertTrue(book.lookup("P0420").text.startsWith("not in the book"))
    }

    @Test fun `code-shaped queries match by prefix, words match text and hint`() {
        assertEquals(listOf("P0171", "P0172"), book.search("p017").map { it.code })
        assertEquals(listOf("P0171"), book.search("lean BANK").map { it.code })
        assertEquals(listOf("P0171"), book.search("pcv").map { it.code })
        assertTrue(book.search("  ").isEmpty())
        // Words that happen to be letter + hex aren't codes.
        assertEquals(listOf("P0172"), book.search("rich").map { it.code })
        assertTrue(book.search("bad").isEmpty())
    }

    @Test fun `shipped tables are well formed`() {
        val dir = File("src/main/assets")
        val table = File(dir, "dtc.tsv").readText()
        val hints = File(dir, "dtc-hints.tsv").readText()
        val shape = Regex("^[PCBU][0-9][0-9A-F]{3}$")
        for (text in listOf(table, hints)) {
            val codes = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map {
                assertTrue("no tab: $it", '\t' in it)
                it.substringBefore('\t')
            }
            codes.forEach { assertTrue("bad code: $it", shape.matches(it)) }
            assertEquals("duplicate codes", codes.size, codes.toSet().size)
        }
        val full = CodeBook.parse(table, hints)
        assertTrue(full.size > 500)
        assertTrue(full.lookup("P0171").hint != null)
    }
}
