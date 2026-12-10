package dev.d3spr.darkfield.files

import dev.d3spr.darkfield.files.archive.ArchiveFs
import dev.d3spr.darkfield.files.archive.Format
import dev.d3spr.darkfield.files.data.Names
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun safeNamesCantClimbOut() {
        assertEquals("etc/passwd", ArchiveFs.safeName("../../etc/passwd"))
        assertEquals("a/b", ArchiveFs.safeName("/a/./b"))
        assertEquals("a/b", ArchiveFs.safeName("a\\b"))
        assertEquals("", ArchiveFs.safeName("../.."))
    }

    @Test fun formats() {
        assertEquals(Format.TAR_ZST, Format.of("dots.tar.zst"))
        assertEquals(Format.RAR, Format.of("x.RAR"))
        assertEquals(Format.GZ, Format.of("log.gz"))
        assertNull(Format.of("notes.md"))
        assertEquals("photos", Format.stem("photos.tar.zst"))
        assertEquals("backup.2026", Format.stem("backup.2026.zip"))
        assertFalse(Format.RAR.writable)
    }

    @Test fun keepBothNeverOverwrites() {
        val taken = setOf("a.jpg", "a (2).jpg")
        assertEquals("a (3).jpg", Names.freeName("a.jpg") { it in taken })
        assertEquals("notes", Names.freeName("notes") { false })
        assertEquals("Makefile (2)", Names.freeName("Makefile") { it == "Makefile" })
    }

    @Test fun zipOpensAsFolderAndExtracts() {
        val zip = tmp.newFile("t.zip")
        ZipArchiveOutputStream(zip).use { z ->
            for ((name, body) in listOf("dotfiles/install.sh" to "#!/bin/sh", "dotfiles/README.md" to "hi", "evil/../../escape.txt" to "x")) {
                z.putArchiveEntry(ZipArchiveEntry(name)); z.write(body.toByteArray()); z.closeArchiveEntry()
            }
        }
        val fs = ArchiveFs(zip, Format.ZIP)
        // `evil/../../escape.txt` is flattened to stay inside, never resolved upward.
        assertEquals(listOf("dotfiles", "evil"), fs.list("/").map { it.name }.sorted())
        assertEquals("x", fs.openRead("/evil/escape.txt").use { it.readBytes().decodeToString() })
        assertEquals(setOf("install.sh", "README.md"), fs.list("/dotfiles").map { it.name }.toSet())
        assertEquals("#!/bin/sh", fs.openRead("/dotfiles/install.sh").use { it.readBytes().decodeToString() })

        val out = tmp.newFolder("out")
        fs.extractAll(out, {}) { i, o -> i.use { a -> o.use { b -> a.copyTo(b) } } }
        assertTrue(File(out, "dotfiles/install.sh").exists())
        assertTrue(File(out, "evil/escape.txt").exists())
        assertFalse(File(tmp.root, "escape.txt").exists())
    }

    @Test fun tarGzStreams() {
        val tgz = tmp.newFile("t.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(tgz.outputStream())).use { t ->
            val body = "darkfield".toByteArray()
            t.putArchiveEntry(TarArchiveEntry("a/b.txt").apply { size = body.size.toLong() }); t.write(body); t.closeArchiveEntry()
        }
        val fs = ArchiveFs(tgz, Format.TAR_GZ)
        assertEquals("darkfield", fs.openRead("/a/b.txt").use { it.readBytes().decodeToString() })
        assertTrue(fs.stat("/a")!!.isDir)
    }
}
