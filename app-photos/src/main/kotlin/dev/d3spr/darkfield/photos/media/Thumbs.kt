package dev.d3spr.darkfield.photos.media

import android.net.Uri
import android.util.Size
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A grid thumbnail. Served from MediaStore's own thumbnail cache, which is
 * far cheaper than decoding the photo, and bucketed to two sizes so pinching
 * between densities mostly hits the memory cache.
 */
data class Thumb(val uri: Uri, val px: Int, val version: Long) {
    companion object {
        fun of(media: Media, tilePx: Int) = Thumb(media.uri, if (tilePx <= 256) 256 else 512, media.modified)
    }
}

class ThumbFetcher(private val thumb: Thumb, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val bitmap = options.context.contentResolver.loadThumbnail(thumb.uri, Size(thumb.px, thumb.px), null)
        ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    class Factory : Fetcher.Factory<Thumb> {
        override fun create(data: Thumb, options: Options, imageLoader: ImageLoader): Fetcher = ThumbFetcher(data, options)
    }
}

class ThumbKeyer : Keyer<Thumb> {
    override fun key(data: Thumb, options: Options) = "thumb:${data.uri}:${data.px}:${data.version}"
}
