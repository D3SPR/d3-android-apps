package dev.d3spr.darkfield.music.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.HoldToConfirm
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.library.Album
import dev.d3spr.darkfield.music.library.Playlist
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track

/** A plain action line in a dialog: `> play next`. */
@Composable
fun ActionLine(text: String, color: androidx.compose.ui.graphics.Color = Darkfield.colors.ink, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).combinedClickable(onClick = onClick).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("> ", color = Darkfield.colors.accent, style = Darkfield.type.title)
        Text(text, color = color, style = Darkfield.type.title)
    }
}

/**
 * The song verbs every long-press shares, in the library and the player:
 * play next, add to queue, favorite, add to playlist, and in or out of
 * shuffle all (for one song, or an [album]).
 */
@Composable
fun SongActions(tracks: List<Track>, lib: Snapshot, player: PlayerConnection, onPlaylist: () -> Unit, onDone: () -> Unit, album: Album? = null) {
    ActionLine("play next") { player.playNext(tracks); onDone() }
    ActionLine("add to queue") { player.addToQueue(tracks); onDone() }
    FavoriteLine(tracks, lib, onDone)
    ActionLine("add to playlist…", onClick = onPlaylist)
    ShuffleLine(tracks, album, lib, onDone)
}

/**
 * `> leave out of shuffle all` for one song or a whole album, or the way
 * back in. Podcasts are always out, so they get no line.
 */
@Composable
fun ShuffleLine(tracks: List<Track>, album: Album?, lib: Snapshot, onDone: () -> Unit) {
    val t = tracks.singleOrNull()
    if (t == null && album == null) return
    if (tracks.all(lib::isPodcast)) return
    val library = MusicApp.instance.library
    when {
        t != null && t.albumKey in lib.noShuffle -> ActionLine("back in shuffle all (whole album)") {
            library.setNoShuffle(listOf(t.albumKey, t.key), out = false); onDone()
        }
        t != null -> {
            val out = t.key in lib.noShuffle
            ActionLine(if (out) "back in shuffle all" else "leave out of shuffle all") { library.setNoShuffle(listOf(t.key), !out); onDone() }
        }
        album != null -> {
            val out = album.key in lib.noShuffle
            ActionLine(if (out) "album back in shuffle all" else "leave album out of shuffle all") { library.setNoShuffle(listOf(album.key), !out); onDone() }
        }
    }
}

/** `> favorite`, or `> unfavorite` once every one of them already is. */
@Composable
fun FavoriteLine(tracks: List<Track>, lib: Snapshot, onDone: () -> Unit) {
    val on = lib.allFavorite(tracks)
    ActionLine(if (on) "unfavorite" else "favorite") { MusicApp.instance.library.setFavorite(tracks, !on); onDone() }
}

/** The long-press menu for songs, an album, an artist… */
@Composable
fun PickDialog(pick: Pick.Songs, lib: Snapshot, player: PlayerConnection, nav: LibraryNav, playlist: Playlist?, onDismiss: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    if (choosing) return AddToPlaylistDialog(pick.tracks, lib, onDismiss)
    val t = pick.single
    DarkfieldDialog(pick.title, onDismiss, actions = { Tag("close", onClick = onDismiss) }) {
        Column {
            if (pick.tracks.size > 1) ActionLine("shuffle") { player.play(pick.tracks, 0, shuffle = true); onDismiss() }
            SongActions(pick.tracks, lib, player, onPlaylist = { choosing = true }, onDone = onDismiss, album = pick.album)
            if (t != null) {
                lib.albumByKey[t.albumKey]?.let { a -> ActionLine("go to ${a.title}") { nav.go(Route.AlbumPage(a.key)); onDismiss() } }
                t.artists.firstOrNull()?.let { a -> ActionLine("go to $a") { nav.go(Route.ArtistPage(a)); onDismiss() } }
            } else pick.album?.let { a -> ActionLine("go to ${a.artist}") { nav.go(Route.ArtistPage(a.artist)); onDismiss() } }
            if (playlist != null && t != null) ActionLine("remove from ${playlist.name}", color = Darkfield.colors.warn) {
                MusicApp.instance.library.savePlaylist(playlist.copy(trackKeys = playlist.trackKeys.filterIndexed { _, k -> k != t.key }))
                onDismiss()
            }
        }
    }
}

@Composable
fun AddToPlaylistDialog(tracks: List<Track>, lib: Snapshot, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    if (naming) return NameDialog("new playlist", "", onDismiss) { name ->
        MusicApp.instance.library.createPlaylist(name, tracks)
        onDismiss()
    }
    DarkfieldDialog("add ${tracks.size} to", onDismiss, actions = { Tag("cancel", onClick = onDismiss) }) {
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            item { ActionLine("new playlist…") { naming = true } }
            items(lib.playlists) { p ->
                ItemRow(p.name, "${p.trackKeys.size} songs", onClick = { MusicApp.instance.library.addToPlaylist(p, tracks); onDismiss() })
            }
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val ok = name.isNotBlank()
    DarkfieldDialog(title, onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("save", on = ok, onClick = { if (ok) onDone(name.trim()) })
    }) {
        DarkfieldTextField(name, { name = it }, placeholder = "name", onDone = { if (ok) onDone(name.trim()) })
    }
}

/** A playlist: its songs, plus rename and delete at the second level. */
@Composable
fun PlaylistPage(p: Playlist, lib: Snapshot, state: PlayerState, nav: LibraryNav) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    SongsPage(p.name, "playlist", lib.playlistTracks(p), state, nav, extra = {
        item {
            Row(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag("rename", onClick = { renaming = true })
                Tag("delete", onClick = { deleting = true })
            }
        }
    })
    if (renaming) NameDialog("rename", p.name, { renaming = false }) { MusicApp.instance.library.savePlaylist(p.copy(name = it)); renaming = false }
    if (deleting) DarkfieldDialog("delete ${p.name}", { deleting = false }, actions = { Tag("cancel", onClick = { deleting = false }) }) {
        Text("The list goes; the songs stay on the phone.", color = Darkfield.colors.inkDim, style = Darkfield.type.body)
        HoldToConfirm("hold to delete", onConfirm = {
            deleting = false
            nav.go(Route.Home)
            MusicApp.instance.library.deletePlaylist(p)
        })
    }
}
