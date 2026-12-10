package dev.d3spr.darkfield.music.ui

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.annotation.VisibleForTesting
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.playback.EXTRA_NEXT
import dev.d3spr.darkfield.music.playback.Ids
import dev.d3spr.darkfield.music.playback.PlaybackService
import dev.d3spr.darkfield.music.playback.toMediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One entry in the queue: where it sits in the player's list, which song, and whether it was "play next". */
data class QueueEntry(val index: Int, val trackId: Long?, val next: Boolean)

data class PlayerState(
    val connected: Boolean = false,
    val trackId: Long? = null,
    val index: Int = C.INDEX_UNSET,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    /** Upcoming entries in play order (shuffle order when shuffled), not counting the current one. */
    val upcoming: List<QueueEntry> = emptyList(),
    val count: Int = 0,
    /** Wall-clock time the sleep timer runs out, or 0. */
    val sleepAt: Long = 0,
    val sleepFinishing: Boolean = false,
    val format: String = "",
    val gainDb: Float = 0f,
)

/**
 * The UI's handle on the playback service: a MediaController, flattened into
 * a [PlayerState] flow. Position isn't in the state (it changes every frame);
 * read [position] when drawing.
 */
class PlayerConnection(context: Context) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private var controller: MediaController? = null

    private val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
        .setListener(object : MediaController.Listener {
            override fun onExtrasChanged(controller: MediaController, extras: Bundle) = publish()
        })
        .buildAsync()

    init {
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish()
            })
            publish()
        }, MoreExecutors.directExecutor())
    }

    /** Screenshot tests have no service to connect to; they hand the UI a state instead. */
    @VisibleForTesting
    internal fun show(state: PlayerState) {
        _state.value = state
    }

    val position: Long get() = controller?.currentPosition ?: 0
    val buffered: Long get() = controller?.bufferedPosition ?: 0

    private fun publish() {
        val c = controller ?: return
        val extras = c.sessionExtras
        _state.value = PlayerState(
            connected = true,
            trackId = c.currentMediaItem?.mediaId?.let(Ids::trackId),
            index = c.currentMediaItemIndex,
            isPlaying = c.isPlaying,
            playWhenReady = c.playWhenReady,
            durationMs = c.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            shuffle = c.shuffleModeEnabled,
            repeat = c.repeatMode,
            upcoming = upcoming(c),
            count = c.mediaItemCount,
            sleepAt = extras.getLong(PlaybackService.EXTRA_SLEEP_AT_WALL),
            sleepFinishing = extras.getBoolean(PlaybackService.EXTRA_SLEEP_FINISHING),
            format = extras.getString(PlaybackService.EXTRA_FORMAT).orEmpty(),
            gainDb = extras.getFloat(PlaybackService.EXTRA_GAIN_DB),
        )
    }

    private fun upcoming(c: MediaController): List<QueueEntry> {
        val tl = c.currentTimeline
        if (tl.isEmpty || c.currentMediaItemIndex == C.INDEX_UNSET) return emptyList()
        val out = ArrayList<QueueEntry>()
        var i = tl.getNextWindowIndex(c.currentMediaItemIndex, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
        while (i != C.INDEX_UNSET && out.size < tl.windowCount) {
            out += entry(c, i)
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
        }
        return out
    }

    private fun entry(c: MediaController, i: Int): QueueEntry {
        val item = c.getMediaItemAt(i)
        return QueueEntry(i, Ids.trackId(item.mediaId), item.mediaMetadata.extras?.getBoolean(EXTRA_NEXT) == true)
    }

    // --- actions ---

    fun play(tracks: List<Track>, start: Int = 0, shuffle: Boolean = false) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(tracks.map { it.toMediaItem() }, if (shuffle) C.INDEX_UNSET else start, 0)
        c.prepare()
        c.play()
    }

    /**
     * "Play next" lines songs up after the current one, behind any others
     * already added that way, so several play in the order they were picked.
     */
    fun playNext(tracks: List<Track>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(tracks)
        var at = c.currentMediaItemIndex + 1
        while (at < c.mediaItemCount && c.getMediaItemAt(at).mediaMetadata.extras?.getBoolean(EXTRA_NEXT) == true) at++
        c.addMediaItems(at, tracks.map { it.toMediaItem(next = true) })
    }

    fun addToQueue(tracks: List<Track>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(tracks)
        c.addMediaItems(tracks.map { it.toMediaItem() })
    }

    fun toggle() {
        val c = controller ?: return
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
        if (c.playWhenReady) c.pause() else c.play()
    }

    fun next() = controller?.seekToNextMediaItem()

    /** Back to the start of the song, or to the one before if we're within its first few seconds. */
    fun previous() = controller?.seekToPrevious()

    fun seekTo(ms: Long) = controller?.seekTo(ms)

    fun skipTo(index: Int) = controller?.run { seekToDefaultPosition(index); play() }

    fun move(from: Int, to: Int) = controller?.moveMediaItem(from, to)

    fun remove(index: Int) = controller?.removeMediaItem(index)

    /** Every copy of a song in the queue, e.g. once it's gone to the trash. */
    fun removeTrack(id: Long) = controller?.run {
        for (i in mediaItemCount - 1 downTo 0) if (Ids.trackId(getMediaItemAt(i).mediaId) == id) removeMediaItem(i)
    }

    /** Everything after the current song. */
    fun clearUpcoming() = controller?.run { if (currentMediaItemIndex + 1 < mediaItemCount) removeMediaItems(currentMediaItemIndex + 1, mediaItemCount) }

    fun setShuffle(on: Boolean) = controller?.let { it.shuffleModeEnabled = on }

    fun cycleRepeat() = controller?.let {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun sleep(minutes: Int) = controller?.sendCustomCommand(
        SessionCommand(PlaybackService.CMD_SLEEP, Bundle.EMPTY),
        Bundle().apply { putInt(PlaybackService.ARG_MINUTES, minutes) },
    )

    fun rescan() = controller?.sendCustomCommand(SessionCommand(PlaybackService.CMD_RESCAN, Bundle.EMPTY), Bundle.EMPTY)

    fun release() = MediaController.releaseFuture(future)
}
