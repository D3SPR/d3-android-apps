package dev.d3spr.darkfield.photos.media

import android.content.Context
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the viewer's info card shows beyond MediaStore's columns. */
@Immutable
data class Details(
    val lat: Double? = null,
    val lon: Double? = null,
    val camera: String? = null,
    val exposure: String? = null,
)

object DetailsReader {
    suspend fun read(context: Context, media: Media): Details = withContext(Dispatchers.IO) {
        if (media.isVideo) return@withContext Details()
        runCatching {
            // setRequireOriginal: without it MediaStore hands back EXIF with GPS removed.
            val uri = runCatching { MediaStore.setRequireOriginal(media.uri) }.getOrDefault(media.uri)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val latLon = exif.latLong
                Details(
                    lat = latLon?.get(0),
                    lon = latLon?.get(1),
                    camera = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL))
                        .joinToString(" ").trim().takeIf { it.isNotEmpty() }
                        ?.let(::dedupeMake),
                    exposure = exposureLine(exif),
                )
            }
        }.getOrNull() ?: Details()
    }

    private fun exposureLine(exif: ExifInterface): String? {
        val parts = buildList {
            exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { add("f/" + trim(it)) }
            exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
                add(if (it >= 1) trim(it) + "s" else "1/" + (1 / it).roundToInt())
            }
            exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let { add("ISO $it") }
            exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0).takeIf { it > 0 }?.let { add(trim(it) + "mm") }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun trim(v: Double) = if (abs(v - v.roundToInt()) < 0.05) v.roundToInt().toString() else "%.1f".format(v)

    /** "Google Google Pixel 8" reads as "Google Pixel 8". */
    private fun dedupeMake(s: String): String {
        val words = s.split(' ')
        return if (words.size > 1 && words.drop(1).joinToString(" ").startsWith(words[0], ignoreCase = true)) words.drop(1).joinToString(" ") else s
    }

    fun formatLatLon(lat: Double, lon: Double): String =
        "%.2f°%s %.2f°%s".format(abs(lat), if (lat >= 0) "N" else "S", abs(lon), if (lon >= 0) "E" else "W")
}
