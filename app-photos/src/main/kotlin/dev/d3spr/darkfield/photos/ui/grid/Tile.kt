package dev.d3spr.darkfield.photos.ui.grid

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldColors
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.edit.Edited
import dev.d3spr.darkfield.photos.edit.LocalEdits
import dev.d3spr.darkfield.photos.media.formatDuration
import dev.d3spr.darkfield.photos.ui.brackets

/** One square in a grid. Selected tiles shrink a touch inside accent focus brackets. */
@Composable
fun Tile(
    m: Media,
    tilePx: Int,
    c: DarkfieldColors,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    radius: Dp = 6.dp,
) {
    val shrink by animateFloatAsState(if (isSelected) 0.86f else 1f, DarkfieldMotion.quick(), label = "select")
    Box(
        modifier
            .aspectRatio(1f)
            .graphicsLayer { scaleX = shrink; scaleY = shrink }
            .brackets(isSelected, c.accent, gap = 3.dp, arm = 7.dp)
            .clip(RoundedCornerShape(radius))
            .background(c.zone),
    ) {
        AsyncImage(
            model = Edited.tile(m, tilePx, LocalEdits.current[m.id]),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (m.isVideo && tilePx > 120) {
            Text(
                "▶ " + formatDuration(m.durationMs),
                Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 3.dp),
                color = c.ink,
                style = Darkfield.type.meta.copy(shadow = Shadow(Color.Black, blurRadius = 6f)),
            )
        }
    }
}
