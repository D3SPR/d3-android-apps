package dev.d3spr.darkfield.music.library

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.MetadataRetriever
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * Our own tag reading, through Media3's extractors (the same ones playback
 * uses), for what MediaStore flattens or drops: album artist, every artist,
 * disc and track numbers, ReplayGain and embedded lyrics.
 */
@OptIn(UnstableApi::class)
object TagReader {
    fun read(context: Context, uri: Uri): TagInfo = Tags.parse(raw(context, uri))

    fun raw(context: Context, uri: Uri): List<RawTag> {
        val groups = MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build().use {
            it.retrieveTrackGroups().get(20, TimeUnit.SECONDS)
        }
        val out = ArrayList<RawTag>()
        for (g in 0 until groups.length) {
            val group = groups[g]
            for (f in 0 until group.length) {
                val md = group.getFormat(f).metadata ?: continue
                for (i in 0 until md.length()) out += entry(md[i])
            }
        }
        return out
    }

    /** One container's metadata entry as Vorbis-style tags. */
    fun entry(e: Metadata.Entry): List<RawTag> = when (e) {
        is VorbisComment -> listOf(RawTag(e.key, e.value))
        is TextInformationFrame -> when {
            e.id == "TXXX" -> e.values.map { RawTag(e.description.orEmpty(), it) }
            else -> Tags.ID3_KEYS[e.id]?.let { key -> e.values.map { RawTag(key, it) } }.orEmpty()
        }
        // iTunes freeform atoms: ----:com.apple.iTunes:replaygain_track_gain and friends.
        is InternalFrame -> listOf(RawTag(e.description, e.text))
        is BinaryFrame -> if (e.id == "USLT") listOfNotNull(uslt(e.data)?.let { RawTag("LYRICS", it) }) else emptyList()
        else -> emptyList()
    }

    /** ID3 USLT: encoding byte, three-letter language, a terminated descriptor, then the text. */
    fun uslt(data: ByteArray): String? {
        if (data.size < 5) return null
        val enc = data[0].toInt()
        val charset: Charset = when (enc) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        val wide = enc == 1 || enc == 2
        var i = 4
        // Skip the descriptor and its terminator (two zero bytes, aligned, for UTF-16).
        if (wide) {
            while (i + 1 < data.size && !(data[i].toInt() == 0 && data[i + 1].toInt() == 0)) i += 2
            i += 2
        } else {
            while (i < data.size && data[i].toInt() != 0) i++
            i += 1
        }
        if (i >= data.size) return null
        var text = String(data, i, data.size - i, charset).trimEnd('\u0000')
        // A UTF-16 text after a BOM-less descriptor may still start with its own BOM.
        text = text.removePrefix("﻿")
        return text.ifBlank { null }
    }
}
