package dev.d3spr.darkfield.photos.ui.viewer

import dev.d3spr.darkfield.design.components.IconTag
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.PhotosViewModel
import dev.d3spr.darkfield.photos.Scope
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.media.MediaActions
import dev.d3spr.darkfield.photos.Screen
import dev.d3spr.darkfield.photos.edit.Edited
import dev.d3spr.darkfield.photos.edit.LocalEdits
import dev.d3spr.darkfield.photos.edit.Recipe
import dev.d3spr.darkfield.photos.edit.editedAspect
import dev.d3spr.darkfield.photos.ui.Ground
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * The viewer: the photo full screen, with its info card, film strip and
 * actions floating over it as HUD zones. Tap (or swipe down) and they fade
 * away with the system bars; tap or swipe up to bring them back. They also
 * fade on their own after a few idle seconds. Swiping down again from full
 * screen closes the viewer.
 */
@Composable
fun ViewerScreen(vm: PhotosViewModel, scope: Scope, startId: Long, actions: MediaActions) {
    val library by vm.library.collectAsState()
    val items = vm.itemsFor(scope, library.orEmpty())
    if (items.isEmpty()) {
        // The last item was trashed from under us.
        LaunchedEffect(Unit) { vm.back() }
        return
    }
    val start = remember { items.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { items.size }
    val current = items.getOrNull(pager.currentPage) ?: items.last()
    var chrome by rememberSaveable { mutableStateOf(true) }
    val zooms = remember { mutableStateMapOf<Long, ZoomState>() }
    val zoomed = zooms[current.id]?.zoomed == true
    val co = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }

    Immersive(!chrome)
    // Zooming in means looking closely: get out of the way.
    LaunchedEffect(zoomed) { if (zoomed) chrome = false }
    // Left alone, the chrome fades after a few seconds; any touch restarts the clock.
    var touched by remember { mutableIntStateOf(0) }
    LaunchedEffect(chrome, touched) {
        if (chrome) { delay(IDLE_MS); chrome = false }
    }
    var bottomH by remember { mutableIntStateOf(0) }
    val fade = DarkfieldMotion.base

    Box(
        Modifier
            .fillMaxSize()
            .background(Ground)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Press) touched++
                    }
                }
            },
    ) {
        // The photo gets the whole screen; the chrome floats over it.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(zoomed, chrome) {
                    if (zoomed) return@pointerInput
                    detectVerticalDragGestures(
                        onDragEnd = {
                            val d = drag.value
                            when {
                                d > threshold && chrome -> chrome = false
                                d > threshold * 1.5f && !chrome -> vm.back()
                                d < -threshold && !chrome -> chrome = true
                            }
                            co.launch { drag.animateTo(0f, DarkfieldMotion.quick()) }
                        },
                        onDragCancel = { co.launch { drag.animateTo(0f, DarkfieldMotion.quick()) } },
                    ) { change, dy ->
                        change.consume()
                        co.launch { drag.snapTo(drag.value + dy) }
                    }
                }
                .graphicsLayer {
                    // The photo follows the finger a little, so the gesture feels attached.
                    translationY = drag.value * 0.4f
                    val shrink = 1f - (abs(drag.value) / (threshold * 6)).coerceIn(0f, 0.25f)
                    scaleX = shrink
                    scaleY = shrink
                },
        ) {
            HorizontalPager(
                state = pager,
                key = { items[it].id },
                userScrollEnabled = !zoomed,
                beyondViewportPageCount = 1,
                pageSpacing = DarkfieldSpace.gap,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val m = items[page]
                if (m.isVideo) {
                    VideoPage(
                        m, current = page == pager.currentPage && pager.currentPageOffsetFraction == 0f, chrome = chrome,
                        onTap = { chrome = !chrome },
                        controlsInset = with(LocalDensity.current) { bottomH.toDp() },
                    )
                } else {
                    val recipe = LocalEdits.current[m.id]
                    val aspect = editedAspect(m, recipe)
                    // A new crop changes the shape, so the zoom starts over.
                    val zoom = zooms[m.id]?.takeIf { it.aspect == aspect } ?: ZoomState(aspect).also { zooms[m.id] = it }
                    PhotoPage(m, recipe, zoom, onTap = { chrome = !chrome })
                }
            }
        }

        AnimatedVisibility(
            chrome, Modifier.align(Alignment.TopCenter),
            enter = fadeIn(tween(fade)) + slideInVertically(tween(fade)) { -it / 4 },
            exit = fadeOut(tween(fade)) + slideOutVertically(tween(fade)) { -it / 4 },
        ) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Ground.copy(alpha = 0.7f), Color.Transparent)))) {
                TopLine(current, pager.currentPage, items.size, onBack = { vm.back() })
            }
        }

        AnimatedVisibility(
            chrome, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(fade)) + slideInVertically(tween(fade)) { it / 6 },
            exit = fadeOut(tween(fade)) + slideOutVertically(tween(fade)) { it / 6 },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { bottomH = it.height }
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Ground.copy(alpha = 0.75f))))
                    .navigationBarsPadding()
                    .padding(top = DarkfieldSpace.gap * 3),
                verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
            ) {
                InfoCard(current, Modifier.padding(horizontal = DarkfieldSpace.edge), onPlace = vm::searchFor)
                FilmStrip(items, pager.currentPage) { co.launch { pager.animateScrollToPage(it) } }
                ActionBar(
                    current, trash = scope == Scope.Trash, actions = actions, onRestored = { vm.refreshTrash() },
                    onEdit = if (current.isVideo || current.id < 0) null else { { vm.open(Screen.Editor(current)) } },
                )
            }
        }
    }
}

/** How long the chrome stays up untouched. */
private const val IDLE_MS = 4000L

@Composable
private fun PhotoPage(m: Media, recipe: Recipe?, zoom: ZoomState, onTap: () -> Unit) {
    val context = LocalContext.current
    val co = rememberCoroutineScope()
    val screen = LocalView.current.let { maxOf(it.width, it.height) }.coerceAtLeast(1080)
    // Full resolution up to twice the screen: sharp when zoomed, without
    // decoding 50 MP into memory.
    val side = minOf(screen * 2, 4096)
    Box(Modifier.fillMaxSize().zoomable(zoom, co, onTap), contentAlignment = Alignment.Center) {
        AsyncImage(Edited.tile(m, 512, recipe), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        AsyncImage(
            ImageRequest.Builder(context).data(if (recipe != null) Edited(m.uri, side, m.modified, recipe) else m.uri).size(side).build(),
            contentDescription = m.name,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun TopLine(m: Media, index: Int, total: Int, onBack: () -> Unit) {
    val c = Darkfield.colors
    Row(
        Modifier.statusBarsPadding().fillMaxWidth().height(52.dp).padding(horizontal = DarkfieldSpace.edge),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTag(DarkfieldIcons.Back, "back", onClick = onBack)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Tag(formatTaken(m.taken))
        }
        Text("${index + 1}/$total", color = c.inkDim, style = Darkfield.type.meta, modifier = Modifier.padding(end = 6.dp))
    }
}

private val takenFormat = DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm")

fun formatTaken(ms: Long): String = takenFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

/** Hides the status and navigation bars while the viewer is full screen. */
@Composable
private fun Immersive(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
