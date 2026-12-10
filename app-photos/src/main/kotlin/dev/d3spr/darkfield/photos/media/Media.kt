package dev.d3spr.darkfield.photos.media

import android.net.Uri
import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** One photo or video in MediaStore. [taken] is epoch millis, falling back to when it was modified. */
@Immutable
data class Media(
    val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val mime: String,
    val name: String,
    val taken: Long,
    val modified: Long,
    val width: Int,
    val height: Int,
    val orientation: Int,
    val durationMs: Long,
    val size: Long,
    val bucketId: Long,
    val bucket: String,
    val path: String,
    val favorite: Boolean,
) {
    val month: YearMonth get() = YearMonth.from(Instant.ofEpochMilli(taken).atZone(ZoneId.systemDefault()))

    /** Screenshots live in a Screenshots folder on every Android skin worth supporting. */
    val isScreenshot: Boolean get() = path.contains("Screenshots", ignoreCase = true)

    /** Width over height as displayed, after EXIF rotation. */
    val aspect: Float
        get() {
            if (width <= 0 || height <= 0) return 1f
            val sideways = orientation == 90 || orientation == 270
            return if (sideways) height.toFloat() / width else width.toFloat() / height
        }
}

/** A folder of media, as MediaStore buckets them. */
@Immutable
data class Album(val id: Long, val name: String, val count: Int, val cover: Media)

/** Formats a video length as m:ss or h:mm:ss. */
fun formatDuration(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
