package dev.d3spr.darkfield.photos.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.media.Thumb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/** Active recipes by media id, for any tile or page that needs to show the edited look. */
val LocalEdits = staticCompositionLocalOf<Map<Long, Recipe>> { emptyMap() }

/** An edited photo at [px] on its long side, rendered from the original and its recipe. */
data class Edited(val uri: Uri, val px: Int, val version: Long, val recipe: Recipe) {
    companion object {
        /** What a grid tile should load: the edit if there is one, MediaStore's thumbnail otherwise. */
        fun tile(m: Media, tilePx: Int, recipe: Recipe?): Any =
            if (recipe == null) Thumb.of(m, tilePx) else Edited(m.uri, if (tilePx <= 256) 256 else 512, m.modified, recipe)
    }
}

/** The edited picture's width / height, for laying out the viewer before it's rendered. */
fun editedAspect(m: Media, recipe: Recipe?): Float {
    if (recipe == null) return m.aspect
    val h = 1000f
    val geo = Geometry(m.aspect * h, h, recipe.crop)
    return geo.outW / geo.outH
}

/** The original, upright, around [px] on its long side, as a software bitmap the renderer can read. */
fun decodeForEdit(context: Context, uri: Uri, px: Int): Bitmap =
    if (px <= 512) {
        context.contentResolver.loadThumbnail(uri, Size(px, px), null).let { soft(it) }
    } else {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = max(info.size.width, info.size.height)
            if (long > px) {
                val s = px.toFloat() / long
                d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            }
        }
    }

private fun soft(b: Bitmap): Bitmap =
    if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false).also { b.recycle() } else b

class EditedFetcher(private val data: Edited, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        // A crop needs more source pixels to come out at the same size.
        val geo = Geometry(1f, 1f, data.recipe.crop)
        val zoom = 1f / minOf(geo.outW, geo.outH).coerceIn(0.25f, 1f)
        val source = decodeForEdit(options.context, data.uri, (data.px * zoom).toInt().coerceAtMost(MAX_SOURCE))
        val out = try { Renderer.render(options.context, source, data.recipe, data.px) } finally { source.recycle() }
        ImageFetchResult(image = out.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    class Factory : Fetcher.Factory<Edited> {
        override fun create(data: Edited, options: Options, imageLoader: ImageLoader): Fetcher = EditedFetcher(data, options)
    }

    private companion object { const val MAX_SOURCE = 6144 }
}

class EditedKeyer : Keyer<Edited> {
    override fun key(data: Edited, options: Options) = "edited:${data.uri}:${data.px}:${data.version}:${data.recipe.hashCode()}"
}
