package dev.d3spr.darkfield.files.search

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.d3spr.darkfield.files.FilesApp
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keeps [FileIndex] current between full scans, three ways:
 *
 * - FileObserver (inotify) on the folders that change most: the one on
 *   screen, the bookmarks, Download, Camera, Screenshots, Documents.
 * - MediaStore's change feed, which covers every media file and most
 *   documents anywhere, without an inotify watch per folder.
 * - [RescanWorker] every 6 hours, which catches whatever both missed.
 */
class Freshness(private val context: Context, private val index: FileIndex) {
    private var observer: FileObserver? = null
    private var watched: List<String> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private var since = System.currentTimeMillis() / 1000

    private val media = object : ContentObserver(handler) {
        private val sync = Runnable { syncFromMediaStore() }
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            handler.removeCallbacks(sync)
            handler.postDelayed(sync, 3000)
        }
    }

    fun start() {
        context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, media)
    }

    /** Watch these folders (non-recursive; inotify watches are scarce on Android). */
    fun watch(dirs: List<String>) {
        val list = dirs.distinct().filter { File(it).isDirectory }
        if (list == watched) return
        watched = list
        observer?.stopWatching()
        if (list.isEmpty()) return
        val mask = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
        observer = object : FileObserver(list.map { File(it) }, mask) {
            // Android doesn't say which watched folder fired, so check each for the name.
            override fun onEvent(event: Int, path: String?) {
                if (path == null) return
                for (d in watched) {
                    val f = File(d, path)
                    if (f.exists() || event and (DELETE or MOVED_FROM) != 0) index.changed(f.absolutePath)
                }
            }
        }.also { it.startWatching() }
    }

    private fun syncFromMediaStore() {
        val now = System.currentTimeMillis() / 1000
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(MediaStore.MediaColumns.DATA),
                "${MediaStore.MediaColumns.DATE_MODIFIED} >= ? OR ${MediaStore.MediaColumns.DATE_ADDED} >= ?",
                arrayOf((since - 2).toString(), (since - 2).toString()), null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { index.changed(it) } }
        }
        since = now
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<RescanWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("rescan", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/**
 * The periodic full rescan. `.Trash-darkfield` is deliberately never emptied
 * automatically: files go to Android's trash (which expires them itself),
 * folders stay until Jack empties them from the trash screen.
 */
class RescanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as FilesApp).index.rescan()
        return Result.success()
    }
}
