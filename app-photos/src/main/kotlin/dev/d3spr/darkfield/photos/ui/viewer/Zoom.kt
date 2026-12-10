package dev.d3spr.darkfield.photos.ui.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import dev.d3spr.darkfield.design.DarkfieldMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * Zoom and pan for one photo. At 1x it leaves single-finger drags alone, so
 * the pager can swipe and the viewer can be swiped down; once zoomed in it
 * owns the drag until you're back at 1x.
 */
@Stable
class ZoomState(val aspect: Float) {
    val scale = Animatable(1f)
    val x = Animatable(0f)
    val y = Animatable(0f)
    var container by mutableStateOf(Size.Zero)
    val zoomed: Boolean get() = scale.value > 1.01f

    /** The photo's size on screen at 1x, fitted into the container. */
    private val fitted: Size
        get() {
            if (container == Size.Zero) return Size.Zero
            val byWidth = Size(container.width, container.width / aspect)
            return if (byWidth.height <= container.height) byWidth else Size(container.height * aspect, container.height)
        }

    private fun limit(s: Float) = Offset(
        max(0f, (fitted.width * s - container.width) / 2),
        max(0f, (fitted.height * s - container.height) / 2),
    )

    suspend fun snap(s: Float, pan: Offset) {
        val l = limit(s)
        scale.snapTo(s)
        x.snapTo(pan.x.coerceIn(-l.x, l.x))
        y.snapTo(pan.y.coerceIn(-l.y, l.y))
    }

    /** Settle back inside the limits after a gesture. */
    fun settle(scope: CoroutineScope) {
        val s = scale.value.coerceIn(1f, MAX)
        val l = limit(s)
        scope.launch { scale.animateTo(s, DarkfieldMotion.quick()) }
        scope.launch { x.animateTo(x.value.coerceIn(-l.x, l.x), DarkfieldMotion.quick()) }
        scope.launch { y.animateTo(y.value.coerceIn(-l.y, l.y), DarkfieldMotion.quick()) }
    }

    /** Double tap: zoom to 2.5x around the tap, or back out to fit. */
    fun toggle(scope: CoroutineScope, at: Offset) {
        if (zoomed) {
            listOf(scale to 1f, x to 0f, y to 0f).forEach { (a, v) -> scope.launch { a.animateTo(v, DarkfieldMotion.enter()) } }
            return
        }
        val target = 2.5f
        val center = Offset(container.width / 2, container.height / 2)
        val l = limit(target)
        val pan = (center - at) * (target - 1)
        scope.launch { scale.animateTo(target, DarkfieldMotion.enter()) }
        scope.launch { x.animateTo(pan.x.coerceIn(-l.x, l.x), DarkfieldMotion.enter()) }
        scope.launch { y.animateTo(pan.y.coerceIn(-l.y, l.y), DarkfieldMotion.enter()) }
    }

    companion object {
        const val MAX = 6f
    }
}

private fun Animatable<Float, AnimationVector1D>.v() = value

fun Modifier.zoomable(state: ZoomState, scope: CoroutineScope, onTap: () -> Unit): Modifier =
    this
        .onSizeChanged { state.container = it.toSize() }
        .pointerInput(state) {
            detectTapGestures(onTap = { onTap() }, onDoubleTap = { state.toggle(scope, it) })
        }
        .pointerInput(state) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var moved = false
                while (true) {
                    val e = awaitPointerEvent()
                    val down = e.changes.count { it.pressed }
                    if (down == 0) break
                    // One finger at 1x belongs to the pager and the swipe-down.
                    if (down < 2 && !state.zoomed) continue
                    val zoom = e.calculateZoom()
                    val pan = e.calculatePan()
                    val at = e.calculateCentroid(useCurrent = true)
                    val old = state.scale.v()
                    val s = min(ZoomState.MAX * 1.2f, max(0.8f, old * zoom))
                    // Zoom around the fingers: keep the point under them fixed.
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val k = s / old
                    val off = Offset(state.x.v(), state.y.v())
                    val next = (off - (at - center)) * k + (at - center) + pan
                    scope.launch { state.snap(s, next) }
                    moved = true
                    e.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                if (moved) state.settle(scope)
            }
        }
        .graphicsLayer {
            scaleX = state.scale.value
            scaleY = state.scale.value
            translationX = state.x.value
            translationY = state.y.value
        }
