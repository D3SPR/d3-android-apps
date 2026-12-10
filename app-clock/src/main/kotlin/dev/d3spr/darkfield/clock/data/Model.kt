package dev.d3spr.darkfield.clock.data

import kotlinx.serialization.Serializable
import java.time.DayOfWeek

@Serializable
data class Alarm(
    val id: Int,
    val hour: Int,
    val minute: Int,
    /** Bit 0 is Monday through bit 6 Sunday. None set: rings once. */
    val days: Int = 0,
    val label: String = "",
    val enabled: Boolean = true,
    /** The one occurrence of a repeating alarm that's skipped, as an ISO date. */
    val skip: String? = null,
    /** A one-off pinned to this ISO date ("6am tomorrow"); null rings at the next time it comes round. */
    val date: String? = null,
    /** Seconds the volume takes to rise from a whisper to full. 0 starts at full. */
    val rampSeconds: Int = 60,
    val vibrate: Boolean = true,
    /** Its own sound; null plays the clock's default. */
    val sound: Sound? = null,
) {
    val repeating: Boolean get() = days != 0
}

fun Int.hasDay(day: DayOfWeek): Boolean = this and (1 shl (day.value - 1)) != 0
fun Int.withDay(day: DayOfWeek, on: Boolean): Int = if (on) this or (1 shl (day.value - 1)) else this and (1 shl (day.value - 1)).inv()

const val WEEKDAYS = 0b0011111
const val WEEKENDS = 0b1100000
const val DAILY = 0b1111111

/** A sound to ring with: a content or resource uri, and the name it was picked under. */
@Serializable
data class Sound(val uri: String, val name: String) {
    companion object {
        /** The chime bundled with the app; resolved to a resource uri when it plays. */
        const val CHIME = "darkfield:chime"
        val Chime = Sound(CHIME, "darkfield chime")
    }
}

@Serializable
data class ClockTimer(
    val id: Int,
    val label: String,
    val durationMs: Long,
    /** Epoch ms it ends at while running; null while paused or stopped. */
    val endsAt: Long? = null,
    /** What's left while paused. */
    val remainingMs: Long = durationMs,
    /** It hit zero and is ringing now. */
    val ringing: Boolean = false,
) {
    val running: Boolean get() = endsAt != null
    fun remaining(now: Long): Long = endsAt?.let { (it - now).coerceAtLeast(0) } ?: remainingMs
    fun progress(now: Long): Float = if (durationMs <= 0) 0f else remaining(now).toFloat() / durationMs
}

@Serializable
data class Preset(val label: String, val seconds: Int)

val DefaultPresets = listOf(
    Preset("", 60),
    Preset("tea", 240),
    Preset("eggs", 540),
    Preset("pasta", 720),
    Preset("focus", 1500),
)

@Serializable
data class Stopwatch(
    /** Epoch ms of the current run's start; null while paused. Wall-clock, so it survives restarts. */
    val startedAt: Long? = null,
    val accumulatedMs: Long = 0,
    /** Split times (total elapsed at each lap press), oldest first. */
    val splits: List<Long> = emptyList(),
) {
    val running: Boolean get() = startedAt != null
    fun elapsed(now: Long): Long = accumulatedMs + (startedAt?.let { (now - it).coerceAtLeast(0) } ?: 0)
    val laps: List<Long> get() = splits.mapIndexed { i, s -> s - (if (i == 0) 0 else splits[i - 1]) }
}

@Serializable
data class ClockData(
    val alarms: List<Alarm> = emptyList(),
    val timers: List<ClockTimer> = emptyList(),
    val presets: List<Preset> = DefaultPresets,
    val stopwatch: Stopwatch = Stopwatch(),
    /** World clock zone ids, in the order added. */
    val zones: List<String> = emptyList(),
    /** What alarms and timers ring with unless an alarm has its own; null is the phone's alarm sound. */
    val defaultSound: Sound? = null,
    val nextId: Int = 1,
)
