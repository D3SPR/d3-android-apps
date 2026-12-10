package dev.d3spr.darkfield.clock.ui

import dev.d3spr.darkfield.clock.data.DAILY
import dev.d3spr.darkfield.clock.data.WEEKDAYS
import dev.d3spr.darkfield.clock.data.WEEKENDS
import dev.d3spr.darkfield.clock.data.hasDay
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** How the clock writes times. 24-hour, like the rest of Darkfield. */
object Format {
    fun hhmm(h: Int, m: Int) = "%02d:%02d".format(h, m)
    fun hhmm(t: ZonedDateTime) = hhmm(t.hour, t.minute)
    fun hhmmss(t: ZonedDateTime) = "%02d:%02d:%02d".format(t.hour, t.minute, t.second)

    /** "MTWTF··": the letter where the alarm rings, a dot where it doesn't. */
    fun dayGlyphs(days: Int) = DayOfWeek.entries.joinToString("") { d ->
        if (days.hasDay(d)) d.getDisplayName(TextStyle.NARROW, Locale.ENGLISH) else "·"
    }

    fun daysLabel(days: Int) = when (days) {
        0 -> "once"
        DAILY -> "daily"
        WEEKDAYS -> "weekdays"
        WEEKENDS -> "weekends"
        else -> DayOfWeek.entries.filter { days.hasDay(it) }.joinToString(" ") { day(it) }
    }

    fun day(d: DayOfWeek) = d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).lowercase()

    /** "tue 21" */
    fun dayDate(t: ZonedDateTime) = "${day(t.dayOfWeek)} ${t.dayOfMonth}"

    /** "21 oct" */
    fun date(t: ZonedDateTime) = "${t.dayOfMonth} ${t.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).lowercase()}"

    /** "10h 49m", "49m", "<1m" */
    fun until(from: Long, to: Long): String {
        val mins = Duration.ofMillis(to - from).toMinutes() + 1
        val h = mins / 60
        val m = mins % 60
        return when {
            mins < 1 -> "<1m"
            h == 0L -> "${m}m"
            m == 0L -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    /** A countdown, rounded up so it reads 00:01 until it really ends. "04:00", "1:30:00". */
    fun countdown(ms: Long): String {
        val total = (ms + 999) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    /** Elapsed time without the hundredths: "04:21", "1:04:21". */
    fun elapsed(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun hundredths(ms: Long) = "%02d".format((ms % 1000) / 10)

    /** A lap: "00:54.02". */
    fun lap(ms: Long) = "${elapsed(ms)}.${hundredths(ms)}"

    /** "+0:08" */
    fun delta(ms: Long): String {
        val s = ms / 1000
        return "+%d:%02d".format(s / 60, s % 60)
    }

    /** A zone's offset from here: "+8h", "-5h 30m", "same time". */
    fun offset(zone: ZoneId, from: ZoneId, at: java.time.Instant): String {
        val diff = zone.rules.getOffset(at).totalSeconds - from.rules.getOffset(at).totalSeconds
        if (diff == 0) return "same time"
        val sign = if (diff > 0) "+" else "-"
        val h = Math.abs(diff) / 3600
        val m = (Math.abs(diff) % 3600) / 60
        return if (m == 0) "$sign${h}h" else "$sign${h}h ${m}m"
    }

    /** "Europe/London" -> "london", "America/Argentina/Buenos_Aires" -> "buenos aires" */
    fun city(zone: String) = zone.substringAfterLast('/').replace('_', ' ').lowercase()
}
