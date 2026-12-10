package dev.d3spr.darkfield.files.ops

import android.util.Log
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.Names
import dev.d3spr.darkfield.files.data.Vfs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

/** What's running now. [total] is bytes, or 0 when unknown (shown as items instead). */
data class Progress(
    val title: String,
    val detail: String = "",
    val done: Long = 0,
    val total: Long = 0,
    val items: Int = 0,
    val itemsTotal: Int = 0,
    val bytesPerSec: Long = 0,
    val queued: Int = 0,
) {
    val fraction: Float get() = when {
        total > 0 -> (done.toFloat() / total).coerceIn(0f, 1f)
        itemsTotal > 0 -> items.toFloat() / itemsTotal
        else -> 0f
    }
}

/** A finished operation. [undo] puts things back; null when there's nothing to undo. */
data class Done(
    val id: Long,
    val summary: String,
    val error: String? = null,
    val undo: (suspend () -> Unit)? = null,
    val touched: List<Loc> = emptyList(),
)

/** Handed to a running operation so it can report, check for cancel, and copy with progress. */
class Reporter internal constructor(private val ops: Ops, private val title: String) {
    private var done = 0L
    private var total = 0L
    private var items = 0
    private var itemsTotal = 0
    private var detail = ""
    private var lastEmit = 0L
    private var windowStart = System.nanoTime()
    private var windowBytes = 0L
    private var rate = 0L

    fun plan(bytes: Long, items: Int) { total = bytes; itemsTotal = items; emit(true) }
    fun item(name: String) { detail = name; emit(true) }
    fun itemDone() { items++; emit(false) }
    /** For work measured in percent rather than bytes (media conversion). */
    fun fraction(f: Float) { total = 1000; done = (f.coerceIn(0f, 1f) * 1000).toLong(); emit(false) }
    fun bytes(n: Long) {
        done += n
        windowBytes += n
        val now = System.nanoTime()
        if (now - windowStart > 1_000_000_000L) {
            rate = windowBytes * 1_000_000_000L / (now - windowStart)
            windowStart = now; windowBytes = 0
        }
        emit(false)
    }

    private fun emit(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastEmit < 100) return
        lastEmit = now
        ops.publish(Progress(title, detail, done, total, items, itemsTotal, rate))
    }

    /**
     * The same copy for code that can't suspend (archive libraries call back
     * synchronously). Checks [active] between chunks so cancel still works.
     */
    fun copyBlocking(input: InputStream, output: OutputStream, active: () -> Boolean) {
        val buf = ByteArray(256 * 1024)
        input.use { i ->
            output.use { o ->
                while (true) {
                    if (!active()) throw CancellationException("cancelled")
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    bytes(n.toLong())
                }
            }
        }
    }

    suspend fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(256 * 1024)
        input.use { i ->
            output.use { o ->
                while (true) {
                    coroutineContext.ensureActive()
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    bytes(n.toLong())
                }
            }
        }
    }
}

/**
 * The one queue every file operation goes through: copy, move, rename,
 * trash, and the longer jobs (extract, compress, convert). Runs them one at a
 * time on IO, reports [progress], and posts each result with its undo to
 * [finished]. Nothing here ever deletes: undoing a copy trashes the copy, a
 * move across filesystems trashes the source once the copy is complete.
 */
class Ops(private val scope: CoroutineScope, private val fsFor: (String) -> Vfs, private val onTouched: (List<Loc>) -> Unit) {
    private data class Task(val title: String, val block: suspend Reporter.() -> Done)

    private val queue = Channel<Task>(Channel.UNLIMITED)
    private var queued = 0
    private var current: Job? = null
    private var ids = 0L

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _finished = MutableSharedFlow<Done>(extraBufferCapacity = 16)
    val finished: SharedFlow<Done> = _finished.asSharedFlow()

    /** Fired when work is queued, so the service can come up for long jobs. */
    var onBusy: () -> Unit = {}

    init {
        scope.launch(Dispatchers.IO) {
            for (task in queue) {
                queued--
                val job = launch {
                    val reporter = Reporter(this@Ops, task.title)
                    publish(Progress(task.title, queued = queued))
                    val result = try {
                        task.block(reporter)
                    } catch (e: CancellationException) {
                        Done(++ids, task.title, error = "cancelled")
                    } catch (e: Exception) {
                        Log.w(TAG, "${task.title} failed", e)
                        Done(++ids, task.title, error = e.message ?: e.javaClass.simpleName)
                    }
                    if (result.touched.isNotEmpty()) onTouched(result.touched)
                    _finished.emit(result)
                }
                current = job
                job.join()
                current = null
                _progress.value = null
            }
        }
    }

    internal fun publish(p: Progress) { _progress.value = p.copy(queued = queued) }

    fun cancel() { current?.cancel() }

    /** Queue a custom job (extract, compress, convert…). */
    fun run(title: String, block: suspend Reporter.() -> Done) {
        queued++
        queue.trySend(Task(title, block))
        onBusy()
    }

    fun nextId() = ++ids

    // ---- the everyday four ------------------------------------------------

    fun copy(srcs: List<Entry>, dest: Loc) = run("copying ${label(srcs)}") {
        val made = mutableListOf<Entry>()
        transfer(srcs, dest, made, move = false)
        val summary = "copied ${label(srcs)} → ${dest.name}"
        Done(nextId(), summary, undo = { trashAll(made) }, touched = listOf(dest) + made.map { it.loc })
    }

    fun move(srcs: List<Entry>, dest: Loc) = run("moving ${label(srcs)}") {
        val moves = mutableListOf<Pair<Loc, Loc>>()
        val made = mutableListOf<Entry>()
        val trashed = mutableListOf<Pair<String, String>>()
        val dfs = fsFor(dest.fs)
        // Same filesystem: rename, instant and atomic. Anything else: copy, then trash the source.
        val (fast, slow) = srcs.partition { it.loc.fs == dest.fs }
        for (src in fast) {
            if (src.loc.parent == dest) continue
            val target = dest.child(Names.freeName(src.name) { dfs.exists(dest.child(it).path) })
            if (dfs.rename(src.loc.path, target.path)) moves += src.loc to target else slowCopyAndTrash(src, dest, made, trashed)
            itemDone()
        }
        for (src in slow) slowCopyAndTrash(src, dest, made, trashed)
        val summary = "moved ${label(srcs)} → ${dest.name}"
        Done(
            nextId(), summary,
            undo = {
                for ((from, to) in moves.reversed()) fsFor(to.fs).rename(to.path, from.path)
                for ((fs, token) in trashed) fsFor(fs).trasher.restore(token)
                trashAll(made)
            },
            touched = listOf(dest) + srcs.mapNotNull { it.loc.parent } + moves.map { it.second } + made.map { it.loc },
        )
    }

    private suspend fun Reporter.slowCopyAndTrash(src: Entry, dest: Loc, made: MutableList<Entry>, trashed: MutableList<Pair<String, String>>) {
        val before = made.size
        transfer(listOf(src), dest, made, move = true)
        if (made.size > before) trashed += src.loc.fs to fsFor(src.loc.fs).trasher.trash(src.loc.path, src.isDir)
    }

    fun rename(src: Entry, newName: String) = run("renaming ${src.name}") {
        val fs = fsFor(src.loc.fs)
        val parent = src.loc.parent ?: error("can't rename the root")
        val target = parent.child(newName)
        check(!fs.exists(target.path)) { "$newName already exists" }
        check(fs.rename(src.loc.path, target.path)) { "couldn't rename ${src.name}" }
        Done(
            nextId(), "renamed ${src.name} → $newName",
            undo = { fs.rename(target.path, src.loc.path) },
            touched = listOf(parent, target),
        )
    }

    fun trash(srcs: List<Entry>) = run("trashing ${label(srcs)}") {
        plan(0, srcs.size)
        val tokens = srcs.map { e ->
            item(e.name)
            val t = e.loc.fs to fsFor(e.loc.fs).trasher.trash(e.loc.path, e.isDir)
            itemDone()
            t
        }
        Done(
            nextId(), "trashed ${label(srcs)}",
            undo = { for ((fs, token) in tokens) fsFor(fs).trasher.restore(token) },
            touched = srcs.mapNotNull { it.loc.parent } + srcs.map { it.loc },
        )
    }

    // ---- copying trees ----------------------------------------------------

    private suspend fun Reporter.transfer(srcs: List<Entry>, dest: Loc, made: MutableList<Entry>, move: Boolean) {
        val dfs = fsFor(dest.fs)
        var bytes = 0L
        var count = 0
        for (s in srcs) walk(s) { e -> if (!e.isDir) { bytes += e.size; count++ } }
        plan(bytes, count)
        for (src in srcs) {
            coroutineContext.ensureActive()
            val name = Names.freeName(src.name) { dfs.exists(dest.child(it).path) }
            val target = dest.child(name)
            copyTree(src, target)
            dfs.stat(target.path)?.let { made += it }
        }
    }

    private suspend fun Reporter.copyTree(src: Entry, target: Loc) {
        val sfs = fsFor(src.loc.fs)
        val dfs = fsFor(target.fs)
        if (src.isDir) {
            dfs.mkdirs(target.path)
            for (child in sfs.list(src.loc.path)) copyTree(child, target.child(child.name))
        } else {
            item(src.name)
            target.parent?.let { dfs.mkdirs(it.path) }
            copyStream(sfs.openRead(src.loc.path), dfs.openWrite(target.path))
            if (src.modified > 0) dfs.setModified(target.path, src.modified)
            itemDone()
        }
    }

    private suspend fun walk(e: Entry, visit: (Entry) -> Unit) {
        coroutineContext.ensureActive()
        visit(e)
        if (e.isDir) for (c in fsFor(e.loc.fs).list(e.loc.path)) walk(c, visit)
    }

    private fun trashAll(made: List<Entry>) {
        for (e in made.reversed()) fsFor(e.loc.fs).trasher.trash(e.loc.path, e.isDir)
    }

    private fun label(srcs: List<Entry>) = if (srcs.size == 1) srcs[0].name else "${srcs.size} items"

    private companion object { const val TAG = "Ops" }
}
