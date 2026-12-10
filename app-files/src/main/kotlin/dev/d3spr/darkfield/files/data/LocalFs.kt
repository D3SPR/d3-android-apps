package dev.d3spr.darkfield.files.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import dev.d3spr.darkfield.core.StoreJson
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The phone's own storage, through plain java.io (we hold MANAGE_EXTERNAL_STORAGE). */
class LocalFs(private val context: Context) : Vfs {
    override val id = Loc.LOCAL
    override val rootLabel = "mobius"
    override val root: String = Environment.getExternalStorageDirectory().absolutePath

    override fun list(path: String): List<Entry> {
        val dir = File(path)
        val files = dir.listFiles() ?: return emptyList()
        return files.filterNot { it.name == LocalTrasher.DIR || it.name.startsWith(".trashed-") }.map { entry(it) }
    }

    override fun stat(path: String): Entry? = File(path).takeIf { it.exists() }?.let { entry(it) }

    private fun entry(f: File): Entry {
        val dir = f.isDirectory
        return Entry(
            Loc.local(f.absolutePath), dir,
            if (dir) 0 else f.length(), f.lastModified(),
            if (dir) (f.list()?.count { !it.startsWith(".trashed-") } ?: 0) else -1,
        )
    }

    override fun openRead(path: String): InputStream = FileInputStream(path)
    override fun openWrite(path: String): OutputStream = FileOutputStream(path)
    override fun mkdirs(path: String) { File(path).mkdirs() }
    override fun rename(from: String, to: String): Boolean {
        val dst = File(to)
        if (dst.exists()) return false
        dst.parentFile?.mkdirs()
        return File(from).renameTo(dst)
    }
    override fun setModified(path: String, millis: Long) { File(path).setLastModified(millis) }

    override val trasher = LocalTrasher(context, this)

    /** Tell MediaStore about new or moved files so the gallery and other apps see them. */
    fun scan(paths: List<String>) {
        if (paths.isEmpty()) return
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    /** The volume (internal storage or an SD card) a path sits on. */
    fun volumeOf(path: String): String {
        if (path.startsWith(root)) return root
        val m = Regex("^/storage/[^/]+").find(path)
        return m?.value ?: root
    }
}

/**
 * Local trash. Files go to Android's own trash through MediaStore, so they
 * show up in the gallery's and other file apps' trash and Android empties
 * them after 30 days. Folders can't go there, so they move into a hidden
 * `.Trash-darkfield` on the same volume (an instant rename) and Files empties
 * them only when Jack says so, never on a timer.
 */
class LocalTrasher(private val context: Context, private val fs: LocalFs) : Trasher {
    @Serializable
    data class Info(val original: String, val trashedAt: Long)

    override fun trash(path: String, isDir: Boolean): String {
        if (!isDir) {
            runCatching { return trashToMediaStore(path) }
                .onFailure { Log.w(TAG, "MediaStore trash refused $path, using .Trash-darkfield", it) }
        }
        return trashToFolder(path)
    }

    override fun restore(token: String): String = when {
        token.startsWith("ms:") -> restoreFromMediaStore(Uri.parse(token.removePrefix("ms:")))
        token.startsWith("dir:") -> restoreFromFolder(token.removePrefix("dir:"))
        else -> error("unknown trash token")
    }

    private fun trashToMediaStore(path: String): String {
        val uri = uriFor(path) ?: scanForUri(path) ?: error("not in MediaStore")
        val n = context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null)
        check(n == 1) { "MediaStore trashed $n rows" }
        return "ms:$uri"
    }

    private fun restoreFromMediaStore(uri: Uri): String {
        val extras = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }, extras)
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), extras, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        error("restored item vanished")
    }

    private fun uriFor(path: String): Uri? {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        context.contentResolver.query(files, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA}=?", arrayOf(path), null)?.use { c ->
            if (c.moveToFirst()) return android.content.ContentUris.withAppendedId(files, c.getLong(0))
        }
        return null
    }

    private fun scanForUri(path: String): Uri? {
        var out: Uri? = null
        val latch = CountDownLatch(1)
        MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, uri -> out = uri; latch.countDown() }
        latch.await(10, TimeUnit.SECONDS)
        return out?.let { uriFor(path) ?: it }
    }

    private fun trashRoot(path: String) = File(fs.volumeOf(path), DIR).apply {
        File(this, "files").mkdirs()
        File(this, "info").mkdirs()
        File(this, ".nomedia").let { if (!it.exists()) it.createNewFile() }
    }

    private fun trashToFolder(path: String): String {
        val src = File(path)
        val root = trashRoot(path)
        var key = src.name
        var i = 2
        while (File(root, "files/$key").exists() || File(root, "info/$key.json").exists()) key = "${src.name}.${i++}"
        File(root, "info/$key.json").writeText(StoreJson.encodeToString(Info.serializer(), Info(path, System.currentTimeMillis())))
        check(src.renameTo(File(root, "files/$key"))) { "couldn't move $path to the trash" }
        return "dir:${root.absolutePath}|$key"
    }

    private fun restoreFromFolder(token: String): String {
        val (rootPath, key) = token.split('|', limit = 2)
        val root = File(rootPath)
        val infoFile = File(root, "info/$key.json")
        val info = StoreJson.decodeFromString(Info.serializer(), infoFile.readText())
        val dest = Names.free(File(info.original)) { it.exists() }
        dest.parentFile?.mkdirs()
        check(File(root, "files/$key").renameTo(dest)) { "couldn't restore ${info.original}" }
        infoFile.delete()
        return dest.absolutePath
    }

    /** Everything in both trashes, newest first, as rows whose loc is `trash:<token>`. */
    fun list(volumes: List<String>): List<Entry> {
        val out = mutableListOf<Entry>()
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_MODIFIED))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
        }
        runCatching {
            context.contentResolver.query(
                files,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_EXPIRES),
                args, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val uri = android.content.ContentUris.withAppendedId(files, c.getLong(0))
                    val data = c.getString(1) ?: continue
                    val name = data.substringAfterLast('/').replace(Regex("^\\.trashed-\\d+-"), "")
                    val from = data.substringBeforeLast('/').removePrefix(fs.root).trimStart('/').ifEmpty { "~" }
                    val expires = c.getLong(4) * 1000
                    val days = ((expires - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                    out += Entry(
                        Loc(TRASH, "ms:$uri"), false, c.getLong(2), c.getLong(3) * 1000,
                        display = name, note = "$from · ${days}d left",
                    )
                }
            }
        }
        for (v in volumes) {
            val root = File(v, DIR)
            for (info in File(root, "info").listFiles().orEmpty()) {
                val i = runCatching { StoreJson.decodeFromString(Info.serializer(), info.readText()) }.getOrNull() ?: continue
                val key = info.name.removeSuffix(".json")
                val data = File(root, "files/$key")
                if (!data.exists()) continue
                val from = i.original.substringBeforeLast('/').removePrefix(fs.root).trimStart('/').ifEmpty { "~" }
                out += Entry(
                    Loc(TRASH, "dir:${root.absolutePath}|$key"), data.isDirectory, if (data.isDirectory) 0 else data.length(), i.trashedAt,
                    children = if (data.isDirectory) data.list()?.size ?: 0 else -1,
                    display = i.original.substringAfterLast('/'), note = "$from · kept until you empty it",
                )
            }
        }
        return out.sortedByDescending { it.modified }
    }

    companion object {
        const val TRASH = "trash"
        const val DIR = ".Trash-darkfield"
        private const val TAG = "LocalTrasher"
    }
}

/** Free names for "keep both": `photo.jpg` → `photo (2).jpg`. Never overwrites. */
object Names {
    fun next(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)"
    }

    fun free(file: File, exists: (File) -> Boolean): File {
        if (!exists(file)) return file
        var n = 2
        while (true) {
            val f = File(file.parentFile, next(file.name, n++))
            if (!exists(f)) return f
        }
    }

    fun freeName(name: String, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        var n = 2
        while (true) {
            val c = next(name, n++)
            if (!exists(c)) return c
        }
    }
}
