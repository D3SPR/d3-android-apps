package dev.d3spr.darkfield.photos.search

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.PowerManager
import android.util.Log
import android.util.Size
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.d3spr.darkfield.photos.Access
import dev.d3spr.darkfield.photos.PhotosApp
import dev.d3spr.darkfield.photos.media.DetailsReader
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.media.MediaStoreSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * When indexing runs. The bulk happens on the charger, and again whenever
 * the library changes; a first taste of the newest photos, or a pass asked
 * for with "index now", runs on battery as long as it isn't low.
 */
object Indexing {
    const val WORK = "index"
    const val WATCH = "index-watch"
    private const val LIMIT = "limit"
    /** The newest photos indexed straight away, so search works on day one. */
    private const val STARTER = 300

    /** On every launch: catch up on anything new, next time the phone is charging. */
    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request(watch = false, charging = true))
    }

    /** When access is first granted: the newest [STARTER] now, the rest on the charger. */
    fun starter(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniqueWork(STARTER_WORK, ExistingWorkPolicy.KEEP, request(watch = false, charging = false, limit = STARTER))
        schedule(context)
    }

    /** "index now": everything, on battery. Replaces a pass that's waiting for the charger. */
    fun now(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request(watch = false, charging = false))
    }

    /** After a pass: wait for MediaStore to change, then go again (still only while charging). */
    internal fun watch(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WATCH, ExistingWorkPolicy.APPEND_OR_REPLACE, request(watch = true, charging = true))
    }

    const val STARTER_WORK = "index-starter"

    internal fun limit(data: androidx.work.Data) = data.getInt(LIMIT, Int.MAX_VALUE)

    private fun request(watch: Boolean, charging: Boolean, limit: Int = Int.MAX_VALUE) = OneTimeWorkRequestBuilder<Indexer>()
        .setInputData(workDataOf(LIMIT to limit))
        .setConstraints(
            Constraints.Builder()
                .setRequiresCharging(charging)
                .setRequiresBatteryNotLow(true)
                .apply {
                    if (watch) {
                        addContentUriTrigger(MediaStoreSource.FILES, true)
                        setTriggerContentUpdateDelay(30, TimeUnit.SECONDS)
                        setTriggerContentMaxDelay(10, TimeUnit.MINUTES)
                    }
                }
                .build(),
        )
        .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
        .build()
}

/**
 * Works through the library newest first, so recent photos are searchable
 * soonest. Batches of eight go through CLIP together; OCR and place lookups
 * happen per photo. Stops when the phone warms up and picks up where it left
 * off, since every batch is committed as it goes.
 */
class Indexer(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as PhotosApp

    override suspend fun doWork(): Result = lock.withLock {
        withContext(Dispatchers.Default) { run() }
    }

    private suspend fun run(): Result {
        // Without access MediaStore reads as empty, and the diff below would wipe the index.
        if (!Access.media(app)) return Result.success()
        val index = app.index
        val library = app.media.snapshot()
        val known = index.known()
        index.remove(known.keys - library.mapTo(HashSet()) { it.id })
        // The library comes newest first; a starter pass only takes the top of it.
        val limit = Indexing.limit(inputData)
        val todo = library.take(limit).filter { known[it.id] != it.modified }
        Log.i(TAG, "library ${library.size}, indexed ${known.size}, to do ${todo.size} (limit $limit)")
        if (todo.isNotEmpty()) {
            val started = System.currentTimeMillis()
            var done = 0
            Clip.Images(app).use { clip ->
                Ocr(app).use { ocr ->
                    for (batch in todo.chunked(BATCH)) {
                        if (isStopped) return Result.success()
                        if (hot()) {
                            Log.i(TAG, "thermal status ${power.currentThermalStatus}, backing off after $done")
                            return Result.retry()
                        }
                        index.put(process(batch, clip, ocr))
                        done += batch.size
                        setProgress(workDataOf("done" to done, "total" to todo.size))
                    }
                }
            }
            val ms = System.currentTimeMillis() - started
            Log.i(TAG, "indexed $done in ${ms / 1000}s (${ms / max(done, 1)} ms each)")
        }
        if (limit == Int.MAX_VALUE) Indexing.watch(app)
        return Result.success()
    }

    private suspend fun process(batch: List<Media>, clip: Clip.Images, ocr: Ocr): List<SearchIndex.Row> {
        val thumbs = batch.map { m -> runCatching { thumb(m) }.getOrNull() }
        val vectors = clip.embed(thumbs.filterNotNull()).iterator()
        val rows = batch.mapIndexed { i, m ->
            val text = if (m.isVideo) "" else runCatching { readText(m, ocr) }.onFailure { Log.w(TAG, "ocr ${m.id}", it) }.getOrDefault("")
            val place = runCatching { place(m) }.getOrNull()
            SearchIndex.Row(
                id = m.id,
                modified = m.modified,
                clip = if (thumbs[i] != null) vectors.next() else null,
                text = text,
                place = place?.words.orEmpty(),
                placeLabel = place?.label,
            )
        }
        thumbs.forEach { it?.recycle() }
        return rows
    }

    /** MediaStore's own thumbnail: fast, already rotated, and a video's poster frame. */
    private fun thumb(m: Media): Bitmap =
        app.contentResolver.loadThumbnail(m.uri, Size(THUMB, THUMB), null).let {
            if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false).also { _ -> it.recycle() } else it
        }

    /** OCR wants more pixels than a thumbnail: long side up to [OCR_SIDE]. */
    private fun readText(m: Media, ocr: Ocr): String {
        val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, m.uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = max(info.size.width, info.size.height)
            if (long > OCR_SIDE) {
                val s = OCR_SIDE.toFloat() / long
                d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            }
        }
        return try { ocr.read(image).joinToString("\n") { it.text } } finally { image.recycle() }
    }

    private suspend fun place(m: Media): Places.Place? {
        val (lat, lon) = if (m.isVideo) videoLocation(m) ?: return null else {
            val d = DetailsReader.read(app, m)
            (d.lat ?: return null) to (d.lon ?: return null)
        }
        if (lat == 0.0 && lon == 0.0) return null
        return app.places.lookup(lat, lon)
    }

    /** MP4 location is ISO 6709: "+37.4219-122.0840/". */
    private fun videoLocation(m: Media): Pair<Double, Double>? = MediaMetadataRetriever().use { r ->
        r.setDataSource(app, m.uri)
        val s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) ?: return null
        val match = ISO6709.find(s) ?: return null
        match.groupValues[1].toDouble() to match.groupValues[2].toDouble()
    }

    private val power by lazy { app.getSystemService(PowerManager::class.java) }

    private fun hot() = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE

    private companion object {
        const val TAG = "DarkfieldIndexer"
        const val BATCH = 8
        const val THUMB = 512
        const val OCR_SIDE = 2048
        val ISO6709 = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""")

        /** The launch pass and the watch pass mustn't run side by side. */
        val lock = Mutex()
    }
}
