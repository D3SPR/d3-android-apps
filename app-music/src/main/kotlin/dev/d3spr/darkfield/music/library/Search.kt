package dev.d3spr.darkfield.music.library

/**
 * Fuzzy search across everything. Every word of the query has to land
 * somewhere in an item's fields; each word scores best as a word prefix,
 * then as a substring, then as a scattered subsequence ("lwtd" finds
 * "Low Tide"), and a one-letter typo still counts for words of four or more.
 */
object Search {
    data class Results(
        val tracks: List<Track>,
        val albums: List<Album>,
        val artists: List<Artist>,
        val genres: List<Genre>,
        val playlists: List<Playlist>,
    ) {
        val isEmpty get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty() && genres.isEmpty() && playlists.isEmpty()
    }

    fun run(lib: Snapshot, query: String, limit: Int = 30): Results {
        val words = norm(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return Results(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        fun <T> best(items: List<T>, fields: (T) -> List<Pair<String, Float>>): List<T> = items
            .mapNotNull { item -> score(words, fields(item))?.let { item to it } }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
        return Results(
            tracks = best(lib.tracks) { listOf(it.title to 1f, it.artist to .7f, it.album to .5f) },
            albums = best(lib.albums) { listOf(it.title to 1f, it.artist to .7f) },
            artists = best(lib.artists) { listOf(it.name to 1f) },
            genres = best(lib.genres) { listOf(it.name to 1f) },
            playlists = best(lib.playlists) { listOf(it.name to 1f) },
        )
    }

    /** Sum of each word's best (weighted) match; null if any word matches nothing. */
    fun score(words: List<String>, fields: List<Pair<String, Float>>): Float? {
        val normed = fields.map { (f, w) -> norm(f) to w }
        var total = 0f
        for (word in words) {
            val s = normed.maxOf { (f, w) -> wordScore(word, f) * w }
            if (s <= 0f) return null
            total += s
        }
        return total
    }

    fun wordScore(word: String, field: String): Float {
        if (field.isEmpty()) return 0f
        if (field == word) return 12f
        val tokens = field.split(' ')
        if (tokens.any { it.startsWith(word) }) return if (field.startsWith(word)) 10f else 8f
        if (field.contains(word)) return 5f
        subsequence(word, field)?.let { return it }
        if (word.length >= 4 && tokens.any { t -> (0..1).any { withinOneEdit(word, t.take(word.length + it)) } || withinOneEdit(word, t) }) return 2f
        return 0f
    }

    /** fzf-style: letters in order, rewarded for runs and for starting words. */
    private fun subsequence(word: String, field: String): Float? {
        var i = 0
        var run = 0
        var score = 0f
        var prevMatch = -2
        for ((j, ch) in field.withIndex()) {
            if (i < word.length && ch == word[i]) {
                run = if (prevMatch == j - 1) run + 1 else 1
                score += run + if (j == 0 || field[j - 1] == ' ') 2 else 0
                prevMatch = j
                i++
            }
        }
        if (i < word.length) return null
        // Normalise so a long scattered match never beats a plain substring.
        return (score / (word.length * 4f)).coerceIn(0.5f, 4f)
    }

    /** Damerau–Levenshtein distance ≤ 1, without building a matrix. */
    fun withinOneEdit(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        if (i == a.length || i == b.length) return true
        return when {
            a.length == b.length -> a.substring(i + 1) == b.substring(i + 1) ||
                (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] && a.substring(i + 2) == b.substring(i + 2))
            a.length > b.length -> a.substring(i + 1) == b.substring(i)
            else -> a.substring(i) == b.substring(i + 1)
        }
    }
}
