package dev.d3spr.darkfield.photos.ui.viewer

import androidx.compose.ui.graphics.vector.ImageVector
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.photos.PhotosApp
import dev.d3spr.darkfield.photos.media.Details
import dev.d3spr.darkfield.photos.media.DetailsReader
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.media.MediaActions
import dev.d3spr.darkfield.photos.ui.HudCard
import dev.d3spr.darkfield.photos.ui.brackets
import dev.d3spr.darkfield.photos.ui.grid.Tile
import dev.d3spr.darkfield.photos.search.Places
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Where, with what, and how big: the facts under the photo, in one card. */
@Composable
fun InfoCard(m: Media, modifier: Modifier = Modifier, onPlace: (String) -> Unit = {}) {
    val c = Darkfield.colors
    val context = LocalContext.current
    val details by produceState(Details(), m.id) { value = DetailsReader.read(context, m) }
    val named by produceState<Places.Place?>(null, details) {
        val lat = details.lat; val lon = details.lon
        value = if (lat == null || lon == null) null else withContext(Dispatchers.IO) {
            runCatching { (context.applicationContext as PhotosApp).places.lookup(lat, lon) }.getOrNull()
        }
    }
    HudCard(modifier.fillMaxWidth(), tag = "info", tagOn = true) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val place = named?.label ?: details.lat?.let { lat -> DetailsReader.formatLatLon(lat, details.lon ?: 0.0) }
            Text(
                listOfNotNull(place, m.bucket.takeIf { it.isNotEmpty() }).joinToString(" · ").ifEmpty { m.name },
                // A named place is a way in: tap it to search everything taken there.
                Modifier.then(named?.let { p -> Modifier.clickable(role = Role.Button) { onPlace(p.near) } } ?: Modifier),
                color = c.ink, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(details.camera, details.exposure).joinToString(" · ").ifEmpty { m.name },
                color = c.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(sizeLine(m), color = c.inkDim, style = Darkfield.type.meta, maxLines = 1)
        }
    }
}

private fun sizeLine(m: Media): String {
    val mp = m.width.toLong() * m.height / 1_000_000.0
    val dims = if (m.width > 0) "${m.width}×${m.height}" else null
    val mpText = if (!m.isVideo && mp >= 1) String.format(Locale.ROOT, "%.0f MP", mp) else null
    val mb = String.format(Locale.ROOT, "%.1f MB", m.size / 1_048_576.0)
    return listOfNotNull(dims, mpText, mb).joinToString(" · ")
}

/** A strip of neighbours; the current frame wears focus brackets and stays centred. */
@Composable
fun FilmStrip(items: List<Media>, current: Int, onPick: (Int) -> Unit) {
    val c = Darkfield.colors
    val state = rememberLazyListState()
    val density = LocalDensity.current
    val thumbPx = with(density) { 40.dp.roundToPx() }
    LaunchedEffect(current) {
        val width = state.layoutInfo.viewportSize.width
        state.animateScrollToItem(current, -(width / 2 - with(density) { 22.dp.roundToPx() }))
    }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        contentPadding = PaddingValues(horizontal = DarkfieldSpace.edge + 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(items, key = { _, m -> m.id }) { i, m ->
            Box(Modifier.size(40.dp).brackets(i == current, c.accent, gap = 4.dp, arm = 7.dp).clickable(role = Role.Button) { onPick(i) }) {
                Tile(m, thumbPx, c, isSelected = false, modifier = Modifier.size(40.dp))
            }
        }
    }
}

/** The actions, as bracketed text keys in one card. Trash is dim until you mean it. */
@Composable
fun ActionBar(m: Media, trash: Boolean, actions: MediaActions, onRestored: () -> Unit, onEdit: (() -> Unit)? = null) {
    val c = Darkfield.colors
    HudCard(Modifier.padding(horizontal = DarkfieldSpace.edge, vertical = 0.dp).padding(bottom = 8.dp).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (trash) {
                Key("restore", DarkfieldIcons.Restore, Modifier.weight(1f), on = true) { actions.restore(listOf(m), onRestored) }
            } else {
                Key("share", DarkfieldIcons.Share, Modifier.weight(1f)) { actions.share(listOf(m)) }
                Key(
                    if (m.favorite) "loved" else "love",
                    if (m.favorite) DarkfieldIcons.HeartFilled else DarkfieldIcons.Heart,
                    Modifier.weight(1f),
                    tint = if (m.favorite) c.accent else null,
                ) { actions.favorite(listOf(m), !m.favorite) }
                if (onEdit != null) Key("edit", DarkfieldIcons.Edit, Modifier.weight(1f), onClick = onEdit)
                Key("trash", DarkfieldIcons.Trash, Modifier.weight(1f)) { actions.trash(listOf(m)) }
            }
        }
    }
}

@Composable
private fun Key(
    text: String,
    icon: ImageVector,
    modifier: Modifier,
    on: Boolean = false,
    tint: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    // The whole slot is the touch target; the tag is just what it looks like.
    Box(modifier.height(56.dp).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Tag(text, on = on, icon = icon, tint = tint)
    }
}
