package dev.d3spr.darkfield.clock.ring

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What's ringing right now, if anything. The service owns it; the ring screen watches it. */
data class Ring(
    val kind: Kind,
    val id: Int,
    /** "07:30" for an alarm, the timer's length for a timer. */
    val time: String,
    /** The label, or what kind of alarm it is. */
    val title: String,
    val startedAt: Long,
) {
    enum class Kind { ALARM, TIMER }
}

object Ringing {
    private val _current = MutableStateFlow<Ring?>(null)
    val current: StateFlow<Ring?> = _current.asStateFlow()

    /** 0..1, how far the volume ramp has got. */
    private val _volume = MutableStateFlow(0f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    internal fun set(ring: Ring?) { _current.value = ring }
    internal fun setVolume(v: Float) { _volume.value = v }
}
