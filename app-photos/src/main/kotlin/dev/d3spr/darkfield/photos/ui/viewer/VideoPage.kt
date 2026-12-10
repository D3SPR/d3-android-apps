package dev.d3spr.darkfield.photos.ui.viewer

import dev.d3spr.darkfield.design.components.IconTag
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import coil3.compose.AsyncImage
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.media.Thumb
import dev.d3spr.darkfield.photos.media.formatDuration
import kotlinx.coroutines.delay

/**
 * A video page. The player only exists while the page is current, so swiping
 * through a roll of clips never holds more than one decoder. Until the first
 * frame renders, the thumbnail stands in.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPage(media: Media, current: Boolean, chrome: Boolean, onTap: () -> Unit, modifier: Modifier = Modifier, controlsInset: Dp = 0.dp) {
    val c = Darkfield.colors
    val context = LocalContext.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var firstFrame by remember(media.id) { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableFloatStateOf(-1f) }

    DisposableEffect(media.id, current) {
        if (!current) return@DisposableEffect onDispose { }
        val p = ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(media.uri))
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { firstFrame = true }
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            })
            prepare()
        }
        player = p
        onDispose {
            player = null
            p.release()
        }
    }

    LaunchedEffect(player, playing) {
        val p = player ?: return@LaunchedEffect
        while (playing) {
            position = p.currentPosition
            delay(200)
        }
        position = p.currentPosition
    }

    Box(modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().aspectRatio(media.aspect, matchHeightConstraintsFirst = media.aspect < 1f)) {
            player?.let { PlayerSurface(player = it, modifier = Modifier.fillMaxSize()) }
            if (!firstFrame) {
                AsyncImage(Thumb.of(media, 512), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }

        // Controls ride with the rest of the chrome, just above its bottom zones.
        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter).padding(bottom = controlsInset), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier
                    .padding(horizontal = DarkfieldSpace.edge, vertical = 8.dp)
                    .fillMaxWidth()
                    .background(c.frame.copy(alpha = 0.85f))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconTag(if (playing) DarkfieldIcons.Pause else DarkfieldIcons.Play, if (playing) "pause" else "play", on = !playing) {
                    player?.let { if (it.isPlaying) it.pause() else it.play() }
                }
                val duration = media.durationMs.coerceAtLeast(1)
                val shown = if (scrub >= 0) scrub else position.toFloat() / duration
                Box(
                    Modifier
                        .weight(1f)
                        .height(32.dp)
                        .pointerInput(media.id) {
                            detectHorizontalDragGestures(
                                onDragStart = { scrub = (it.x / size.width).coerceIn(0f, 1f) },
                                onDragEnd = {
                                    player?.seekTo((scrub * duration).toLong())
                                    position = (scrub * duration).toLong()
                                    scrub = -1f
                                },
                                onDragCancel = { scrub = -1f },
                            ) { change, _ -> scrub = (change.position.x / size.width).coerceIn(0f, 1f) }
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.fillMaxWidth().height(3.dp).background(c.inkFaint))
                    Box(Modifier.fillMaxWidth(shown.coerceIn(0f, 1f)).height(3.dp).background(c.accent))
                }
                Text(
                    formatDuration(if (scrub >= 0) (scrub * duration).toLong() else position) + " / " + formatDuration(media.durationMs),
                    color = c.inkDim,
                    style = Darkfield.type.meta,
                )
            }
        }
    }
}
