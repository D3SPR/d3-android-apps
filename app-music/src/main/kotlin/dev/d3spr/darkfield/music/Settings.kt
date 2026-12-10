package dev.d3spr.darkfield.music

import kotlinx.serialization.Serializable

enum class GainMode { OFF, TRACK, ALBUM }

enum class AlbumSort { ARTIST, TITLE, YEAR, ADDED }

@Serializable
data class Settings(
    val gainMode: GainMode = GainMode.ALBUM,
    /** Added to tagged gains, dB. */
    val preampDb: Float = 0f,
    /** For songs with no ReplayGain tags, dB. Lower it if untagged songs stand out loud next to tagged ones. */
    val untaggedDb: Float = 0f,
    val albumSort: AlbumSort = AlbumSort.ARTIST,
    /**
     * Where the library comes from, as paths under shared storage (`music/songs/`),
     * matched regardless of case, subfolders included. Empty means every song and
     * podcast MediaStore knows about.
     */
    val folders: List<String> = DEFAULT_FOLDERS,
    /** A folder Jack granted through the system picker, where sidecar .lrc files are read from. */
    val lyricsTree: String? = null,
    val eq: Eq = Eq(),
    val scrobble: Scrobble = Scrobble(),
) {
    @Serializable
    data class Eq(val enabled: Boolean = false, val bandsMb: List<Int> = emptyList(), val preset: Int = -1)

    /** Off by default; turning one on needs its token or session key. */
    @Serializable
    data class Scrobble(
        val listenBrainz: Boolean = false,
        val listenBrainzToken: String = "",
        val lastFm: Boolean = false,
        val lastFmApiKey: String = "",
        val lastFmSecret: String = "",
        val lastFmSession: String = "",
        val lastFmUser: String = "",
    )
}

/** Where Jack keeps his music. */
val DEFAULT_FOLDERS = listOf("music/songs/", "music/podcasts/")

/** What the player keeps across restarts and reboots. */
@Serializable
data class SavedQueue(
    val trackIds: List<Long> = emptyList(),
    /** Parallel to [trackIds]: which entries were added with "play next", for the NEXT tag. */
    val next: List<Boolean> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
)
