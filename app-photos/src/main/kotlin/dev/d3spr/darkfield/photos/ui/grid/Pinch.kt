package dev.d3spr.darkfield.photos.ui.grid

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import dev.d3spr.darkfield.design.DarkfieldMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pinch-to-change-density. While two fingers are down the grid scales live
 * around them; once the tiles reach the size they'd have at the next density,
 * [step] switches the column count underneath and the scale is divided back
 * down, so it reads as one continuous zoom. On release it settles to 1.
 *
 * One finger is left alone, so the list still scrolls normally.
 */
@Stable
class Pinch(private val steps: IntArray) {
    var scale by mutableFloatStateOf(1f)
        private set
    var origin by mutableStateOf(TransformOrigin.Center)
        private set
    private var settle: Job? = null

    /**
     * [columns] reads the current count; [step] switches to a new one, given
     * the centroid to keep anchored under the fingers.
     */
    fun Modifier.pinchable(scope: CoroutineScope, columns: () -> Int, step: (next: Int, at: Offset) -> Unit): Modifier =
        pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var zooming = false
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val down = e.changes.count { it.pressed }
                    if (down == 0) break
                    if (down < 2) continue
                    if (!zooming) { zooming = true; settle?.cancel() }
                    val at = e.calculateCentroid(useCurrent = true)
                    origin = TransformOrigin(at.x / size.width, at.y / size.height)
                    val now = columns()
                    val i = steps.indexOf(now)
                    var s = scale * e.calculateZoom()
                    // At either end it gives a little, then stops.
                    if (i == 0) s = s.coerceAtMost(1.15f)
                    if (i == steps.lastIndex) s = s.coerceAtLeast(0.87f)
                    scale = s
                    val bigger = steps.getOrNull(i - 1)
                    val smaller = steps.getOrNull(i + 1)
                    if (bigger != null && s >= now.toFloat() / bigger) {
                        scale = s * bigger / now
                        step(bigger, at)
                    } else if (smaller != null && s <= now.toFloat() / smaller) {
                        scale = s * smaller / now
                        step(smaller, at)
                    }
                    e.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                if (zooming) {
                    settle = scope.launch {
                        animate(scale, 1f, animationSpec = DarkfieldMotion.quick()) { v, _ -> scale = v }
                    }
                }
            }
        }.graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = origin
        }
}
