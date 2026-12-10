package dev.d3spr.darkfield.files.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.d3spr.darkfield.files.FilesApp
import dev.d3spr.darkfield.files.archive.ArchiveFs
import dev.d3spr.darkfield.files.archive.Compressor
import dev.d3spr.darkfield.files.archive.Format
import dev.d3spr.darkfield.files.archive.Pack
import dev.d3spr.darkfield.files.convert.Converter
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Kinds
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.Remote
import dev.d3spr.darkfield.files.data.LocalTrasher
import dev.d3spr.darkfield.files.data.Storage
import dev.d3spr.darkfield.files.data.Volume
import dev.d3spr.darkfield.files.ops.Done
import dev.d3spr.darkfield.files.search.Hit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One browser pane: where it is, what's there, what's picked. Two of these side by side on a wide screen. */
class Pane(start: Loc) {
    var loc by mutableStateOf(start)
    var entries by mutableStateOf<List<Entry>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val selected = mutableStateListOf<Loc>()
    val selecting get() = selected.isNotEmpty()
    /** Scroll position per folder, so going back lands where you were. */
    val scrolls = HashMap<Loc, Pair<Int, Int>>()
    var list = LazyListState()
}

/** Things picked up with copy or move, waiting for "paste here". */
data class Carry(val move: Boolean, val items: List<Entry>)

enum class Dialog { NONE, RENAME, NEW_FOLDER, STORAGE, SORT, REMOTE, COMPRESS }

class FilesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FilesApp
    val prefs = app.prefs
    val ops = app.ops
    val index = app.index
    val home: String = Environment.getExternalStorageDirectory().absolutePath

    val panes = listOf(Pane(prefs.last.value.takeIf { it.isLocal && File(it.path).isDirectory } ?: Loc.local(home)), Pane(Loc.local(home)))
    var active by mutableStateOf(0)
    val pane get() = panes[active]

    var query by mutableStateOf("")
    var hits by mutableStateOf<List<Hit>>(emptyList())
    var searchMillis by mutableStateOf(0L)

    var sheet by mutableStateOf<Entry?>(null)
    var carry by mutableStateOf<Carry?>(null)
    var dialog by mutableStateOf(Dialog.NONE)
    var dialogTarget by mutableStateOf<Entry?>(null)
    var lastDone by mutableStateOf<Done?>(null)
    var volumes by mutableStateOf<List<Volume>>(emptyList())
    var remoteUp by mutableStateOf<Map<String, Boolean>>(emptyMap())
    var editing by mutableStateOf<Remote?>(null)
    var compressing by mutableStateOf<List<Entry>>(emptyList())
    /** Set by the screen from its width; the sheet offers "copy →" instead of carrying. */
    var isWide by mutableStateOf(false)
    /** The PDF open in the viewer, if any. */
    var pdf by mutableStateOf<Entry?>(null)

    private var doneTimer: Job? = null

    init {
        app.startIndexing()
        panes.forEach { load(it) }
        refreshVolumes()
        viewModelScope.launch {
            snapshotFlow { query }.debounce(30).distinctUntilChanged().collectLatest { q ->
                if (q.isBlank()) { hits = emptyList(); return@collectLatest }
                val t = System.nanoTime()
                val showHidden = prefs.settings.value.showHidden
                hits = index.search(q, showHidden = showHidden)
                searchMillis = (System.nanoTime() - t) / 1_000_000
            }
        }
        viewModelScope.launch {
            app.touched.collect { locs ->
                for (p in panes) if (locs.any { it == p.loc || it.parent == p.loc } || p.loc.fs == LocalTrasher.TRASH) load(p, keepScroll = true)
                refreshVolumes()
            }
        }
        viewModelScope.launch {
            ops.finished.collect { done ->
                lastDone = done
                doneTimer?.cancel()
                doneTimer = launch { delay(8000); if (lastDone === done) lastDone = null }
                if (done.error != null && done.error != "cancelled") toast("${done.summary}: ${done.error}")
            }
        }
        viewModelScope.launch {
            // Watch what's on screen and bookmarked, so new files show up without a pull.
            snapshotFlow { panes.map { it.loc } + prefs.bookmarks.value.map { it.loc } }.collect { locs ->
                val dirs = locs.filter { it.isLocal }.map { it.path } +
                    listOf("Download", "DCIM/Camera", "Pictures/Screenshots", "Documents").map { "$home/$it" }
                app.freshness.watch(dirs)
            }
        }
    }

    // ---- moving around ----------------------------------------------------

    fun go(loc: Loc, p: Pane = pane) {
        p.scrolls[p.loc] = p.list.firstVisibleItemIndex to p.list.firstVisibleItemScrollOffset
        p.loc = loc
        p.selected.clear()
        val (i, o) = p.scrolls[loc] ?: (0 to 0)
        p.list = LazyListState(i, o)
        if (p === panes[0] && loc.isLocal) prefs.last.update { loc }
        load(p)
    }

    /** Up one level; false when already at a root, so back can leave the app. */
    fun up(p: Pane = pane): Boolean {
        val loc = p.loc
        if (loc.fs == RECENT || loc.fs == LocalTrasher.TRASH) { go(Loc.local(home), p); return true }
        if (loc.isLocal && (loc.path == home || volumes.any { it.path == loc.path })) return false
        // Leaving an archive or a remote's root goes back to where it was opened from.
        if (!loc.isLocal && (loc.path == "/" || loc.path == runCatching { app.fs(loc.fs).root }.getOrNull())) {
            val back = if (loc.fs.startsWith("archive:")) Loc.local(loc.fs.removePrefix("archive:")).parent else null
            go(back ?: Loc.local(home), p)
            return true
        }
        val parent = loc.parent ?: return false
        go(parent, p)
        return true
    }

    fun load(p: Pane, keepScroll: Boolean = false) {
        val loc = p.loc
        viewModelScope.launch {
            p.loading = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (loc.fs) {
                        RECENT -> prefs.recents.value.mapNotNull { r ->
                            app.local.stat(r.loc.path)?.copy(note = r.loc.parent?.path?.removePrefix(home)?.trimStart('/')?.ifEmpty { "~" })
                        }
                        LocalTrasher.TRASH -> app.local.trasher.list(volumes.map { it.path }.ifEmpty { listOf(home) })
                        else -> sort(app.fs(loc.fs).list(loc.path))
                    }
                }
            }
            if (p.loc != loc) return@launch
            p.loading = false
            result.onSuccess { p.entries = it; p.error = null }
                .onFailure { p.entries = emptyList(); p.error = it.message ?: it.javaClass.simpleName }
            if (!keepScroll) p.list.scrollToItem(p.scrolls[loc]?.first ?: 0, p.scrolls[loc]?.second ?: 0)
        }
    }

    private fun sort(list: List<Entry>): List<Entry> {
        val s = prefs.settings.value
        val shown = if (s.showHidden) list else list.filterNot { it.hidden }
        val by: Comparator<Entry> = when (s.sort) {
            "modified" -> compareByDescending { it.modified }
            "size" -> compareByDescending { it.size }
            else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        return shown.sortedWith(if (s.foldersFirst) compareByDescending<Entry> { it.isDir }.then(by) else by)
    }

    fun refreshVolumes() {
        viewModelScope.launch { volumes = withContext(Dispatchers.IO) { Storage.volumes(app) } }
    }

    // ---- remote places ----------------------------------------------------

    /** Knock on each remote's port every 30 s while Files is on screen. */
    suspend fun probeRemotes() {
        while (true) {
            remoteUp = app.remotes.probe(prefs.remotes.value)
            delay(30_000)
        }
    }

    fun openRemote(r: Remote, p: Pane = pane) {
        if (app.secrets.get(r.id) == null) { editRemote(r); return }
        viewModelScope.launch {
            p.loading = true
            p.error = null
            val result = runCatching { app.remotes.connect(r) }
            p.loading = false
            result.onSuccess { go(Loc(r.fsId, it.root), p) }
                .onFailure { toast("${r.label}: ${it.message ?: it.javaClass.simpleName}") }
        }
    }

    fun hasPassword(r: Remote) = app.secrets.get(r.id) != null

    fun editRemote(r: Remote) { editing = r; dialog = Dialog.REMOTE }

    fun saveRemote(old: Remote, new: Remote, password: String?) {
        app.remotes.disconnect(old)
        prefs.remotes.update { list -> list.map { if (it.id == old.id) new else it } }
        if (!password.isNullOrEmpty()) app.secrets.put(new.id, password)
        dialog = Dialog.NONE
        editing = null
        openRemote(new)
    }

    /** The label and root path of a remote place, for crumbs. */
    fun rootOf(loc: Loc): Pair<String, String> {
        val fs = app.mounts[loc.fs]
        return (fs?.rootLabel ?: loc.fs.substringAfter(':')) to (fs?.root ?: "/")
    }

    // ---- tapping things ---------------------------------------------------

    fun tap(e: Entry, p: Pane = pane) {
        if (p.selecting) { toggle(e, p); return }
        when {
            e.loc.fs == LocalTrasher.TRASH -> sheet = e
            e.isDir -> go(e.loc, p)
            else -> open(e)
        }
    }

    fun hold(e: Entry, p: Pane = pane) {
        active = panes.indexOf(p)
        if (p.selecting) toggle(e, p) else sheet = e
    }

    fun toggle(e: Entry, p: Pane = pane) {
        if (e.loc in p.selected) p.selected.remove(e.loc) else p.selected.add(e.loc)
    }

    fun selectAll(p: Pane = pane) { p.selected.clear(); p.selected.addAll(p.entries.map { it.loc }) }

    fun selection(p: Pane = pane): List<Entry> = p.entries.filter { it.loc in p.selected }

    fun openHit(h: Hit) {
        val loc = h.loc
        if (h.isDir) { go(loc); query = "" } else {
            app.local.stat(loc.path)?.let { open(it) }
        }
    }

    /** A hit's folder, with the hit scrolled into view. */
    fun reveal(h: Hit) {
        val parent = h.loc.parent ?: return
        query = ""
        go(parent)
        viewModelScope.launch {
            snapshotFlow { pane.loading to pane.loc }.first { (loading, loc) -> !loading && loc == parent }
            val i = pane.entries.indexOfFirst { it.loc == h.loc }
            if (i >= 0) pane.list.scrollToItem((i - 3).coerceAtLeast(0))
        }
    }

    fun open(e: Entry, chooser: Boolean = false) {
        if (!e.loc.isLocal) { toast("open remote files by copying them here first"); return }
        if (!chooser && Kinds.of(e) == dev.d3spr.darkfield.files.data.Kind.PDF) { openPdf(e); return }
        if (!chooser && Kinds.of(e) == dev.d3spr.darkfield.files.data.Kind.ARCHIVE && Format.of(e.name) != null) { openArchive(e); return }
        prefs.touch(e.loc)
        val file = File(e.loc.path)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        val mime = Kinds.mime(e.name)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val intent = if (chooser) Intent.createChooser(view, e.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else view
        try { app.startActivity(intent) } catch (_: ActivityNotFoundException) { toast("nothing on mobius opens .${e.ext}") }
    }

    fun share(items: List<Entry>) {
        val files = items.filter { it.loc.isLocal && !it.isDir }
        if (files.isEmpty()) { toast("share files, not folders"); return }
        val uris = files.map { FileProvider.getUriForFile(app, "${app.packageName}.files", File(it.loc.path)) }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = files.map { Kinds.mime(it.name) }.distinct().singleOrNull() ?: "*/*"
        send.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        app.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- operations -------------------------------------------------------

    fun pickUp(items: List<Entry>, move: Boolean) {
        carry = Carry(move, items)
        sheet = null
        panes.forEach { it.selected.clear() }
    }

    fun paste(into: Loc = pane.loc) {
        val c = carry ?: return
        if (!canWrite(into)) { toast("can't paste into ${into.name}"); return }
        if (c.items.any { into.path == it.loc.path || into.path.startsWith(it.loc.path + "/") && into.fs == it.loc.fs }) {
            toast("can't put a folder inside itself"); return
        }
        if (c.move) ops.move(c.items, into) else ops.copy(c.items, into)
        carry = null
    }

    /** Wide screen: send straight to the other pane, no carrying. */
    fun toOtherPane(items: List<Entry>, move: Boolean) {
        val other = panes[1 - active].loc
        if (!canWrite(other)) { toast("can't put things in ${other.name}"); return }
        if (move) ops.move(items, other) else ops.copy(items, other)
        sheet = null
        pane.selected.clear()
    }

    fun canWrite(loc: Loc) = loc.fs != RECENT && loc.fs != LocalTrasher.TRASH && runCatching { !app.fs(loc.fs).readOnly }.getOrDefault(false)

    fun trash(items: List<Entry>) {
        sheet = null
        panes.forEach { it.selected.clear() }
        ops.trash(items)
    }

    fun restore(e: Entry) {
        sheet = null
        val token = e.loc.path
        ops.run("restoring ${e.name}") {
            val path = app.local.trasher.restore(token)
            Done(ops.nextId(), "restored ${e.name}", touched = listOfNotNull(Loc.local(path), Loc.local(path).parent, Loc(LocalTrasher.TRASH, "/")))
        }
    }

    fun rename(e: Entry, name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || clean == e.name || clean.contains('/')) return
        ops.rename(e, clean)
    }

    fun newFolder(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || clean.contains('/')) return
        val at = pane.loc
        ops.run("making $clean") {
            val fs = app.fs(at.fs)
            val target = at.child(clean)
            check(!fs.exists(target.path)) { "$clean already exists" }
            fs.mkdirs(target.path)
            Done(ops.nextId(), "made $clean", undo = { fs.trasher.trash(target.path, true) }, touched = listOf(at, target))
        }
    }

    fun undo(done: Done) {
        val u = done.undo ?: return
        lastDone = null
        ops.run("undoing") {
            u()
            Done(ops.nextId(), "undid: ${done.summary}", touched = done.touched)
        }
    }

    fun toggleBookmark(loc: Loc) {
        prefs.toggleBookmark(loc)
        sheet = null
    }

    fun setSort(sort: String? = null, hidden: Boolean? = null, foldersFirst: Boolean? = null) {
        prefs.settings.update { s ->
            s.copy(sort = sort ?: s.sort, showHidden = hidden ?: s.showHidden, foldersFirst = foldersFirst ?: s.foldersFirst)
        }
        panes.forEach { load(it, keepScroll = true) }
    }

    fun copyPath(e: Entry) {
        val cm = app.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("path", e.loc.toString()))
        sheet = null
    }

    // ---- archives -----------------------------------------------------------

    fun openArchive(e: Entry, p: Pane = pane) {
        sheet = null
        val format = Format.of(e.name) ?: return toast("not an archive Files knows")
        if (!e.loc.isLocal) return toast("copy it to mobius first")
        viewModelScope.launch {
            p.loading = true
            val fs = withContext(Dispatchers.IO) { runCatching { ArchiveFs(File(e.loc.path), format) } }
            p.loading = false
            fs.onSuccess { app.mounts[it.id] = it; go(Loc(it.id, "/"), p) }
                .onFailure { toast("can't read ${e.name}: ${it.message}") }
        }
    }

    fun extract(e: Entry) {
        sheet = null
        val format = Format.of(e.name) ?: return
        if (!e.loc.isLocal) return toast("copy it to mobius first")
        val src = File(e.loc.path)
        ops.run("extracting ${e.name}") {
            val job = kotlin.coroutines.coroutineContext.job
            val archive = ArchiveFs(src, format)
            val dest = dev.d3spr.darkfield.files.data.Names.free(File(src.parentFile, Format.stem(src.name))) { it.exists() }
            dest.mkdirs()
            plan(src.length(), 0)
            try {
                archive.extractAll(dest, { item(it) }) { i, o -> copyBlocking(i, o) { job.isActive } }
            } catch (t: Throwable) {
                // Don't leave half an extraction lying around as if it were whole.
                runCatching { app.local.trasher.trash(dest.absolutePath, true) }
                throw t
            }
            val loc = Loc.local(dest.absolutePath)
            Done(ops.nextId(), "extracted ${e.name}", undo = { app.local.trasher.trash(dest.absolutePath, true) }, touched = listOfNotNull(loc, loc.parent))
        }
    }

    fun compressDialog(items: List<Entry>) {
        compressing = items
        dialog = Dialog.COMPRESS
    }

    fun compress(items: List<Entry>, pack: Pack, name: String) {
        dialog = Dialog.NONE
        val dir = items.first().loc.parent ?: return
        val at = if (dir.isLocal) dir else Loc.local(home + "/Download")
        val base = name.trim().ifEmpty { if (items.size == 1) items[0].name.substringBeforeLast('.').ifEmpty { items[0].name } else "archive" }
        ops.run("compressing ${if (items.size == 1) items[0].name else "${items.size} items"}") {
            val job = kotlin.coroutines.coroutineContext.job
            val out = dev.d3spr.darkfield.files.data.Names.free(File(at.path, "$base.${pack.ext}")) { it.exists() }
            plan(items.sumOf { it.size }, 0)
            try {
                Compressor.write(pack, items, app::fs, out, { item(it) }) { i, o -> copyBlocking(i, o) { job.isActive } }
            } catch (t: Throwable) {
                runCatching { if (out.exists()) app.local.trasher.trash(out.absolutePath, false) }
                throw t
            }
            val loc = Loc.local(out.absolutePath)
            Done(ops.nextId(), "made ${out.name}", undo = { app.local.trasher.trash(out.absolutePath, false) }, touched = listOf(at, loc))
        }
    }

    // ---- converting, pdf, checksums --------------------------------------

    fun convertTargets(e: Entry): List<String> = if (e.isDir || !e.loc.isLocal) emptyList() else Converter.targets(e.name)

    fun convertWhere(e: Entry) = "on mobius"

    fun convert(e: Entry, target: String) {
        sheet = null
        val src = File(e.loc.path)
        ops.run("converting ${e.name} → $target") {
            val out = Converter.output(src, target)
            item(out.name)
            Converter.convert(app, src, target, out) { fraction(it) }
            val loc = Loc.local(out.absolutePath)
            Done(ops.nextId(), "made ${out.name}", undo = { app.local.trasher.trash(out.absolutePath, false) }, touched = listOfNotNull(loc, loc.parent))
        }
    }

    fun openPdf(e: Entry) {
        sheet = null
        prefs.touch(e.loc)
        pdf = e
    }

    fun checksum(e: Entry) {
        sheet = null
        ops.run("hashing ${e.name}") {
            plan(e.size, 1)
            val md = java.security.MessageDigest.getInstance("SHA-256")
            app.fs(e.loc.fs).openRead(e.loc.path).use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    bytes(n.toLong())
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            val cm = app.getSystemService(android.content.ClipboardManager::class.java)
            withContext(Dispatchers.Main) { cm.setPrimaryClip(ClipData.newPlainText("sha256", hex)) }
            Done(ops.nextId(), "sha-256 copied: ${hex.take(16)}…")
        }
    }

    fun toast(msg: String) = Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()

    companion object {
        const val RECENT = "recent"
    }
}
