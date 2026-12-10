package dev.d3spr.darkfield.photos.edit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import dev.d3spr.darkfield.photos.media.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Flattened copies of edited photos, for sharing. The original stays as it is. */
object Export {
    /** Long side of a shared edit: full size for most phone photos, without decoding 50 MP. */
    private const val SIDE = 4096
    private const val DAY = 24 * 60 * 60 * 1000L

    suspend fun edited(context: Context, m: Media, recipe: Recipe): Uri = withContext(Dispatchers.Default) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        // Yesterday's hand-offs are done with; they're only cache.
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY }?.forEach { it.delete() }
        val source = decodeForEdit(context, m.uri, SIDE)
        val out = try { Renderer.render(context, source, recipe, SIDE) } finally { source.recycle() }
        val file = File(dir, m.name.substringBeforeLast('.') + "-edited.jpg")
        try {
            file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        } finally {
            out.recycle()
        }
        FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    }
}
