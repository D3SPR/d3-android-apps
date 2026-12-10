package dev.d3spr.darkfield.music.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import dev.d3spr.darkfield.music.GainMode
import dev.d3spr.darkfield.music.Settings
import dev.d3spr.darkfield.music.library.RawTag
import dev.d3spr.darkfield.music.library.ReplayGainTags
import dev.d3spr.darkfield.music.library.TagReader
import dev.d3spr.darkfield.music.library.Tags
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

object ReplayGain {
    /** The linear gain for a song's tags under [s], held under 1/peak so it never clips. */
    fun linear(tags: ReplayGainTags, s: Settings): Float {
        if (s.gainMode == GainMode.OFF) return 1f
        val (db, peak) = when (s.gainMode) {
            GainMode.ALBUM -> (tags.albumGain ?: tags.trackGain) to (if (tags.albumGain != null) tags.albumPeak else tags.trackPeak)
            else -> (tags.trackGain ?: tags.albumGain) to (if (tags.trackGain != null) tags.trackPeak else tags.albumPeak)
        }
        val total = if (db == null) s.untaggedDb else db + s.preampDb
        var lin = 10f.pow(total / 20f)
        if (peak != null && peak > 0f) lin = min(lin, 1f / peak)
        return lin
    }

    @OptIn(UnstableApi::class)
    fun tagsOf(format: Format): ReplayGainTags {
        val md = format.metadata ?: return ReplayGainTags.NONE
        val raw = ArrayList<RawTag>()
        for (i in 0 until md.length()) raw += TagReader.entry(md[i])
        return Tags.parse(raw).gain
    }
}

/**
 * Applies the gain in the audio pipeline rather than through the player's
 * volume, so it changes on the exact sample where one song ends and the next
 * begins, gapless included. A new gain is taken at configure time (the next
 * song's format arrives) but only applied at flush, which is when the sink
 * switches to that song.
 */
@OptIn(UnstableApi::class)
class GainProcessor : BaseAudioProcessor() {
    @Volatile var next = 1f
    private var pending = 1f
    @Volatile private var gain = 1f

    /** A settings change: apply to what's playing now. */
    fun applyNow(g: Float) {
        gain = g
        pending = g
        next = g
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        pending = next
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioFormat.NOT_SET
        }
    }

    override fun onFlush() {
        gain = pending
    }

    override fun onReset() {
        gain = 1f
        pending = 1f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val g = gain
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> if (g == 1f) out.put(inputBuffer) else while (inputBuffer.hasRemaining()) {
                out.putShort((inputBuffer.short * g).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            else -> if (g == 1f) out.put(inputBuffer) else while (inputBuffer.hasRemaining()) {
                out.putFloat(inputBuffer.float * g)
            }
        }
        out.flip()
    }
}

/** Hands each song's ReplayGain to [processor] as the sink is configured for it. */
@OptIn(UnstableApi::class)
class GainSink(
    sink: AudioSink,
    private val processor: GainProcessor,
    private val settings: () -> Settings,
) : ForwardingAudioSink(sink) {
    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        processor.next = ReplayGain.linear(ReplayGain.tagsOf(inputFormat), settings())
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
    }
}
