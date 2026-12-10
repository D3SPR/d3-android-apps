package dev.d3spr.darkfield.clock.parse

import dev.d3spr.darkfield.clock.data.DAILY
import dev.d3spr.darkfield.clock.data.WEEKDAYS
import dev.d3spr.darkfield.clock.data.WEEKENDS
import dev.d3spr.darkfield.clock.data.withDay
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** A stretch of the typed text the parser understood; the prompt underlines it. */
data class Span(val start: Int, val end: Int)

/** "7:30 weekdays gym" as far as it's understood. [hour] is null until there's a time. */
data class AlarmDraft(
    val hour: Int?,
    val minute: Int,
    val days: Int,
    /** A one-off's day, from "today", "tomorrow" or "in 20m". */
    val date: LocalDate?,
    val label: String,
    val spans: List<Span>,
    /** It was pinned to today at a time that's already gone. */
    val passed: Boolean,
) {
    val complete: Boolean get() = hour != null && !passed
}

/** "tea 4m" as far as it's understood. */
data class TimerDraft(val seconds: Int, val label: String, val spans: List<Span>)

/**
 * The quick-add prompt's parser, the clock's cut of Calendar's: times
 * ("7", "7:30", "730", "6am", "noon"), days ("weekdays", "mon wed fri",
 * "mon-fri", "every day"), one-off dates ("tomorrow", "in 20m"), and timer
 * lengths ("4m", "1h30", "90 sec", "2:30"). What's left is the label.
 * A bare hour is the morning: it's an alarm clock.
 */
object ClockParser {
    fun alarm(text: String, now: LocalDateTime): AlarmDraft = AlarmRun(text, now).run()

    fun timer(text: String): TimerDraft = TimerRun(text).run()

    private class Tok(val raw: String, val start: Int, val end: Int) {
        val w: String = raw.lowercase().trimEnd(',', ';', '.', '!', '?')
    }

    private abstract class Run(val text: String) {
        val toks = Regex("""\S+""").findAll(text).map { Tok(it.value, it.range.first, it.range.last + 1) }.toList()
        val used = BooleanArray(toks.size)
        val spans = mutableListOf<Span>()

        fun w(i: Int): String? = toks.getOrNull(i)?.takeIf { !used[i] }?.w

        fun take(i: Int, n: Int) {
            for (k in i until i + n) used[k] = true
            spans += Span(toks[i].start, toks[i + n - 1].end)
        }

        /** Drops filler words that only led into something understood ("at 7", "for 4m"). */
        fun label(fillers: Set<String>): String {
            toks.indices.forEach { i -> if (!used[i] && toks[i].w in fillers && used.getOrElse(i + 1) { false }) used[i] = true }
            return toks.indices.filterNot { used[it] }.joinToString(" ") { toks[it].raw }.trim(' ', ',', ';', '-')
        }

        /** A length at [i]: "20m", "1h30", "1.5h", "20 min", "an hour", "half an hour". Returns tokens used. */
        fun durationAt(i: Int): Pair<Int, Duration>? {
            val s = w(i) ?: return null
            durationToken(s)?.let { return 1 to it }
            if (s == "half" && w(i + 1) in setOf("a", "an") && UNITS[w(i + 2)] == Duration.ofHours(1)) return 3 to Duration.ofMinutes(30)
            val amount = s.toDoubleOrNull() ?: when (s) { "a", "an", "one" -> 1.0; "half" -> 0.5; else -> null } ?: return null
            val unit = UNITS[w(i + 1)] ?: return null
            return 2 to Duration.ofMillis((amount * unit.toMillis()).toLong())
        }

        /** Lengths in a row add up: "1 hour 30 min", "1h 30m". */
        fun durationsAt(i: Int): Pair<Int, Duration>? {
            var n = 0
            var total = Duration.ZERO
            while (true) {
                val (k, d) = durationAt(i + n) ?: break
                n += k; total += d
            }
            return if (n == 0) null else n to total
        }
    }

    private class AlarmRun(text: String, val now: LocalDateTime) : Run(text) {
        val today: LocalDate = now.toLocalDate()
        var hour: Int? = null
        var minute = 0
        var days = 0
        var date: LocalDate? = null
        var evening = false

        fun run(): AlarmDraft {
            var i = 0
            while (i < toks.size) i += if (used[i]) 1 else match(i).coerceAtLeast(1)
            // Only once nothing clearer turned up does a lone number count as the hour.
            if (hour == null) toks.indices.firstOrNull { i ->
                !used[i] && Regex("""^\d{1,2}$""").matches(toks[i].w) && toks[i].w.toInt() <= 24
            }?.let { i ->
                val h = toks[i].w.toInt() % 24
                hour = if (evening && h in 1..11) h + 12 else h
                take(i, 1)
            }
            val label = label(setOf("at", "on", "every", "for", "in", "and"))
            if (days != 0) date = null
            val passed = hour != null && date == today && !LocalDateTime.of(today, java.time.LocalTime.of(hour!!, minute)).isAfter(now)
            return AlarmDraft(hour, minute, days, date, label, spans.sortedBy { it.start }, passed)
        }

        fun match(i: Int): Int {
            val s = w(i)!!
            when (s) {
                "today" -> { date = today; take(i, 1); return 1 }
                "tonight" -> { date = today; evening = true; take(i, 1); return 1 }
                "tomorrow", "tmr", "tmrw", "tomorow" -> { date = today.plusDays(1); take(i, 1); return 1 }
                "daily", "everyday" -> { days = DAILY; take(i, 1); return 1 }
                "weekdays", "weekday", "workdays" -> { days = days or WEEKDAYS; take(i, 1); return 1 }
                "weekends", "weekend" -> { days = days or WEEKENDS; take(i, 1); return 1 }
                "noon", "midday" -> if (hour == null) { hour = 12; minute = 0; take(i, 1); return 1 }
                "midnight" -> if (hour == null) { hour = 0; minute = 0; take(i, 1); return 1 }
                "every" -> if (w(i + 1) == "day") { days = DAILY; take(i, 2); return 2 }
                "in" -> if (hour == null) durationsAt(i + 1)?.let { (n, d) ->
                    // To the nearest minute, since that's all an alarm holds.
                    val at = now.plus(d).plusSeconds(30).truncatedTo(ChronoUnit.MINUTES)
                    hour = at.hour; minute = at.minute; date = at.toLocalDate()
                    take(i, 1 + n); return 1 + n
                }
            }
            weekday(s)?.let { days = days.withDay(it, true); take(i, 1); return 1 }
            Regex("""^([a-z]+)[-–]([a-z]+)$""").find(s)?.let { m ->
                val a = weekday(m.groupValues[1]) ?: return@let
                val b = weekday(m.groupValues[2]) ?: return@let
                var d = a
                while (true) { days = days.withDay(d, true); if (d == b) break; d = d.plus(1) }
                take(i, 1); return 1
            }
            if (hour == null) timeAt(i)?.let { return it }
            return 0
        }

        /** "7:30", "7.30", "0730", "730", "6am", "6:30 pm". A plain "7" waits for the second pass. */
        fun timeAt(i: Int): Int? {
            val s = w(i) ?: return null
            Regex("""^(\d{1,2})(?:[:.](\d{2}))?(am|pm|a\.m|p\.m|a|p)$""").find(s)?.let { m ->
                return set(m.groupValues[1].toInt(), m.groupValues[2].ifEmpty { "0" }.toInt(), m.groupValues[3][0], i, 1)
            }
            Regex("""^(\d{1,2})[:.](\d{2})$""").find(s)?.let { m ->
                return set(m.groupValues[1].toInt(), m.groupValues[2].toInt(), MERIDIEM[w(i + 1)], i, if (MERIDIEM[w(i + 1)] != null) 2 else 1)
            }
            Regex("""^(\d{1,2})(\d{2})$""").find(s)?.let { m ->
                return set(m.groupValues[1].toInt(), m.groupValues[2].toInt(), MERIDIEM[w(i + 1)], i, if (MERIDIEM[w(i + 1)] != null) 2 else 1)
            }
            Regex("""^(\d{1,2})$""").find(s)?.let { m ->
                val mer = MERIDIEM[w(i + 1)] ?: return null
                return set(m.groupValues[1].toInt(), 0, mer, i, 2)
            }
            return null
        }

        fun set(h: Int, m: Int, mer: Char?, i: Int, n: Int): Int? {
            if (m > 59) return null
            val h24 = when (mer) {
                'a' -> if (h in 1..12) h % 12 else return null
                'p' -> if (h in 1..12) h % 12 + 12 else return null
                else -> if (h > 23) return null else if (evening && h in 1..11) h + 12 else h
            }
            hour = h24; minute = m
            take(i, n)
            return n
        }
    }

    private class TimerRun(text: String) : Run(text) {
        var total = Duration.ZERO

        fun run(): TimerDraft {
            var i = 0
            while (i < toks.size) {
                if (used[i]) { i++; continue }
                val n = clockAt(i) ?: durationsAt(i)?.let { (n, d) -> total += d; take(i, n); n } ?: 0
                i += n.coerceAtLeast(1)
            }
            // A lone number is minutes: "tea 4".
            if (total.isZero) toks.indices.firstOrNull { !used[it] && Regex("""^\d{1,3}$""").matches(toks[it].w) }?.let {
                total = Duration.ofMinutes(toks[it].w.toLong()); take(it, 1)
            }
            return TimerDraft(total.seconds.toInt(), label(setOf("for", "in", "and")), spans.sortedBy { it.start })
        }

        /** "2:30" is minutes and seconds; "1:02:30" adds hours. */
        fun clockAt(i: Int): Int? {
            val m = Regex("""^(?:(\d{1,2}):)?(\d{1,3}):(\d{2})$""").find(w(i) ?: return null) ?: return null
            val (h, min, sec) = m.destructured
            if (sec.toInt() > 59) return null
            total += Duration.ofHours(h.ifEmpty { "0" }.toLong()).plusMinutes(min.toLong()).plusSeconds(sec.toLong())
            take(i, 1)
            return 1
        }
    }

    private val MERIDIEM = mapOf("am" to 'a', "a.m" to 'a', "pm" to 'p', "p.m" to 'p')

    private val WEEKDAY_NAMES: Map<String, DayOfWeek> = buildMap {
        fun names(d: DayOfWeek, vararg names: String) = names.forEach { put(it, d) }
        names(DayOfWeek.MONDAY, "mon", "monday")
        names(DayOfWeek.TUESDAY, "tue", "tues", "tuesday")
        names(DayOfWeek.WEDNESDAY, "wed", "weds", "wednesday")
        names(DayOfWeek.THURSDAY, "thu", "thur", "thurs", "thursday")
        names(DayOfWeek.FRIDAY, "fri", "friday")
        names(DayOfWeek.SATURDAY, "sat", "saturday")
        names(DayOfWeek.SUNDAY, "sun", "sunday")
    }

    /** A weekday, plural allowed ("mondays"). */
    private fun weekday(s: String): DayOfWeek? = WEEKDAY_NAMES[s] ?: WEEKDAY_NAMES[s.removeSuffix("s")]

    private val UNITS: Map<String, Duration> = buildMap {
        listOf("s", "sec", "secs", "second", "seconds").forEach { put(it, Duration.ofSeconds(1)) }
        listOf("m", "min", "mins", "minute", "minutes").forEach { put(it, Duration.ofMinutes(1)) }
        listOf("h", "hr", "hrs", "hour", "hours").forEach { put(it, Duration.ofHours(1)) }
    }

    /** "90m", "1h", "1.5h", "1h30", "1h30m", "45s". */
    private fun durationToken(s: String): Duration? {
        Regex("""^(\d+)h(\d{1,2})(m|min)?$""").find(s)?.let { m ->
            return Duration.ofHours(m.groupValues[1].toLong()).plusMinutes(m.groupValues[2].toLong())
        }
        Regex("""^(\d+(?:\.\d+)?)([a-z]+)$""").find(s)?.let { m ->
            val unit = UNITS[m.groupValues[2]] ?: return null
            return Duration.ofMillis((m.groupValues[1].toDouble() * unit.toMillis()).toLong())
        }
        return null
    }
}
