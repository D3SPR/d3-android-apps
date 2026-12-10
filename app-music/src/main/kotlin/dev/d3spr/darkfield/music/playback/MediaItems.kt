package dev.d3spr.darkfield.music.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.d3spr.darkfield.music.art.ArtProvider
import dev.d3spr.darkfield.music.library.Album
import dev.d3spr.darkfield.music.library.Artist
import dev.d3spr.darkfield.music.library.Genre
import dev.d3spr.darkfield.music.library.Playlist
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track

/**
 * Media ids shared by the queue, the browse tree (Android Auto) and the UI:
 * `track:<id>` for songs, and browsable nodes for everything else.
 */
object Ids {
    const val ROOT = "root"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val GENRES = "genres"
    const val PLAYLISTS = "playlists"
    const val RECENT = "recent"
    const val SHUFFLE = "shuffle"
    const val FAVORITES = "favorites"

    fun track(id: Long) = "track:$id"
    fun album(key: String) = "album:$key"
    fun artist(name: String) = "artist:$name"
    fun genre(name: String) = "genre:$name"
    fun playlist(id: Long) = "playlist:$id"

    fun trackId(mediaId: String): Long? = mediaId.removePrefix("track:").takeIf { mediaId.startsWith("track:") }?.toLongOrNull()
}

/** Extras on a queued item. */
const val EXTRA_NEXT = "darkfield.next"

fun Track.toMediaItem(next: Boolean = false): MediaItem = MediaItem.Builder()
    .setMediaId(Ids.track(id))
    .setUri(uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setAlbumArtist(albumArtist)
            .setTrackNumber(number)
            .setDiscNumber(disc)
            .setReleaseYear(year)
            .setGenre(genres.firstOrNull())
            .setDurationMs(durationMs)
            .setArtworkUri(ArtProvider.uri(id))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(Bundle().apply { putBoolean(EXTRA_NEXT, next) })
            .build(),
    )
    .build()

fun folder(id: String, title: String, subtitle: String? = null, art: Track? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, playable: Boolean = false): MediaItem =
    MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtworkUri(art?.let { ArtProvider.uri(it.id) })
                .setIsBrowsable(true)
                .setIsPlayable(playable)
                .setMediaType(type)
                .build(),
        )
        .build()

fun Album.toBrowse() = folder(Ids.album(key), title, artist, cover, MediaMetadata.MEDIA_TYPE_ALBUM, playable = true)
fun Artist.toBrowse() = folder(Ids.artist(name), name, "${albums.size} albums", albums.firstOrNull()?.cover, MediaMetadata.MEDIA_TYPE_ARTIST)
fun Genre.toBrowse() = folder(Ids.genre(name), name, "${tracks.size} songs", albums.firstOrNull()?.cover, MediaMetadata.MEDIA_TYPE_GENRE)
fun Playlist.toBrowse(lib: Snapshot) = folder(Ids.playlist(id), name, "${trackKeys.size} songs", lib.playlistTracks(this).firstOrNull(), MediaMetadata.MEDIA_TYPE_PLAYLIST, playable = true)

/** The songs a browsable id stands for, in play order. */
fun Snapshot.tracksFor(mediaId: String): List<Track> = when {
    mediaId.startsWith("track:") -> listOfNotNull(Ids.trackId(mediaId)?.let(byId::get))
    mediaId.startsWith("album:") -> albumByKey[mediaId.removePrefix("album:")]?.tracks.orEmpty()
    mediaId.startsWith("artist:") -> artistByName[dev.d3spr.darkfield.music.library.norm(mediaId.removePrefix("artist:"))]?.albums?.flatMap { it.tracks }.orEmpty()
    mediaId.startsWith("genre:") -> genres.firstOrNull { it.name == mediaId.removePrefix("genre:") }?.albums?.flatMap { it.tracks }.orEmpty()
    mediaId.startsWith("playlist:") -> playlists.firstOrNull { it.id.toString() == mediaId.removePrefix("playlist:") }?.let(::playlistTracks).orEmpty()
    mediaId == Ids.SHUFFLE -> shuffleTracks.shuffled()
    mediaId == Ids.FAVORITES -> favorites
    else -> emptyList()
}
