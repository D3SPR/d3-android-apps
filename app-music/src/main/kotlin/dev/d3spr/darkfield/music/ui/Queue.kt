package dev.d3spr.darkfield.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track

/**
 * The queue: the song that's playing in a small cut-out (drag it down to go
 * back), what's next in a quiet zone. Drag ≡ to reorder; tap to jump there;
 * hold for play next / remove.
 */
@Composable
fun QueueScreen(track: Track?, lib: Snapshot, state: PlayerState, model: MusicModel, deck: DeckState) {
    val c = Darkfield.colors
    val player = model.player
    val pos = rememberPosition(player, state)
    var holding by remember { mutableStateOf<QueueEntry?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val remaining = state.upcoming.sumOf { e -> e.trackId?.let(lib.byId::get)?.durationMs ?: 0 } + (state.durationMs - pos).coerceAtLeast(0)

    Column(
        Modifier.fillMaxSize().background(c.frame).statusBarsPadding().navigationBarsPadding().padding(horizontal = DarkfieldSpace.edge, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        CutOut(
            Modifier.fillMaxWidth().deckDrag(deck),
            marching = state.isPlaying,
            color = if (state.isPlaying) c.accent else c.inkDim,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Art(track?.id, Modifier.size(44.dp), radius = 8.dp)
                Column(Modifier.weight(1f)) {
                    Text(track?.title ?: "nothing playing", color = c.ink, style = Darkfield.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track?.artist ?: ""} · ${clock(pos)}".uppercase(), color = c.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                track?.number?.let { Tag("%02d".format(it), on = true) }
            }
        }

        Zone(Modifier.weight(1f).fillMaxWidth()) {
            ZoneHeader("${state.upcoming.size} · ${span(remaining)}", strong = "up next", end = {
                if (state.upcoming.isNotEmpty()) Tag("clear", onClick = { clearing = true })
            })
            if (state.shuffle) dev.d3spr.darkfield.design.components.Hint("Shuffled. Turn shuffle off to reorder.")
            ReorderList(state, lib, player, onHold = { holding = it })
        }

        Band(end = { ShuffleRepeat(state, player) }) {
            Text("▼ NOW PLAYING", Modifier.combinedClickable { deck.open(1) }.padding(vertical = 8.dp), color = c.ink, style = Darkfield.type.band)
        }
    }

    holding?.let { e ->
        val t = e.trackId?.let(lib.byId::get)
        if (choosing && t != null) return@let AddToPlaylistDialog(listOf(t), lib) { choosing = false; holding = null }
        DarkfieldDialog(t?.title ?: "song", { holding = null }, actions = { Tag("close", onClick = { holding = null }) }) {
            Column {
                ActionLine("play now") { player.skipTo(e.index); holding = null }
                if (t != null) {
                    ActionLine("play next") { player.remove(e.index); player.playNext(listOf(t)); holding = null }
                    FavoriteLine(listOf(t), lib) { holding = null }
                    ActionLine("add to playlist…") { choosing = true }
                }
                ActionLine("remove from queue", color = c.warn) { player.remove(e.index); holding = null }
            }
        }
    }
    if (clearing) DarkfieldDialog("clear up next", { clearing = false }, actions = {
        Tag("cancel", onClick = { clearing = false })
        Tag("clear", on = true, onClick = { player.clearUpcoming(); clearing = false })
    }) {
        Text("Removes the ${state.upcoming.size} songs after this one. The song playing keeps going.", color = c.inkDim, style = Darkfield.type.body)
    }
}

/**
 * Drag-to-reorder without a library: a local copy of the list swaps rows
 * as the finger passes half a row, and the player gets one move at the end.
 */
@Composable
private fun ReorderList(state: PlayerState, lib: Snapshot, player: PlayerConnection, onHold: (QueueEntry) -> Unit) {
    val c = Darkfield.colors
    val rows = remember { mutableStateListOf<QueueEntry>() }
    var dragging by remember { mutableStateOf<QueueEntry?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableFloatStateOf(1f) }
    if (dragging == null && rows.toList() != state.upcoming) {
        rows.clear()
        rows.addAll(state.upcoming)
    }
    val listState = rememberLazyListState()
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(rows, key = { _, e -> e.index }) { _, e ->
            val t = e.trackId?.let(lib.byId::get)
            val lifted = dragging == e
            Row(
                Modifier
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer { if (lifted) { translationY = offset; rotationZ = -1f; translationX = 6.dp.toPx() } }
                    .fillMaxWidth()
                    .heightIn(min = DarkfieldSpace.touch)
                    .then(if (lifted) Modifier.background(c.frame).border(1.dp, c.accent) else Modifier)
                    .combinedClickable(onClick = { player.skipTo(e.index) }, onLongClick = { onHold(e) })
                    .padding(end = DarkfieldSpace.bandInset),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(DarkfieldSpace.touch)
                        .then(
                            if (state.shuffle) Modifier else Modifier.pointerInput(e.index) {
                                rowPx = size.height.toFloat().coerceAtLeast(1f)
                                detectDragGestures(
                                    onDragStart = { dragging = e; offset = 0f },
                                    onDragEnd = { commit(rows, e, state, player); dragging = null; offset = 0f },
                                    onDragCancel = { dragging = null; offset = 0f; rows.clear(); rows.addAll(state.upcoming) },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                    val at = rows.indexOf(e)
                                    if (offset > rowPx / 2 && at < rows.lastIndex) { rows.add(at + 1, rows.removeAt(at)); offset -= rowPx }
                                    else if (offset < -rowPx / 2 && at > 0) { rows.add(at - 1, rows.removeAt(at)); offset += rowPx }
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) { Text("≡", color = if (lifted) c.accent else if (state.shuffle) c.inkFaint.copy(alpha = 0.3f) else c.inkFaint, style = Darkfield.type.title) }
                Art(t?.id, Modifier.size(28.dp), radius = 5.dp)
                Column(Modifier.weight(1f)) {
                    Text(t?.title ?: "missing song", color = c.ink, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(t?.artist, t?.number?.let { "%02d".format(it) }).joinToString(" · ").uppercase(),
                        color = c.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (e.next) Tag("next", on = true) else Text(clock(t?.durationMs ?: 0), color = c.inkDim, style = Darkfield.type.meta)
            }
        }
    }
}

/** The dragged row's new place in the list, as a move in the player's own order. */
private fun commit(rows: List<QueueEntry>, e: QueueEntry, state: PlayerState, player: PlayerConnection) {
    val to = rows.indexOf(e)
    val from = state.upcoming.indexOf(e)
    if (to < 0 || from < 0 || to == from) return
    // Unshuffled, the upcoming list is the player's list after the current song.
    player.move(e.index, state.index + 1 + to)
}
