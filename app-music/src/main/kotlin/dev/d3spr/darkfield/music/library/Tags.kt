package dev.d3spr.darkfield.music.library

/**
 * Tags as one flat list of key/value pairs, whatever the container: Vorbis
 * comments (FLAC, Opus, Ogg), ID3 frames (MP3) and iTunes atoms (AAC, ALAC)
 * are all mapped onto Vorbis-style keys first, by [dev.d3spr.darkfield.music.library.TagReader].
 * Kept free of Android and Media3 so it's tested on the JVM.
 */
data class RawTag(val key: String, val value: String)

data class TagInfo(
    val title: String? = null,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val albumArtist: String? = null,
    val genres: List<String> = emptyList(),
    val year: Int? = null,
    val disc: Int? = null,
    val number: Int? = null,
    val gain: ReplayGainTags = ReplayGainTags.NONE,
    val lyrics: String? = null,
)

object Tags {
    /** ID3 frame ids and iTunes atom names, as Vorbis keys. */
    val ID3_KEYS = mapOf(
        "TIT2" to "TITLE", "TPE1" to "ARTIST", "TPE2" to "ALBUMARTIST", "TALB" to "ALBUM",
        "TCON" to "GENRE", "TRCK" to "TRACKNUMBER", "TPOS" to "DISCNUMBER",
        "TDRC" to "DATE", "TYER" to "DATE", "TDOR" to "ORIGINALDATE", "TORY" to "ORIGINALDATE",
        "USLT" to "LYRICS",
    )

    fun parse(tags: List<RawTag>): TagInfo {
        val all = tags.groupBy({ canonical(it.key) }, { it.value.trim() })
            .mapValues { (_, v) -> v.filter { it.isNotEmpty() } }
        fun first(vararg keys: String) = keys.firstNotNullOfOrNull { all[it]?.firstOrNull() }
        fun many(vararg keys: String) = keys.firstNotNullOfOrNull { all[it]?.takeIf { v -> v.isNotEmpty() } } ?: emptyList()

        // Picard writes ARTISTS as the clean list next to the display ARTIST; prefer it.
        val artists = splitArtists(many("ARTISTS").ifEmpty { many("ARTIST") })
        val albumArtists = splitArtists(many("ALBUMARTIST"))
        return TagInfo(
            title = first("TITLE"),
            artists = artists,
            album = first("ALBUM"),
            albumArtist = albumArtists.joinToString(", ").ifEmpty { null },
            genres = many("GENRE").flatMap(::splitGenres).distinct(),
            year = (first("DATE") ?: first("ORIGINALDATE") ?: first("YEAR"))?.let(::parseYear),
            disc = first("DISCNUMBER")?.let(::leadingInt),
            number = first("TRACKNUMBER")?.let(::leadingInt),
            gain = ReplayGainTags(
                trackGain = first("REPLAYGAIN_TRACK_GAIN")?.let(::parseDb) ?: first("R128_TRACK_GAIN")?.let(::parseR128),
                trackPeak = first("REPLAYGAIN_TRACK_PEAK")?.toFloatOrNull(),
                albumGain = first("REPLAYGAIN_ALBUM_GAIN")?.let(::parseDb) ?: first("R128_ALBUM_GAIN")?.let(::parseR128),
                albumPeak = first("REPLAYGAIN_ALBUM_PEAK")?.toFloatOrNull(),
            ),
            lyrics = first("LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS"),
        )
    }

    private fun canonical(key: String): String {
        val k = key.uppercase().trim()
        return ID3_KEYS[k] ?: when (k) {
            "ALBUM ARTIST", "ALBUM_ARTIST" -> "ALBUMARTIST"
            "TRACK" -> "TRACKNUMBER"
            "DISC" -> "DISCNUMBER"
            else -> k
        }
    }

    private val FEAT_BRACKETED = Regex("""\s*[(\[](?:feat\.?|ft\.|featuring)\s+([^)\]]+)[)\]]""", RegexOption.IGNORE_CASE)
    private val FEAT = Regex("""\s+(?:feat\.?|ft\.|featuring)\s+""", RegexOption.IGNORE_CASE)

    /**
     * Separate values stay separate; a single value is split on `;`, ` / `
     * and "feat.". Not on `&` or `,`, which are too often part of a name.
     */
    fun splitArtists(values: List<String>): List<String> = values
        .map { it.replace(FEAT_BRACKETED, ";$1") }
        .flatMap { it.split('\u0000', ';') }
        .flatMap { it.split(" / ") }
        .flatMap { it.split(FEAT) }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { norm(it) }

    /** `Rock`, `(17)`, `17`, `(17)Rock`, `Rock;Pop`. */
    fun splitGenres(value: String): List<String> = value.split('\u0000', ';').mapNotNull { raw ->
        val s = raw.trim()
        val m = Regex("""^\((\d+)\)(.*)$""").find(s)
        when {
            m != null -> m.groupValues[2].trim().ifEmpty { ID3V1_GENRES.getOrNull(m.groupValues[1].toInt()) }
            s.all { it.isDigit() } && s.isNotEmpty() -> ID3V1_GENRES.getOrNull(s.toInt())
            else -> s.ifEmpty { null }
        }
    }

    fun parseYear(s: String): Int? = Regex("""\d{4}""").find(s)?.value?.toInt()

    fun leadingInt(s: String): Int? = Regex("""^\s*(\d+)""").find(s)?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 }

    /** `-6.20 dB` → -6.2. */
    fun parseDb(s: String): Float? = Regex("""[-+]?\d+(?:[.,]\d+)?""").find(s)?.value?.replace(',', '.')?.toFloatOrNull()

    /** Opus R128 gains are Q7.8 fixed point against -23 LUFS; ReplayGain's reference is 5 dB louder. */
    fun parseR128(s: String): Float? = s.trim().toIntOrNull()?.let { it / 256f + 5f }

    val ID3V1_GENRES = listOf(
        "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop", "Jazz", "Metal",
        "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock", "Techno", "Industrial",
        "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack", "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk",
        "Fusion", "Trance", "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
        "Alternative Rock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop", "Instrumental Rock", "Ethnic", "Gothic",
        "Darkwave", "Techno-Industrial", "Electronic", "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta",
        "Top 40", "Christian Rap", "Pop/Funk", "Jungle", "Native American", "Cabaret", "New Wave", "Psychedelic", "Rave", "Showtunes",
        "Trailer", "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock",
        "Folk", "Folk-Rock", "National Folk", "Swing", "Fast Fusion", "Bebop", "Latin", "Revival", "Celtic", "Bluegrass",
        "Avantgarde", "Gothic Rock", "Progressive Rock", "Psychedelic Rock", "Symphonic Rock", "Slow Rock", "Big Band", "Chorus", "Easy Listening", "Acoustic",
        "Humour", "Speech", "Chanson", "Opera", "Chamber Music", "Sonata", "Symphony", "Booty Bass", "Primus", "Porn Groove",
        "Satire", "Slow Jam", "Club", "Tango", "Samba", "Folklore", "Ballad", "Power Ballad", "Rhythmic Soul", "Freestyle",
        "Duet", "Punk Rock", "Drum Solo", "A Cappella", "Euro-House", "Dance Hall", "Goa", "Drum & Bass", "Club-House", "Hardcore",
        "Terror", "Indie", "BritPop", "Afro-Punk", "Polsk Punk", "Beat", "Christian Gangsta Rap", "Heavy Metal", "Black Metal", "Crossover",
        "Contemporary Christian", "Christian Rock", "Merengue", "Salsa", "Thrash Metal", "Anime", "JPop", "Synthpop", "Abstract", "Art Rock",
        "Baroque", "Bhangra", "Big Beat", "Breakbeat", "Chillout", "Downtempo", "Dub", "EBM", "Eclectic", "Electro",
        "Electroclash", "Emo", "Experimental", "Garage", "Global", "IDM", "Illbient", "Industro-Goth", "Jam Band", "Krautrock",
        "Leftfield", "Lounge", "Math Rock", "New Romantic", "Nu-Breakz", "Post-Punk", "Post-Rock", "Psytrance", "Shoegaze", "Space Rock",
        "Trop Rock", "World Music", "Neoclassical", "Audiobook", "Audio Theatre", "Neue Deutsche Welle", "Podcast", "Indie Rock", "G-Funk", "Dubstep",
        "Garage Rock", "Psybient",
    )
}
