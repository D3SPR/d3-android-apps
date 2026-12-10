package dev.d3spr.darkfield.photos.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Wobbly, hand-drawn-ish strokes should still snap to what they were meant to be. */
class SnapTest {
    private val rnd = Random(7)
    private fun wobble(v: Float) = v + (rnd.nextFloat() - 0.5f) * 8f

    private fun polyline(vararg corners: Pair<Float, Float>, steps: Int = 25): List<Float> {
        val out = ArrayList<Float>()
        for (i in 0 until corners.size - 1) {
            val (ax, ay) = corners[i]; val (bx, by) = corners[i + 1]
            for (s in 0 until steps) {
                val t = s / steps.toFloat()
                out += wobble(ax + (bx - ax) * t); out += wobble(ay + (by - ay) * t)
            }
        }
        val (lx, ly) = corners.last()
        out += lx; out += ly
        return out
    }

    private fun circle(cx: Float, cy: Float, rx: Float, ry: Float, sweep: Double = 2 * PI) = (0..80).flatMap {
        val a = -PI / 2 + sweep * it / 80
        listOf(wobble(cx + rx * cos(a).toFloat()), wobble(cy + ry * sin(a).toFloat()))
    }

    @Test fun line() = assertEquals(ShapeKind.Line, Snap.recognise(polyline(100f to 100f, 600f to 380f))?.kind)

    @Test fun arrow() {
        // Shaft, then a flick back from the tip.
        val r = Snap.recognise(polyline(100f to 500f, 600f to 200f, 520f to 190f))
        assertEquals(ShapeKind.Arrow, r?.kind)
    }

    @Test fun rectangle() =
        assertEquals(ShapeKind.Rect, Snap.recognise(polyline(100f to 100f, 600f to 100f, 600f to 400f, 100f to 400f, 104f to 104f))?.kind)

    @Test fun triangle() =
        assertEquals(ShapeKind.Triangle, Snap.recognise(polyline(350f to 100f, 600f to 500f, 100f to 500f, 348f to 106f))?.kind)

    @Test fun circleIsOval() = assertEquals(ShapeKind.Oval, Snap.recognise(circle(400f, 400f, 200f, 200f))?.kind)

    @Test fun ellipseIsOval() = assertEquals(ShapeKind.Oval, Snap.recognise(circle(400f, 400f, 300f, 140f))?.kind)

    @Test fun tinyScribbleIsLeftAlone() = assertNull(Snap.recognise(polyline(100f to 100f, 108f to 104f, 104f to 110f)))

    @Test fun squiggleIsLeftAlone() =
        assertNull(Snap.recognise(polyline(100f to 300f, 200f to 100f, 300f to 300f, 400f to 100f, 500f to 300f, 600f to 100f)))
}
