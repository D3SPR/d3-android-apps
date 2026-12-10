package dev.d3spr.darkfield.clock.alarm

import dev.d3spr.darkfield.clock.data.Alarm
import dev.d3spr.darkfield.clock.data.hasDay
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** When alarms ring. Pure, so it's tested without a device. */
object Schedule {
    /**
     * The next time [alarm] rings after [now]: a dated one-off on its date,
     * otherwise its next enabled day that isn't the skipped one. Null when
     * it's off or its date has passed. Wall-clock times in a DST gap ring at
     * the first valid moment after.
     */
    fun next(alarm: Alarm, now: ZonedDateTime): ZonedDateTime? {
        if (!alarm.enabled) return null
        val time = LocalTime.of(alarm.hour, alarm.minute)
        if (!alarm.repeating && alarm.date != null) {
            return LocalDate.parse(alarm.date).atTime(time).atZone(now.zone).takeIf { it.isAfter(now) }
        }
        var date = now.toLocalDate()
        repeat(15) {
            val at = date.atTime(time).atZone(now.zone)
            val dayOk = !alarm.repeating || (alarm.days.hasDay(date.dayOfWeek) && date.toString() != alarm.skip)
            if (at.isAfter(now) && dayOk) return at
            date = date.plusDays(1)
        }
        return null
    }

    /** The day "skip next" would skip: the next occurrence, ignoring any skip already set. */
    fun nextOccurrence(alarm: Alarm, now: ZonedDateTime): LocalDate? =
        next(alarm.copy(enabled = true, skip = null), now)?.toLocalDate()

    /** Drops a skip date that's behind us, and a one-off date on a repeating alarm. */
    fun tidy(alarm: Alarm, today: LocalDate): Alarm {
        var a = alarm
        if (a.skip != null && LocalDate.parse(a.skip) < today) a = a.copy(skip = null)
        if (a.date != null && a.repeating) a = a.copy(date = null)
        return a
    }
}
