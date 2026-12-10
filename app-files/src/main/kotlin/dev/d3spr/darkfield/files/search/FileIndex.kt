package dev.d3spr.darkfield.files.search

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.LocalTrasher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitor
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicBoolean

/** One search result. [rel] is the path under its volume, as matched and shown. */
class Hit(val loc: Loc, val rel: String, val isDir: Boolean, val score: Int, val positions: IntArray)

data class IndexState(val count: Int = 0, val scannedAt: Long = 0, val scanning: Boolean = false)

/**
 * Every file name on the phone's volumes, for fuzzy search as you type.
 *
 * SQLite keeps the list between launches; the live candidates sit in memory
 * as relative paths so each keystroke is a straight pass of [Fuzzy] over
 * them, split across the cores. (An FTS table can't do this: it matches
 * tokens, and `dotins` is a subsequence that spans two of them.) Typing
 * more letters only re-scores the previous keystroke's matches.
 */
class FileIndex(context: Context, private val volumes: () -> List<String>) {
    private val db = Db(context)

    /** Immutable snapshot of the candidates; swapped whole on every change. */
    private class Snapshot(val rel: Array<String>, val vol: ByteArray, val dir: BooleanArray, val roots: List<String>)

    @Volatile private var snap = Snapshot(emptyArray(), ByteArray(0), BooleanArray(0), emptyList())
    private val pending = LinkedHashMap<String, Boolean?>() // abs path -> isDir, or null to remove
    private val lock = Any()
    private val scanning = AtomicBoolean(false)

    private val _state = MutableStateFlow(IndexState())
    val state: StateFlow<IndexState> = _state.asStateFlow()

    private var lastQuery: Fuzzy.Query? = null
    private var lastMatches: IntArray? = null
    private var lastSnap: Snapshot? = null

    suspend fun load() = withContext(Dispatchers.IO) {
        val roots = volumes()
        val rel = ArrayList<String>(64_000)
        val vol = ArrayList<Byte>(64_000)
        val dir = ArrayList<Boolean>(64_000)
        db.readableDatabase.rawQuery("SELECT path, dir FROM entries", null).use { c ->
            while (c.moveToNext()) {
                val p = c.getString(0)
                val v = roots.indexOfFirst { p.startsWith("$it/") }
                if (v < 0) continue
                rel += p.substring(roots[v].length + 1); vol += v.toByte(); dir += c.getInt(1) == 1
            }
        }
        snap = Snapshot(rel.toTypedArray(), vol.toByteArray(), dir.toBooleanArray(), roots)
        _state.value = IndexState(rel.size, db.scannedAt(), false)
    }

    /** Walk every volume and replace the index. Safe to call any time; a second call while one runs is ignored. */
    suspend fun rescan() = withContext(Dispatchers.IO) {
        if (!scanning.compareAndSet(false, true)) return@withContext
        _state.value = _state.value.copy(scanning = true)
        try {
            val roots = volumes()
            val rel = ArrayList<String>(64_000)
            val vol = ArrayList<Byte>(64_000)
            val dir = ArrayList<Boolean>(64_000)
            val w = db.writableDatabase
            w.beginTransaction()
            try {
                w.execSQL("DELETE FROM entries")
                val ins = w.compileStatement("INSERT OR REPLACE INTO entries(path, dir, size, mtime) VALUES (?,?,?,?)")
                roots.forEachIndexed { v, root ->
                    walk(File(root).toPath()) { path, attrs ->
                        val abs = path.toString()
                        if (abs.length <= root.length) return@walk
                        ins.bindString(1, abs); ins.bindLong(2, if (attrs.isDirectory) 1 else 0)
                        ins.bindLong(3, attrs.size()); ins.bindLong(4, attrs.lastModifiedTime().toMillis())
                        ins.executeInsert()
                        rel += abs.substring(root.length + 1); vol += v.toByte(); dir += attrs.isDirectory
                    }
                }
                db.setScannedAt(w, System.currentTimeMillis())
                w.setTransactionSuccessful()
            } finally {
                w.endTransaction()
            }
            synchronized(lock) {
                snap = Snapshot(rel.toTypedArray(), vol.toByteArray(), dir.toBooleanArray(), roots)
                pending.clear()
                invalidate()
            }
            _state.value = IndexState(rel.size, System.currentTimeMillis(), false)
            Log.i(TAG, "indexed ${rel.size} paths")
        } finally {
            scanning.set(false)
            _state.value = _state.value.copy(scanning = false)
        }
    }

    private fun walk(start: Path, visit: (Path, BasicFileAttributes) -> Unit) {
        Files.walkFileTree(start, object : FileVisitor<Path> {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val name = dir.fileName?.toString() ?: return FileVisitResult.CONTINUE
                if (dir != start && skipDir(dir.toString(), name)) return FileVisitResult.SKIP_SUBTREE
                visit(dir, attrs)
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val name = file.fileName.toString()
                if (!name.startsWith(".trashed-")) visit(file, attrs)
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: Path, exc: IOException?) = FileVisitResult.CONTINUE
        })
    }

    // ---- live updates -----------------------------------------------------

    /** Something appeared, changed or vanished at [path]. Cheap; batched into the next search. */
    fun changed(path: String) {
        val f = File(path)
        val name = f.name
        if (name.startsWith(".trashed-") || path.contains("/${LocalTrasher.DIR}")) return
        synchronized(lock) { pending[path] = if (f.exists()) f.isDirectory else null }
        db.writeAsync(path, f)
    }

    /** Fold queued changes into a fresh snapshot. Called before a search. */
    private fun applyPending() {
        synchronized(lock) {
            if (pending.isEmpty()) return
            val s = snap
            val gone = HashSet<String>()
            val add = ArrayList<Pair<String, Boolean>>()
            for ((abs, isDir) in pending) {
                gone += abs
                if (isDir != null) add += abs to isDir
            }
            pending.clear()
            // A vanished folder takes everything under it along.
            val goneDirs = gone.filter { !File(it).exists() }.map { "$it/" }
            val rel = ArrayList<String>(s.rel.size + add.size)
            val vol = ArrayList<Byte>(s.rel.size + add.size)
            val dir = ArrayList<Boolean>(s.rel.size + add.size)
            for (i in s.rel.indices) {
                val v = s.vol[i].toInt()
                val abs = s.roots[v] + "/" + s.rel[i]
                if (abs in gone || goneDirs.any { abs.startsWith(it) }) continue
                rel += s.rel[i]; vol += s.vol[i]; dir += s.dir[i]
            }
            for ((abs, isDir) in add) {
                val v = s.roots.indexOfFirst { abs.startsWith("$it/") }
                if (v < 0) continue
                rel += abs.substring(s.roots[v].length + 1); vol += v.toByte(); dir += isDir
            }
            snap = Snapshot(rel.toTypedArray(), vol.toByteArray(), dir.toBooleanArray(), s.roots)
            invalidate()
            _state.value = _state.value.copy(count = rel.size)
        }
    }

    private fun invalidate() { lastQuery = null; lastMatches = null; lastSnap = null }

    // ---- searching --------------------------------------------------------

    suspend fun search(raw: String, limit: Int = 150, showHidden: Boolean = true): List<Hit> = withContext(Dispatchers.Default) {
        applyPending()
        val query = Fuzzy.Query.parse(raw)
        if (query.isEmpty) return@withContext emptyList()
        val s = snap
        val from: IntArray? = synchronized(lock) {
            if (lastSnap === s && query.narrows(lastQuery)) lastMatches else null
        }
        val n = from?.size ?: s.rel.size
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val chunk = (n + workers - 1) / workers
        val wantHidden = showHidden || raw.contains('.')
        val parts = coroutineScope {
            (0 until workers).map { w ->
                async {
                    val scratch = Fuzzy.Scratch()
                    val idx = IntArrayList()
                    val score = IntArrayList()
                    val end = minOf(n, (w + 1) * chunk)
                    for (k in w * chunk until end) {
                        val i = from?.get(k) ?: k
                        val text = s.rel[i]
                        if (!wantHidden && isHidden(text)) continue
                        val m = Fuzzy.match(query, text, scratch, wantPositions = false) ?: continue
                        idx.add(i); score.add(m.score)
                    }
                    idx to score
                }
            }.awaitAll()
        }
        val total = parts.sumOf { it.first.size }
        val all = IntArray(total)
        val scores = IntArray(total)
        var p = 0
        for ((idx, sc) in parts) for (j in 0 until idx.size) { all[p] = idx[j]; scores[p] = sc[j]; p++ }
        synchronized(lock) { lastQuery = query; lastMatches = all; lastSnap = s }

        // Rank: score, then shorter path, then fewer folders deep.
        val order = (0 until total).sortedWith { a, b ->
            val d = scores[b] - scores[a]
            if (d != 0) d else s.rel[all[a]].length - s.rel[all[b]].length
        }.take(limit)
        val scratch = Fuzzy.Scratch()
        order.map { k ->
            val i = all[k]
            val rel = s.rel[i]
            val m = Fuzzy.match(query, rel, scratch, wantPositions = true)
            Hit(Loc.local(s.roots[s.vol[i].toInt()] + "/" + rel), rel, s.dir[i], scores[k], m?.positions ?: IntArray(0))
        }
    }

    private fun isHidden(rel: String): Boolean = rel.startsWith('.') || rel.contains("/.")

    private class IntArrayList {
        var a = IntArray(256); var size = 0
        fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
        operator fun get(i: Int) = a[i]
    }

    // ---- storage ----------------------------------------------------------

    private class Db(context: Context) : SQLiteOpenHelper(context, "index.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE entries(path TEXT PRIMARY KEY, dir INTEGER NOT NULL, size INTEGER NOT NULL, mtime INTEGER NOT NULL) WITHOUT ROWID")
            db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)")
        }
        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

        fun scannedAt(): Long = readableDatabase.rawQuery("SELECT v FROM meta WHERE k='scannedAt'", null).use { c ->
            if (c.moveToFirst()) c.getString(0).toLongOrNull() ?: 0 else 0
        }

        fun setScannedAt(w: SQLiteDatabase, at: Long) {
            w.insertWithOnConflict("meta", null, ContentValues().apply { put("k", "scannedAt"); put("v", at.toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
        }

        fun writeAsync(path: String, f: File) {
            runCatching {
                val w = writableDatabase
                if (f.exists()) {
                    w.insertWithOnConflict("entries", null, ContentValues().apply {
                        put("path", path); put("dir", if (f.isDirectory) 1 else 0); put("size", f.length()); put("mtime", f.lastModified())
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                } else {
                    w.delete("entries", "path=? OR path LIKE ?", arrayOf(path, "$path/%"))
                }
            }
        }
    }

    companion object {
        private const val TAG = "FileIndex"
        private val SKIP = setOf(".git", ".gradle", "node_modules", ".thumbnails", ".cache", ".venv", "__pycache__", LocalTrasher.DIR)

        fun skipDir(abs: String, name: String): Boolean =
            name in SKIP || abs.endsWith("/Android/data") || abs.endsWith("/Android/obb")
    }
}
