package dev.d3spr.darkfield.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.library.LyricFlag
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.lyrics.Lrc
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.lyrics.Lyrics

/**
 * The sleeve's other side. Synced lyrics keep the current line a third of
 * the way down, in ink with an accent marker; the rest stay faint. Tap a
 * line to jump there. Plain lyrics just scroll.
 *
 * A faint MARK in the corner opens the second level: flag them mistimed or
 * incorrect, or fix them by hand. Once marked, the corner says how.
 */
@Composable
fun LyricsView(track: Track?, lib: Snapshot, state: PlayerState, model: MusicModel) {
    val c = Darkfield.colors
    val flag = track?.let { lib.lyricFlags[it.key] }
    val lyrics by produceState<Lyrics?>(null, track?.id, model.settings.value.lyricsTree, flag?.edited) {
        value = null
        value = track?.let { model.lyricsFor(it) }
    }
    var marking by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(c.zone, RoundedCornerShape(14.dp))) {
        when (val l = lyrics) {
            is Lyrics.Synced -> Synced(l, state, model)
            is Lyrics.Plain -> Text(
                l.text, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 40.dp),
                color = c.ink, style = Darkfield.type.body,
            )
            null -> Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                BandText("no lyrics")
                Text(
                    if (model.settings.value.lyricsTree == null) "Lyrics come from the song's tags, or from a .lrc file beside it once you pick your music folder (⋯ › lyrics folder)."
                    else "Nothing in the tags or beside the file.",
                    color = c.inkDim, style = Darkfield.type.hint, textAlign = TextAlign.Center,
                )
            }
        }
        val l = lyrics
        if (track != null && l != null) {
            val marks = flag?.let { f -> listOfNotNull("mistimed".takeIf { f.mistimed }, "incorrect".takeIf { f.incorrect }, "edited".takeIf { f.edited != null }) }.orEmpty()
            Text(
                if (marks.isEmpty()) "MARK" else marks.joinToString(" · ").uppercase(),
                Modifier.align(Alignment.BottomEnd).combinedClickable { marking = true }.padding(horizontal = 14.dp, vertical = 10.dp),
                color = if (marks.isEmpty()) c.inkFaint else c.accent, style = Darkfield.type.band,
            )
            if (marking) LyricFlagDialog(track, l, flag) { marking = false }
        }
    }
}

/**
 * Marks for the music library session to fix in the files later: mistimed,
 * incorrect, or a hand edit, which shows here straight away.
 */
@Composable
private fun LyricFlagDialog(track: Track, lyrics: Lyrics, flag: LyricFlag?, onDismiss: () -> Unit) {
    val library = MusicApp.instance.library
    // Kept here too, so quick taps build on each other rather than on a stale snapshot.
    var f by remember { mutableStateOf(flag ?: LyricFlag.of(track)) }
    var editing by remember { mutableStateOf(false) }
    fun save(new: LyricFlag) {
        f = new
        library.setLyricFlag(new)
    }
    if (editing) return LyricEditDialog(track.title, f.edited ?: Lrc.format(lyrics), synced = lyrics is Lyrics.Synced, onDismiss = { editing = false }) { text ->
        save(f.copy(edited = text))
        onDismiss()
    }
    DarkfieldDialog("lyrics · ${track.title}", onDismiss, actions = { Tag("close", onClick = onDismiss) }) {
        FlagRow("mistimed", "early or late", f.mistimed) { save(f.copy(mistimed = it)) }
        FlagRow("incorrect", "wrong words", f.incorrect) { save(f.copy(incorrect = it)) }
        ActionLine(if (f.edited == null) "edit…" else "edit again…") { editing = true }
        if (f.edited != null) ActionLine("drop my edit", color = Darkfield.colors.warn) { save(f.copy(edited = null)); onDismiss() }
        Text("Marks are saved for fixing the files later.", Modifier.padding(horizontal = DarkfieldSpace.bandInset), color = Darkfield.colors.inkDim, style = Darkfield.type.hint)
    }
}

@Composable
private fun FlagRow(name: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(horizontal = DarkfieldSpace.bandInset), verticalAlignment = Alignment.CenterVertically) {
        BandText(hint, Modifier.weight(1f), strong = name)
        BlockToggle(on, onChange)
    }
}

/** The lyrics as text, synced ones with their `[mm:ss.xx]` stamps, for small fixes. */
@Composable
private fun LyricEditDialog(title: String, initial: String, synced: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val c = Darkfield.colors
    var text by remember { mutableStateOf(initial) }
    val ok = text.isNotBlank() && text != initial
    DarkfieldDialog("edit · $title", onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("save", on = ok, onClick = { if (ok) onSave(text.trim()) })
    }) {
        BasicTextField(
            text, { text = it },
            Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 380.dp)
                .background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall)).padding(12.dp),
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
        )
        if (synced) Text("Keep the [mm:ss.xx] stamps; nudge them to fix timing.", Modifier.padding(horizontal = DarkfieldSpace.bandInset), color = c.inkDim, style = Darkfield.type.hint)
    }
}

@Composable
private fun Synced(l: Lyrics.Synced, state: PlayerState, model: MusicModel) {
    val c = Darkfield.colors
    val pos = rememberPosition(model.player, state)
    // A little ahead, so the line lights as it's sung rather than after.
    val now = l.indexAt(pos + 250)
    val list = rememberLazyListState()
    LaunchedEffect(now) { if (now >= 0) list.animateScrollToItem((now - 2).coerceAtLeast(0)) }
    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 40.dp, horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(l.lines) { i, line ->
            val on = i == now
            val color by animateColorAsState(if (on) c.ink else if (i < now) c.inkFaint.copy(alpha = 0.6f) else c.inkFaint, DarkfieldMotion.quick(), label = "line")
            Text(
                (if (on) "▸ " else "") + line.text.ifEmpty { "♪" },
                Modifier.fillMaxWidth().combinedClickable { model.player.seekTo(line.timeMs) },
                color = if (on && line.text.isEmpty()) c.accent else color,
                style = Darkfield.type.body.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Normal),
            )
        }
    }
}
