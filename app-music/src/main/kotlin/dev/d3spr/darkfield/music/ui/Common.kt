package dev.d3spr.darkfield.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.LocalDarkfieldColors
import dev.d3spr.darkfield.music.art.ArtProvider
import dev.d3spr.darkfield.music.art.Tint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.d3spr.darkfield.design.components.ZoneTitle

/** `2:47`, or `1:02:47` for long ones. */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** `27 min`, `2 h 05`. */
fun span(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "%d h %02d".format(m / 60, m % 60) else "$m min"
}

/** A cover from the art provider; a quiet tile with a record glyph when there's none. */
@Composable
fun Art(trackId: Long?, modifier: Modifier = Modifier, radius: Dp = 10.dp) {
    val c = Darkfield.colors
    val shape = RoundedCornerShape(radius)
    val blank: @Composable () -> Unit = {
        Box(Modifier.aspectRatio(1f).background(c.zone, shape), contentAlignment = Alignment.Center) {
            Text("◉", color = c.inkFaint, style = Darkfield.type.title)
        }
    }
    Box(modifier.aspectRatio(1f).clip(shape)) {
        if (trackId == null) blank() else SubcomposeAsyncImage(
            model = ArtProvider.uri(trackId),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            loading = { blank() },
            error = { blank() },
            modifier = Modifier.aspectRatio(1f),
        )
    }
}

/**
 * The accent for the song that's playing: its art's hue at Darkfield's accent
 * tone. Glides there on a track change, the Sleeve's flourish.
 */
@Composable
fun TintedByArt(trackId: Long?, content: @Composable () -> Unit) {
    val base = Darkfield.colors
    val context = LocalContext.current
    val hue by produceState<Double?>(null, trackId) {
        value = if (trackId == null) null else withContext(Dispatchers.Default) {
            val result = SingletonImageLoader.get(context).execute(
                ImageRequest.Builder(context).data(ArtProvider.uri(trackId)).size(64).allowHardware(false).build(),
            )
            val bmp = (result as? SuccessResult)?.image?.toBitmap()
            bmp?.let {
                val px = IntArray(it.width * it.height)
                it.getPixels(px, 0, it.width, 0, 0, it.width, it.height)
                Tint.dominantHue(px)
            }
        }
    }
    // No art hue: the picked accent, as everywhere else.
    val target = hue?.let { h -> Color(Tint.retint(base.accent.toArgb(), h)) to Color(Tint.retint(base.accentInk.toArgb(), h)) }
        ?: (base.accent to base.accentInk)
    val accent by animateColorAsState(target.first, tween(DarkfieldMotion.slow, easing = DarkfieldMotion.OutCubic), label = "accent")
    val ink by animateColorAsState(target.second, tween(DarkfieldMotion.slow, easing = DarkfieldMotion.OutCubic), label = "accentInk")
    CompositionLocalProvider(LocalDarkfieldColors provides base.copy(accent = accent, accentInk = ink), content = content)
}


/** A list row with optional art: bold name, dim caps detail, a trailing slot. */
@Composable
fun ItemRow(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    artId: Long? = null,
    showArt: Boolean = artId != null,
    lead: String? = null,
    titleColor: Color = Darkfield.colors.ink,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = Darkfield.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = DarkfieldSpace.touch)
            .then(if (onClick != null || onLongClick != null) Modifier.combinedClickable(onLongClick = onLongClick, onClick = { onClick?.invoke() }) else Modifier)
            .padding(horizontal = DarkfieldSpace.bandInset, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (lead != null) Text(lead, Modifier.padding(end = 2.dp), color = c.inkDim, style = Darkfield.type.rowNumber)
        if (showArt) Art(artId, Modifier.size(36.dp), radius = 6.dp)
        Column(Modifier.weight(1f)) {
            Text(title, color = titleColor, style = Darkfield.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail.uppercase(), color = c.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** Glyph keys (◀◀ ‖ ▶▶) with a full touch target. */
@Composable
fun GlyphKey(glyph: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Darkfield.colors.ink) {
    Box(
        modifier.size(DarkfieldSpace.touch).combinedClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(glyph, color = color, style = Darkfield.type.title) }
}

/** Fill the parent's width with a full-width section band inside a zone. */
@Composable
fun ZoneHeader(text: String, strong: String? = null, end: @Composable RowScope.() -> Unit = {}) =
    if (strong != null) dev.d3spr.darkfield.design.components.ZoneTitle(strong, Modifier.fillMaxWidth(), note = text, end = end)
    else dev.d3spr.darkfield.design.components.ZoneTitle(text, Modifier.fillMaxWidth(), end = end)
