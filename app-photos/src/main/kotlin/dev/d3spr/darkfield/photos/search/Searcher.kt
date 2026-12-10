package dev.d3spr.darkfield.photos.search

import dev.d3spr.darkfield.photos.PhotosApp
import dev.d3spr.darkfield.photos.media.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Month
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Toggles under the prompt. Dates and places are typed: "beach 2023", "receipt march", "tokyo". */
data class Filters(val screenshots: Boolean = false, val videos: Boolean = false, val text: Boolean = false) {
    val any: Boolean get() = screenshots || videos || text
}

class Results(val query: String, val groups: List<Pair<String, List<Media>>>) {
    val items: List<Media> = groups.flatMap { it.second }
}

/**
 * Typed query → results, grouped by why they matched: words read in the
 * photo first, then places, then CLIP's "looks like". Unlike TiDY, CLIP
 * matches have to clear a floor, so a query with no real hits shows nothing
 * rather than the 50 least-bad photos.
 */
class Searcher(private val app: PhotosApp) {
    private val lock = Mutex()
    private var texts: Clip.Texts? = null
    private var vectors: Pair<LongArray, ByteArray>? = null
    private var vectorsAt = -1

    /** Load the text model ahead of the first keystroke. */
    suspend fun warm() = withContext(Dispatchers.Default) { lock.withLock { model() } }

    /** Called when the app goes to the background: the text model is ~70 MB. */
    fun release() {
        if (!lock.tryLock()) return
        try { texts?.close(); texts = null; vectors = null; vectorsAt = -1 } finally { lock.unlock() }
    }

    suspend fun search(raw: String, filters: Filters, library: List<Media>): Results = withContext(Dispatchers.Default) {
        val q = parse(raw)
        val keep = filter(q, filters)
        val byId = library.associateBy { it.id }
        val pick = { ids: Collection<Long> -> ids.mapNotNull(byId::get).filter(keep).sortedByDescending { it.taken } }

        if (q.words.isEmpty()) {
            val all = library.filter(keep)
            return@withContext Results(raw, if (all.isEmpty()) emptyList() else listOf("${label(q, filters)} · ${all.size}" to all))
        }

        val seen = HashSet<Long>()
        val groups = ArrayList<Pair<String, List<Media>>>()
        fun add(name: String, items: List<Media>) {
            val fresh = items.filter { seen.add(it.id) }
            if (fresh.isNotEmpty()) groups += "$name · ${fresh.size}" to fresh
        }

        // Album and file names need no index, so search works from the first launch.
        add("album", library.filter { m -> keep(m) && q.words.all { m.bucket.contains(it, ignoreCase = true) } })
        add("in photo", pick(app.index.match(q.words, "text")))
        add("place", pick(app.index.match(q.words, "place")))
        coroutineContext.ensureActive()
        add("looks like", looksLike(q.words.joinToString(" "), byId, keep))
        add("file name", library.filter { m -> keep(m) && q.words.all { m.name.contains(it, ignoreCase = true) } })
        Results(raw, groups)
    }

    private suspend fun looksLike(text: String, byId: Map<Long, Media>, keep: (Media) -> Boolean): List<Media> = lock.withLock {
        val (ids, vecs) = vectors()
        if (ids.isEmpty()) return@withLock emptyList()
        // CLIP was trained on captions; a bare word scores lower than the caption around it.
        val query = model().embed("a photo of $text")
        val scores = FloatArray(ids.size)
        for (i in ids.indices) {
            var dot = 0f
            val at = i * Clip.DIM
            for (j in 0 until Clip.DIM) dot += query[j] * vecs[at + j]
            scores[i] = dot / 127f
        }
        coroutineContext.ensureActive()
        val order = ids.indices.filter { byId[ids[it]]?.let(keep) == true }.sortedByDescending { scores[it] }
        val best = order.firstOrNull()?.let { scores[it] } ?: return@withLock emptyList()
        val floor = maxOf(FLOOR, best - SPREAD)
        // For tuning FLOOR on real photos: the top few scores against the cut.
        android.util.Log.d("DarkfieldSearch", "\"$text\" best ${order.take(5).joinToString { "%.3f".format(scores[it]) }} floor %.3f".format(floor))
        order.takeWhile { scores[it] >= floor }.take(LIMIT).mapNotNull { byId[ids[it]] }
    }

    private fun model(): Clip.Texts = texts ?: Clip.Texts(app).also { texts = it }

    private fun vectors(): Pair<LongArray, ByteArray> {
        val n = app.index.count()
        if (vectors == null || n != vectorsAt) { vectors = app.index.vectors(); vectorsAt = n }
        return vectors!!
    }

    // --- query parsing -------------------------------------------------------

    private class Query(val words: List<String>, val years: Set<Int>, val months: Set<Month>, val screenshots: Boolean, val videos: Boolean)

    private fun parse(raw: String): Query {
        val words = ArrayList<String>()
        val years = HashSet<Int>(); val months = HashSet<Month>()
        var shots = false; var videos = false
        for (w in raw.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val year = w.toIntOrNull()?.takeIf { it in 1900..2100 }
            val month = MONTHS[w]
            when {
                year != null -> years += year
                month != null -> months += month
                w == "screenshot" || w == "screenshots" -> shots = true
                w == "video" || w == "videos" -> videos = true
                else -> words += w
            }
        }
        return Query(words, years, months, shots, videos)
    }

    private fun filter(q: Query, f: Filters): (Media) -> Boolean {
        val withText = if (f.text) app.index.withText() else null
        val zone = ZoneId.systemDefault()
        return { m ->
            (!(f.screenshots || q.screenshots) || m.isScreenshot) &&
                (!(f.videos || q.videos) || m.isVideo) &&
                (withText == null || m.id in withText) &&
                (q.years.isEmpty() && q.months.isEmpty() || java.time.Instant.ofEpochMilli(m.taken).atZone(zone).let { d ->
                    (q.years.isEmpty() || d.year in q.years) && (q.months.isEmpty() || d.month in q.months)
                })
        }
    }

    private fun label(q: Query, f: Filters): String = buildList {
        q.months.sorted().forEach { add(it.getDisplayName(TextStyle.SHORT, Locale.getDefault())) }
        q.years.sorted().forEach { add(it.toString()) }
        if (f.screenshots || q.screenshots) add("screenshots")
        if (f.videos || q.videos) add("videos")
        if (f.text) add("with text")
    }.joinToString(" ").ifEmpty { "everything" }

    private companion object {
        /** ViT-B/32 cosine: real matches sit around 0.26–0.30, unrelated photos 0.18–0.24. */
        const val FLOOR = 0.235f
        const val SPREAD = 0.05f
        const val LIMIT = 400
        val MONTHS: Map<String, Month> = Month.entries.flatMap { m ->
            val full = m.getDisplayName(TextStyle.FULL, Locale.ENGLISH).lowercase()
            listOf(full to m, full.take(3) to m)
        }.toMap()
    }
}
