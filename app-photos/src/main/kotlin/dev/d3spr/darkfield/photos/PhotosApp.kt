package dev.d3spr.darkfield.photos

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.video.VideoFrameDecoder
import dev.d3spr.darkfield.photos.edit.EditedFetcher
import dev.d3spr.darkfield.photos.edit.EditedKeyer
import dev.d3spr.darkfield.photos.edit.Edits
import dev.d3spr.darkfield.photos.media.MediaStoreSource
import dev.d3spr.darkfield.photos.media.ThumbFetcher
import dev.d3spr.darkfield.photos.media.ThumbKeyer
import dev.d3spr.darkfield.photos.search.Places
import dev.d3spr.darkfield.photos.search.SearchIndex
import dev.d3spr.darkfield.photos.search.Searcher

class PhotosApp : Application(), SingletonImageLoader.Factory {
    /** One library for the whole process: the grid, viewer and indexer all read it. */
    val media: MediaStoreSource by lazy { MediaStoreSource(this) }
    val index: SearchIndex by lazy { SearchIndex(this) }
    val places: Places by lazy { Places(this) }
    val search: Searcher by lazy { Searcher(this) }
    val edits: Edits by lazy { Edits(this) }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The CLIP text model is only needed while someone's typing.
        if (level >= TRIM_MEMORY_UI_HIDDEN) search.release()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(ThumbFetcher.Factory())
                add(ThumbKeyer())
                add(EditedFetcher.Factory())
                add(EditedKeyer())
                add(VideoFrameDecoder.Factory())
            }
            // Thumbnails are small and MediaStore already caches them on disk,
            // so only keep a memory cache.
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .diskCache(null)
            .build()
}
