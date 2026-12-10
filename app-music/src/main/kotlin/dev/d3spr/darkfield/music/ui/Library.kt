package dev.d3spr.darkfield.music.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.SettingsCog
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.music.AlbumSort
import dev.d3spr.darkfield.music.library.Album
import dev.d3spr.darkfield.music.library.Search
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.library.norm

/** Where the library is; a small back stack of these. */
sealed interface Route {
    data object Home : Route
    data object Search : Route
    data class AlbumPage(val key: String) : Route
    data class ArtistPage(val name: String) : Route
    data class GenrePage(val name: String) : Route
    data class PlaylistPage(val id: Long) : Route
    data object Recent : Route
    data object MostPlayed : Route
    data object Favorites : Route
}

/** What a long-press is asking about. */
sealed interface Pick {
    data class Songs(val title: String, val tracks: List<Track>, val album: Album? = null, val single: Track? = null) : Pick
}

class LibraryNav(
    val go: (Route) -> Unit,
    val pick: (Pick) -> Unit,
    val play: (List<Track>, Int, Boolean) -> Unit,
)

val TABS = listOf("songs", "podcasts", "albums", "artists", "lists")
private const val ALBUMS_TAB = 2

@Composable
fun LibraryHome(lib: Snapshot, tab: Int, sort: AlbumSort, onSort: () -> Unit, state: PlayerState, scanning: String?, nav: LibraryNav, onSearch: () -> Unit, onSettings: () -> Unit = {}) {
    val counts = listOf(lib.songs.size, lib.podcasts.size, lib.musicAlbums.size, lib.artists.size, lib.playlists.size)
    var shuffling by remember { mutableStateOf(false) }
    if (shuffling) ShuffleAllDialog(lib, nav) { shuffling = false }
    Column(Modifier.fillMaxSize()) {
        Band(
            Modifier.padding(top = 6.dp, bottom = 10.dp),
            end = {
                if (scanning != null) BandText(scanning, color = Darkfield.colors.accent)
                else {
                    if (lib.shuffleTracks.isNotEmpty()) Text(
                        "SHUFFLE  ",
                        Modifier.combinedClickable { shuffling = true }.padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
                        color = Darkfield.colors.accent, style = Darkfield.type.band,
                    )
                    Text("/ SEARCH", Modifier.combinedClickable(onClick = onSearch).padding(vertical = 8.dp), color = Darkfield.colors.ink, style = Darkfield.type.band)
                }
            },
        ) {
            SettingsCog(onSettings)
            BandText(counts[tab].toString(), strong = TABS[tab])
            if (tab == ALBUMS_TAB) Text(
                " · ${sort.name}",
                Modifier.combinedClickable(onClick = onSort).padding(vertical = 8.dp),
                color = Darkfield.colors.inkDim, style = Darkfield.type.band, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
        Zone(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> RowList(lib.songs, empty = "no songs yet") { t -> SongRow(t, lib.songs, state, nav, detail = "${t.artist} · ${t.album}") }
                1 -> RowList(lib.podcasts, empty = "nothing in music/podcasts") { t ->
                    // One episode at a time: the next one isn't queued behind it.
                    SongRow(t, listOf(t), state, nav, detail = "${t.artist} · ${span(t.durationMs)}")
                }
                ALBUMS_TAB -> AlbumGrid(sorted(lib.musicAlbums, sort), state, nav)
                3 -> RowList(lib.artists, empty = "no artists yet") { a ->
                    ItemRow(a.name, "${a.albums.size} albums · ${a.tracks.size} songs", artId = a.albums.firstOrNull()?.cover?.id,
                        onClick = { nav.go(Route.ArtistPage(a.name)) },
                        onLongClick = { nav.pick(Pick.Songs(a.name, a.albums.flatMap { it.tracks })) })
                }
                else -> Lists(lib, nav)
            }
        }
    }
}

/**
 * Shuffle all, two ways: every song at random, or whole albums in a random
 * order. Says what sits out: podcasts, and anything left out by hand.
 */
@Composable
fun ShuffleAllDialog(lib: Snapshot, nav: LibraryNav, onDismiss: () -> Unit) {
    val albums = lib.albums.count { a -> a.tracks.any(lib::inShuffle) }
    val podcasts = lib.tracks.count(lib::isPodcast)
    val leftOut = lib.tracks.count { !lib.isPodcast(it) && lib.leftOut(it) }
    DarkfieldDialog("shuffle all", onDismiss, actions = { Tag("cancel", onClick = onDismiss) }) {
        ActionLine("songs · ${lib.shuffleTracks.size}") { nav.play(lib.shuffleTracks, 0, true); onDismiss() }
        ActionLine("albums · $albums") { nav.play(lib.albumShuffle(), 0, false); onDismiss() }
        val out = listOfNotNull(
            "$podcasts podcast episodes".takeIf { podcasts > 0 },
            "$leftOut songs you left out".takeIf { leftOut > 0 },
        )
        if (out.isNotEmpty()) Text(
            "Sitting out: ${out.joinToString(" and ")}. Long-press a song or album to change that.",
            Modifier.padding(horizontal = DarkfieldSpace.bandInset), color = Darkfield.colors.inkDim, style = Darkfield.type.hint,
        )
    }
}

private fun sorted(albums: List<Album>, sort: AlbumSort) = when (sort) {
    AlbumSort.ARTIST -> albums
    AlbumSort.TITLE -> albums.sortedBy { dev.d3spr.darkfield.music.library.sortKey(it.title) }
    AlbumSort.YEAR -> albums.sortedByDescending { it.year ?: 0 }
    AlbumSort.ADDED -> albums.sortedByDescending { a -> a.tracks.maxOf { it.dateAdded } }
}

/** A song in a long list: tap plays [list] from it, long-press for the song actions. */
@Composable
private fun SongRow(t: Track, list: List<Track>, state: PlayerState, nav: LibraryNav, detail: String) =
    ItemRow(
        t.title, detail, artId = t.id,
        titleColor = if (t.id == state.trackId) Darkfield.colors.accent else Darkfield.colors.ink,
        onClick = { nav.play(list, list.indexOf(t), false) },
        onLongClick = { nav.pick(Pick.Songs(t.title, listOf(t), single = t)) },
    ) { Text(clock(t.durationMs), color = Darkfield.colors.inkDim, style = Darkfield.type.meta) }

@Composable
private fun <T> RowList(items: List<T>, empty: String, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return Empty(empty)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) { items(items) { row(it) } }
}

@Composable
fun Empty(text: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    BandText(text)
}

@Composable
private fun Lists(lib: Snapshot, nav: LibraryNav) {
    var naming by remember { mutableStateOf(false) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { ZoneHeader("auto") }
        item {
            ItemRow("Favorites", "${lib.favorites.size} songs", artId = lib.favorites.firstOrNull()?.id, showArt = true, onClick = { nav.go(Route.Favorites) },
                onLongClick = { if (lib.favorites.isNotEmpty()) nav.pick(Pick.Songs("Favorites", lib.favorites)) })
        }
        item {
            ItemRow("Recently added", "${lib.recentlyAdded.size.coerceAtMost(50)} albums", artId = lib.recentlyAdded.firstOrNull()?.cover?.id, onClick = { nav.go(Route.Recent) })
        }
        item {
            ItemRow("Most played", "${lib.mostPlayed.size} songs", artId = lib.mostPlayed.firstOrNull()?.id, showArt = true, onClick = { nav.go(Route.MostPlayed) },
                onLongClick = { nav.pick(Pick.Songs("Most played", lib.mostPlayed)) })
        }
        item {
            Spacer(Modifier.height(8.dp))
            ZoneHeader("playlists", end = { NewTag(onClick = { naming = true }) })
        }
        if (lib.playlists.isEmpty()) item { Text("Long-press any song or album to add it to a new list.", Modifier.padding(DarkfieldSpace.bandInset), color = Darkfield.colors.inkDim, style = Darkfield.type.hint) }
        items(lib.playlists, key = { it.id }) { p ->
            val ts = lib.playlistTracks(p)
            ItemRow(p.name, "${ts.size} songs · ${span(ts.sumOf { it.durationMs })}", artId = ts.firstOrNull()?.id, showArt = true,
                onClick = { nav.go(Route.PlaylistPage(p.id)) }, onLongClick = { nav.pick(Pick.Songs(p.name, ts)) })
        }
    }
    if (naming) NameDialog("new playlist", "", onDismiss = { naming = false }) { name ->
        naming = false
        dev.d3spr.darkfield.music.MusicApp.instance.library.createPlaylist(name, emptyList())
    }
}

// --- albums ---

@Composable
fun AlbumGrid(albums: List<Album>, state: PlayerState, nav: LibraryNav, header: (LazyGridScope.() -> Unit)? = null) {
    if (albums.isEmpty() && header == null) return Empty("no albums yet")
    LazyVerticalGrid(
        GridCells.Fixed(2),
        contentPadding = PaddingValues(4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        header?.invoke(this)
        items(albums, key = { it.key }) { a -> AlbumTile(a, state, nav) }
    }
}

/**
 * One sleeve in the grid. The album that's playing gets the cut-out drawn
 * around it, where it sits, marching while it plays.
 */
@Composable
fun AlbumTile(a: Album, state: PlayerState, nav: LibraryNav) {
    val playing = state.trackId?.let { id -> a.tracks.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val body: @Composable () -> Unit = {
        Box {
            Art(a.cover.id, Modifier.fillMaxWidth())
            if (playing != null) Tag(
                "▶ %02d/%02d".format(a.tracks[playing].number ?: (playing + 1), a.tracks.size),
                Modifier.padding(6.dp), on = true,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(a.title, color = if (playing != null) Darkfield.colors.accent else Darkfield.colors.ink, style = Darkfield.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${a.artist}${a.year?.let { " · $it" }.orEmpty()}".uppercase(), color = Darkfield.colors.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val click = Modifier.combinedClickable(
        onClick = { nav.go(Route.AlbumPage(a.key)) },
        onLongClick = { nav.pick(Pick.Songs(a.title, a.tracks, album = a)) },
    )
    if (playing != null) {
        CutOut(click, marching = state.isPlaying, color = if (state.isPlaying) Darkfield.colors.accent else Darkfield.colors.inkDim, contentPadding = PaddingValues(6.dp)) { body() }
    } else {
        Column(click.padding(6.dp)) { body() }
    }
}

/** An album's page: the sleeve in a cut-out, its facts, then the songs. */
@Composable
fun AlbumPage(a: Album, state: PlayerState, nav: LibraryNav) {
    val hasPlaying = a.tracks.any { it.id == state.trackId }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap), verticalAlignment = Alignment.Bottom) {
                CutOut(Modifier.width(150.dp), marching = hasPlaying && state.isPlaying, color = if (hasPlaying) Darkfield.colors.accent else Darkfield.colors.inkDim, contentPadding = PaddingValues(6.dp)) {
                    Art(a.cover.id, Modifier.fillMaxWidth(), radius = 14.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(a.title, color = Darkfield.colors.ink, style = Darkfield.type.material.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(a.artist.uppercase(), Modifier.combinedClickable { nav.go(Route.ArtistPage(a.artist)) }, color = Darkfield.colors.accent, style = Darkfield.type.meta)
                    BandText(listOfNotNull(a.year?.toString(), "${a.tracks.size} songs", span(a.durationMs)).joinToString(" · "), Modifier.padding(top = 2.dp))
                }
            }
        }
        item { PlayTags(a.tracks, nav, album = a) }
        item { TrackZone(a.tracks, state, nav, numbered = true, albumArtist = a.artist, discs = a.discs > 1) }
    }
}

@Composable
fun PlayTags(tracks: List<Track>, nav: LibraryNav, album: Album? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Tag("▶ play", on = true, onClick = { nav.play(tracks, 0, false) })
        Tag("shuffle", onClick = { nav.play(tracks, 0, true) })
        Tag("more…", onClick = { nav.pick(Pick.Songs(album?.title ?: "songs", tracks, album = album)) })
    }
}

/** Songs in a quiet zone. The one playing is in accent. */
@Composable
fun TrackZone(tracks: List<Track>, state: PlayerState, nav: LibraryNav, numbered: Boolean = false, albumArtist: String? = null, discs: Boolean = false, art: Boolean = false) {
    Zone(Modifier.fillMaxWidth()) {
        var disc: Int? = null
        tracks.forEachIndexed { i, t ->
            if (discs && t.disc != disc) {
                disc = t.disc
                ZoneHeader("disc ${t.disc ?: 1}")
            }
            val detail = buildList {
                if (albumArtist == null || t.artist != albumArtist) add(t.artist)
                if (art) add(t.album)
            }.joinToString(" · ")
            ItemRow(
                t.title, detail,
                lead = if (numbered) "%02d".format(t.number ?: (i + 1)) else null,
                artId = if (art) t.id else null,
                titleColor = if (t.id == state.trackId) Darkfield.colors.accent else Darkfield.colors.ink,
                onClick = { nav.play(tracks, i, false) },
                onLongClick = { nav.pick(Pick.Songs(t.title, listOf(t), single = t)) },
            ) { Text(clock(t.durationMs), color = Darkfield.colors.inkDim, style = Darkfield.type.meta) }
        }
    }
}

/** An artist or genre: name and counts, play tags, then their albums. */
@Composable
fun CollectionPage(title: String, kind: String, albums: List<Album>, tracks: List<Track>, state: PlayerState, nav: LibraryNav) {
    AlbumGrid(albums, state, nav) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BandText("${albums.size} albums · ${tracks.size} songs · ${span(tracks.sumOf { it.durationMs })}", strong = kind)
                Text(title, color = Darkfield.colors.ink, style = Darkfield.type.material.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                PlayTags(tracks, nav)
            }
        }
    }
}

@Composable
fun SongsPage(title: String, kind: String, tracks: List<Track>, state: PlayerState, nav: LibraryNav, extra: (LazyListScope.() -> Unit)? = null) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        item {
            Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BandText("${tracks.size} songs · ${span(tracks.sumOf { it.durationMs })}", strong = kind)
                Text(title, color = Darkfield.colors.ink, style = Darkfield.type.material.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (tracks.isNotEmpty()) PlayTags(tracks, nav)
            }
        }
        extra?.invoke(this)
        if (tracks.isEmpty()) item { Text("Nothing here yet.", Modifier.padding(6.dp), color = Darkfield.colors.inkDim, style = Darkfield.type.meta) }
        else item { TrackZone(tracks, state, nav, art = true) }
    }
}

// --- search ---

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchPage(lib: Snapshot, state: PlayerState, nav: LibraryNav) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val r = remember(query, lib) { Search.run(lib, query) }
    Column(verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTextField(query, { query = it }, Modifier.focusRequester(focus), placeholder = "songs, albums, artists, genres…")
        if (query.isNotBlank() && r.isEmpty) Text("Nothing matches “$query”.", Modifier.padding(6.dp), color = Darkfield.colors.inkDim, style = Darkfield.type.meta)
        Zone(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (r.artists.isNotEmpty()) {
                    item { ZoneHeader("${r.artists.size}", strong = "artists") }
                    items(r.artists.take(5)) { a -> ItemRow(a.name, "${a.albums.size} albums", artId = a.albums.firstOrNull()?.cover?.id, onClick = { nav.go(Route.ArtistPage(a.name)) }) }
                }
                if (r.albums.isNotEmpty()) {
                    item { ZoneHeader("${r.albums.size}", strong = "albums") }
                    items(r.albums.take(8)) { a -> ItemRow(a.title, "${a.artist} · ${a.year ?: ""}", artId = a.cover.id, onClick = { nav.go(Route.AlbumPage(a.key)) }, onLongClick = { nav.pick(Pick.Songs(a.title, a.tracks, album = a)) }) }
                }
                if (r.tracks.isNotEmpty()) {
                    item { ZoneHeader("${r.tracks.size}", strong = "songs") }
                    items(r.tracks) { t ->
                        ItemRow(t.title, "${t.artist} · ${t.album}", artId = t.id,
                            titleColor = if (t.id == state.trackId) Darkfield.colors.accent else Darkfield.colors.ink,
                            onClick = { nav.play(listOf(t), 0, false) },
                            onLongClick = { nav.pick(Pick.Songs(t.title, listOf(t), single = t)) })
                    }
                }
                if (r.genres.isNotEmpty()) {
                    item { ZoneHeader("${r.genres.size}", strong = "genres") }
                    items(r.genres) { g -> ItemRow(g.name, "${g.tracks.size} songs", onClick = { nav.go(Route.GenrePage(g.name)) }) }
                }
                if (r.playlists.isNotEmpty()) {
                    item { ZoneHeader("${r.playlists.size}", strong = "playlists") }
                    items(r.playlists) { p -> ItemRow(p.name, "${p.trackKeys.size} songs", onClick = { nav.go(Route.PlaylistPage(p.id)) }) }
                }
            }
        }
    }
}

/** Resolves a route against the current library and draws it. */
@Composable
fun RoutePage(route: Route, lib: Snapshot, state: PlayerState, nav: LibraryNav) {
    when (route) {
        is Route.AlbumPage -> lib.albumByKey[route.key]?.let { AlbumPage(it, state, nav) } ?: Empty("album gone")
        is Route.ArtistPage -> lib.artistByName[norm(route.name)]?.let { CollectionPage(it.name, "artist", it.albums, it.tracks, state, nav) } ?: Empty("artist gone")
        is Route.GenrePage -> lib.genres.firstOrNull { it.name == route.name }?.let { CollectionPage(it.name, "genre", it.albums, it.tracks, state, nav) } ?: Empty("genre gone")
        is Route.PlaylistPage -> lib.playlists.firstOrNull { it.id == route.id }?.let { p -> PlaylistPage(p, lib, state, nav) } ?: Empty("playlist gone")
        Route.Recent -> AlbumGrid(lib.recentlyAdded.take(50), state, nav) {
            item(span = { GridItemSpan(maxLineSpan) }) { BandText("newest first", Modifier.padding(6.dp), strong = "recently added") }
        }
        Route.MostPlayed -> SongsPage("Most played", "auto", lib.mostPlayed, state, nav)
        Route.Favorites -> SongsPage("Favorites", "auto", lib.favorites, state, nav)
        Route.Search -> SearchPage(lib, state, nav)
        Route.Home -> {}
    }
}
