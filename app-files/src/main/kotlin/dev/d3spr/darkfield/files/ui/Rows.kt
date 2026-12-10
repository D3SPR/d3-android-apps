package dev.d3spr.darkfield.files.ui

import android.media.ThumbnailUtils
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Fmt
import dev.d3spr.darkfield.files.data.Kind
import dev.d3spr.darkfield.files.data.Kinds
import dev.d3spr.darkfield.files.search.Hit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A file or folder in a pane: its tile, then its name over a band line that
 * leads with the type in its kind's colour. Tap opens, hold brings up the
 * action sheet. Picked rows invert to the accent, like darkfield's selection bar.
 */
@Composable
fun FileRow(e: Entry, picked: Boolean, onTap: () -> Unit, onHold: () -> Unit) {
    val c = Darkfield.colors
    val bg by animateColorAsState(if (picked) c.accent else Color.Transparent, DarkfieldMotion.quick(), label = "bg")
    val ink = if (picked) c.accentInk else c.ink
    val dim = if (picked) c.accentInk else c.inkDim
    val tint = if (picked) c.accentInk else kindColor(Kinds.of(e))
    Row(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(DarkfieldSpace.radiusTight))
            .background(bg)
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        KindTile(e, 40.dp, picked)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(e.name, color = ink, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = tint)) { append(Kinds.tag(e).uppercase()) }
                    append("  " + meta(e).uppercase())
                    val tail = e.note ?: if (e.isDir) null else Fmt.age(e.modified)
                    if (tail != null) append("  ·  " + tail.uppercase())
                },
                color = dim, style = Darkfield.type.band, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun meta(e: Entry): String = when {
    e.isDir && e.children >= 0 -> Fmt.items(e.children)
    e.isDir -> Fmt.age(e.modified)
    else -> Fmt.size(e.size)
}

/** A search result: its path with the matched letters in the accent, the way fzf draws them. */
@Composable
fun HitRow(h: Hit, current: Boolean, onTap: () -> Unit, onHold: () -> Unit) {
    val c = Darkfield.colors
    val bg = if (current) c.accent else Color.Transparent
    val name = buildAnnotatedString {
        val hits = h.positions.toHashSet()
        h.rel.forEachIndexed { i, ch ->
            if (i in hits) withStyle(SpanStyle(color = if (current) c.accentInk else c.accent, fontWeight = FontWeight.ExtraBold)) { append(ch) }
            else append(ch)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(DarkfieldSpace.radiusTight))
            .background(bg)
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(if (current) ">" else " ", color = c.accentInk, style = Darkfield.type.title)
        val kind = if (h.isDir) Kind.DIR else Kinds.ofName(h.rel.substringAfterLast('/'))
        IconTile(kind, 28.dp, current)
        Text(
            name, Modifier.weight(1f), color = if (current) c.accentInk else c.ink, style = Darkfield.type.body,
            maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

// ---- thumbnails ----------------------------------------------------------

private val thumbs = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/**
 * A kind's tile: a photo or video's thumbnail when there is one, otherwise
 * its line icon on a faint wash of the kind's colour. Folders stay neutral.
 */
@Composable
fun KindTile(e: Entry, size: Dp, picked: Boolean = false) {
    val kind = Kinds.of(e)
    val bitmap by produceState(thumbs.get(e.loc.path), e.loc) {
        if (value != null || !e.loc.isLocal || (kind != Kind.IMAGE && kind != Kind.VIDEO)) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val f = File(e.loc.path)
                val b = if (kind == Kind.VIDEO) ThumbnailUtils.createVideoThumbnail(f, Size(384, 384), null)
                else ThumbnailUtils.createImageThumbnail(f, Size(384, 384), null)
                b.asImageBitmap().also { thumbs.put(e.loc.path, it) }
            }.getOrNull()
        }
    }
    val b = bitmap
    if (b == null) IconTile(kind, size, picked)
    else Image(b, null, Modifier.size(size).clip(RoundedCornerShape(size * 0.275f)), contentScale = ContentScale.Crop)
}

@Composable
fun IconTile(kind: Kind, size: Dp, picked: Boolean = false) {
    val c = Darkfield.colors
    val tint = if (picked) c.accentInk else kindColor(kind)
    val wash = when {
        picked -> c.accentInk.copy(alpha = 0.12f)
        kind == Kind.DIR -> c.zone
        else -> tint.copy(alpha = 0.13f)
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.275f)).background(wash), contentAlignment = Alignment.Center) {
        KindIcon(kind, tint, Modifier.size(size * 0.52f))
    }
}
