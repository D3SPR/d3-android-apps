package dev.d3spr.darkfield.music.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one library, shared by the UI and the playback service (same process).
 * Loads the cached table at once, then rescans whenever MediaStore changes.
 */
class Library(private val context: Context, private val folders: () -> List<String>) {
    data class State(val snapshot: Snapshot = Snapshot.EMPTY, val scanned: Int = 0, val scanTotal: Int = 0, val loaded: Boolean = false) {
        val scanning get() = scanTotal > 0
    }

    private val db = LibraryDb(context)
    private val scanner = Scanner(context, db, folders)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanLock = Mutex()
    private var pending: Job? = null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    val snapshot: Snapshot get() = _state.value.snapshot

    init {
        scope.launch { reload() }
        context.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = rescanSoon()
            },
        )
    }

    fun canRead(): Boolean = context.checkSelfPermission(
        if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE,
    ) == PackageManager.PERMISSION_GRANTED

    /** MediaStore fires in bursts while files copy in; wait for it to settle. */
    fun rescanSoon(delayMs: Long = 1500) {
        pending?.cancel()
        pending = scope.launch { delay(delayMs); rescan() }
    }

    suspend fun rescan() {
        if (!canRead()) return
        scanLock.withLock {
            scanner.scan(
                onProgress = { done, total -> _state.update { it.copy(scanned = done, scanTotal = total) } },
                onPass = { reloadBlocking() },
            )
            reloadBlocking()
        }
    }

    private fun reload() = reloadBlocking()

    private fun reloadBlocking() {
        val snap = Snapshot(inFolders(db.tracks()), db.playlists(), db.stats(), db.favorites(), db.noShuffle(), flagMap())
        _state.update { it.copy(snapshot = snap, loaded = true) }
    }

    /**
     * Only songs under the chosen folders. The scan already prunes the rest,
     * but the cached table can predate a folder change until it runs.
     */
    private fun inFolders(tracks: List<Track>): List<Track> {
        val roots = folders().map(Scanner::normFolder).filter { it.isNotEmpty() }
        if (roots.isEmpty()) return tracks
        return tracks.filter { t -> roots.any { t.folder.startsWith(it, ignoreCase = true) } }
    }

    /** Swaps one part of the snapshot without re-reading the track table (regrouping a few thousand tracks takes milliseconds). */
    private fun refresh(
        playlists: List<Playlist>? = null,
        stats: Map<String, LibraryDb.Stat>? = null,
        favorites: List<String>? = null,
        noShuffle: Set<String>? = null,
        lyricFlags: Map<String, LyricFlag>? = null,
    ) = _state.update {
        val s = it.snapshot
        it.copy(
            snapshot = Snapshot(
                s.tracks, playlists ?: s.playlists, stats ?: s.stats, favorites ?: s.favoriteKeys,
                noShuffle ?: s.noShuffle, lyricFlags ?: s.lyricFlags,
            ),
        )
    }

    private fun flagMap() = db.lyricFlags().associateBy { it.key }

    private fun refreshStats() = refresh(stats = db.stats())

    fun countPlay(t: Track) = scope.launch { db.countPlay(t.key, System.currentTimeMillis()); refreshStats() }

    fun countSkip(t: Track) = scope.launch { db.countSkip(t.key) }

    fun vote(t: Track, up: Boolean) = scope.launch { db.vote(t.key, up); refreshStats() }

    // --- shuffle all ---

    /** Leaves songs or albums (by key) out of shuffle all, or lets them back in. */
    fun setNoShuffle(keys: List<String>, out: Boolean) = scope.launch { db.setNoShuffle(keys, out); refresh(noShuffle = db.noShuffle()) }

    // --- lyric flags ---

    fun setLyricFlag(f: LyricFlag) = scope.launch {
        db.setLyricFlag(f.copy(updated = System.currentTimeMillis()))
        val flags = db.lyricFlags()
        refresh(lyricFlags = flags.associateBy { it.key })
        LyricFlags.export(context, flags)
    }

    // --- feedback ---

    /** Keeps a note on why [t] was disliked, and mirrors all notes to JSON. */
    fun addFeedback(t: Track, text: String) = scope.launch {
        db.addFeedback(Feedback.of(t, text))
        SongFeedback.export(context, db.feedback())
    }

    // --- favorites ---

    fun setFavorite(tracks: List<Track>, on: Boolean) = scope.launch { db.setFavorite(tracks.map { it.key }.distinct(), on); refresh(favorites = db.favorites()) }

    // --- playlists ---

    fun createPlaylist(name: String, tracks: List<Track>) = scope.launch { db.createPlaylist(name, tracks.map { it.key }); reloadPlaylists() }

    fun addToPlaylist(p: Playlist, tracks: List<Track>) = scope.launch { db.setPlaylist(p.id, p.name, p.trackKeys + tracks.map { it.key }); reloadPlaylists() }

    fun savePlaylist(p: Playlist) = scope.launch { db.setPlaylist(p.id, p.name, p.trackKeys); reloadPlaylists() }

    fun deletePlaylist(p: Playlist) = scope.launch { db.deletePlaylist(p.id); reloadPlaylists() }

    private fun reloadPlaylists() = refresh(playlists = db.playlists())
}
