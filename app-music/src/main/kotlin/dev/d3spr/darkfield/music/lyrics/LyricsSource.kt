package dev.d3spr.darkfield.music.lyrics

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.util.LruCache
import dev.d3spr.darkfield.music.library.TagReader
import dev.d3spr.darkfield.music.library.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Finds a song's lyrics: a sidecar `.lrc` beside the file first (synced wins),
 * then lyrics embedded in the tags, which may themselves be LRC.
 *
 * Sidecars aren't media, so MediaStore won't hand them over; they're read
 * through a folder Jack grants once with the system picker ([treeUri]).
 */
class LyricsSource(private val context: Context) {
    private val cache = LruCache<Long, Result>(32)

    /** Wraps a nullable result so "no lyrics" is cached too. */
    private class Result(val lyrics: Lyrics?)

    suspend fun load(track: Track, treeUri: String?): Lyrics? = withContext(Dispatchers.IO) {
        cache.get(track.id)?.let { return@withContext it.lyrics }
        val found = sidecar(track, treeUri) ?: embedded(track)
        cache.put(track.id, Result(found))
        found
    }

    fun forget() = cache.evictAll()

    private fun sidecar(track: Track, treeUri: String?): Lyrics? {
        val tree = treeUri?.let(Uri::parse) ?: return null
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return null
        // Tree ids look like "primary:Music"; MediaStore's folders are relative to the same volume root.
        val volume = treeId.substringBefore(':')
        val base = track.fileName.substringBeforeLast('.')
        for (name in listOf("$base.lrc", "$base.LRC")) {
            val docId = "$volume:${track.folder}$name"
            if (!docId.startsWith(treeId)) return null
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
            val text = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            } catch (_: Exception) {
                null
            } ?: continue
            Lrc.parse(text)?.let { return it }
        }
        return null
    }

    private fun embedded(track: Track): Lyrics? = try {
        TagReader.read(context, track.uri).lyrics?.let(Lrc::parse)
    } catch (e: Exception) {
        Log.w("Lyrics", "couldn't read tags for ${track.fileName}", e)
        null
    }
}
