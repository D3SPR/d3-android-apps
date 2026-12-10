package dev.d3spr.darkfield.calendar.data

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One event or task read from a file, before it has a calendar here. */
internal data class IcsItem(
    /** calendarId is -1 until the import picks one. */
    val draft: EventDraft,
    /** CATEGORIES, else the file's X-WR-CALNAME: the calendar it belongs in. */
    val category: String?,
    val color: Int?,
    /** Set on a changed occurrence of a series: the occurrence it replaces. */
    val recurrenceId: Long? = null,
)

/**
 * Reads and writes iCalendar (.ics): VEVENTs, and VTODOs as reminders, with
 * RRULE, EXDATE and VALARM. Enough for Fossify Calendar's exports and most
 * others; time zones go by IANA name (TZID), without VTIMEZONE blocks.
 */
internal object Ics {
    private const val DAY_MS = 86_400_000L
    private val DATE = DateTimeFormatter.BASIC_ISO_DATE
    private val LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private val DURATION = Regex("""^([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$""")

    private class Prop(val name: String, val params: Map<String, String>, val value: String)

    private class Comp(val name: String) {
        val props = mutableListOf<Prop>()
        val children = mutableListOf<Comp>()
        fun first(n: String) = props.firstOrNull { it.name == n }
        fun all(n: String) = props.filter { it.name == n }
    }

    /** A DTSTART-like value: a whole day, or a moment and the zone its wall clock is in. */
    private sealed interface When {
        data class Day(val date: LocalDate) : When
        data class At(val instant: Instant, val zone: ZoneId) : When
    }

    fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): List<IcsItem> {
        val root = Comp("")
        val stack = ArrayDeque(listOf(root))
        // Unfold: a line starting with a space or tab continues the one before.
        text.replace("\r\n", "\n").replace('\r', '\n').replace(Regex("\n[ \t]"), "").lineSequence().forEach { line ->
            val p = prop(line) ?: return@forEach
            when (p.name) {
                "BEGIN" -> Comp(p.value.uppercase()).also { stack.last().children += it; stack.addLast(it) }
                "END" -> if (stack.size > 1) stack.removeLast()
                else -> stack.last().props += p
            }
        }
        return root.children.filter { it.name == "VCALENDAR" }.flatMap { cal ->
            val calName = cal.first("X-WR-CALNAME")?.value?.let(::unescape)?.takeIf { it.isNotBlank() }
            val calColor = (cal.first("X-APPLE-CALENDAR-COLOR") ?: cal.first("COLOR"))?.value?.let(::hexColor)
            cal.children.mapNotNull { c ->
                when (c.name) {
                    "VEVENT", "VTODO" -> runCatching { item(c, zone, calName, calColor) }.getOrNull()
                    else -> null
                }
            }
        }
    }

    private fun item(c: Comp, zone: ZoneId, calName: String?, calColor: Int?): IcsItem? {
        val status = c.first("STATUS")?.value?.uppercase()
        if (status == "CANCELLED") return null
        val todo = c.name == "VTODO"
        if (todo && (status == "COMPLETED" || c.first("COMPLETED") != null)) return null
        val startProp = c.first("DTSTART") ?: (if (todo) c.first("DUE") else null) ?: return null
        val start = time(startProp, zone) ?: return null
        val startMs = millis(start)
        val alarms = c.children.filter { it.name == "VALARM" && it.first("ACTION")?.value?.uppercase() != "EMAIL" }

        val draft: EventDraft
        if (todo) {
            // A task is a reminder: at its time, or on its day at its first alarm (Fossify's "9:00 on the day").
            val at = when (start) {
                is When.At -> start
                is When.Day -> {
                    val midnight = start.date.atStartOfDay(zone).toInstant()
                    val first = alarms.mapNotNull { minutesBefore(it, midnight.toEpochMilli(), midnight.toEpochMilli()) }
                        .filter { it in -1439..0 }.maxOrNull()
                    When.At(midnight.plusSeconds(-60L * (first ?: -9 * 60)), zone)
                }
            }
            val ms = millis(at)
            val extra = if (start is When.At) alarms.mapNotNull { minutesBefore(it, ms, ms) } else emptyList()
            draft = EventDraft(
                calendarId = -1, title = "", allDay = false, startMillis = ms, endMillis = ms, timeZone = at.zone.id,
                reminders = (listOf(0) + extra).filter { it in -1440..MAX_ALERT_MINUTES }.distinct().sorted(),
            )
        } else {
            val allDay = start is When.Day
            val endMs = c.first("DTEND")?.let { time(it, zone) }?.let { millis(it) }
                ?: c.first("DURATION")?.value?.let { duration(it) }?.let { startMs + it.toMillis() }
                ?: (if (allDay) startMs + DAY_MS else startMs)
            draft = EventDraft(
                calendarId = -1, title = "", allDay = allDay,
                startMillis = startMs,
                endMillis = endMs.coerceAtLeast(if (allDay) startMs + DAY_MS else startMs),
                timeZone = if (start is When.At) start.zone.id else "UTC",
                reminders = alarms.mapNotNull { minutesBefore(it, startMs, endMs) }
                    .filter { it in -1440..MAX_ALERT_MINUTES }.distinct().sorted(),
            )
        }
        val rrule = c.first("RRULE")?.value?.removePrefix("RRULE:")?.takeIf { it.isNotBlank() }
        val exdates = c.all("EXDATE").flatMap { p ->
            p.value.split(',').mapNotNull { v -> time(Prop(p.name, p.params, v.trim()), zone)?.let { instantOf(it, start, draft.allDay) } }
        }
        val recurrenceId = c.first("RECURRENCE-ID")?.let { time(it, zone) }?.let { instantOf(it, start, draft.allDay) }
        return IcsItem(
            draft = draft.copy(
                title = c.first("SUMMARY")?.value?.let(::unescape).orEmpty(),
                location = c.first("LOCATION")?.value?.let(::unescape)?.takeIf { it.isNotBlank() },
                description = c.first("DESCRIPTION")?.value?.let(::unescape)?.takeIf { it.isNotBlank() },
                rrule = rrule.takeIf { recurrenceId == null },
                exdates = if (rrule != null) exdates.sorted() else emptyList(),
                uid = c.first("UID")?.value?.takeIf { it.isNotBlank() },
            ),
            category = c.first("CATEGORIES")?.value?.let { splitList(it).firstOrNull() }?.let(::unescape)?.takeIf { it.isNotBlank() } ?: calName,
            color = c.first("X-FOSSIFY-CATEGORY-COLOR")?.value?.toIntOrNull() ?: c.first("COLOR")?.value?.let(::hexColor) ?: calColor,
            recurrenceId = recurrenceId,
        )
    }

    /** An EXDATE or RECURRENCE-ID as the begin of an occurrence of an event starting at [start]. */
    private fun instantOf(w: When, start: When, allDay: Boolean): Long = when {
        w is When.Day && !allDay && start is When.At ->
            // A date-only EXDATE on a timed series: that day, at the series' time.
            LocalDateTime.of(w.date, start.instant.atZone(start.zone).toLocalTime()).atZone(start.zone).toInstant().toEpochMilli()
        else -> millis(w)
    }

    private fun millis(w: When): Long = when (w) {
        is When.Day -> w.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        is When.At -> w.instant.toEpochMilli()
    }

    /** VALARM's TRIGGER as minutes before the start (negative: after). */
    private fun minutesBefore(alarm: Comp, startMs: Long, endMs: Long): Int? {
        val t = alarm.first("TRIGGER") ?: return null
        if (t.params["VALUE"]?.uppercase() == "DATE-TIME") {
            val at = runCatching { Instant.from(UTC.parse(t.value)) }.getOrNull() ?: return null
            return ((startMs - at.toEpochMilli()) / 60_000).toInt()
        }
        val d = duration(t.value) ?: return null
        val from = if (t.params["RELATED"]?.uppercase() == "END") endMs else startMs
        return ((startMs - (from + d.toMillis())) / 60_000).toInt()
    }

    private fun duration(v: String): Duration? {
        val m = DURATION.find(v.trim().uppercase()) ?: return null
        val (sign, w, d, h, min, s) = m.destructured
        val total = Duration.ofDays((w.toLongOrNull() ?: 0) * 7 + (d.toLongOrNull() ?: 0))
            .plusHours(h.toLongOrNull() ?: 0).plusMinutes(min.toLongOrNull() ?: 0).plusSeconds(s.toLongOrNull() ?: 0)
        return if (sign == "-") total.negated() else total
    }

    private fun time(p: Prop, zone: ZoneId): When? = runCatching {
        val v = p.value.trim()
        if (p.params["VALUE"]?.uppercase() == "DATE" || v.length == 8) return@runCatching When.Day(LocalDate.parse(v.take(8), DATE))
        val local = LocalDateTime.parse(v.removeSuffix("Z").padEnd(15, '0').take(15), LOCAL)
        when {
            v.endsWith("Z") -> When.At(local.toInstant(ZoneOffset.UTC), zone)
            p.params["TZID"] != null -> {
                val z = runCatching { ZoneId.of(p.params.getValue("TZID").trim('"').removePrefix("/")) }.getOrDefault(zone)
                When.At(local.atZone(z).toInstant(), z)
            }
            else -> When.At(local.atZone(zone).toInstant(), zone)
        }
    }.getOrNull()

    /** "NAME;PARAM=x;P2="a:b":value", minding quoted colons. */
    private fun prop(line: String): Prop? {
        if (line.isBlank()) return null
        var quoted = false
        var colon = -1
        for ((i, ch) in line.withIndex()) {
            if (ch == '"') quoted = !quoted
            else if (ch == ':' && !quoted) { colon = i; break }
        }
        if (colon < 0) return null
        val head = line.substring(0, colon).split(';')
        val params = head.drop(1).mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].uppercase() to it[1] } }.toMap()
        return Prop(head[0].trim().uppercase(), params, line.substring(colon + 1))
    }

    private fun splitList(v: String): List<String> = v.split(Regex("""(?<!\\),""")).map { it.trim() }

    private fun unescape(v: String): String = buildString {
        var i = 0
        while (i < v.length) {
            val ch = v[i]
            if (ch == '\\' && i + 1 < v.length) {
                when (val n = v[i + 1]) { 'n', 'N' -> append('\n'); else -> append(n) }
                i += 2
            } else { append(ch); i++ }
        }
    }

    private fun escape(v: String): String =
        v.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\n").replace("\n", "\\n")

    private fun hexColor(v: String): Int? =
        v.trim().removePrefix("#").takeIf { it.length == 6 || it.length == 8 }?.toLongOrNull(16)
            ?.let { (if (v.trim().removePrefix("#").length == 6) 0xFF000000 or it else it).toInt() }

    // ---- writing ----

    /** Every event, each tagged with its calendar as CATEGORIES (and its colour the way Fossify reads it). */
    fun write(cals: List<Cal>, events: List<EventDraft>, now: Instant = Instant.now()): String {
        val byId = cals.associateBy { it.id }
        val out = StringBuilder()
        fun line(s: String) { fold(s, out) }
        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//d3spr//Darkfield Calendar//EN")
        line("CALSCALE:GREGORIAN")
        events.forEach { e ->
            val cal = byId[e.calendarId]
            line("BEGIN:VEVENT")
            line("UID:${e.uid ?: "${e.startMillis}-${e.title.hashCode()}@darkfield"}")
            line("DTSTAMP:${UTC.format(now)}")
            line("SUMMARY:${escape(e.title)}")
            if (cal != null) {
                line("CATEGORIES:${escape(cal.name)}")
                line("X-FOSSIFY-CATEGORY-COLOR:${cal.color}")
            }
            line("DTSTART${stamp(e, e.startMillis)}")
            if (!e.moment) line("DTEND${stamp(e, e.endMillis)}")
            e.rrule?.let { line("RRULE:$it") }
            e.exdates.forEach { line("EXDATE${stamp(e, it)}") }
            e.location?.let { line("LOCATION:${escape(it)}") }
            e.description?.let { line("DESCRIPTION:${escape(it)}") }
            e.reminders.forEach { m ->
                line("BEGIN:VALARM")
                line("ACTION:DISPLAY")
                line("DESCRIPTION:Reminder")
                line("TRIGGER:${if (m >= 0) "-" else ""}PT${kotlin.math.abs(m)}M")
                line("END:VALARM")
            }
            line("END:VEVENT")
        }
        line("END:VCALENDAR")
        return out.toString()
    }

    /** ";VALUE=DATE:20261120", ";TZID=America/Chicago:20261120T090000" or ":20261120T150000Z". */
    private fun stamp(e: EventDraft, ms: Long): String {
        val at = Instant.ofEpochMilli(ms)
        if (e.allDay) return ";VALUE=DATE:${DATE.format(at.atZone(ZoneOffset.UTC))}"
        val zone = runCatching { ZoneId.of(e.timeZone) }.getOrNull()
        return if (zone == null || zone.normalized() == ZoneOffset.UTC) ":${UTC.format(at)}"
        else ";TZID=${zone.id}:${LOCAL.format(at.atZone(zone))}"
    }

    /** Lines of at most 75 bytes, continued with a leading space, CRLF-ended. */
    private fun fold(s: String, out: StringBuilder) {
        var bytes = 0
        s.codePoints().forEach { cp ->
            val n = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            if (bytes + n > 75) { out.append("\r\n "); bytes = 1 }
            out.appendCodePoint(cp); bytes += n
        }
        out.append("\r\n")
    }
}
