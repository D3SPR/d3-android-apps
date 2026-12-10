package dev.d3spr.darkfield.photos.ui.editor

import android.graphics.Matrix
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.photos.edit.Geometry
import dev.d3spr.darkfield.photos.edit.Mark
import dev.d3spr.darkfield.photos.edit.Snap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val HOLD_MS = 450L

/**
 * Turns touches on the preview into marks. Touches arrive in preview pixels
 * and are stored as fractions of the source image, via the inverse of the
 * edit's geometry, so marks stick to the photo whatever the crop does later.
 */
@Composable
fun BoxScope.MarkupLayer(
    state: EditorState,
    geo: Geometry,
    scale: Float,
    setDraft: (Mark?) -> Unit,
    onTextAt: (Float, Float, Mark.Text?) -> Unit,
    onSignatureAt: (Float, Float) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val slop = with(LocalDensity.current) { 8.dp.toPx() }
    val reach = with(LocalDensity.current) { 22.dp.toPx() } / scale
    val inverse = remember(geo, scale) { Matrix().also { geo.output(scale).invert(it) } }

    /** Preview pixels → source fractions. */
    fun norm(p: Offset): Pair<Float, Float> {
        val pt = floatArrayOf(p.x, p.y)
        inverse.mapPoints(pt)
        return pt[0] / geo.srcW to pt[1] / geo.srcH
    }

    Box(
        Modifier.matchParentSize().pointerInput(state.markTool, geo, scale) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val tool = state.markTool
                val (x0, y0) = norm(down.position)
                var moved = false
                val screen = arrayListOf(down.position.x, down.position.y)
                val points = arrayListOf(x0, y0)
                var anchor = down.position; var anchorAt = down.uptimeMillis
                var snapped: Mark? = null
                val hit = hitTest(state.recipe.marks, x0 * geo.srcW, y0 * geo.srcH, reach, geo)
                // Each placing tool can pick its own kind of mark back up and move it.
                val grabbed = hit?.let { state.recipe.marks[it] }?.takeIf {
                    (tool == MarkTool.Text && it is Mark.Text) || (tool == MarkTool.Loupe && it is Mark.Loupe) || (tool == MarkTool.Signature && it is Mark.Signature)
                }
                var last = x0 to y0
                var erased = false
                if (tool == MarkTool.Eraser && hit != null) { state.commit(state.recipe.copy(marks = state.recipe.marks.filterIndexed { i, _ -> i != hit })); erased = true }
                if (grabbed != null) state.begin()

                fun stroke() = Mark.Stroke(points.toList(), state.color, if (tool == MarkTool.Highlighter) state.penWidth * 3 else state.penWidth, tool == MarkTool.Highlighter)
                fun snap(): Mark? = Snap.recognise(screen)?.let { r ->
                    val pts = r.points.chunked(2).flatMap { (sx, sy) -> norm(Offset(sx, sy)).toList() }
                    Mark.Shape(r.kind, pts, state.color, state.penWidth)
                }

                while (true) {
                    // Poll so a perfectly still finger still counts as a hold.
                    val e = withTimeoutOrNull(60) { awaitPointerEvent() }
                    val ch = e?.changes?.firstOrNull { it.id == down.id }
                    if (e != null && (ch == null || !ch.pressed)) break
                    if (ch != null) {
                        ch.consume()
                        val p = ch.position
                        if (hypot(p.x - down.position.x, p.y - down.position.y) > slop) moved = true
                        if (hypot(p.x - anchor.x, p.y - anchor.y) > slop) { anchor = p; anchorAt = ch.uptimeMillis }
                        val (nx, ny) = norm(p)
                        last = nx to ny
                        when {
                            grabbed != null -> if (moved) {
                                val dx = nx - x0; val dy = ny - y0
                                val shifted = when (grabbed) {
                                    is Mark.Text -> grabbed.copy(x = grabbed.x + dx, y = grabbed.y + dy)
                                    is Mark.Loupe -> grabbed.copy(x = grabbed.x + dx, y = grabbed.y + dy)
                                    is Mark.Signature -> grabbed.copy(x = grabbed.x + dx, y = grabbed.y + dy)
                                    else -> grabbed
                                }
                                state.recipe = state.recipe.copy(marks = state.recipe.marks.toMutableList().also { it[hit!!] = shifted })
                            }
                            snapped != null -> {}
                            tool == MarkTool.Pen || tool == MarkTool.Highlighter || tool == MarkTool.Shape -> {
                                screen += p.x; screen += p.y; points += nx; points += ny
                                setDraft(stroke())
                            }
                            tool == MarkTool.Redact -> setDraft(Mark.Redact(min(x0, nx), min(y0, ny), max(x0, nx), max(y0, ny), state.redactBlack))
                            tool == MarkTool.Eraser -> {
                                val h = hitTest(state.recipe.marks, nx * geo.srcW, ny * geo.srcH, reach, geo)
                                if (h != null) {
                                    val rest = state.recipe.marks.filterIndexed { i, _ -> i != h }
                                    if (!erased) { state.commit(state.recipe.copy(marks = rest)); erased = true } else state.recipe = state.recipe.copy(marks = rest)
                                }
                            }
                        }
                    }
                    // Holding still at the end of a pen or shape stroke snaps it.
                    val now = SystemClock.uptimeMillis()
                    if (snapped == null && grabbed == null && moved && (tool == MarkTool.Pen || tool == MarkTool.Shape) &&
                        now - anchorAt > HOLD_MS && screen.size >= 8
                    ) {
                        snap()?.let { snapped = it; setDraft(it); haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    }
                }

                val result: Mark? = when {
                    grabbed != null -> {
                        if (!moved && grabbed is Mark.Text && tool == MarkTool.Text) onTextAt(grabbed.x, grabbed.y, grabbed)
                        null
                    }
                    snapped != null -> snapped
                    tool == MarkTool.Shape && moved -> snap() ?: stroke()
                    (tool == MarkTool.Pen || tool == MarkTool.Highlighter) && points.size >= 2 -> stroke()
                    tool == MarkTool.Redact && moved -> {
                        val (nx, ny) = last
                        Mark.Redact(min(x0, nx), min(y0, ny), max(x0, nx), max(y0, ny), state.redactBlack)
                    }
                    tool == MarkTool.Text && !moved -> { onTextAt(x0, y0, null); null }
                    tool == MarkTool.Signature && !moved -> { onSignatureAt(x0, y0); null }
                    tool == MarkTool.Loupe && !moved -> Mark.Loupe(x0, y0, 0.12f)
                    else -> null
                }
                setDraft(null)
                if (result != null) state.commit(state.recipe.copy(marks = state.recipe.marks + result))
            }
        },
    )
}

/** Topmost mark within [reach] source pixels of (x, y), or null. */
private fun hitTest(marks: List<Mark>, x: Float, y: Float, reach: Float, geo: Geometry): Int? {
    val w = geo.srcW; val h = geo.srcH; val unit = min(w, h)
    for (i in marks.indices.reversed()) {
        val hit = when (val m = marks[i]) {
            is Mark.Stroke -> m.points.chunked(2).any { (px, py) -> hypot(px * w - x, py * h - y) < reach + m.width * unit / 2 }
            is Mark.Shape -> m.points.chunked(2).let { pts ->
                val xs = pts.map { it[0] * w }; val ys = pts.map { it[1] * h }
                x in xs.min() - reach..xs.max() + reach && y in ys.min() - reach..ys.max() + reach
            }
            is Mark.Text -> {
                val half = m.text.length * m.size * unit * 0.32f
                x in m.x * w - half - reach..m.x * w + half + reach && y in m.y * h - m.size * unit - reach..m.y * h + reach
            }
            is Mark.Signature -> x in m.x * w - reach..(m.x + m.w) * w + reach && y in m.y * h - reach..m.y * h + m.w * w / m.aspect + reach
            is Mark.Loupe -> hypot(m.x * w - x, m.y * h - y) < m.r * unit + reach
            is Mark.Redact -> x in m.left * w - reach..m.right * w + reach && y in m.top * h - reach..m.bottom * h + reach
        }
        if (hit) return i
    }
    return null
}
