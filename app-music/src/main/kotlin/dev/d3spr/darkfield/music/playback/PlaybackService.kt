package dev.d3spr.darkfield.music.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.R
import dev.d3spr.darkfield.music.SavedQueue
import dev.d3spr.darkfield.music.library.Search
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.scrobble.Scrobbler
import dev.d3spr.darkfield.music.ui.MainActivity
import dev.d3spr.darkfield.music.widget.NowPlayingWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The player. ExoPlayer inside a MediaLibraryService, so the notification,
 * lock screen, Bluetooth buttons and Android Auto all drive the same session.
 * Handles audio focus and "becoming noisy", keeps the queue across restarts
 * and reboots, counts plays, runs the sleep timer and the equalizer.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val app get() = application as MusicApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val gain = GainProcessor()

    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private lateinit var eq: Eq
    private lateinit var scrobbler: Scrobbler

    /** The song we're timing for the play count, and how long it's actually played. */
    private var timing: Track? = null
    private var playedMs = 0L
    private var playingSince = 0L
    private var counted = false

    /** Sleep timer: when it fires (elapsed realtime), or 0 when off. */
    private var sleepAt = 0L

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this, Renderers(this))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        live = player
        eq = Eq(app.settings)
        eq.attach(player.audioSessionId)
        scrobbler = Scrobbler(this, app.settings)

        session = MediaLibrarySession.Builder(this, player, Callback())
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_music) })

        player.addListener(Listener())
        restoreQueue()
        main.postDelayed(saveTick, SAVE_EVERY_MS)

        // A ReplayGain setting changes the song that's playing now, not just the next one.
        scope.launch {
            app.settings.state.map { Triple(it.gainMode, it.preampDb, it.untaggedDb) }.distinctUntilChanged().drop(1).collect {
                val format = player.audioFormat ?: return@collect
                gain.applyNow(ReplayGain.linear(ReplayGain.tagsOf(format), app.settings.value))
            }
        }
        scope.launch { app.settings.state.map { it.eq }.distinctUntilChanged().collect { eq.apply(it) } }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    /** Swiped away from recents while paused: stop for real. Playing music keeps going. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            saveQueue()
            stopSelf()
        }
    }

    override fun onDestroy() {
        live = null
        saveQueue()
        main.removeCallbacksAndMessages(null)
        NowPlayingWidget.refresh(this)
        scope.cancel()
        eq.release()
        session.release()
        player.release()
        super.onDestroy()
    }

    // --- home screen widget ---

    /** Skipping through a few songs redraws the widget once, not once per song. */
    private val redrawWidget = Runnable { NowPlayingWidget.refresh(this) }

    private fun refreshWidget() {
        main.removeCallbacks(redrawWidget)
        main.postDelayed(redrawWidget, WIDGET_DEBOUNCE_MS)
    }

    // --- queue persistence ---

    private val saveTick = object : Runnable {
        override fun run() {
            if (player.isPlaying) saveQueue()
            checkSleep()
            main.postDelayed(this, SAVE_EVERY_MS)
        }
    }

    private fun saveQueue() {
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        app.queue.update {
            SavedQueue(
                trackIds = items.mapNotNull { Ids.trackId(it.mediaId) },
                next = items.map { it.mediaMetadata.extras?.getBoolean(EXTRA_NEXT) == true },
                index = player.currentMediaItemIndex,
                positionMs = player.currentPosition.coerceAtLeast(0),
                shuffle = player.shuffleModeEnabled,
                repeat = player.repeatMode,
            )
        }
    }

    /** Puts the last queue back, paused, once the library has loaded. */
    private fun restoreQueue() = scope.launch {
        val lib = awaitLibrary() ?: return@launch
        if (player.mediaItemCount > 0) return@launch
        val (items, index, pos) = savedItems(lib) ?: return@launch
        player.setMediaItems(items, index, pos)
        player.shuffleModeEnabled = app.queue.value.shuffle
        player.repeatMode = app.queue.value.repeat
        player.prepare()
    }

    private fun savedItems(lib: Snapshot): Triple<List<MediaItem>, Int, Long>? {
        val q = app.queue.value
        val pairs = q.trackIds.mapIndexedNotNull { i, id -> lib.byId[id]?.let { it.toMediaItem(q.next.getOrElse(i) { false }) to i } }
        if (pairs.isEmpty()) return null
        // Songs may have vanished since; keep the index on the same song.
        val index = pairs.indexOfFirst { it.second >= q.index }.coerceAtLeast(0)
        val pos = if (pairs.getOrNull(index)?.second == q.index) q.positionMs else 0L
        return Triple(pairs.map { it.first }, index, pos)
    }

    private suspend fun awaitLibrary(): Snapshot? =
        withTimeoutOrNull(10_000) { app.library.state.first { it.loaded } }?.snapshot

    // --- play counts, scrobbles ---

    private fun startTiming() {
        finishTiming()
        timing = player.currentMediaItem?.mediaId?.let(Ids::trackId)?.let { app.library.snapshot.byId[it] }
        playedMs = 0
        counted = false
        playingSince = if (player.isPlaying) SystemClock.elapsedRealtime() else 0
        timing?.let { if (player.isPlaying) scrobbler.nowPlaying(it) }
    }

    private fun pauseTiming() {
        if (playingSince > 0) playedMs += SystemClock.elapsedRealtime() - playingSince
        playingSince = 0
    }

    /** A play counts after half the song or four minutes, the usual scrobbling rule. */
    private fun checkCount() {
        val t = timing ?: return
        if (counted) return
        val now = playedMs + if (playingSince > 0) SystemClock.elapsedRealtime() - playingSince else 0
        if (now >= minOf(t.durationMs / 2, 4 * 60_000L) && t.durationMs > 30_000) {
            counted = true
            app.library.countPlay(t)
            scrobbler.scrobble(t, System.currentTimeMillis() - now)
        }
    }

    private fun finishTiming() {
        pauseTiming()
        checkCount()
        val t = timing
        if (t != null && !counted && playedMs in 1..10_000) app.library.countSkip(t)
        timing = null
    }

    // --- sleep timer ---

    private fun setSleep(minutes: Int) {
        sleepAt = if (minutes <= 0) 0 else SystemClock.elapsedRealtime() + minutes * 60_000L
        player.pauseAtEndOfMediaItems = false
        main.removeCallbacks(sleepFire)
        if (minutes > 0) main.postDelayed(sleepFire, minutes * 60_000L)
        publishExtras()
    }

    private val sleepFire = Runnable { checkSleep() }

    /** When the timer runs out, the current song still finishes; the player pauses at its end. */
    private fun checkSleep() {
        if (sleepAt > 0 && SystemClock.elapsedRealtime() >= sleepAt && !player.pauseAtEndOfMediaItems) {
            player.pauseAtEndOfMediaItems = true
            publishExtras()
        }
    }

    private fun publishExtras() {
        session.setSessionExtras(
            Bundle().apply {
                putLong(EXTRA_SLEEP_AT_WALL, if (sleepAt == 0L) 0 else System.currentTimeMillis() + (sleepAt - SystemClock.elapsedRealtime()))
                putBoolean(EXTRA_SLEEP_FINISHING, player.pauseAtEndOfMediaItems)
                putString(EXTRA_FORMAT, formatLabel())
                putFloat(EXTRA_GAIN_DB, gainDb())
                putInt(EXTRA_AUDIO_SESSION, player.audioSessionId)
            },
        )
    }

    private fun formatLabel(): String {
        val f = player.audioFormat ?: return ""
        val codec = f.sampleMimeType?.substringAfter('/')?.removePrefix("x-")?.replace("mp4a-latm", "aac")?.replace("mpeg", "mp3").orEmpty()
        val bits = when (f.pcmEncoding) {
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "24/"
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> "32/"
            C.ENCODING_PCM_16BIT -> "16/"
            else -> ""
        }
        val rate = if (f.sampleRate > 0) (f.sampleRate / 100 / 10f).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() } else ""
        return listOf(codec, "$bits$rate".takeIf { rate.isNotEmpty() }).filterNotNull().joinToString(" ")
    }

    private fun gainDb(): Float {
        val f = player.audioFormat ?: return 0f
        val lin = ReplayGain.linear(ReplayGain.tagsOf(f), app.settings.value)
        return (20 * kotlin.math.log10(lin))
    }

    private inner class Listener : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            startTiming()
            saveQueue()
            publishExtras()
            refreshWidget()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            refreshWidget()
            if (isPlaying) {
                playingSince = SystemClock.elapsedRealtime()
                timing?.let(scrobbler::nowPlaying)
            } else {
                pauseTiming()
                checkCount()
                saveQueue()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            refreshWidget()
            // The sleep timer's pause at the end of the song: switch it off.
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepAt > 0) {
                sleepAt = 0
                player.pauseAtEndOfMediaItems = false
                publishExtras()
            }
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = publishExtras()

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            eq.attach(audioSessionId)
            publishExtras()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                saveQueue()
                refreshWidget()
            }
        }
    }

    // --- session & browse tree ---

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_SLEEP, Bundle.EMPTY))
                .add(SessionCommand(CMD_RESCAN, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) = publishExtras()

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_SLEEP -> setSleep(args.getInt(ARG_MINUTES))
                CMD_RESCAN -> app.library.rescanSoon(0)
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folder(Ids.ROOT, "Music"), params))

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val lib = app.library.snapshot
            val all: List<MediaItem> = when {
                parentId == Ids.ROOT -> listOf(
                    folder(Ids.SHUFFLE, "Shuffle all", "${lib.shuffleTracks.size} songs", playable = true),
                    folder(Ids.FAVORITES, "Favorites", "${lib.favorites.size} songs", playable = true),
                    folder(Ids.RECENT, "Recently added"),
                    folder(Ids.ALBUMS, "Albums"),
                    folder(Ids.ARTISTS, "Artists"),
                    folder(Ids.GENRES, "Genres"),
                    folder(Ids.PLAYLISTS, "Playlists"),
                )
                parentId == Ids.ALBUMS -> lib.albums.map { it.toBrowse() }
                parentId == Ids.RECENT -> lib.recentlyAdded.take(50).map { it.toBrowse() }
                parentId == Ids.ARTISTS -> lib.artists.map { it.toBrowse() }
                parentId == Ids.GENRES -> lib.genres.map { it.toBrowse() }
                parentId == Ids.PLAYLISTS -> lib.playlists.map { it.toBrowse(lib) }
                parentId.startsWith("artist:") -> lib.artistByName[dev.d3spr.darkfield.music.library.norm(parentId.removePrefix("artist:"))]?.albums?.map { it.toBrowse() }.orEmpty()
                parentId.startsWith("genre:") -> lib.genres.firstOrNull { it.name == parentId.removePrefix("genre:") }?.albums?.map { it.toBrowse() }.orEmpty()
                else -> lib.tracksFor(parentId).map { it.toMediaItem() }
            }
            val from = (page * pageSize).coerceAtMost(all.size)
            val to = (from + pageSize).coerceAtMost(all.size)
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params))
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
            val item = app.library.snapshot.tracksFor(mediaId).singleOrNull()?.takeIf { mediaId.startsWith("track:") }?.toMediaItem()
                ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(item, null))
        }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
            val count = Search.run(app.library.snapshot, query).tracks.size
            session.notifySearchResultChanged(browser, query, count, params)
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val all = Search.run(app.library.snapshot, query, limit = 100).tracks.map { it.toMediaItem() }
            val from = (page * pageSize).coerceAtMost(all.size)
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, (from + pageSize).coerceAtMost(all.size))), params))
        }

        /**
         * Controllers (Auto, Bluetooth, our UI) send ids only; give them their
         * URIs back. A browsable id (an album) expands to its songs.
         */
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>): ListenableFuture<List<MediaItem>> {
            val lib = app.library.snapshot
            return Futures.immediateFuture(
                mediaItems.flatMap { item ->
                    val next = item.mediaMetadata.extras?.getBoolean(EXTRA_NEXT) == true
                    if (item.localConfiguration != null) listOf(item) else lib.tracksFor(item.mediaId).map { it.toMediaItem(next) }
                },
            )
        }

        /** Picking one song in Android Auto plays its album from there, not the song alone. */
        override fun onSetMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val lib = app.library.snapshot
            val single = mediaItems.singleOrNull()
            val track = single?.mediaId?.let(Ids::trackId)?.let(lib.byId::get)
            if (track != null && single.localConfiguration == null && controller.packageName != packageName) {
                val album = lib.albumByKey[track.albumKey]?.tracks.orEmpty()
                val i = album.indexOfFirst { it.id == track.id }
                if (i >= 0) return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(album.map { it.toMediaItem() }, i, startPositionMs))
            }
            val resolved = mediaItems.flatMap { item -> if (item.localConfiguration != null) listOf(item) else lib.tracksFor(item.mediaId).map { it.toMediaItem() } }
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(resolved, startIndex.coerceIn(0, (resolved.size - 1).coerceAtLeast(0)), startPositionMs))
        }

        /** Play pressed on headphones or the system's resume card after a reboot: bring back the last queue. */
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val future = com.google.common.util.concurrent.SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val lib = awaitLibrary()
                val saved = lib?.let(::savedItems)
                if (saved == null) future.setException(UnsupportedOperationException("nothing to resume"))
                else {
                    player.shuffleModeEnabled = app.queue.value.shuffle
                    player.repeatMode = app.queue.value.repeat
                    future.set(MediaSession.MediaItemsWithStartPosition(saved.first, saved.second, saved.third))
                }
            }
            return future
        }
    }

    /** Platform decoders first; FFmpeg picks up what they can't play (ALAC). ReplayGain in the sink. */
    private inner class Renderers(context: Context) : DefaultRenderersFactory(context) {
        init {
            setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        }

        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            GainSink(
                DefaultAudioSink.Builder(context)
                    // Float output would bypass the gain processor (it's in the 16-bit chain).
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(gain))
                    .build(),
                gain,
            ) { app.settings.value }
    }

    companion object {
        const val CMD_SLEEP = "darkfield.sleep"
        const val CMD_RESCAN = "darkfield.rescan"
        const val ARG_MINUTES = "minutes"
        const val EXTRA_SLEEP_AT_WALL = "darkfield.sleepAt"
        const val EXTRA_SLEEP_FINISHING = "darkfield.sleepFinishing"
        const val EXTRA_FORMAT = "darkfield.format"
        const val EXTRA_GAIN_DB = "darkfield.gainDb"
        const val EXTRA_AUDIO_SESSION = "darkfield.audioSession"
        private const val SAVE_EVERY_MS = 10_000L
        private const val WIDGET_DEBOUNCE_MS = 250L

        /** The running service's player, for the widget's keys; null when the service is down. Main thread only. */
        @Volatile
        var live: Player? = null
            private set
    }
}
