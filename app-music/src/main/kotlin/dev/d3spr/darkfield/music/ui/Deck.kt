package dev.d3spr.darkfield.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The deck's position: 0 is the library with the mini bar, 1 is Now
 * Playing, 2 is the queue. Swipes move it continuously and settle on the
 * nearest stop, or the next one in a fling's direction.
 */
@Stable
class DeckState(private val scope: CoroutineScope) {
    val p = Animatable(0f)
    var heightPx by mutableFloatStateOf(1f)
    private var from = 0

    val level: Int get() = p.value.roundToInt()

    fun open(n: Int) {
        scope.launch { p.animateTo(n.toFloat().coerceIn(0f, 2f), tween(DarkfieldMotion.base, easing = DarkfieldMotion.OutCubic)) }
    }

    fun dragStart() {
        from = p.value.roundToInt()
    }

    fun drag(dy: Float) {
        // One stop per gesture, so a long drag from the mini bar lands on Now Playing, not the queue.
        val lo = (from - 1).coerceAtLeast(0).toFloat()
        val hi = (from + 1).coerceAtMost(2).toFloat()
        scope.launch { p.snapTo((p.value - dy / heightPx).coerceIn(lo, hi)) }
    }

    fun settle(velocityY: Float) {
        val target = when {
            velocityY < -FLING -> from + 1
            velocityY > FLING -> from - 1
            else -> p.value.roundToInt()
        }.coerceIn(0, 2)
        open(target)
    }

    private companion object {
        const val FLING = 1200f
    }
}

/** Vertical swipes drive the deck. */
fun Modifier.deckDrag(deck: DeckState) = pointerInput(deck) {
    val tracker = VelocityTracker()
    detectVerticalDragGestures(
        onDragStart = { tracker.resetTracking(); deck.dragStart() },
        onDragEnd = { deck.settle(tracker.calculateVelocity().y) },
        onDragCancel = { deck.settle(0f) },
    ) { change, dy ->
        tracker.addPosition(change.uptimeMillis, change.position)
        change.consume()
        deck.drag(dy)
    }
}

/** The player's position, polled while drawing; quicker while playing. */
@Composable
fun rememberPosition(player: PlayerConnection, state: PlayerState): Long {
    val pos by produceState(player.position, state.trackId, state.isPlaying) {
        while (true) {
            value = player.position
            delay(if (state.isPlaying) 200 else 1000)
        }
    }
    return pos
}

/** The persistent mini player: a quiet bar, tap or swipe up for Now Playing. */
@Composable
fun MiniBar(track: Track?, state: PlayerState, player: PlayerConnection, deck: DeckState) {
    val c = Darkfield.colors
    val pos = rememberPosition(player, state)
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.zone, RoundedCornerShape(16.dp))
            .deckDrag(deck)
            .combinedClickable(onClick = { deck.open(1) })
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(track?.title ?: "nothing playing", color = c.ink, style = Darkfield.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${track?.artist ?: ""} · ${clock(pos)}".uppercase(), color = c.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GlyphKey(if (state.playWhenReady) "‖" else "▶", player::toggle, color = c.accent)
        }
        BlockGauge(progress(pos, state), Modifier.padding(end = 8.dp))
    }
}

private fun progress(pos: Long, state: PlayerState) = if (state.durationMs > 0) pos.toFloat() / state.durationMs else 0f

/**
 * Now Playing, Sleeve style: the cut-out frames the cover (swipe it sideways
 * for lyrics), the title and track number under it, a block gauge to seek,
 * then the keys. Long-press the sleeve, or ⋯, for the second level.
 */
@Composable
fun NowPlaying(track: Track?, lib: Snapshot, state: PlayerState, model: MusicModel, deck: DeckState, onMore: () -> Unit, onSleep: () -> Unit, nav: LibraryNav) {
    val c = Darkfield.colors
    val player = model.player
    val pos = rememberPosition(player, state)
    val album = track?.let { lib.albumByKey[it.albumKey] }
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    var seeking by remember { mutableStateOf<Float?>(null) }
    val shown = seeking?.let { (it * state.durationMs).toLong() } ?: pos

    Column(
        Modifier
            .fillMaxSize()
            .background(c.frame)
            .deckDrag(deck)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = DarkfieldSpace.edge, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Band(end = {
            listOf("art", "lyrics").forEachIndexed { i, k ->
                Text(
                    k.uppercase(),
                    Modifier.combinedClickable { scope.launch { pager.animateScrollToPage(i) } }.padding(vertical = 8.dp, horizontal = 2.dp),
                    color = if (pager.currentPage == i) c.ink else c.inkFaint,
                    style = Darkfield.type.label,
                )
            }
        }) {
            BandText(listOfNotNull(album?.year?.toString()).joinToString(), strong = track?.album ?: "")
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CutOut(
                Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true),
                marching = state.isPlaying,
                color = if (state.isPlaying) c.accent else c.inkDim,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(6.dp),
            ) {
                HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                    if (page == 0) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onLongPress = { onMore() }) }) {
                        Art(track?.id, Modifier.fillMaxSize(), radius = 14.dp)
                    } else LyricsView(track, lib, state, model)
                }
            }
        }

        Row(Modifier.padding(horizontal = DarkfieldSpace.bandInset), verticalAlignment = Alignment.Bottom) {
            Text(
                track?.title ?: "nothing playing", Modifier.weight(1f),
                color = c.ink, style = Darkfield.type.material.titleLarge.copy(fontWeight = FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (track != null && album != null) Text(
                "%02d/%02d".format(track.number ?: (album.tracks.indexOf(track) + 1), album.tracks.size),
                color = c.accent, style = Darkfield.type.material.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            )
        }
        Band(Modifier.padding(top = 0.dp), end = {
            BandText(listOf(state.format, if (state.gainDb != 0f) "rg %+.1f db".format(state.gainDb) else "").filter { it.isNotEmpty() }.joinToString(" · "))
        }) {
            Text(
                (track?.artist ?: "").uppercase(),
                Modifier.combinedClickable { track?.artists?.firstOrNull()?.let { nav.go(Route.ArtistPage(it)); deck.open(0) } },
                color = c.inkDim, style = Darkfield.type.band, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        SeekGauge(progress(shown, state), onSeek = { seeking = it }, onDone = { f -> player.seekTo((f * state.durationMs).toLong()); seeking = null })

        // Elapsed, the song's votes in the middle, then what's left (and the sleep timer, when it's on).
        Box(Modifier.fillMaxWidth().padding(horizontal = DarkfieldSpace.bandInset)) {
            Text(clock(shown), Modifier.align(Alignment.CenterStart), color = c.ink, style = Darkfield.type.band.copy(fontWeight = FontWeight.Bold))
            if (track != null) Box(Modifier.align(Alignment.Center)) { Votes(track, lib) }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                if (state.sleepAt > 0) { SleepText(state, short = true); Text("  ", style = Darkfield.type.band) }
                Text("−" + clock((state.durationMs - shown).coerceAtLeast(0)), color = c.inkDim, style = Darkfield.type.band)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            GlyphKey("⋯", onMore, color = c.inkDim)
            GlyphKey("◀◀", { player.previous() })
            Box(
                Modifier.size(width = 72.dp, height = 44.dp).background(c.accent).combinedClickable(onClick = player::toggle),
                contentAlignment = Alignment.Center,
            ) { Text(if (state.playWhenReady) "‖" else "▶", color = c.accentInk, style = Darkfield.type.title) }
            GlyphKey("▶▶", { player.next() })
            GlyphKey("◷", onSleep, color = if (state.sleepAt > 0) c.accent else c.inkDim)
        }

        Band(end = {
            Text("▲ QUEUE ${state.upcoming.size}", Modifier.combinedClickable { deck.open(2) }.padding(vertical = 8.dp), color = c.ink, style = Darkfield.type.band)
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track != null) {
                    val fav = lib.isFavorite(track)
                    Text("FAV ", color = c.inkDim, style = Darkfield.type.band)
                    Text(
                        if (fav) "[■]" else "[ ]",
                        Modifier.combinedClickable { MusicApp.instance.library.setFavorite(listOf(track), !fav) }.padding(vertical = 8.dp),
                        color = if (fav) c.accent else c.inkFaint, style = Darkfield.type.label,
                    )
                    Text("  ", style = Darkfield.type.band)
                }
                ShuffleRepeat(state, player)
            }
        }
    }
}

/**
 * `[−] +3 [+]`: the song's score, every up minus every down. Each press
 * counts; the bracket pressed lights for a beat as it lands.
 */
@Composable
fun Votes(track: Track, lib: Snapshot) {
    val c = Darkfield.colors
    val score = lib.score(track)
    var lit by remember(track.id) { mutableIntStateOf(0) }
    var asking by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(lit, score) { if (lit != 0) { delay(DarkfieldMotion.slow.toLong()); lit = 0 } }
    fun vote(up: Boolean) {
        lit = if (up) 1 else -1
        MusicApp.instance.library.vote(track, up)
        if (!up) asking = true
    }
    if (asking) FeedbackDialog(track, onDismiss = { asking = false })
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("[−]", Modifier.combinedClickable { vote(false) }.padding(vertical = 8.dp), color = if (lit < 0) c.warn else c.inkFaint, style = Darkfield.type.label)
        Text(
            when { score > 0 -> " +$score "; score < 0 -> " −${-score} "; else -> " 0 " },
            color = when { score > 0 -> c.accent; score < 0 -> c.warn; else -> c.inkDim }, style = Darkfield.type.band,
        )
        Text("[+]", Modifier.combinedClickable { vote(true) }.padding(vertical = 8.dp), color = if (lit > 0) c.accent else c.inkFaint, style = Darkfield.type.label)
    }
}

/** The sleep timer's countdown; [short] is `◷ 23M` for Now Playing's time row. */
@Composable
fun SleepText(state: PlayerState, short: Boolean = false) {
    val now by produceState(System.currentTimeMillis(), state.sleepAt) { while (true) { value = System.currentTimeMillis(); delay(15_000) } }
    val left = (state.sleepAt - now).coerceAtLeast(0) + 59_999
    val text = when {
        short && state.sleepFinishing -> "◷ last"
        short -> "◷ ${left / 60_000}m"
        state.sleepFinishing -> "sleep · after this song"
        else -> "sleep ${span(left)}"
    }
    Text(text.uppercase(), color = Darkfield.colors.accent, style = Darkfield.type.band)
}

@Composable
fun ShuffleRepeat(state: PlayerState, player: PlayerConnection) {
    val c = Darkfield.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("SHUF ", color = c.inkDim, style = Darkfield.type.band)
        Text(if (state.shuffle) "[■]" else "[ ]", Modifier.combinedClickable { player.setShuffle(!state.shuffle) }.padding(vertical = 8.dp), color = if (state.shuffle) c.accent else c.inkFaint, style = Darkfield.type.label)
        Text("  REP ", color = c.inkDim, style = Darkfield.type.band)
        Text(
            when (state.repeat) { androidx.media3.common.Player.REPEAT_MODE_ALL -> "[■]"; androidx.media3.common.Player.REPEAT_MODE_ONE -> "[1]"; else -> "[ ]" },
            Modifier.combinedClickable { player.cycleRepeat() }.padding(vertical = 8.dp),
            color = if (state.repeat != androidx.media3.common.Player.REPEAT_MODE_OFF) c.accent else c.inkFaint, style = Darkfield.type.label,
        )
    }
}

/** The block gauge, made seekable: tap or drag along it. */
@Composable
fun SeekGauge(progress: Float, onSeek: (Float) -> Unit, onDone: (Float) -> Unit) {
    var last by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(DarkfieldSpace.touch)
            .padding(horizontal = DarkfieldSpace.bandInset)
            .pointerInput(Unit) {
                detectTapGestures { onDone((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { last = (it.x / size.width).coerceIn(0f, 1f); onSeek(last) },
                    onDragEnd = { onDone(last) },
                    onDragCancel = { onDone(last) },
                ) { change, _ ->
                    change.consume()
                    last = (change.position.x / size.width).coerceIn(0f, 1f)
                    onSeek(last)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        BlockGauge(progress, style = Darkfield.type.gauge.copy(fontSize = Darkfield.type.title.fontSize))
    }
}

/** Swipes between the deck's layers fade the layer under them slightly, so the stack reads. */
fun layerAlpha(p: Float, layer: Int): Float = (1f - abs(p - layer).coerceIn(0f, 1f) * 0.4f)
