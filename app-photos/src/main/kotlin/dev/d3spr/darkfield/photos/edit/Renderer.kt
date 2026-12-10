package dev.d3spr.darkfield.photos.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Typeface
import android.hardware.HardwareBuffer
import android.media.ImageReader
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Replays a recipe. The live editor and the offscreen render share these
 * draw calls, so what you see while editing is what thumbnails, the viewer
 * and exports get.
 */
object Renderer {
    @Volatile private var face: Typeface? = null

    /** JetBrains Mono for text marks, like everything else. */
    fun typeface(context: Context): Typeface? = face ?: runCatching {
        ResourcesCompat.getFont(context, dev.d3spr.darkfield.design.R.font.jetbrains_mono_bold)
    }.getOrNull().also { face = it }

    /** The photo layer at [scale] of its edited size: geometry, redactions, loupes. Colour comes from [Look.effect] on top. */
    fun drawPhoto(canvas: Canvas, image: Bitmap, recipe: Recipe, geo: Geometry, scale: Float) {
        canvas.save()
        canvas.clipRect(0f, 0f, geo.outW * scale, geo.outH * scale)
        canvas.concat(geo.output(scale))
        canvas.drawBitmap(image, null, RectF(0f, 0f, geo.srcW, geo.srcH), Paint(Paint.FILTER_BITMAP_FLAG))
        Marks.drawUnder(canvas, image, recipe.marks, geo.srcW, geo.srcH)
        canvas.restore()
    }

    fun drawInk(canvas: Canvas, recipe: Recipe, geo: Geometry, scale: Float, typeface: Typeface?) {
        if (recipe.marks.isEmpty()) return
        canvas.save()
        canvas.clipRect(0f, 0f, geo.outW * scale, geo.outH * scale)
        canvas.concat(geo.output(scale))
        Marks.drawOver(canvas, recipe.marks, geo.srcW, geo.srcH, typeface)
        canvas.restore()
    }

    /**
     * The finished image, at most [maxSide] on its long edge, rendered on the
     * GPU (the colour shader only runs there). [image] must be a software bitmap.
     */
    fun render(context: Context, image: Bitmap, recipe: Recipe, maxSide: Int): Bitmap {
        val geo = Geometry(image.width.toFloat(), image.height.toFloat(), recipe.crop)
        val scale = minOf(1f, maxSide / max(geo.outW, geo.outH))
        val w = (geo.outW * scale).roundToInt().coerceAtLeast(1)
        val h = (geo.outH * scale).roundToInt().coerceAtLeast(1)

        val photo = RenderNode("photo").apply {
            setPosition(0, 0, w, h)
            setRenderEffect(Look.effect(recipe, w.toFloat(), h.toFloat()))
            val c = beginRecording(w, h)
            drawPhoto(c, image, recipe, geo, scale)
            endRecording()
        }
        val root = RenderNode("edit").apply {
            setPosition(0, 0, w, h)
            val c = beginRecording(w, h)
            c.drawRenderNode(photo)
            drawInk(c, recipe, geo, scale, typeface(context))
            endRecording()
        }

        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val renderer = HardwareRenderer()
        try {
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(root)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            reader.acquireNextImage().use { frame ->
                frame.hardwareBuffer!!.use { buffer ->
                    val hw = Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))!!
                    return hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                }
            }
        } finally {
            renderer.destroy()
            reader.close()
            photo.discardDisplayList()
            root.discardDisplayList()
        }
    }
}
