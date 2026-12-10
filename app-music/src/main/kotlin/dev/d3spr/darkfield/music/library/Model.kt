package dev.d3spr.darkfield.music.library

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

/**
 * One song on the phone. [id] is MediaStore's, which can change when a file is
 * re-indexed; [key] is built from the tags so play counts and playlists
 * survive rescans and moved files.
 */
data class Track(
    val id: Long,
    val title: String,
    val artists: List<String>,
    val album: String,
    val albumArtist: String,
    val genres: List<String>,
    val year: Int?,
    val disc: Int?,
    val number: Int?,
    val durationMs: Long,
    val mime: String,
    /** Folder relative to the volume, with a trailing slash, as MediaStore keeps it: `Music/Artist/Album/`. */
    val folder: String,
    val fileName: String,
    val dateAdded: Long,
    val gain: ReplayGainTags = ReplayGainTags.NONE,
) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    val artist: String get() = artists.joinToString(", ").ifEmpty { UNKNOWN_ARTIST }
    val albumKey: String get() = albumKeyOf(albumArtist, album)
    val key: String get() = trackKeyOf(albumArtist, album, disc, number, title)
    /** `flac`, `mp3`… for the band. */
    val format: String get() = fileName.substringAfterLast('.', "").lowercase().ifEmpty { mime.substringAfter('/') }
}

data class Album(
    val key: String,
    val title: String,
    val artist: String,
    val year: Int?,
    val tracks: List<Track>,
) {
    /** The track whose art stands for the album: the first one. */
    val cover: Track get() = tracks.first()
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
    val discs: Int get() = tracks.mapNotNull { it.disc }.maxOrNull() ?: 1
}

data class Artist(val name: String, val albums: List<Album>, val tracks: List<Track>)

data class Genre(val name: String, val albums: List<Album>, val tracks: List<Track>)

/**
 * Lyrics Jack marked as wrong, for his music library session to fix in the
 * files. [edited] is his corrected LRC (or plain text), shown in place of
 * the file's lyrics until then. [file] is relative to the volume root, like
 * `Music/songs/Artist/Album/01 Song.flac`.
 */
data class LyricFlag(
    val key: String,
    val mistimed: Boolean = false,
    val incorrect: Boolean = false,
    val edited: String? = null,
    val file: String,
    val title: String,
    val artist: String,
    val album: String,
    val updated: Long = System.currentTimeMillis(),
) {
    val empty: Boolean get() = !mistimed && !incorrect && edited == null

    companion object {
        fun of(t: Track) = LyricFlag(t.key, file = t.folder + t.fileName, title = t.title, artist = t.artist, album = t.album)
    }
}

/** A note left when disliking a song; a song can collect several. */
data class Feedback(
    val key: String,
    val text: String,
    val file: String,
    val title: String,
    val artist: String,
    val album: String,
    val created: Long = System.currentTimeMillis(),
) {
    companion object {
        fun of(t: Track, text: String) = Feedback(t.key, text, file = t.folder + t.fileName, title = t.title, artist = t.artist, album = t.album)
    }
}

data class Playlist(val id: Long, val name: String, val trackKeys: List<String>, val updated: Long)

/** ReplayGain as tagged, in dB and linear peak. */
data class ReplayGainTags(
    val trackGain: Float? = null,
    val trackPeak: Float? = null,
    val albumGain: Float? = null,
    val albumPeak: Float? = null,
) {
    companion object {
        val NONE = ReplayGainTags()
    }
}

const val UNKNOWN_ARTIST = "unknown artist"
const val UNKNOWN_ALBUM = "unknown album"
const val VARIOUS_ARTISTS = "various artists"

fun albumKeyOf(albumArtist: String, album: String): String = "${norm(albumArtist)}\u001f${norm(album)}"

fun trackKeyOf(albumArtist: String, album: String, disc: Int?, number: Int?, title: String): String =
    "${norm(albumArtist)}\u001f${norm(album)}\u001f${disc ?: 1}\u001f${number ?: 0}\u001f${norm(title)}"

/** Lowercase, accents and punctuation folded away, spaces collapsed: for keys and search. */
fun norm(s: String): String {
    val decomposed = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
    val out = StringBuilder(decomposed.length)
    var space = false
    for (ch in decomposed) {
        when {
            Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> {}
            ch.isLetterOrDigit() -> { if (space && out.isNotEmpty()) out.append(' '); space = false; out.append(ch) }
            else -> space = true
        }
    }
    return out.toString()
}

/** Sorting that ignores a leading "the " and case, like every other player. */
fun sortKey(s: String): String = norm(s).removePrefix("the ")
