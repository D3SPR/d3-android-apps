package dev.d3spr.darkfield.photos.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * Every photo and video on the phone, newest first, kept fresh by watching
 * MediaStore. The whole library is held as plain rows: 20k items is a couple
 * of megabytes, and it lets the grid, albums and search share one list.
 */
class MediaStoreSource(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(FlowPreview::class)
    val library: StateFlow<List<Media>?> = changes()
        .onStart { emit(Unit) }
        .debounce(300)
        .conflate()
        .map { query(trashed = false) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val albums: Flow<List<Album>> = library.map { list -> albumsOf(list.orEmpty()) }

    /** A fresh read of the library, for work running outside the UI (the indexer). */
    suspend fun snapshot(): List<Media> = withContext(Dispatchers.IO) { query(trashed = false) }

    /** Items in the system trash, waiting out their 30 days. */
    suspend fun trashed(): List<Media> = withContext(Dispatchers.IO) { query(trashed = true) }

    private fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(FILES, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    private fun query(trashed: Boolean): List<Media> {
        val args = Bundle().apply {
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${FileColumns.MEDIA_TYPE} IN (${FileColumns.MEDIA_TYPE_IMAGE}, ${FileColumns.MEDIA_TYPE_VIDEO})",
            )
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
        }
        val out = ArrayList<Media>()
        resolver.query(FILES, PROJECTION, args, null)?.use { c -> while (c.moveToNext()) out += c.toMedia() }
        out.sortByDescending { it.taken }
        return out
    }

    private fun Cursor.toMedia(): Media {
        val id = getLong(0)
        val isVideo = getInt(1) == FileColumns.MEDIA_TYPE_VIDEO
        val modified = getLong(4) * 1000
        val taken = getLong(3).takeIf { it > 0 } ?: modified
        val base = if (isVideo) VIDEOS else IMAGES
        return Media(
            id = id,
            uri = ContentUris.withAppendedId(base, id),
            isVideo = isVideo,
            mime = getString(2).orEmpty(),
            name = getString(5).orEmpty(),
            taken = taken,
            modified = modified,
            width = getInt(6),
            height = getInt(7),
            orientation = getInt(8),
            durationMs = getLong(9),
            size = getLong(10),
            bucketId = getLong(11),
            bucket = getString(12).orEmpty(),
            path = getString(13).orEmpty(),
            favorite = getInt(14) == 1,
        )
    }

    companion object {
        val FILES: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val IMAGES: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val VIDEOS: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

        private val PROJECTION = arrayOf(
            FileColumns._ID,
            FileColumns.MEDIA_TYPE,
            FileColumns.MIME_TYPE,
            FileColumns.DATE_TAKEN,
            FileColumns.DATE_MODIFIED,
            FileColumns.DISPLAY_NAME,
            FileColumns.WIDTH,
            FileColumns.HEIGHT,
            FileColumns.ORIENTATION,
            FileColumns.DURATION,
            FileColumns.SIZE,
            FileColumns.BUCKET_ID,
            FileColumns.BUCKET_DISPLAY_NAME,
            FileColumns.RELATIVE_PATH,
            FileColumns.IS_FAVORITE,
        )

        /** Buckets ordered by their newest item, so the camera roll leads. */
        fun albumsOf(list: List<Media>): List<Album> =
            list.groupBy { it.bucketId }
                .map { (id, items) -> Album(id, items.first().bucket.ifEmpty { "unsorted" }, items.size, items.first()) }
                .sortedByDescending { it.cover.taken }
    }
}
