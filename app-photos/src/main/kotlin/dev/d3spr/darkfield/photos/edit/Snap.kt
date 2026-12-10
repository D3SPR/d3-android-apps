package dev.d3spr.darkfield.photos.edit

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

/**
 * Turns a hand-drawn stroke into the shape it was meant to be, when the pen
 * holds still at the end. Works in whatever space the points are in (screen
 * pixels, so angles aren't skewed) and answers in the same space.
 */
object Snap {
    class Result(val kind: ShapeKind, val points: List<Float>)

    fun recognise(xy: List<Float>): Result? {
        val n = xy.size / 2
        if (n < 4) return null
        val xs = FloatArray(n) { xy[2 * it] }; val ys = FloatArray(n) { xy[2 * it + 1] }
        val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
        val diag = hypot(maxX - minX, maxY - minY)
        if (diag < 24f) return null
        val closed = hypot(xs[0] - xs[n - 1], ys[0] - ys[n - 1]) < 0.2f * diag

        if (!closed) {
            val keep = simplify(xs, ys, 0.08f * diag)
            fun d(a: Int, b: Int) = hypot(xs[keep[b]] - xs[keep[a]], ys[keep[b]] - ys[keep[a]])
            return when {
                keep.size == 2 -> Result(ShapeKind.Line, listOf(xs[0], ys[0], xs[n - 1], ys[n - 1]))
                // A shaft and a flick (or both barbs) back from its tip.
                keep.size in 3..4 && (1 until keep.size - 1).all { d(it, it + 1) < 0.45f * d(0, 1) } ->
                    Result(ShapeKind.Arrow, listOf(xs[0], ys[0], xs[keep[1]], ys[keep[1]]))
                else -> null
            }
        }

        // Closed: find the corners, ignoring the seam where the stroke meets itself.
        val keep = simplify(xs, ys, 0.1f * diag).toMutableList()
        if (keep.size > 2 && hypot(xs[keep.last()] - xs[keep[0]], ys[keep.last()] - ys[keep[0]]) < 0.2f * diag) keep.removeAt(keep.lastIndex)
        val corners = keep.filterIndexed { i, k ->
            val a = keep[(i - 1 + keep.size) % keep.size]; val b = keep[(i + 1) % keep.size]
            turn(xs[a], ys[a], xs[k], ys[k], xs[b], ys[b]) > 35.0
        }
        // A coarse circle also has 3–4 "corners": keep the polygon only if it fits better than an ellipse.
        val polygon = corners.size in 3..4 && edgeError(xs, ys, corners) < ellipseError(xs, ys, minX, minY, maxX, maxY)
        return when (if (polygon) corners.size else 0) {
            3 -> Result(ShapeKind.Triangle, corners.flatMap { listOf(xs[it], ys[it]) })
            4 -> {
                val quad = corners.flatMap { listOf(xs[it], ys[it]) }
                // Near-axis-aligned boxes become clean rectangles.
                val square = (0 until 4).all { i ->
                    val dx = abs(quad[(2 * i + 2) % 8] - quad[2 * i]); val dy = abs(quad[(2 * i + 3) % 8] - quad[2 * i + 1])
                    dx < 0.27f * dy || dy < 0.27f * dx
                }
                if (square) Result(ShapeKind.Rect, listOf(minX, minY, maxX, minY, maxX, maxY, minX, maxY)) else Result(ShapeKind.Rect, quad)
            }
            else -> Result(ShapeKind.Oval, listOf(minX, minY, maxX, maxY))
        }
    }

    /** Mean distance from each point to the nearest edge of the closed polygon through [corners]. */
    private fun edgeError(xs: FloatArray, ys: FloatArray, corners: List<Int>): Float {
        var sum = 0f
        for (i in xs.indices) {
            var best = Float.MAX_VALUE
            for (c in corners.indices) {
                val a = corners[c]; val b = corners[(c + 1) % corners.size]
                best = minOf(best, segment(xs[i], ys[i], xs[a], ys[a], xs[b], ys[b]))
            }
            sum += best
        }
        return sum / xs.size
    }

    /** Mean radial distance from each point to the ellipse inscribed in the bounding box. */
    private fun ellipseError(xs: FloatArray, ys: FloatArray, minX: Float, minY: Float, maxX: Float, maxY: Float): Float {
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        val a = ((maxX - minX) / 2).coerceAtLeast(1f); val b = ((maxY - minY) / 2).coerceAtLeast(1f)
        var sum = 0f
        for (i in xs.indices) sum += abs(hypot((xs[i] - cx) / a, (ys[i] - cy) / b) - 1f) * minOf(a, b)
        return sum / xs.size
    }

    private fun segment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - ax - t * dx, py - ay - t * dy)
    }

    /** Degrees the path turns at (bx, by). */
    private fun turn(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Double {
        val ux = bx - ax; val uy = by - ay; val vx = cx - bx; val vy = cy - by
        val l = hypot(ux, uy) * hypot(vx, vy)
        if (l == 0f) return 0.0
        return Math.toDegrees(acos(((ux * vx + uy * vy) / l).toDouble().coerceIn(-1.0, 1.0)))
    }

    /** Douglas–Peucker: indices of the points that matter at tolerance [eps]. */
    private fun simplify(xs: FloatArray, ys: FloatArray, eps: Float): List<Int> {
        val keep = BooleanArray(xs.size).also { it[0] = true; it[xs.size - 1] = true }
        fun go(a: Int, b: Int) {
            if (b - a < 2) return
            val dx = xs[b] - xs[a]; val dy = ys[b] - ys[a]
            val len = hypot(dx, dy)
            var far = -1; var farD = eps
            for (i in a + 1 until b) {
                val d = if (len == 0f) hypot(xs[i] - xs[a], ys[i] - ys[a]) else abs(dy * xs[i] - dx * ys[i] + xs[b] * ys[a] - ys[b] * xs[a]) / len
                if (d > farD) { farD = d; far = i }
            }
            if (far >= 0) { keep[far] = true; go(a, far); go(far, b) }
        }
        go(0, xs.size - 1)
        return keep.indices.filter { keep[it] }
    }
}
