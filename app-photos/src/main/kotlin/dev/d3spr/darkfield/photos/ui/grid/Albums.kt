package dev.d3spr.darkfield.photos.ui.grid

import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.photos.Scope
import dev.d3spr.darkfield.photos.media.Album
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.ui.HudCard

/**
 * Albums as cards: a cover, the folder's name, a count. Favourites and
 * recently deleted lead as their own row, so the trash is one tap from home
 * rather than at the bottom of a long list.
 */
@Composable
fun Albums(
    albums: List<Album>,
    favorites: List<Media>,
    trash: List<Media>,
    onOpen: (Scope) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val c = Darkfield.colors
    val coverPx = with(LocalDensity.current) { 180.dp.roundToPx() }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = DarkfieldSpace.edge,
            end = DarkfieldSpace.edge,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 8.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        if (favorites.isNotEmpty()) {
            item(key = "favorites") {
                AlbumCard("favourites", favorites.size.toString(), favorites.first(), coverPx, DarkfieldIcons.Heart) { onOpen(Scope.Favorites) }
            }
        }
        item(key = "trash") {
            AlbumCard(
                "recently deleted",
                if (trash.isEmpty()) "empty · 30 days" else "${trash.size} · 30 days",
                trash.firstOrNull(),
                coverPx,
                DarkfieldIcons.Trash,
            ) { onOpen(Scope.Trash) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.padding(top = 4.dp)) }
        items(albums, key = { it.id }) { a ->
            AlbumCard(a.name, a.count.toString(), a.cover, coverPx) { onOpen(Scope.Album(a.id, a.name)) }
        }
        // GeoNames is CC BY: the place names need a credit somewhere a person can see it.
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "PLACES © GEONAMES, CC BY 4.0 · SEARCH: OPENAI CLIP (MIT), PADDLEOCR (APACHE 2.0)",
                Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                color = c.inkDim,
                style = Darkfield.type.band,
            )
        }
    }
}

@Composable
private fun AlbumCard(name: String, count: String, cover: Media?, coverPx: Int, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = Darkfield.colors
    HudCard(Modifier.fillMaxWidth().clip(RoundedCornerShape(DarkfieldSpace.radius)).clickable(role = Role.Button, onClick = onClick)) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (cover != null) {
                Tile(cover, coverPx, c, isSelected = false, radius = DarkfieldSpace.radiusSmall)
            } else {
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    if (icon != null) Icon(icon, null, Modifier.size(32.dp), tint = c.inkFaint)
                    else Text("[ ]", color = c.inkFaint, style = Darkfield.type.title)
                }
            }
            Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (icon != null) Icon(icon, null, Modifier.size(DarkfieldIcons.Size), tint = c.accent)
                    Text(name, color = c.ink, style = Darkfield.type.body, maxLines = 1)
                }
                Text(count, color = c.inkDim, style = Darkfield.type.meta, maxLines = 1)
            }
        }
    }
}
