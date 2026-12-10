package dev.d3spr.darkfield.files

import dev.d3spr.darkfield.files.search.Fuzzy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyTest {
    private val s = Fuzzy.Scratch()
    private fun m(q: String, t: String) = Fuzzy.match(Fuzzy.Query.parse(q), t, s)

    private fun rank(q: String, vararg paths: String): List<String> {
        val query = Fuzzy.Query.parse(q)
        return paths.mapNotNull { p -> Fuzzy.match(query, p, s)?.let { p to it.score } }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.length })
            .map { it.first }
    }

    @Test fun dotinsFindsInstallScript() {
        val match = m("dotins", "projects/dotfiles/install.sh")
        assertNotNull(match)
        // d,o,t at the start of "dotfiles"; i,n,s at the start of "install"
        assertArrayEquals(intArrayOf(9, 10, 11, 18, 19, 20), match!!.positions)
    }

    @Test fun dotinsRanksInstallFirst() {
        val ranked = rank(
            "dotins",
            "Documents/tax/2025/invoices.pdf",
            "projects/dotfiles/bin/system-setup",
            "projects/dotfiles/install.sh",
            "Download/dotnet-install.sh",
            "projects/dotfiles/docs/INSTALL.md",
        )
        assertEquals("projects/dotfiles/install.sh", ranked.first())
        assertEquals("Documents/tax/2025/invoices.pdf", ranked.last())
    }

    @Test fun rejectsNonSubsequence() {
        assertNull(m("xyz", "projects/dotfiles/install.sh"))
        assertNull(m("snitod", "projects/dotfiles/install.sh"))
    }

    @Test fun smartCase() {
        assertNotNull(m("readme", "README.md"))
        assertNull(m("Readme", "README.md"))
        assertNotNull(m("README", "README.md"))
    }

    @Test fun boundaryBeatsMiddle() {
        val a = m("cam", "DCIM/Camera/IMG.jpg")!!.score
        val b = m("cam", "Download/scampi.txt")!!.score
        assertTrue("boundary $a should beat mid-word $b", a > b)
    }

    @Test fun consecutiveBeatsScattered() {
        assertEquals("notes.md", rank("note", "n_o_t_e.md", "notes.md").first())
    }

    @Test fun extendedSyntax() {
        assertNotNull(m("'install ^projects sh$", "projects/dotfiles/install.sh"))
        assertNull(m("^dotfiles", "projects/dotfiles/install.sh"))
        assertNull(m("dot !install", "projects/dotfiles/install.sh"))
        assertNotNull(m("dot !readme", "projects/dotfiles/install.sh"))
    }

    @Test fun narrowing() {
        val a = Fuzzy.Query.parse("dot")
        assertTrue(Fuzzy.Query.parse("dotins").narrows(a))
        assertTrue(Fuzzy.Query.parse("dot ins").narrows(a))
        assertTrue(!Fuzzy.Query.parse("do").narrows(a))
        assertTrue(Fuzzy.Query.parse("dot !x").narrows(a))
        assertTrue(!a.narrows(Fuzzy.Query.parse("dot !x")))
    }

    @Test fun picksBestAlignmentNotFirst() {
        // Greedy would take the "a" in "data"; optimal takes the word start.
        val match = m("ab", "data/abc")!!
        assertArrayEquals(intArrayOf(5, 6), match.positions)
    }
}
