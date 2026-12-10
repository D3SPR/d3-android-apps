package dev.d3spr.darkfield.photos.search

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** OpenAI CLIP ViT-B/32: one 512-d space for photos and the words that describe them. */
object Clip {
    const val DIM = 512
    const val SIZE = 224
    private val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    /** Short side to 224, centre crop, normalise, CHW. Written into [out] at [at]. */
    fun pixels(src: Bitmap, out: FloatArray, at: Int) {
        val s = SIZE.toFloat() / minOf(src.width, src.height)
        val w = src.width * s; val h = src.height * s
        val crop = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(crop).drawBitmap(src, null, RectF((SIZE - w) / 2, (SIZE - h) / 2, (SIZE + w) / 2, (SIZE + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(SIZE * SIZE).also { crop.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
        crop.recycle()
        val plane = SIZE * SIZE
        for (i in 0 until plane) {
            val p = px[i]
            out[at + i] = ((p shr 16 and 0xff) / 255f - MEAN[0]) / STD[0]
            out[at + plane + i] = ((p shr 8 and 0xff) / 255f - MEAN[1]) / STD[1]
            out[at + 2 * plane + i] = ((p and 0xff) / 255f - MEAN[2]) / STD[2]
        }
    }

    /** Unit-length vector to int8, which is plenty for ranking and four times smaller. */
    fun quantize(v: FloatArray, from: Int = 0): ByteArray {
        var n = 0f
        for (i in 0 until DIM) n += v[from + i] * v[from + i]
        val k = 127f / max(sqrt(n), 1e-6f)
        return ByteArray(DIM) { (v[from + it] * k).roundToInt().coerceIn(-127, 127).toByte() }
    }

    class Images(context: Context, threads: Int = 2) : AutoCloseable {
        private val session = Models.session(context, "clip_image.onnx", threads)

        fun embed(bitmaps: List<Bitmap>): List<ByteArray> {
            if (bitmaps.isEmpty()) return emptyList()
            val one = 3 * SIZE * SIZE
            val input = FloatArray(bitmaps.size * one)
            bitmaps.forEachIndexed { i, b -> pixels(b, input, i * one) }
            val (out, _) = session.floats("pixel_values", input, longArrayOf(bitmaps.size.toLong(), 3, SIZE.toLong(), SIZE.toLong()))
            return List(bitmaps.size) { quantize(out, it * DIM) }
        }

        override fun close() = session.close()
    }

    class Texts(context: Context) : AutoCloseable {
        private val tokenizer = ClipTokenizer(Models.text(context, "clip_vocab.json"), Models.text(context, "clip_merges.txt"))
        private val session: OrtSession = Models.session(context, "clip_text.onnx", 2)

        /** A unit-length query vector, kept as floats for scoring against the int8 index. */
        fun embed(query: String): FloatArray {
            val ids = tokenizer.encode(query)
            OnnxTensor.createTensor(Models.env, arrayOf(ids)).use { t ->
                session.run(mapOf("input_ids" to t)).use { r ->
                    val v = (r[0].value as Array<FloatArray>)[0]
                    val n = sqrt(v.fold(0f) { a, x -> a + x * x })
                    return FloatArray(DIM) { v[it] / n }
                }
            }
        }

        override fun close() = session.close()
    }
}
