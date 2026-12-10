package dev.d3spr.darkfield.photos.search

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PaddleOCR: the PP-OCRv3 mobile detector finds text regions, the PP-OCRv5
 * English recogniser reads each one. Boxes are axis-aligned, which is all
 * search needs; they're kept (as fractions of the image) for selecting text
 * straight off a photo later.
 */
class Ocr(context: Context, threads: Int = 2) : AutoCloseable {
    class Line(val text: String, val box: RectF)

    private val det = Models.session(context, "ocr_det.onnx", threads)
    private val rec = Models.session(context, "ocr_rec.onnx", threads)
    private val dict: List<String> = Models.text(context, "ocr_dict.txt").split('\n').filter { it.isNotEmpty() } + " "

    /** [image] should be decoded reasonably large (long side ~2000) so small text still reads. */
    fun read(image: Bitmap): List<Line> {
        val s = min(1f, DET_LIMIT.toFloat() / max(image.width, image.height))
        val w = max(32, (image.width * s / 32).roundToInt() * 32)
        val h = max(32, (image.height * s / 32).roundToInt() * 32)
        val prob = detect(image, w, h)
        val boxes = regions(prob, w, h).map { b ->
            RectF(b.left / w, b.top / h, b.right / w, b.bottom / h).apply { intersect(0f, 0f, 1f, 1f) }
        }.sortedWith(compareBy({ (it.centerY() * 60).roundToInt() }, { it.left }))
        return boxes.mapNotNull { b -> recognise(image, b)?.let { Line(it, b) } }
    }

    private fun detect(image: Bitmap, w: Int, h: Int): FloatArray {
        val px = scaled(image, null, w, h)
        val plane = w * h
        val input = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = px[i]
            input[i] = ((p shr 16 and 0xff) / 255f - 0.485f) / 0.229f
            input[plane + i] = ((p shr 8 and 0xff) / 255f - 0.456f) / 0.224f
            input[2 * plane + i] = ((p and 0xff) / 255f - 0.406f) / 0.225f
        }
        return det.floats("x", input, longArrayOf(1, 3, h.toLong(), w.toLong())).first
    }

    /** DB post-processing: threshold, 4-connected components, drop faint or tiny ones, unclip. */
    private fun regions(prob: FloatArray, w: Int, h: Int): List<RectF> {
        val label = IntArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<RectF>()
        var next = 0
        for (start in prob.indices) {
            if (prob[start] <= BIN || label[start] != 0) continue
            next++
            var top = 0; stack[top++] = start; label[start] = next
            var n = 0; var sum = 0f
            var x1 = w; var y1 = h; var x2 = 0; var y2 = 0
            while (top > 0) {
                val p = stack[--top]
                val x = p % w; val y = p / w
                n++; sum += prob[p]
                if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y
                if (x > 0 && prob[p - 1] > BIN && label[p - 1] == 0) { label[p - 1] = next; stack[top++] = p - 1 }
                if (x < w - 1 && prob[p + 1] > BIN && label[p + 1] == 0) { label[p + 1] = next; stack[top++] = p + 1 }
                if (y > 0 && prob[p - w] > BIN && label[p - w] == 0) { label[p - w] = next; stack[top++] = p - w }
                if (y < h - 1 && prob[p + w] > BIN && label[p + w] == 0) { label[p + w] = next; stack[top++] = p + w }
            }
            val bw = x2 + 1 - x1; val bh = y2 + 1 - y1
            if (n < 10 || min(bw, bh) < 3 || sum / n < BOX) continue
            val d = bw * bh * UNCLIP / (2f * (bw + bh))
            out += RectF(x1 - d, y1 - d, x2 + 1 + d, y2 + 1 + d)
        }
        return out
    }

    private fun recognise(image: Bitmap, box: RectF): String? {
        val r = Rect(
            (box.left * image.width).toInt(), (box.top * image.height).toInt(),
            (box.right * image.width).roundToInt(), (box.bottom * image.height).roundToInt(),
        )
        if (r.width() < 4 || r.height() < 4) return null
        val cw = (r.width() * REC_H.toFloat() / r.height()).roundToInt().coerceIn(8, REC_MAX_W)
        val px = scaled(image, r, cw, REC_H)
        val plane = cw * REC_H
        val input = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = px[i]
            input[i] = (p shr 16 and 0xff) / 127.5f - 1f
            input[plane + i] = (p shr 8 and 0xff) / 127.5f - 1f
            input[2 * plane + i] = (p and 0xff) / 127.5f - 1f
        }
        val (out, shape) = rec.floats("x", input, longArrayOf(1, 3, REC_H.toLong(), cw.toLong()))
        val steps = shape[1].toInt(); val classes = shape[2].toInt()
        // CTC greedy decode: best class per step, collapse repeats, drop blanks (class 0).
        val sb = StringBuilder()
        var prev = 0; var conf = 0f; var kept = 0
        for (t in 0 until steps) {
            var best = 0; var bp = out[t * classes]
            for (c in 1 until classes) { val v = out[t * classes + c]; if (v > bp) { bp = v; best = c } }
            if (best != 0 && best != prev && best - 1 < dict.size) { sb.append(dict[best - 1]); conf += bp; kept++ }
            prev = best
        }
        val text = sb.toString().trim()
        return text.takeIf { it.isNotEmpty() && conf / kept >= TEXT }
    }

    /** [src] (or a region of it) resampled to w×h, as ARGB ints. */
    private fun scaled(src: Bitmap, region: Rect?, w: Int, h: Int): IntArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(src, region, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        return IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h); b.recycle() }
    }

    override fun close() { det.close(); rec.close() }

    private companion object {
        const val DET_LIMIT = 960
        const val BIN = 0.3f
        const val BOX = 0.6f
        const val UNCLIP = 1.5f
        const val TEXT = 0.5f
        const val REC_H = 48
        const val REC_MAX_W = 1600
    }
}
