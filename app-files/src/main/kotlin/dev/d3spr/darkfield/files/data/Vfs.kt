package dev.d3spr.darkfield.files.data

import java.io.InputStream
import java.io.OutputStream

/**
 * A filesystem the browser can walk: the phone, an SFTP or SMB host, or an
 * archive opened like a folder. Everything here blocks; callers run it on
 * [kotlinx.coroutines.Dispatchers.IO].
 *
 * There is deliberately no delete. Removing goes through [Trasher], which
 * every filesystem implements as a move into its own trash.
 */
interface Vfs {
    val id: String
    /** Shown in crumbs for the root of this filesystem. */
    val rootLabel: String
    val root: String
    val readOnly: Boolean get() = false

    fun list(path: String): List<Entry>
    fun stat(path: String): Entry?
    fun exists(path: String): Boolean = stat(path) != null
    fun openRead(path: String): InputStream
    fun openWrite(path: String): OutputStream
    fun mkdirs(path: String)
    /** Rename or move within this filesystem. Returns false if it has to be a copy instead. */
    fun rename(from: String, to: String): Boolean
    /** Set the modified time after a copy, where the filesystem allows it. */
    fun setModified(path: String, millis: Long) {}

    val trasher: Trasher
}

/** Moves things into this filesystem's trash and back out. */
interface Trasher {
    /** Returns a token that [restore] takes to put it back. */
    fun trash(path: String, isDir: Boolean): String
    fun restore(token: String): String
}

class ReadOnlyException(what: String) : Exception("$what is read-only")
