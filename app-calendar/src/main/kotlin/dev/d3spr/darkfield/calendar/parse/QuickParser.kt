package dev.d3spr.darkfield.calendar.parse

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** What the quick-add line understood, so the UI can underline it and offer it as a tag. */
enum class Part { DATE, TIME, DURATION, REPEAT, CALENDAR, LOCATION, REMINDER, ALL_DAY }

/** A recognised stretch of the input, `[start, end)` in characters. */
data class Span(val start: Int, val end: Int, val part: Part)

data class QuickPrefs(
    val defaultDuration: Duration = Duration.ofHours(1),
    val weekStart: DayOfWeek = DayOfWeek.SUNDAY,
    /** `3/14` is March 14 when true, 3 April when false. */
    val monthFirst: Boolean = true,
    /** Where "tonight" lands when no time is given. */
    val tonight: LocalTime = LocalTime.of(19, 0),
)

/**
 * One parsed quick-add line. Times are wall-clock in [zone] (null: the
 * phone's zone). [end] is exclusive; an all-day event runs from the start of
 * its first day to the start of the day after its last.
 */
data class QuickEvent(
    val title: String,
    val allDay: Boolean,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val zone: ZoneId?,
    val rrule: String?,
    val calendar: String?,
    val location: String?,
    val reminderMinutes: Int?,
    val spans: List<Span>,
    /** True when the line named a day, a time or a repeat; false means "today" was a guess. */
    val whenGiven: Boolean,
    /** "remind me to …" with a time: a reminder at [start], no length ([end] equals it). */
    val moment: Boolean = false,
)

/**
 * Parses lines like "dinner fri 7pm", "dentist 3/14 10am 1h" or
 * "standup every weekday 9:30 #work". Everything it doesn't recognise is the
 * title. Runs on-device, no network, no model: a left-to-right scan where
 * each recogniser either claims some tokens or leaves them for the title.
 */
class QuickParser(private val prefs: QuickPrefs = QuickPrefs()) {

    fun parse(text: String, now: LocalDateTime): QuickEvent = Run(text, now).parse()

    /**
     * An alert as typed: "17 minutes before", "1h30", "2 days", "half an
     * hour", "at start". Minutes before the event; null when it isn't one.
     * Given the event's [start], also a time on its day: "at 12:00", "09:30".
     */
    fun alert(text: String, start: LocalDateTime? = null): Int? {
        start?.let { clockAlert(text, it) }?.let { return it }
        val words = text.lowercase().replace(",", " ").split(Regex("""\s+""")).filter { it.isNotEmpty() && it !in ALERT_FILLER }
        if (words.isEmpty()) return null
        if (words.joinToString(" ") in AT_START) return 0
        words.singleOrNull()?.toIntOrNull()?.let { return it.takeIf { m -> m >= 0 } }
        var total = Duration.ZERO
        var k = 0
        while (k < words.size) {
            val s = words[k]
            val token = durationToken(s)
            if (token != null) { total += token; k++; continue }
            val amount = s.toDoubleOrNull() ?: when (s) { "a", "an", "one" -> 1.0; "half" -> 0.5; else -> return null }
            // "half an hour": the "an" is filler once "half" has set the amount.
            val unitAt = if (s == "half" && words.getOrNull(k + 1) in setOf("a", "an")) k + 2 else k + 1
            val unit = UNITS[words.getOrNull(unitAt)] ?: return null
            total += Duration.ofSeconds((amount * unit.seconds).toLong())
            k = unitAt + 1
        }
        return total.toMinutes().toInt()
    }

    /**
     * "at 12:00", "09:30", "at 9am", "on the day at 5": that time on the day the event
     * starts, as minutes before [start] (negative when it's later, as for all-day events).
     * Without "at", it needs a colon or am/pm, so a bare "12" stays twelve minutes.
     */
    private fun clockAlert(text: String, start: LocalDateTime): Int? {
        var words = text.lowercase().replace(",", " ").split(Regex("""\s+""")).filter { it.isNotEmpty() && it !in CLOCK_FILLER }
        val at = words.firstOrNull() == "at"
        if (at) words = words.drop(1)
        val m = Regex("""^(\d{1,2})(?::(\d{2}))?(am|pm|a|p)?$""").find(words.joinToString("")) ?: return null
        val (h, min, mer) = m.destructured
        if (!at && min.isEmpty() && mer.isEmpty()) return null
        val t = RawTime(h.toInt(), min.ifEmpty { "0" }.toInt(), mer.firstOrNull(), (h.length == 2 && h.startsWith("0")) || h.toInt() > 12).alone()
            ?: return null
        return Duration.between(start.toLocalDate().atTime(t), start).toMinutes().toInt()
    }

    private class Tok(val raw: String, val start: Int, val end: Int) {
        val w: String = raw.lowercase().trimEnd(',', ';', '.', '?')
    }

    /** A time as typed, before am/pm is settled. [tokens] is 2 when the am/pm was its own word. */
    private data class RawTime(val h: Int, val m: Int, val mer: Char?, val explicit24: Boolean, val tokens: Int = 1) {
        fun alone(): LocalTime? = when {
            h > 23 || m > 59 -> null
            mer == 'p' -> if (h in 1..12) LocalTime.of(h % 12 + 12, m) else null
            mer == 'a' -> if (h in 1..12) LocalTime.of(h % 12, m) else null
            explicit24 || h == 0 || h >= 13 -> LocalTime.of(h, m)
            // Bare 1–7 is almost always afternoon or evening in a calendar.
            h in 1..7 -> LocalTime.of(h + 12, m)
            else -> LocalTime.of(h, m)
        }
        fun with(mer: Char) = copy(mer = mer)
    }

    private inner class Run(val text: String, val now: LocalDateTime) {
        val toks = Regex("""\S+""").findAll(text).map { Tok(it.value, it.range.first, it.range.last + 1) }.toList()
        val used = BooleanArray(toks.size)
        val spans = mutableListOf<Span>()
        val today: LocalDate = now.toLocalDate()

        var date: LocalDate? = null
        var lastDay: LocalDate? = null
        var time: LocalTime? = null
        var endTime: LocalTime? = null
        var duration: Duration? = null
        var days: Long? = null
        var allDay = false
        var tonight = false
        var zone: ZoneId? = null
        var calendar: String? = null
        var location: String? = null
        var reminder: Int? = null
        var moment = false

        var freq: String? = null
        var interval = 1
        val byDay = linkedSetOf<DayOfWeek>()

        fun w(i: Int): String? = toks.getOrNull(i)?.takeIf { !used[i] }?.w

        fun take(i: Int, n: Int, part: Part) {
            for (k in i until i + n) used[k] = true
            spans += Span(toks[i].start, toks[i + n - 1].end, part)
        }

        fun parse(): QuickEvent {
            var i = 0
            while (i < toks.size) {
                val n = if (used[i]) 1 else match(i)
                i += n.coerceAtLeast(1)
            }
            return resolve()
        }

        /** Try every recogniser at token [i]; returns how many tokens it claimed (0: none). */
        fun match(i: Int): Int {
            val t = toks[i]
            val s = t.w
            when {
                s.startsWith("#") && s.length > 1 -> {
                    calendar = t.raw.drop(1).trimEnd(',', ';', '.')
                    take(i, 1, Part.CALENDAR); return 1
                }
                s.startsWith("@") -> return location(i)
                s.startsWith("!") && s.length > 1 -> {
                    val d = durationToken(s.drop(1)) ?: s.drop(1).toLongOrNull()?.let { Duration.ofMinutes(it) } ?: return 0
                    reminder = d.toMinutes().toInt(); take(i, 1, Part.REMINDER); return 1
                }
            }
            when (s) {
                "at", "from" -> timeAt(i + 1, bare = true)?.let { take(i, it + 1, Part.TIME); return it + 1 }
                "on" -> {
                    val skip = if (w(i + 1) == "the") 1 else 0
                    (if (skip == 1) ordinalAt(i + 2) else dateAt(i + 1))?.let { take(i, it + 1 + skip, Part.DATE); return it + 1 + skip }
                }
                "the" -> ordinalAt(i + 1)?.let { take(i, it + 1, Part.DATE); return it + 1 }
                "for" -> durationAt(i + 1, loose = true)?.let { (n, d) -> applyDuration(d); take(i, n + 1, Part.DURATION); return n + 1 }
                "in" -> relativeAt(i + 1)?.let { take(i, it + 1, Part.DATE); return it + 1 }
                "every" -> repeatAt(i + 1)?.let { take(i, it + 1, Part.REPEAT); return it + 1 }
                "remind", "alert", "reminder" -> {
                    val skip = if (w(i + 1) == "me") 1 else 0
                    durationAt(i + 1 + skip, loose = true)?.let { (n, d) ->
                        reminder = d.toMinutes().toInt()
                        val before = if (w(i + 1 + skip + n) == "before") 1 else 0
                        take(i, 1 + skip + n + before, Part.REMINDER); return 1 + skip + n + before
                    }
                    // "remind me to call mum at 5": a reminder rather than an event.
                    if (s == "remind" && skip == 1) {
                        moment = true
                        val to = if (w(i + 2) == "to") 1 else 0
                        take(i, 2 + to, Part.REMINDER); return 2 + to
                    }
                }
                "all" -> if (w(i + 1) == "day") { allDay = true; take(i, 2, Part.ALL_DAY); return 2 }
                "allday", "all-day" -> { allDay = true; take(i, 1, Part.ALL_DAY); return 1 }
                "daily" -> { freq = "DAILY"; take(i, 1, Part.REPEAT); return 1 }
                "weekly" -> { freq = "WEEKLY"; take(i, 1, Part.REPEAT); return 1 }
                "biweekly", "fortnightly" -> { freq = "WEEKLY"; interval = 2; take(i, 1, Part.REPEAT); return 1 }
                "monthly" -> { freq = "MONTHLY"; take(i, 1, Part.REPEAT); return 1 }
                "yearly", "annually" -> { freq = "YEARLY"; take(i, 1, Part.REPEAT); return 1 }
                "weekdays" -> { freq = "WEEKLY"; byDay += WORKWEEK; take(i, 1, Part.REPEAT); return 1 }
            }
            if (time != null && zone == null) ZONES[s]?.let { zone = ZoneId.of(it); take(i, 1, Part.TIME); return 1 }
            dateAt(i)?.let { take(i, it, Part.DATE); return it }
            timeAt(i, bare = false)?.let { take(i, it, Part.TIME); return it }
            durationAt(i, loose = false)?.let { (n, d) -> applyDuration(d); take(i, n, Part.DURATION); return n }
            return 0
        }

        // ---- dates ----

        /** A day: today/tomorrow, a weekday, a calendar date. Also takes a "to <day>" range after it. */
        fun dateAt(i: Int): Int? {
            if (date != null) return null
            val (n, d) = dayAt(i) ?: return null
            date = d
            if (w(i) == "tonight") tonight = true
            if (w(i + n) in RANGE) {
                dayAt(i + n + 1)?.let { (m, end) ->
                    if (!end.isBefore(d)) { lastDay = end; return n + 1 + m }
                }
            }
            return n
        }

        /** Parses a day at [i] without committing it. */
        fun dayAt(i: Int): Pair<Int, LocalDate>? {
            val s = w(i) ?: return null
            when (s) {
                "today", "tonight" -> return 1 to today
                "tomorrow", "tmr", "tmrw", "tomorow" -> return 1 to today.plusDays(1)
                "next", "this" -> {
                    val dow = WEEKDAYS[w(i + 1)] ?: return when (w(i + 1)) {
                        "week" -> 2 to today.with(TemporalAdjusters.previousOrSame(prefs.weekStart)).plusWeeks(1)
                        "month" -> 2 to today.withDayOfMonth(1).plusMonths(1)
                        else -> null
                    }
                    return 2 to if (s == "next") nextWeeks(dow) else today.with(TemporalAdjusters.nextOrSame(dow))
                }
            }
            WEEKDAYS[s]?.let { return 1 to today.with(TemporalAdjusters.nextOrSame(it)) }

            Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""").find(s)?.let { m ->
                val (y, mo, d) = m.destructured
                return safeDate(y.toInt(), mo.toInt(), d.toInt())?.let { 1 to it }
            }
            Regex("""^(\d{1,2})[/.](\d{1,2})(?:[/.](\d{2}|\d{4}))?$""").find(s)?.let { m ->
                val (a, b, y) = m.destructured
                val (mo, d) = if (prefs.monthFirst) a.toInt() to b.toInt() else b.toInt() to a.toInt()
                return dated(mo, d, y.takeIf { it.isNotEmpty() }?.toInt())?.let { 1 to it }
            }
            MONTHS[s]?.let { mo ->
                // "mar 14", "march 14th", "mar 14 2027"
                val d = w(i + 1)?.let { ordinal(it) } ?: return null
                val y = w(i + 2)?.takeIf { YEAR.matches(it) }?.toInt()
                return dated(mo, d, y)?.let { (if (y != null) 3 else 2) to it }
            }
            ordinal(s)?.let { d ->
                // "14 mar", "14th march 2027"
                val mo = w(i + 1)?.let { MONTHS[it] } ?: return null
                val y = w(i + 2)?.takeIf { YEAR.matches(it) }?.toInt()
                return dated(mo, d, y)?.let { (if (y != null) 3 else 2) to it }
            }
            return null
        }

        /** "the 14th" on its own: this month's, or next month's if it has passed. */
        fun ordinalAt(i: Int): Int? {
            val s = w(i) ?: return null
            if (date != null) return null
            if (!s.matches(Regex("""^\d{1,2}(st|nd|rd|th)$"""))) return dateAt(i)
            // "the 14th march" names its month.
            if (dayAt(i) != null) return dateAt(i)
            val d = ordinal(s) ?: return null
            var month = today.withDayOfMonth(1)
            repeat(13) {
                if (d <= month.lengthOfMonth()) {
                    val c = month.withDayOfMonth(d)
                    if (!c.isBefore(today)) { date = c; return 1 }
                }
                month = month.plusMonths(1)
            }
            return null
        }

        fun dated(month: Int, day: Int, year: Int?): LocalDate? {
            if (year != null) return safeDate(if (year < 100) 2000 + year else year, month, day)
            val d = safeDate(today.year, month, day) ?: return null
            return if (d.isBefore(today)) safeDate(today.year + 1, month, day) else d
        }

        /** "next fri" is the Friday of next week, whatever day this is. */
        fun nextWeeks(dow: DayOfWeek): LocalDate {
            val weekStart = today.with(TemporalAdjusters.previousOrSame(prefs.weekStart)).plusWeeks(1)
            return weekStart.with(TemporalAdjusters.nextOrSame(dow))
        }

        /** "in 3 days", "in 2 weeks", "in 30 min", "in 2h". */
        fun relativeAt(i: Int): Int? {
            val (n, d) = durationAt(i, loose = true) ?: return null
            if (date != null) return null
            if (d.toMinutes() % (24 * 60) == 0L) {
                date = today.plusDays(d.toDays())
            } else {
                if (time != null) return null
                val at = now.plus(d).withSecond(0).withNano(0)
                date = at.toLocalDate(); time = at.toLocalTime()
            }
            return n
        }

        // ---- times ----

        /** A time or time range at [i]. [bare] lets a lone number count ("at 7"). */
        fun timeAt(i: Int, bare: Boolean): Int? {
            if (time != null) return null
            val s = w(i) ?: return null
            when (s) {
                "noon", "midday" -> { time = LocalTime.NOON; return 1 + endAfter(i + 1, RawTime(12, 0, 'p', false)) }
                "midnight" -> { time = LocalTime.MIDNIGHT; return 1 }
            }
            // One-token range: "7-9pm", "10am-11:30", "19:00-21:00"
            Regex("""^([^-–]+)[-–]([^-–]+)$""").find(s)?.let { m ->
                val a = rawTime(m.groupValues[1], null) ?: return@let
                val b = rawTime(m.groupValues[2], null) ?: return@let
                val marked = a.mer != null || b.mer != null || ':' in s
                if (!marked && (a.h > 12 || b.h > 12)) return@let
                val (x, y) = range(a, b) ?: return@let
                time = x; endTime = y; return 1
            }
            val r = rawTime(s, w(i + 1)) ?: return null
            if (r.mer == null && ':' !in s && !bare) return null
            time = r.alone() ?: return null
            return r.tokens + endAfter(i + r.tokens, r)
        }

        /** After a start time: "- 9pm", "to 9", "until 21:30". */
        fun endAfter(i: Int, start: RawTime): Int {
            if (w(i) !in RANGE) return 0
            val b = rawTime(w(i + 1) ?: return 0, w(i + 2)) ?: return 0
            val (x, y) = range(start, b) ?: return 0
            time = x; endTime = y
            return 1 + b.tokens
        }

        fun range(a: RawTime, b: RawTime): Pair<LocalTime, LocalTime>? {
            val start = if (a.mer == null && !a.explicit24 && b.mer != null) {
                val same = a.with(b.mer).alone() ?: return null
                val end = b.alone() ?: return null
                if (same.isAfter(end)) a.with(if (b.mer == 'p') 'a' else 'p').alone() else same
            } else a.alone()
            start ?: return null
            val end = if (b.mer == null && !b.explicit24) {
                if (b.h > 23 || b.m > 59) return null
                // Whichever of h or h+12 comes first after the start.
                listOf(b.h % 24, (b.h + 12) % 24).map { LocalTime.of(it, b.m) }
                    .firstOrNull { it.isAfter(start) } ?: LocalTime.of(b.h % 24, b.m)
            } else b.alone() ?: return null
            return start to end
        }

        fun rawTime(s: String, next: String?): RawTime? {
            Regex("""^(\d{1,2})(?:[:.](\d{2}))?(am|pm|a\.m|p\.m|a|p)$""").find(s)?.let { m ->
                return RawTime(m.groupValues[1].toInt(), m.groupValues[2].ifEmpty { "0" }.toInt(), m.groupValues[3][0], false)
            }
            Regex("""^(\d{1,2})(?::(\d{2}))?$""").find(s)?.let { m ->
                val h = m.groupValues[1]
                val min = m.groupValues[2].ifEmpty { "0" }.toInt()
                MERIDIEM[next]?.let { return RawTime(h.toInt(), min, it, false, tokens = 2) }
                // A leading zero ("07:30") or an hour past 12 means 24-hour time.
                return RawTime(h.toInt(), min, null, (h.length == 2 && h.startsWith("0")) || h.toInt() > 12)
            }
            return null
        }

        // ---- durations ----

        /** "1h", "90 min", "2 hours"; with [loose], also "an hour", "half hour" (only after for/in/remind). */
        fun durationAt(i: Int, loose: Boolean): Pair<Int, Duration>? {
            val s = w(i) ?: return null
            durationToken(s)?.let { return 1 to it }
            val amount = s.toDoubleOrNull()
                ?: (if (loose) when (s) { "a", "an", "one" -> 1.0; "half" -> 0.5; else -> null } else null)
                ?: return null
            val unit = UNITS[w(i + 1)] ?: return null
            return 2 to Duration.ofSeconds((amount * unit.seconds).toLong())
        }

        fun applyDuration(d: Duration) {
            if (d.toMinutes() % (24 * 60) == 0L && time == null) days = d.toDays() else duration = d
        }

        // ---- repeats ----

        /** After "every": "day", "other week", "2 weeks", "mon and wed", "weekday", "month", "year". */
        fun repeatAt(i: Int): Int? {
            var k = i
            var every = 1
            when (val s = w(k)) {
                null -> return null
                "other" -> { every = 2; k++ }
                else -> s.toIntOrNull()?.let { every = it; k++ }
            }
            val unit = when (w(k) ?: return null) {
                "day", "days" -> "DAILY"
                "week", "weeks" -> "WEEKLY"
                "month", "months" -> "MONTHLY"
                "year", "years" -> "YEARLY"
                "weekday", "weekdays" -> { byDay += WORKWEEK; "WEEKLY" }
                "weekend", "weekends" -> { byDay += listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY); "WEEKLY" }
                else -> null
            }
            if (unit != null) { freq = unit; interval = every; return k + 1 - i }
            // A list of weekdays: "mon and wed", "mon,wed", "tue/thu", "mondays"
            var found = false
            while (true) {
                val parts = (w(k) ?: break).split(',', '/', '&').filter { it.isNotEmpty() }
                val days = parts.map { weekday(it) }
                if (parts.isEmpty() || days.any { it == null }) break
                byDay += days.filterNotNull(); found = true; k++
                if (w(k) in setOf("and", "&") && w(k + 1)?.let { weekday(it) } != null) k++
            }
            if (!found) return null
            freq = "WEEKLY"; interval = every
            return k - i
        }

        // ---- location ----

        /** "@ the wall" or "@thewall": everything up to the next recognised token. */
        fun location(i: Int): Int {
            val words = mutableListOf<String>()
            toks[i].raw.drop(1).takeIf { it.isNotEmpty() }?.let { words += it }
            var k = i + 1
            while (k < toks.size && !used[k] && !startsSomething(k)) { words += toks[k].raw; k++ }
            if (words.isEmpty()) {
                // "@ 7pm" means at.
                return timeAt(i + 1, bare = true)?.let { take(i, it + 1, Part.TIME); it + 1 } ?: 0
            }
            location = words.joinToString(" ").trimEnd(',', ';')
            take(i, k - i, Part.LOCATION)
            return k - i
        }

        /** Would a recogniser claim token [k]? Checked without side effects. */
        fun startsSomething(k: Int): Boolean {
            val s = w(k) ?: return true
            if (s.startsWith("#") || s.startsWith("!") || s in CONNECTORS) return true
            if (WEEKDAYS[s] != null || s in DAY_WORDS) return true
            if (MONTHS[s] != null && w(k + 1)?.let { ordinal(it) } != null) return true
            val r = rawTime(s, w(k + 1))
            if (r != null && (r.mer != null || ':' in s)) return true
            if (durationToken(s) != null) return true
            return Regex("""^\d{1,2}[/.]\d{1,2}([/.]\d{2,4})?$""").matches(s)
        }

        // ---- result ----

        fun resolve(): QuickEvent {
            val whenGiven = date != null || time != null || freq != null
            var day = date
            if (tonight && time == null) time = prefs.tonight
            val t = time
            if (day == null && byDay.isNotEmpty()) {
                // "every mon and wed" starts at the next of those days still to come.
                val passed = t != null && LocalDateTime.of(today, t).isBefore(now)
                day = byDay.minOf { d ->
                    today.with(TemporalAdjusters.nextOrSame(d)).let { if (it == today && passed) it.plusWeeks(1) else it }
                }
            }
            if (day == null) {
                // A time that has already passed today means tomorrow.
                day = if (t != null && LocalDateTime.of(today, t).isBefore(now)) today.plusDays(1) else today
            }

            val title = toks.indices.filter { !used[it] }.joinToString(" ") { toks[it].raw }
                .trim().replaceFirstChar { it.titlecase() }

            val rrule = freq?.let { f ->
                buildString {
                    append("FREQ=").append(f)
                    if (interval > 1) append(";INTERVAL=").append(interval)
                    if (byDay.isNotEmpty()) {
                        append(";BYDAY=")
                        append(byDay.sortedBy { (it.value - prefs.weekStart.value + 7) % 7 }.joinToString(",") { RRULE_DAY.getValue(it) })
                    }
                }
            }

            val start: LocalDateTime
            val end: LocalDateTime
            val isAllDay = t == null || allDay
            val isMoment = moment && !isAllDay
            if (isAllDay) {
                val last = lastDay ?: days?.let { day.plusDays(it - 1) } ?: day
                start = day.atStartOfDay()
                end = last.plusDays(1).atStartOfDay()
            } else {
                start = LocalDateTime.of(day, t)
                end = endTime?.let { et ->
                    val sameDay = LocalDateTime.of(lastDay ?: day, et)
                    if (sameDay.isAfter(start)) sameDay else sameDay.plusDays(1)
                } ?: if (isMoment) start else start.plus(duration ?: prefs.defaultDuration)
            }
            return QuickEvent(
                title = title, allDay = isAllDay, start = start, end = end, zone = zone,
                rrule = rrule, calendar = calendar, location = location, reminderMinutes = reminder,
                spans = spans.sortedBy { it.start }, whenGiven = whenGiven, moment = isMoment,
            )
        }
    }

    private companion object {
        val RANGE = setOf("-", "–", "to", "till", "til", "until", "through", "thru")
        val CONNECTORS = setOf("at", "on", "from", "for", "in", "every", "remind", "alert") + RANGE
        val ALERT_FILLER = setOf("before", "prior", "ahead", "early", "earlier", "beforehand", "in", "advance", "and", "remind", "me", "alert")
        val CLOCK_FILLER = setOf("on", "the", "same", "day", "of")
        val AT_START = setOf("at start", "at the start", "at time", "at the time", "on time", "now", "when it starts", "0", "start")
        val DAY_WORDS = setOf("today", "tonight", "tomorrow", "tmr", "tmrw", "tomorow")
        val MERIDIEM = mapOf("am" to 'a', "a.m" to 'a', "pm" to 'p', "p.m" to 'p')
        val YEAR = Regex("""^\d{4}$""")
        val WORKWEEK = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

        val WEEKDAYS: Map<String, DayOfWeek> = buildMap {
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
        fun weekday(s: String): DayOfWeek? = WEEKDAYS[s] ?: WEEKDAYS[s.removeSuffix("s")]

        val MONTHS: Map<String, Int> = buildMap {
            listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
                .forEachIndexed { i, name -> put(name, i + 1); put(name.take(3), i + 1) }
            put("sept", 9)
        }

        val RRULE_DAY = mapOf(
            DayOfWeek.MONDAY to "MO", DayOfWeek.TUESDAY to "TU", DayOfWeek.WEDNESDAY to "WE", DayOfWeek.THURSDAY to "TH",
            DayOfWeek.FRIDAY to "FR", DayOfWeek.SATURDAY to "SA", DayOfWeek.SUNDAY to "SU",
        )

        val UNITS: Map<String, Duration> = buildMap {
            listOf("m", "min", "mins", "minute", "minutes").forEach { put(it, Duration.ofMinutes(1)) }
            listOf("h", "hr", "hrs", "hour", "hours").forEach { put(it, Duration.ofHours(1)) }
            listOf("d", "day", "days").forEach { put(it, Duration.ofDays(1)) }
            listOf("w", "wk", "wks", "week", "weeks").forEach { put(it, Duration.ofDays(7)) }
        }

        /** Zone abbreviations accepted right after a time: "3pm est". */
        val ZONES = mapOf(
            "utc" to "UTC", "gmt" to "GMT",
            "est" to "America/New_York", "edt" to "America/New_York",
            "cst" to "America/Chicago", "cdt" to "America/Chicago",
            "mst" to "America/Denver", "mdt" to "America/Denver",
            "pst" to "America/Los_Angeles", "pdt" to "America/Los_Angeles",
            "bst" to "Europe/London", "cet" to "Europe/Paris", "cest" to "Europe/Paris",
            "jst" to "Asia/Tokyo", "aest" to "Australia/Sydney",
        )

        /** "90m", "1h", "1.5h", "1h30", "2hrs", "3d", "2w". */
        fun durationToken(s: String): Duration? {
            Regex("""^(\d+)h(\d{1,2})(m|min)?$""").find(s)?.let { m ->
                return Duration.ofHours(m.groupValues[1].toLong()).plusMinutes(m.groupValues[2].toLong())
            }
            Regex("""^(\d+(?:\.\d+)?)([a-z]+)$""").find(s)?.let { m ->
                val unit = UNITS[m.groupValues[2]] ?: return null
                return Duration.ofSeconds((m.groupValues[1].toDouble() * unit.seconds).toLong())
            }
            return null
        }

        fun ordinal(s: String): Int? =
            Regex("""^(\d{1,2})(st|nd|rd|th)?$""").find(s)?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..31 }

        fun safeDate(y: Int, m: Int, d: Int): LocalDate? = runCatching { LocalDate.of(y, m, d) }.getOrNull()
    }
}
