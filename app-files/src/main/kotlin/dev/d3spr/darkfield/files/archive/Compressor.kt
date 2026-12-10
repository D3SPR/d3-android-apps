package dev.d3spr.darkfield.files.archive

import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Vfs
import org.apache.commons.compress.archivers.ArchiveOutputStream
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Date

/** What "compress" offers, in the order the sheet lists them. */
enum class Pack(val ext: String, val format: Format) {
    ZIP("zip", Format.ZIP), SEVEN_Z("7z", Format.SEVEN_Z), TAR_ZST("tar.zst", Format.TAR_ZST),
    TAR_GZ("tar.gz", Format.TAR_GZ), TAR_XZ("tar.xz", Format.TAR_XZ),
}

/**
 * Writes [sources] (from any filesystem) into a new archive at [out].
 * Folders keep their structure under their own name.
 */
object Compressor {
    fun write(
        pack: Pack,
        sources: List<Entry>,
        fsFor: (String) -> Vfs,
        out: File,
        onEntry: (String) -> Unit,
        copy: (InputStream, OutputStream) -> Unit,
    ) {
        val items = mutableListOf<Pair<String, Entry>>()
        fun walk(e: Entry, name: String) {
            items += name to e
            if (e.isDir) for (c in fsFor(e.loc.fs).list(e.loc.path)) walk(c, "$name/${c.name}")
        }
        sources.forEach { walk(it, it.name) }

        when (pack) {
            Pack.SEVEN_Z -> SevenZOutputFile(out).use { sz ->
                for ((name, e) in items) {
                    val entry = sz.createArchiveEntry(File(name), name).apply {
                        setDirectory(e.isDir)
                        if (e.modified > 0) lastModifiedDate = Date(e.modified)
                    }
                    sz.putArchiveEntry(entry)
                    if (!e.isDir) {
                        onEntry(name)
                        copy(fsFor(e.loc.fs).openRead(e.loc.path), object : OutputStream() {
                            override fun write(b: Int) = sz.write(b)
                            override fun write(b: ByteArray, off: Int, len: Int) = sz.write(b, off, len)
                        })
                    }
                    sz.closeArchiveEntry()
                }
            }
            Pack.ZIP -> ZipArchiveOutputStream(out).use { zip -> stream(zip, items, fsFor, onEntry, copy, zip = true) }
            else -> {
                val raw = BufferedOutputStream(FileOutputStream(out), 256 * 1024)
                val compressed: OutputStream = when (pack) {
                    Pack.TAR_ZST -> ZstdCompressorOutputStream(raw, 6)
                    Pack.TAR_GZ -> GzipCompressorOutputStream(raw)
                    else -> XZCompressorOutputStream(raw, 6)
                }
                TarArchiveOutputStream(compressed).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                    stream(tar, items, fsFor, onEntry, copy, zip = false)
                }
            }
        }
    }

    private fun <E : org.apache.commons.compress.archivers.ArchiveEntry> stream(
        out: ArchiveOutputStream<E>,
        items: List<Pair<String, Entry>>,
        fsFor: (String) -> Vfs,
        onEntry: (String) -> Unit,
        copy: (InputStream, OutputStream) -> Unit,
        zip: Boolean,
    ) {
        for ((name, e) in items) {
            val entryName = if (e.isDir) "$name/" else name
            @Suppress("UNCHECKED_CAST")
            val entry = (if (zip) ZipArchiveEntry(entryName).apply { if (!e.isDir) size = e.size; if (e.modified > 0) time = e.modified }
            else TarArchiveEntry(entryName).apply { if (!e.isDir) size = e.size; if (e.modified > 0) setModTime(e.modified) }) as E
            out.putArchiveEntry(entry)
            if (!e.isDir) {
                onEntry(name)
                copy(fsFor(e.loc.fs).openRead(e.loc.path), object : OutputStream() {
                    override fun write(b: Int) = out.write(b)
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                })
            }
            out.closeArchiveEntry()
        }
        out.finish()
    }
}
