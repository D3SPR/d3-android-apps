package dev.d3spr.darkfield.music.library

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Builds the library: MediaStore lists the files, then our [TagReader] fills
 * in what MediaStore gets wrong. Unchanged files (same modified time and
 * size, already tagged) are skipped, so rescans are quick. Only [folders]
 * are read; songs that drop out of them leave the library, but their play
 * counts and playlist places stay, keyed by song.
 */
class Scanner(private val context: Context, private val db: LibraryDb, private val folders: () -> List<String>) {

    /** MediaStore's view of one file, before our tags. */
    private data class Row(val track: Track, val stamp: LibraryDb.Stamp)

    /**
     * Two passes: MediaStore rows for anything new go in at once, so the grid
     * fills fast, then tags are read [PARALLEL] files at a time. [onPass]
     * fires after each batch is written.
     */
    suspend fun scan(onProgress: (done: Int, total: Int) -> Unit, onPass: () -> Unit) = withContext(Dispatchers.IO) {
        // No cursor means MediaStore isn't answering (it restarts now and then), not that
        // every song is gone: keep the library as it is until it does.
        val rows = queryMediaStore() ?: return@withContext onProgress(0, 0)
        val known = db.stamps()
        db.deleteMissing(rows.mapTo(HashSet()) { it.track.id })
        val stale = rows.filter { r -> known[r.track.id]?.let { it.modified != r.stamp.modified || it.size != r.stamp.size || !it.tagged } ?: true }
        val fresh = stale.filter { known[it.track.id] == null }
        if (fresh.isNotEmpty()) {
            db.upsert(fresh.map { it.track to it.stamp })
            onPass()
        }
        if (stale.isEmpty()) {
            onProgress(0, 0)
            return@withContext
        }
        val done = AtomicInteger()
        val gate = Semaphore(PARALLEL)
        onProgress(0, stale.size)
        coroutineScope {
            stale.chunked(BATCH).forEach { batch ->
                val tagged = batch.map { row ->
                    async {
                        gate.withPermit {
                            val t = try {
                                merge(row.track, TagReader.read(context, row.track.uri))
                            } catch (e: Exception) {
                                Log.w(TAG, "tags unreadable: ${row.track.folder}${row.track.fileName}", e)
                                row.track
                            }
                            onProgress(done.incrementAndGet(), stale.size)
                            t to row.stamp.copy(tagged = true)
                        }
                    }
                }.awaitAll()
                db.upsert(tagged)
                onPass()
            }
        }
        onProgress(0, 0)
    }

    private fun queryMediaStore(): List<Row>? {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ARTIST, MediaStore.Audio.Media.GENRE,
            MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DISC_NUMBER,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.SIZE,
        )
        val uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val (where, args) = selection(folders())
        val c = context.contentResolver.query(uri, projection, where, args, null) ?: return null
        return c.use {
            buildList {
                while (c.moveToNext()) {
                    fun s(i: Int) = c.getString(i)?.takeUnless { v -> v.isBlank() || v == MediaStore.UNKNOWN_STRING }
                    // MediaStore packs the disc into TRACK as disc * 1000 + track.
                    val packed = c.getInt(7)
                    val id = c.getLong(0)
                    val track = Track(
                        id = id,
                        title = s(1) ?: s(12)?.substringBeforeLast('.') ?: "?",
                        artists = Tags.splitArtists(listOfNotNull(s(2))),
                        album = s(3).orEmpty(),
                        albumArtist = s(4).orEmpty(),
                        genres = s(5)?.let(Tags::splitGenres).orEmpty(),
                        year = c.getInt(6).takeIf { it > 0 },
                        disc = s(8)?.let(Tags::leadingInt) ?: (packed / 1000).takeIf { it > 0 },
                        number = (packed % 1000).takeIf { it > 0 },
                        durationMs = c.getLong(9),
                        mime = s(10).orEmpty(),
                        folder = s(11).orEmpty(),
                        fileName = s(12).orEmpty(),
                        dateAdded = c.getLong(13),
                    )
                    add(Row(track, LibraryDb.Stamp(c.getLong(14), c.getLong(15), tagged = false)))
                }
            }
        }
    }

    /** Our tags win where they say something; MediaStore fills the gaps. */
    private fun merge(t: Track, tags: TagInfo) = t.copy(
        title = tags.title ?: t.title,
        artists = tags.artists.ifEmpty { t.artists },
        album = tags.album ?: t.album,
        albumArtist = tags.albumArtist ?: t.albumArtist,
        genres = tags.genres.ifEmpty { t.genres },
        year = tags.year ?: t.year,
        disc = tags.disc ?: t.disc,
        number = tags.number ?: t.number,
        gain = tags.gain,
    )

    companion object {
        /**
         * MediaStore's WHERE for [folders]. Named folders take every audio file under
         * them: Android marks anything in a `podcasts/` folder as a podcast rather
         * than music, so filtering on IS_MUSIC there would drop them. With no folders,
         * it's whatever MediaStore calls music or a podcast.
         */
        fun selection(folders: List<String>): Pair<String, Array<String>?> {
            val paths = folders.map(::normFolder).distinct()
            if (paths.isEmpty()) return "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.IS_PODCAST} != 0" to null
            // LIKE ignores ASCII case, as shared storage does. A `_` in a name would match any
            // one character; no ESCAPE, as MediaProvider's strict grammar may refuse the literal.
            val where = paths.joinToString(" OR ", "(", ")") { "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?" }
            return where to paths.map { "$it%" }.toTypedArray()
        }

        /** `/Music/Songs` or `~/music/songs` → `Music/Songs/`, the shape of RELATIVE_PATH. */
        fun normFolder(path: String) = path.trim().removePrefix("~").trim('/').let { if (it.isEmpty()) "" else "$it/" }

        private const val TAG = "Scanner"
        private const val PARALLEL = 4
        private const val BATCH = 64
    }
}

/** The content URI MediaStore gives a track id; used where only the id is stored. */
fun trackUri(id: Long) = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
