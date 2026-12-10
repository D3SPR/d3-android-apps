package dev.d3spr.darkfield.photos.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.photos.edit.Crop
import dev.d3spr.darkfield.photos.edit.Geometry
import dev.d3spr.darkfield.photos.edit.Look
import dev.d3spr.darkfield.photos.edit.Mark
import dev.d3spr.darkfield.photos.edit.Renderer
import kotlin.math.abs
import kotlin.math.min

/**
 * The photo as edited, fitted to the space. On the crop tab it shows the
 * whole straightened frame with the crop box over it; on markup it takes
 * drawing gestures; elsewhere, holding it shows the original.
 */
@Composable
fun Preview(state: EditorState, onTextAt: (Float, Float, Mark.Text?) -> Unit, onSignatureAt: (Float, Float) -> Unit, modifier: Modifier = Modifier) {
    val image = state.image ?: return
    val context = LocalContext.current
    val typeface = remember { Renderer.typeface(context) }
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val cropping = state.tab == EditTab.Crop
        val shown = state.shown
        val frameCrop = if (cropping) shown.crop.copy(left = 0f, top = 0f, right = 1f, bottom = 1f) else shown.crop
        val geo = remember(image, frameCrop) { Geometry(image.width.toFloat(), image.height.toFloat(), frameCrop) }
        val margin = with(density) { if (cropping) 26.dp.toPx() else 0f }
        val scale = min((constraints.maxWidth - 2 * margin) / geo.outW, (constraints.maxHeight - 2 * margin) / geo.outH)
        val w = geo.outW * scale; val h = geo.outH * scale
        var draft by remember { mutableStateOf<Mark?>(null) }
        val drawn = draft?.let { shown.copy(marks = shown.marks + it) } ?: shown
        val effect = remember(shown.adjust, shown.filter, shown.filterAmount, w, h) { Look.effect(shown, w, h)?.asComposeRenderEffect() }

        Box(
            Modifier
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .then(if (cropping) Modifier else Modifier.clip(RoundedCornerShape(DarkfieldSpace.radiusSmall))),
        ) {
            Canvas(Modifier.matchParentSize().graphicsLayer { renderEffect = effect; clip = true }) {
                drawIntoCanvas { Renderer.drawPhoto(it.nativeCanvas, image, drawn, geo, scale) }
            }
            Canvas(Modifier.matchParentSize()) {
                drawIntoCanvas { Renderer.drawInk(it.nativeCanvas, drawn, geo, scale, typeface) }
            }
            when (state.tab) {
                EditTab.Crop -> CropBox(state, geo)
                EditTab.Markup -> MarkupLayer(state, geo, scale, setDraft = { draft = it }, onTextAt, onSignatureAt)
                else -> Box(Modifier.matchParentSize().pointerInput(Unit) {
                    detectTapGestures(onPress = { state.comparing = true; tryAwaitRelease(); state.comparing = false })
                })
            }
        }
    }
}

/**
 * The crop box over the whole frame: drag a corner or edge to resize (held
 * to the aspect preset), drag inside to move. Accent corner brackets, and
 * rule-of-thirds lines while you drag.
 */
@Composable
private fun BoxScope.CropBox(state: EditorState, geo: Geometry) {
    val c = Darkfield.colors
    var dragging by remember { mutableStateOf(false) }
    val touch = with(LocalDensity.current) { 28.dp.toPx() }
    Canvas(
        Modifier
            .matchParentSize()
            .pointerInput(geo.frameW, geo.frameH) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    val start = state.recipe.crop
                    val p = down.position
                    val nearL = abs(p.x - start.left * w) < touch; val nearR = abs(p.x - start.right * w) < touch
                    val nearT = abs(p.y - start.top * h) < touch; val nearB = abs(p.y - start.bottom * h) < touch
                    val inside = p.x > start.left * w && p.x < start.right * w && p.y > start.top * h && p.y < start.bottom * h
                    if (!(nearL || nearR || nearT || nearB || inside)) return@awaitEachGesture
                    state.begin()
                    dragging = true
                    val ratio = Geometry.ratio(start.aspect, geo.frameW, geo.frameH)
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        val dx = (ch.position.x - p.x) / w; val dy = (ch.position.y - p.y) / h
                        ch.consume()
                        val moved = if (!(nearL || nearR || nearT || nearB)) {
                            val mx = dx.coerceIn(-start.left, 1 - start.right); val my = dy.coerceIn(-start.top, 1 - start.bottom)
                            start.copy(left = start.left + mx, right = start.right + mx, top = start.top + my, bottom = start.bottom + my)
                        } else {
                            resize(start, dx, dy, nearL, nearR, nearT, nearB, ratio, geo.frameW / geo.frameH)
                        }
                        state.recipe = state.recipe.copy(crop = moved)
                    }
                    dragging = false
                }
            },
    ) {
        val k = state.recipe.crop
        val l = k.left * size.width; val t = k.top * size.height; val r = k.right * size.width; val b = k.bottom * size.height
        val shade = Color.Black.copy(alpha = 0.6f)
        drawRect(shade, Offset.Zero, Size(size.width, t))
        drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
        drawRect(shade, Offset(0f, t), Size(l, b - t))
        drawRect(shade, Offset(r, t), Size(size.width - r, b - t))
        drawRect(c.ink.copy(alpha = 0.7f), Offset(l, t), Size(r - l, b - t), style = Stroke(1.dp.toPx()))
        if (dragging) for (i in 1..2) {
            val x = l + (r - l) * i / 3; val y = t + (b - t) * i / 3
            drawLine(c.ink.copy(alpha = 0.35f), Offset(x, t), Offset(x, b))
            drawLine(c.ink.copy(alpha = 0.35f), Offset(l, y), Offset(r, y))
        }
        // darkfield's focus brackets on the corners: the handles.
        val arm = 18.dp.toPx(); val sw = 3.dp.toPx()
        for ((x, y, sx, sy) in listOf(Quad(l, t, 1f, 1f), Quad(r, t, -1f, 1f), Quad(l, b, 1f, -1f), Quad(r, b, -1f, -1f))) {
            drawLine(c.accent, Offset(x, y), Offset(x + sx * arm, y), sw, StrokeCap.Square)
            drawLine(c.accent, Offset(x, y), Offset(x, y + sy * arm), sw, StrokeCap.Square)
        }
    }
}

private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)

/** Moves the dragged edges by (dx, dy), keeping at least 8% and, if set, the aspect [ratio] (px w/h). */
private fun resize(k: Crop, dx: Float, dy: Float, l: Boolean, r: Boolean, t: Boolean, b: Boolean, ratio: Float?, frameAspect: Float): Crop {
    val minSide = 0.08f
    var left = k.left; var right = k.right; var top = k.top; var bottom = k.bottom
    if (l) left = (k.left + dx).coerceIn(0f, k.right - minSide)
    if (r) right = (k.right + dx).coerceIn(k.left + minSide, 1f)
    if (t) top = (k.top + dy).coerceIn(0f, k.bottom - minSide)
    if (b) bottom = (k.bottom + dy).coerceIn(k.top + minSide, 1f)
    if (ratio != null) {
        // Height in frame fractions that matches the width at this ratio.
        val wantH = (right - left) * frameAspect / ratio
        if (t && !b) top = (bottom - wantH).coerceAtLeast(0f) else bottom = (top + wantH).coerceAtMost(1f)
        // If the frame ran out vertically, give back width to keep the shape.
        val gotH = bottom - top
        if (gotH < wantH - 1e-4f) {
            val wantW = gotH * ratio / frameAspect
            if (l && !r) left = right - wantW else right = left + wantW
        }
    }
    return k.copy(left = left, right = right, top = top, bottom = bottom)
}
