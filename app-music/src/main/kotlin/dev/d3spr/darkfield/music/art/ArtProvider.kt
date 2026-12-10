package dev.d3spr.darkfield.music.art

import android.content.ContentProvider
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Size
import dev.d3spr.darkfield.music.library.trackUri
import java.io.File
import java.io.FileNotFoundException

/**
 * Serves album art as `content://dev.d3spr.darkfield.music.art/track/<id>`, so
 * the notification, lock screen, Android Auto and our own Compose images all
 * load it the same way. The art is the file's embedded picture (or
 * MediaStore's thumbnail of it), scaled to [MAX] px and cached as JPEG.
 *
 * Exported read-only, because Android Auto and System UI load artwork from
 * their own processes. It serves album covers and nothing else.
 */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        val id = uri.pathSegments.takeIf { it.size == 2 && it[0] == "track" }?.get(1)?.toLongOrNull()
            ?: throw FileNotFoundException(uri.toString())
        val file = cached(id) ?: throw FileNotFoundException("no art for $id")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun cached(id: Long): File? {
        val ctx = context ?: return null
        val dir = File(ctx.cacheDir, "art").apply { mkdirs() }
        val file = File(dir, "$id.jpg")
        val none = File(dir, "$id.none")
        if (file.exists()) return file
        if (none.exists()) return null
        val bitmap = embedded(id) ?: thumbnail(id)
        if (bitmap == null) {
            none.createNewFile()
            return null
        }
        val tmp = File(dir, "$id.tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        tmp.renameTo(file)
        return file
    }

    private fun embedded(id: Long): Bitmap? = try {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(context!!, trackUri(id))
            r.embeddedPicture?.let { bytes ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= MAX && bounds.outHeight / (sample * 2) >= MAX) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.let(::fit)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun thumbnail(id: Long): Bitmap? = try {
        context!!.contentResolver.loadThumbnail(trackUri(id), Size(MAX, MAX), null)
    } catch (_: Exception) {
        null
    }

    private fun fit(b: Bitmap): Bitmap {
        val scale = MAX.toFloat() / maxOf(b.width, b.height)
        return if (scale >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * scale).toInt(), (b.height * scale).toInt(), true)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "dev.d3spr.darkfield.music.art"
        const val MAX = 1024
        fun uri(trackId: Long): Uri = Uri.parse("content://$AUTHORITY/track/$trackId")

        /** Drop cached art (a rescan found the file changed). */
        fun forget(cacheDir: File, trackId: Long) {
            File(cacheDir, "art/$trackId.jpg").delete()
            File(cacheDir, "art/$trackId.none").delete()
        }
    }
}
