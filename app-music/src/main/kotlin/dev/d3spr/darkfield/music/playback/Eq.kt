package dev.d3spr.darkfield.music.playback

import android.media.audiofx.Equalizer
import android.util.Log
import androidx.media3.common.C
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.music.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The phone's own equalizer, attached to the player's audio session. Band
 * levels live in settings (millibels); the bands themselves depend on the
 * device, so they're published in [info] for the UI to draw.
 */
class Eq(private val settings: JsonStore<Settings>) {
    data class Info(val centersHz: List<Int>, val minMb: Int, val maxMb: Int, val presets: List<String>, val presetLevels: List<List<Int>>)

    private var fx: Equalizer? = null

    fun attach(sessionId: Int) {
        release()
        if (sessionId == C.AUDIO_SESSION_ID_UNSET) return
        fx = try {
            Equalizer(0, sessionId)
        } catch (e: Exception) {
            Log.w("Eq", "no equalizer on this device", e)
            null
        }
        val f = fx ?: return
        val range = f.bandLevelRange
        val bands = 0 until f.numberOfBands
        _info.value = Info(
            centersHz = bands.map { f.getCenterFreq(it.toShort()) / 1000 },
            minMb = range[0].toInt(),
            maxMb = range[1].toInt(),
            presets = (0 until f.numberOfPresets).map { f.getPresetName(it.toShort()) },
            // Each preset's levels, read by trying it; apply() below puts ours back.
            presetLevels = (0 until f.numberOfPresets).map { p ->
                runCatching { f.usePreset(p.toShort()); bands.map { f.getBandLevel(it.toShort()).toInt() } }.getOrDefault(bands.map { 0 })
            },
        )
        apply(settings.value.eq)
    }

    fun apply(e: Settings.Eq) {
        val f = fx ?: return
        try {
            if (e.preset >= 0 && e.preset < f.numberOfPresets) f.usePreset(e.preset.toShort())
            else for (i in 0 until f.numberOfBands) f.setBandLevel(i.toShort(), e.bandsMb.getOrElse(i) { 0 }.toShort())
            f.enabled = e.enabled
        } catch (ex: Exception) {
            Log.w("Eq", "couldn't apply", ex)
        }
    }

    fun release() {
        fx?.release()
        fx = null
    }

    companion object {
        private val _info = MutableStateFlow<Info?>(null)
        val info: StateFlow<Info?> = _info.asStateFlow()
    }
}
