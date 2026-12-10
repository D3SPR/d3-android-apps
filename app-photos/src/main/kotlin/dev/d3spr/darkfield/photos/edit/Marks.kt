package dev.d3spr.darkfield.photos.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws markup in source-pixel space (the caller has already applied the
 * edit's geometry). Redactions and loupe contents belong to the photo, so
 * they're drawn with it and take its colour edits; ink is drawn on top as-is.
 */
object Marks {
    /** The photo's part: pixelated or blacked-out boxes, then what each loupe magnifies. */
    fun drawUnder(canvas: Canvas, image: Bitmap, marks: List<Mark>, w: Float, h: Float) {
        val sx = image.width / w; val sy = image.height / h
        for (m in marks) when (m) {
            is Mark.Redact -> {
                val box = RectF(m.left * w, m.top * h, m.right * w, m.bottom * h).apply { sort() }
                if (m.black) {
                    canvas.drawRect(box, Paint().apply { color = 0xff000000.toInt() })
                } else {
                    // Blocks a 40th of the short side wide: unreadable, and nothing to sharpen back.
                    val block = (min(w, h) / 40f).coerceAtLeast(6f)
                    val cols = (box.width() / block).toInt().coerceAtLeast(1)
                    val rows = (box.height() / block).toInt().coerceAtLeast(1)
                    val src = Rect((box.left * sx).toInt(), (box.top * sy).toInt(), (box.right * sx).toInt(), (box.bottom * sy).toInt())
                    if (src.width() <= 0 || src.height() <= 0) continue
                    val tiny = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
                    Canvas(tiny).drawBitmap(image, src, Rect(0, 0, cols, rows), Paint(Paint.FILTER_BITMAP_FLAG))
                    canvas.drawBitmap(tiny, null, box, Paint()) // no filtering: hard blocks
                    tiny.recycle()
                }
            }
            is Mark.Loupe -> {
                val r = m.r * min(w, h)
                val cx = m.x * w; val cy = m.y * h
                canvas.save()
                canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
                canvas.translate(cx, cy); canvas.scale(m.zoom, m.zoom); canvas.translate(-cx, -cy)
                canvas.drawBitmap(image, null, RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            }
            else -> {}
        }
    }

    /** Ink: strokes, shapes, text, signatures and loupe rims. */
    fun drawOver(canvas: Canvas, marks: List<Mark>, w: Float, h: Float, typeface: Typeface?) {
        val unit = min(w, h)
        for (m in marks) when (m) {
            is Mark.Stroke -> canvas.drawPath(path(m.points, w, h), ink(m.color, m.width * unit, m.highlighter))
            is Mark.Shape -> shape(canvas, m, w, h, ink(m.color, m.width * unit, false))
            is Mark.Text -> canvas.drawText(m.text, m.x * w, m.y * h, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = m.color.toInt(); textSize = m.size * unit; this.typeface = typeface; textAlign = Paint.Align.CENTER
            })
            is Mark.Signature -> {
                val sw = m.w * w; val sh = sw / m.aspect
                val p = ink(m.color, sw / 90f, false)
                for (s in m.strokes) {
                    val pts = s.mapIndexed { i, v -> if (i % 2 == 0) m.x * w + v * sw else m.y * h + v * sh }
                    canvas.drawPath(path(pts, 1f, 1f), p)
                }
            }
            is Mark.Loupe -> {
                val r = m.r * unit
                canvas.drawCircle(m.x * w, m.y * h, r, ink(0xffffffffL, unit / 160f, false))
            }
            is Mark.Redact -> {}
        }
    }

    fun ink(color: Argb, width: Float, highlighter: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.color = color.toInt()
        strokeWidth = width
        strokeJoin = Paint.Join.ROUND
        if (highlighter) {
            alpha = 90
            strokeCap = Paint.Cap.SQUARE
        } else {
            strokeCap = Paint.Cap.ROUND
        }
    }

    /** A smooth path through x,y pairs (midpoint quadratics), scaled by w and h. */
    fun path(points: List<Float>, w: Float, h: Float): Path {
        val p = Path()
        if (points.size < 2) return p
        p.moveTo(points[0] * w, points[1] * h)
        if (points.size == 2) { p.lineTo(points[0] * w + 0.1f, points[1] * h); return p }
        var i = 2
        while (i + 3 < points.size) {
            val cx = points[i] * w; val cy = points[i + 1] * h
            p.quadTo(cx, cy, (cx + points[i + 2] * w) / 2, (cy + points[i + 3] * h) / 2)
            i += 2
        }
        p.lineTo(points[points.size - 2] * w, points[points.size - 1] * h)
        return p
    }

    private fun shape(canvas: Canvas, m: Mark.Shape, w: Float, h: Float, paint: Paint) {
        val pts = m.points.mapIndexed { i, v -> if (i % 2 == 0) v * w else v * h }
        when (m.kind) {
            ShapeKind.Line -> canvas.drawLine(pts[0], pts[1], pts[2], pts[3], paint)
            ShapeKind.Arrow -> {
                canvas.drawLine(pts[0], pts[1], pts[2], pts[3], paint)
                val a = atan2(pts[3] - pts[1], pts[2] - pts[0])
                val len = (hypot(pts[2] - pts[0], pts[3] - pts[1]) * 0.22f).coerceAtMost(paint.strokeWidth * 8 + 40f)
                for (d in floatArrayOf(2.6f, -2.6f)) {
                    canvas.drawLine(pts[2], pts[3], pts[2] + len * cos(a + d), pts[3] + len * sin(a + d), paint)
                }
            }
            ShapeKind.Rect, ShapeKind.Triangle -> canvas.drawPath(Path().apply {
                moveTo(pts[0], pts[1])
                for (i in 2 until pts.size step 2) lineTo(pts[i], pts[i + 1])
                close()
            }, paint)
            ShapeKind.Oval -> canvas.drawOval(RectF(pts[0], pts[1], pts[2], pts[3]), paint)
        }
    }
}
