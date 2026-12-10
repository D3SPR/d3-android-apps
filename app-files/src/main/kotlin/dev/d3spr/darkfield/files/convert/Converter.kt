package dev.d3spr.darkfield.files.convert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Handler
import android.os.Looper
import androidx.heifwriter.HeifWriter
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import dev.d3spr.darkfield.files.data.Kind
import dev.d3spr.darkfield.files.data.Kinds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Conversions that run on mobius itself: images through ImageDecoder (which
 * reads HEIC, AVIF, WebP, DNG and the usual), audio and video through Media3
 * Transformer and the phone's hardware codecs. Nothing here needs FFmpeg.
 *
 * Office documents and anything heavier go off the phone, once a converter
 * on caspian is decided (see [RemoteConverter]).
 */
object Converter {
    private val imageOut = listOf("jpg", "png", "webp", "heic")

    fun targets(name: String): List<String> {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (Kinds.ofName(name)) {
            Kind.IMAGE -> if (ext == "svg") emptyList() else imageOut.filter { it != ext && !(it == "jpg" && ext == "jpeg") }
            Kind.VIDEO -> listOf("mp4", "mp4 720p", "m4a")
            Kind.AUDIO -> if (ext == "m4a") emptyList() else listOf("m4a")
            else -> emptyList()
        }
    }

    /** Where the converted file goes: next to the original, never over it. */
    fun output(src: File, target: String): File {
        val ext = target.substringBefore(' ')
        val stem = src.nameWithoutExtension + if (target.contains("720p")) ".720p" else ""
        var f = File(src.parentFile, "$stem.$ext")
        var n = 2
        while (f.exists()) f = File(src.parentFile, "$stem ($n).$ext").also { n++ }
        return f
    }

    suspend fun convert(context: Context, src: File, target: String, out: File, progress: (Float) -> Unit) {
        when (Kinds.ofName(src.name)) {
            Kind.IMAGE -> image(src, target, out)
            Kind.VIDEO, Kind.AUDIO -> media(context, src, target, out, progress)
            else -> error("can't convert ${src.name} on the phone")
        }
    }

    private suspend fun image(src: File, target: String, out: File) = withContext(Dispatchers.IO) {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(src)) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.isMutableRequired = false
        }
        try {
            if (target == "heic") {
                HeifWriter.Builder(out.absolutePath, bitmap.width, bitmap.height, HeifWriter.INPUT_MODE_BITMAP)
                    .setQuality(90).build().use { w ->
                        w.start()
                        w.addBitmap(bitmap)
                        w.stop(30_000)
                    }
            } else {
                val format = when (target) {
                    "png" -> Bitmap.CompressFormat.PNG
                    "webp" -> Bitmap.CompressFormat.WEBP_LOSSY
                    else -> Bitmap.CompressFormat.JPEG
                }
                val flat = if (format == Bitmap.CompressFormat.JPEG && bitmap.hasAlpha()) flatten(bitmap) else bitmap
                out.outputStream().buffered().use { flat.compress(format, 92, it) }
                if (flat !== bitmap) flat.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** JPEG has no alpha: put transparent images on Darkfield's frame black, not on garbage. */
    private fun flatten(b: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0xFF0B0C0B.toInt())
        canvas.drawBitmap(b, 0f, 0f, null)
        return out
    }

    /** Media3 Transformer wants a Looper thread; run it on main and poll progress. */
    private suspend fun media(context: Context, src: File, target: String, out: File, progress: (Float) -> Unit) =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val main = Handler(Looper.getMainLooper())
                val audioOnly = target == "m4a"
                val item = EditedMediaItem.Builder(MediaItem.fromUri(android.net.Uri.fromFile(src)))
                    .setRemoveVideo(audioOnly)
                    .apply {
                        if (target.contains("720p")) setEffects(
                            androidx.media3.transformer.Effects(
                                emptyList(),
                                listOf(androidx.media3.effect.Presentation.createForHeight(720)),
                            )
                        )
                    }
                    .build()
                lateinit var poll: Runnable
                val transformer = Transformer.Builder(context)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .apply { if (!audioOnly) setVideoMimeType(MimeTypes.VIDEO_H264) }
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            main.removeCallbacks(poll)
                            if (cont.isActive) cont.resume(Unit)
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            main.removeCallbacks(poll)
                            out.delete()
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                val holder = ProgressHolder()
                poll = Runnable {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress / 100f)
                    main.postDelayed(poll, 250)
                }
                transformer.start(item, out.absolutePath)
                main.post(poll)
                cont.invokeOnCancellation {
                    main.post {
                        main.removeCallbacks(poll)
                        transformer.cancel()
                        // A half-written file is ours, not Jack's: it can go.
                        out.delete()
                    }
                }
            }
        }
}

/**
 * Off-phone conversion (office ↔ PDF, anything heavy) to a converter on
 * caspian over Tailscale. Not wired yet: the choice of converter is still
 * open (convert.to.it runs in the browser, so it can't take work off the
 * phone; ConvertX would). Kept as the seam the action sheet will call.
 */
object RemoteConverter {
    fun available(url: String) = url.isNotBlank()
}
