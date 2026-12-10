package dev.d3spr.darkfield.music.library

/**
 * The whole library, grouped every way the app browses it. Built off the
 * main thread from the `track` table and replaced wholesale on change.
 */
class Snapshot(
    rawTracks: List<Track>,
    val playlists: List<Playlist>,
    val stats: Map<String, LibraryDb.Stat>,
    /** Favorite song keys, newest first. */
    val favoriteKeys: List<String> = emptyList(),
    /** Song and album keys left out of shuffle all. */
    val noShuffle: Set<String> = emptySet(),
    val lyricFlags: Map<String, LyricFlag> = emptyMap(),
) {
    val tracks: List<Track> = resolveAlbumArtists(rawTracks)
    val byId: Map<Long, Track> = tracks.associateBy { it.id }
    val byKey: Map<String, Track> = tracks.associateBy { it.key }

    val albums: List<Album> = tracks.groupBy { it.albumKey }.map { (key, ts) ->
        val sorted = ts.sortedWith(TRACK_ORDER)
        val first = sorted.first()
        Album(
            key = key,
            title = first.album.ifEmpty { UNKNOWN_ALBUM },
            artist = first.albumArtist.ifEmpty { UNKNOWN_ARTIST },
            year = sorted.mapNotNull { it.year }.maxOrNull(),
            tracks = sorted,
        )
    }.sortedWith(compareBy({ sortKey(it.artist) }, { it.year ?: Int.MAX_VALUE }, { sortKey(it.title) }))

    val albumByKey: Map<String, Album> = albums.associateBy { it.key }

    /** The Albums tab: no podcasts, whose episodes each tag as their own album. */
    val musicAlbums: List<Album> by lazy { albums.filterNot { a -> a.tracks.all(::isPodcast) } }

    /** The Songs tab: every song that isn't a podcast, A to Z. */
    val songs: List<Track> by lazy { tracks.filterNot(::isPodcast).sortedBy { sortKey(it.title) } }

    /** The Podcasts tab: episodes, newest first. */
    val podcasts: List<Track> by lazy { tracks.filter(::isPodcast).sortedByDescending { it.dateAdded } }

    /** Everyone credited, on a track or as an album artist; albums they're on in either role. */
    val artists: List<Artist> = run {
        val tracksBy = HashMap<String, MutableList<Track>>()
        val names = HashMap<String, String>()
        for (t in tracks) for (a in (t.artists + t.albumArtist).filter { it.isNotBlank() && it != VARIOUS_ARTISTS }) {
            val k = norm(a)
            names.putIfAbsent(k, a)
            tracksBy.getOrPut(k) { ArrayList() } += t
        }
        tracksBy.map { (k, ts) ->
            val unique = ts.distinctBy { it.id }
            Artist(names.getValue(k), unique.map { it.albumKey }.distinct().mapNotNull(albumByKey::get).sortedBy { it.year ?: Int.MAX_VALUE }, unique)
        }.sortedBy { sortKey(it.name) }
    }

    val artistByName: Map<String, Artist> = artists.associateBy { norm(it.name) }

    val genres: List<Genre> = run {
        val by = HashMap<String, MutableList<Track>>()
        val names = HashMap<String, String>()
        for (t in tracks) for (g in t.genres) {
            val k = norm(g)
            names.putIfAbsent(k, g)
            by.getOrPut(k) { ArrayList() } += t
        }
        by.map { (k, ts) -> Genre(names.getValue(k), ts.map { it.albumKey }.distinct().mapNotNull(albumByKey::get), ts) }
            .sortedBy { sortKey(it.name) }
    }


    val recentlyAdded: List<Album> by lazy { albums.sortedByDescending { a -> a.tracks.maxOf { it.dateAdded } } }

    val mostPlayed: List<Track> by lazy {
        tracks.filter { (stats[it.key]?.plays ?: 0) > 0 }.sortedByDescending { stats[it.key]?.plays ?: 0 }.take(100)
    }

    private val favoriteSet: Set<String> = favoriteKeys.toHashSet()

    val favorites: List<Track> by lazy { favoriteKeys.mapNotNull(byKey::get) }

    fun isFavorite(t: Track): Boolean = t.key in favoriteSet

    /** Favorite only when every one of them is. */
    fun allFavorite(ts: List<Track>): Boolean = ts.isNotEmpty() && ts.all(::isFavorite)

    fun playlistTracks(p: Playlist): List<Track> = p.trackKeys.mapNotNull(byKey::get)

    fun plays(t: Track): Int = stats[t.key]?.plays ?: 0

    /** Ups minus downs. */
    fun score(t: Track): Int = stats[t.key]?.score ?: 0

    // --- shuffle all ---

    /** Podcasts never join shuffle all. */
    fun isPodcast(t: Track): Boolean = t.folder.split('/').any { it.equals("podcasts", ignoreCase = true) }

    /** Left out by hand, as a song or with its album. */
    fun leftOut(t: Track): Boolean = t.key in noShuffle || t.albumKey in noShuffle

    fun inShuffle(t: Track): Boolean = !isPodcast(t) && !leftOut(t)

    /** What shuffle all draws from. */
    val shuffleTracks: List<Track> by lazy { tracks.filter(::inShuffle) }

    /** Albums in a random order, each played through in order. */
    fun albumShuffle(random: kotlin.random.Random = kotlin.random.Random): List<Track> =
        albums.shuffled(random).flatMap { a -> a.tracks.filter(::inShuffle) }

    companion object {
        val EMPTY = Snapshot(emptyList(), emptyList(), emptyMap())

        val TRACK_ORDER = compareBy<Track>({ it.disc ?: 1 }, { it.number ?: Int.MAX_VALUE }, { sortKey(it.title) })

        /**
         * Untagged album artists: an album (same title, same folder) whose
         * tracks share one artist gets that artist; otherwise it's a
         * compilation and gets "various artists". Keeps compilations whole.
         */
        fun resolveAlbumArtists(tracks: List<Track>): List<Track> {
            val missing = tracks.filter { it.albumArtist.isBlank() }
            if (missing.isEmpty()) return tracks
            val resolved = missing.groupBy { norm(it.album) to it.folder }.flatMap { (_, ts) ->
                val artists = ts.map { it.artists.firstOrNull().orEmpty() }.distinctBy(::norm)
                val who = if (artists.size == 1) artists.single().ifEmpty { UNKNOWN_ARTIST } else VARIOUS_ARTISTS
                ts.map { it.copy(albumArtist = who) }
            }.associateBy { it.id }
            return tracks.map { resolved[it.id] ?: it }
        }
    }
}
