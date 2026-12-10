package dev.d3spr.darkfield.clock.data

import android.content.Context
import dev.d3spr.darkfield.clock.alarm.Schedule
import dev.d3spr.darkfield.clock.alarm.Scheduler
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.core.deviceProtectedFile
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Everything the clock keeps, and every change to it. Each change is saved
 * and then AlarmManager is brought in line, so what's scheduled always
 * matches what's stored. Lives in device-protected storage so alarms still
 * work after a reboot before the phone's unlocked.
 */
object Clock {
    private lateinit var app: Context
    private lateinit var store: JsonStore<ClockData>

    fun init(context: Context) {
        if (::store.isInitialized) return
        synchronized(this) {
            if (::store.isInitialized) return
            app = context.applicationContext
            store = JsonStore(app.deviceProtectedFile("clock.json"), ClockData.serializer()) { ClockData() }
        }
    }

    val state: StateFlow<ClockData> get() = store.state
    val data: ClockData get() = store.value

    private fun now() = System.currentTimeMillis()

    private fun edit(transform: (ClockData) -> ClockData) {
        var before: ClockData? = null
        val after = store.update { d ->
            before = d
            val today = LocalDate.now()
            transform(d).let { it.copy(alarms = it.alarms.map { a -> Schedule.tidy(a, today) }) }
        }
        Scheduler.sync(app, before ?: after, after)
    }

    /** Re-arm everything, e.g. after a reboot or a time zone change. */
    fun resync() = edit { it }

    // ---- alarms ----

    fun saveAlarm(alarm: Alarm) = edit { d ->
        if (d.alarms.any { it.id == alarm.id }) d.copy(alarms = d.alarms.map { if (it.id == alarm.id) alarm else it })
        else d.copy(alarms = d.alarms + alarm.copy(id = d.nextId), nextId = d.nextId + 1)
    }

    fun deleteAlarm(id: Int) = edit { d -> d.copy(alarms = d.alarms.filterNot { it.id == id }) }

    /** Turning a one-off back on after its date has gone lets it ring at the next time it comes round. */
    fun setEnabled(id: Int, on: Boolean) = editAlarm(id) { a ->
        val stale = on && a.date != null && Schedule.next(a.copy(enabled = true), ZonedDateTime.now()) == null
        a.copy(enabled = on, skip = if (on) a.skip else null, date = if (stale) null else a.date)
    }

    /** Skip (or un-skip) the next occurrence of a repeating alarm. */
    fun toggleSkip(id: Int) = editAlarm(id) { a ->
        if (a.skip != null) a.copy(skip = null)
        else a.copy(skip = Schedule.nextOccurrence(a, ZonedDateTime.now())?.toString())
    }

    fun editAlarm(id: Int, change: (Alarm) -> Alarm) = edit { d -> d.copy(alarms = d.alarms.map { if (it.id == id) change(it) else it }) }

    /** It's ringing: a one-off is spent and the next occurrence gets armed. */
    fun alarmFired(id: Int) = editAlarm(id) { a -> a.copy(enabled = a.enabled && a.repeating) }

    /** The sound alarms and timers ring with; null is the phone's alarm sound. */
    fun setDefaultSound(sound: Sound?) = edit { it.copy(defaultSound = sound) }

    // ---- timers ----

    fun startTimer(seconds: Int, label: String) = edit { d ->
        val ms = seconds * 1000L
        d.copy(timers = d.timers + ClockTimer(d.nextId, label, ms, endsAt = now() + ms), nextId = d.nextId + 1)
    }

    private fun editTimer(id: Int, change: (ClockTimer) -> ClockTimer) = edit { d -> d.copy(timers = d.timers.map { if (it.id == id) change(it) else it }) }

    fun pauseTimer(id: Int) = editTimer(id) { t -> t.copy(remainingMs = t.remaining(now()), endsAt = null) }

    fun resumeTimer(id: Int) = editTimer(id) { t ->
        val left = if (t.remainingMs <= 0) t.durationMs else t.remainingMs
        t.copy(endsAt = now() + left, ringing = false)
    }

    fun toggleTimer(id: Int) {
        val t = data.timers.firstOrNull { it.id == id } ?: return
        if (t.running) pauseTimer(id) else resumeTimer(id)
    }

    /** One more minute: on a running timer it extends it, on a finished one it starts it again for a minute. */
    fun addMinute(id: Int) = editTimer(id) { t ->
        when {
            t.ringing -> t.copy(ringing = false, endsAt = now() + 60_000, remainingMs = 60_000)
            t.running -> t.copy(endsAt = t.endsAt!! + 60_000, durationMs = t.durationMs + 60_000)
            else -> t.copy(remainingMs = t.remainingMs + 60_000, durationMs = t.durationMs + 60_000)
        }
    }

    /** Back to its full length, stopped, ready to go again. */
    fun resetTimer(id: Int) = editTimer(id) { t -> t.copy(endsAt = null, remainingMs = t.durationMs, ringing = false) }

    fun removeTimer(id: Int) = edit { d -> d.copy(timers = d.timers.filterNot { it.id == id }) }

    fun timerFired(id: Int) = editTimer(id) { t -> t.copy(endsAt = null, remainingMs = 0, ringing = true) }

    fun addPreset(preset: Preset) = edit { d -> d.copy(presets = (d.presets + preset).distinct().sortedBy { it.seconds }) }

    fun removePreset(preset: Preset) = edit { d -> d.copy(presets = d.presets - preset) }

    // ---- stopwatch ----

    private fun editWatch(change: (Stopwatch) -> Stopwatch) = edit { d -> d.copy(stopwatch = change(d.stopwatch)) }

    fun toggleStopwatch() = editWatch { s ->
        if (s.running) s.copy(startedAt = null, accumulatedMs = s.elapsed(now())) else s.copy(startedAt = now())
    }

    fun lap() = editWatch { s -> if (s.running) s.copy(splits = s.splits + s.elapsed(now())) else s }

    fun resetStopwatch() = editWatch { Stopwatch() }

    // ---- world ----

    fun addZone(zone: String) = edit { d -> if (zone in d.zones) d else d.copy(zones = d.zones + zone) }

    fun removeZone(zone: String) = edit { d -> d.copy(zones = d.zones - zone) }
}
