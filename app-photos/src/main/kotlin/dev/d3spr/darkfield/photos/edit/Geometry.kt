package dev.d3spr.darkfield.photos.edit

import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Where each source pixel lands. Order: quarter turns and flip, then keystone,
 * then straighten (zoomed so no empty corners show), giving the "frame"; the
 * crop box is a fraction of that frame.
 *
 * [frame] maps source pixels into the frame (frameW × frameH);
 * [output] maps them into the cropped result, scaled to [scale].
 */
class Geometry(val srcW: Float, val srcH: Float, val crop: Crop) {
    private val sideways = crop.turns % 2 == 1
    val frameW = if (sideways) srcH else srcW
    val frameH = if (sideways) srcW else srcH

    val frame: Matrix = Matrix().apply {
        // Turns and flip: source → upright frame.
        postTranslate(-srcW / 2, -srcH / 2)
        if (crop.flip) postScale(-1f, 1f)
        postRotate(90f * crop.turns)
        postTranslate(frameW / 2, frameH / 2)
        // Keystone: a trapezoid inside the frame stretched out to fill it, so nothing goes empty.
        if (crop.vertical != 0f || crop.horizontal != 0f) postConcat(keystone(frameW, frameH, crop.vertical, crop.horizontal))
        // Straighten about the centre, zoomed to cover.
        val zoom = cover(frameW, frameH, crop.straighten)
        postRotate(crop.straighten, frameW / 2, frameH / 2)
        postScale(zoom, zoom, frameW / 2, frameH / 2)
    }

    /** The crop box in frame pixels. */
    val box = RectF(crop.left * frameW, crop.top * frameH, crop.right * frameW, crop.bottom * frameH)
    val outW: Float get() = box.width()
    val outH: Float get() = box.height()

    /** Source pixels → output pixels, with the output scaled by [scale]. */
    fun output(scale: Float = 1f): Matrix = Matrix(frame).apply {
        postTranslate(-box.left, -box.top)
        postScale(scale, scale)
    }

    companion object {
        /** How far to zoom a w×h frame rotated by [degrees] so it still covers a w×h box. */
        fun cover(w: Float, h: Float, degrees: Float): Float {
            val t = Math.toRadians(abs(degrees).toDouble())
            return (cos(t) + max(w / h, h / w) * sin(t)).toFloat()
        }

        /**
         * Pulls the top edge in for positive [v] (the right edge for positive
         * [h]), which straightens verticals that lean together. Up to 25% each side.
         */
        fun keystone(w: Float, h: Float, v: Float, hz: Float): Matrix {
            val kv = abs(v) * 0.25f * w
            val kh = abs(hz) * 0.25f * h
            // Source quad (inside the frame), clockwise from top-left.
            val tl = floatArrayOf(if (v > 0) kv else 0f, if (hz < 0) kh else 0f)
            val tr = floatArrayOf(if (v > 0) w - kv else w, if (hz > 0) kh else 0f)
            val br = floatArrayOf(if (v < 0) w - kv else w, if (hz > 0) h - kh else h)
            val bl = floatArrayOf(if (v < 0) kv else 0f, if (hz < 0) h - kh else h)
            val src = tl + tr + br + bl
            val dst = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
            return Matrix().apply { setPolyToPoly(src, 0, dst, 0, 4) }
        }

        /** Crop presets: label → width / height, null meaning free or the photo's own. */
        val ASPECTS = listOf("free", "original", "1:1", "4:3", "3:4", "3:2", "2:3", "16:9", "9:16")

        fun ratio(aspect: String, frameW: Float, frameH: Float): Float? = when (aspect) {
            "free" -> null
            "original" -> frameW / frameH
            else -> aspect.split(':').let { (a, b) -> a.toFloat() / b.toFloat() }
        }

        /** The biggest centred box of [ratio] (w/h, in pixels) inside a w×h frame, as fractions. */
        fun fit(ratio: Float, w: Float, h: Float): RectF {
            val bw = minOf(w, h * ratio)
            val bh = bw / ratio
            val l = (w - bw) / 2 / w; val t = (h - bh) / 2 / h
            return RectF(l, t, 1 - l, 1 - t)
        }
    }
}
