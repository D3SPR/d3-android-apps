package dev.d3spr.darkfield.calendar.data

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * The slice of RFC 5545 RRULE the app writes and imports: FREQ (daily,
 * weekly, monthly, yearly), INTERVAL, COUNT, UNTIL, BYDAY and, for monthly,
 * BYMONTHDAY. Other parts are ignored. Weeks start on Monday, as the RFC's
 * default WKST does.
 */
internal data class Rule(
    val freq: Freq,
    val interval: Int = 1,
    val count: Int? = null,
    /** UNTIL as a date: occurrences on or before this local day. */
    val untilDate: LocalDate? = null,
    /** UNTIL as a time: occurrences beginning at or before this instant. */
    val untilTime: Instant? = null,
    /** (ordinal, day): ordinal 0 is every such day; 2 the second; -1 the last. */
    val byDay: List<Pair<Int, DayOfWeek>> = emptyList(),
    val byMonthDay: List<Int> = emptyList(),
) {
    enum class Freq { DAILY, WEEKLY, MONTHLY, YEARLY }

    /** Repeats for ever, so it has no last occurrence. */
    val endless: Boolean get() = count == null && untilDate == null && untilTime == null

    companion object {
        private val DAYS = mapOf(
            "MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY, "TH" to DayOfWeek.THURSDAY,
            "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY, "SU" to DayOfWeek.SUNDAY,
        )
        private val UTC_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
        private val FLOATING = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        private val DATE = DateTimeFormatter.BASIC_ISO_DATE

        /** Null when there's no FREQ this understands. [zone] reads a floating UNTIL. */
        fun parse(rrule: String?, zone: ZoneId): Rule? {
            if (rrule.isNullOrBlank()) return null
            val parts = rrule.removePrefix("RRULE:").split(';').mapNotNull { p ->
                p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().uppercase() to it[1].trim().uppercase() }
            }.toMap()
            val freq = parts["FREQ"]?.let { f -> Freq.entries.firstOrNull { it.name == f } } ?: return null
            var untilDate: LocalDate? = null
            var untilTime: Instant? = null
            parts["UNTIL"]?.let { u ->
                runCatching {
                    when {
                        u.endsWith("Z") -> untilTime = LocalDateTime.parse(u, UTC_TIME).toInstant(ZoneOffset.UTC)
                        'T' in u -> untilTime = LocalDateTime.parse(u, FLOATING).atZone(zone).toInstant()
                        else -> untilDate = LocalDate.parse(u, DATE)
                    }
                }
            }
            val byDay = parts["BYDAY"]?.split(',')?.mapNotNull { d ->
                val day = DAYS[d.takeLast(2)] ?: return@mapNotNull null
                val ord = d.dropLast(2).ifEmpty { "0" }.removePrefix("+").toIntOrNull() ?: return@mapNotNull null
                ord to day
            }.orEmpty()
            return Rule(
                freq = freq,
                interval = parts["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                count = parts["COUNT"]?.toIntOrNull()?.coerceAtLeast(1),
                untilDate = untilDate,
                untilTime = untilTime,
                byDay = byDay,
                byMonthDay = parts["BYMONTHDAY"]?.split(',')?.mapNotNull { it.toIntOrNull() }?.filter { it != 0 }.orEmpty(),
            )
        }
    }
}

/** One occurrence's begin and (exclusive) end, in epoch millis. */
internal data class Span(val begin: Long, val end: Long)

/**
 * Expands a series. Timed events repeat at the same wall-clock time in their
 * own zone, so 9:30 stays 9:30 across a DST change; all-day events repeat
 * in UTC, where they're stored. The first occurrence is always the event's
 * own start, as the RFC has it.
 */
internal class Series(
    startMillis: Long,
    endMillis: Long,
    private val allDay: Boolean,
    timeZone: String?,
    private val rule: Rule,
) {
    private val zone: ZoneId = if (allDay) ZoneOffset.UTC else runCatching { ZoneId.of(timeZone) }.getOrDefault(ZoneId.systemDefault())
    private val start: LocalDateTime = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDateTime()
    private val time: LocalTime = start.toLocalTime()
    private val length: Duration = Duration.ofMillis((endMillis - startMillis).coerceAtLeast(0))
    private val lengthDays: Long = if (allDay) ((endMillis - startMillis) / DAY_MS).coerceAtLeast(1) else 0

    /** Occurrences overlapping `[from, to)`, minus [exdates] (occurrence begins, epoch millis). */
    fun between(from: Instant, to: Instant, exdates: Set<Long> = emptySet()): List<Span> {
        val fromMs = from.toEpochMilli()
        val toMs = to.toEpochMilli()
        // Without a COUNT nothing before the window matters, so jump to just before it.
        val skip = if (rule.count == null) periodsBefore(from) else 0L
        val out = ArrayList<Span>()
        walk(skip) { s ->
            if (s.begin >= toMs) return@walk false
            if ((s.end > fromMs || s.begin >= fromMs) && s.begin !in exdates) out += s
            true
        }
        return out
    }

    /** The end of the last occurrence, or null if the series never ends. */
    fun lastEnd(): Long? {
        if (rule.endless) return null
        var last: Long? = null
        var n = 0
        walk(0) { s -> last = s.end; ++n < MAX_OCCURRENCES }
        return last
    }

    /** Calls [each] with every occurrence in order until it returns false or the series ends. */
    private inline fun walk(skip: Long, each: (Span) -> Boolean) {
        val first = start.toLocalDate()
        var emitted = 0
        if (skip == 0L) {
            if (!each(span(first))) return
            emitted++
            if (rule.count != null && emitted >= rule.count) return
        }
        var p = skip
        while (p < skip + MAX_PERIODS) {
            for (day in datesIn(p)) {
                if (!day.isAfter(first)) continue
                if (rule.untilDate != null && day.isAfter(rule.untilDate)) return
                val s = span(day)
                if (rule.untilTime != null && s.begin > rule.untilTime.toEpochMilli()) return
                if (!each(s)) return
                emitted++
                if (rule.count != null && emitted >= rule.count) return
            }
            p++
        }
    }

    private fun span(day: LocalDate): Span = if (allDay) {
        val b = day.toEpochDay() * DAY_MS
        Span(b, b + lengthDays * DAY_MS)
    } else {
        val b = LocalDateTime.of(day, time).atZone(zone).toInstant()
        Span(b.toEpochMilli(), b.plus(length).toEpochMilli())
    }

    /** Whole periods that end before [from], less one for safety and the event's own length. */
    private fun periodsBefore(from: Instant): Long {
        val target = from.atZone(zone).toLocalDate().minusDays(lengthDays + length.toDays() + 2)
        val first = start.toLocalDate()
        if (!target.isAfter(first)) return 0
        val units = when (rule.freq) {
            Rule.Freq.DAILY -> ChronoUnit.DAYS.between(first, target)
            Rule.Freq.WEEKLY -> ChronoUnit.WEEKS.between(monday(first), monday(target))
            Rule.Freq.MONTHLY -> ChronoUnit.MONTHS.between(YearMonth.from(first), YearMonth.from(target))
            Rule.Freq.YEARLY -> (target.year - first.year).toLong()
        }
        return (units / rule.interval - 1).coerceAtLeast(0)
    }

    /** The candidate days in period [p], in order; some may not exist (the 31st) and are left out. */
    private fun datesIn(p: Long): List<LocalDate> {
        val first = start.toLocalDate()
        val step = p * rule.interval
        return when (rule.freq) {
            Rule.Freq.DAILY -> {
                val d = first.plusDays(step)
                if (rule.byDay.isEmpty() || rule.byDay.any { it.second == d.dayOfWeek }) listOf(d) else emptyList()
            }
            Rule.Freq.WEEKLY -> {
                val mon = monday(first).plusWeeks(step)
                val days = rule.byDay.map { it.second }.ifEmpty { listOf(first.dayOfWeek) }
                days.distinct().sorted().map { mon.plusDays((it.value - 1).toLong()) }
            }
            Rule.Freq.MONTHLY -> monthDays(YearMonth.from(first).plusMonths(step))
            Rule.Freq.YEARLY -> {
                val y = first.year + step
                if (y > 9999) emptyList()
                else YearMonth.of(y.toInt(), first.month).let { ym ->
                    if (first.dayOfMonth <= ym.lengthOfMonth()) listOf(ym.atDay(first.dayOfMonth)) else emptyList()
                }
            }
        }
    }

    private fun monthDays(ym: YearMonth): List<LocalDate> {
        val len = ym.lengthOfMonth()
        val byMonthDay = rule.byMonthDay.mapNotNull { n ->
            val d = if (n > 0) n else len + n + 1
            d.takeIf { it in 1..len }
        }.toSet()
        val byDay = rule.byDay.flatMap { (ord, dow) ->
            val all = generateSequence(ym.atDay(1).with(TemporalAdjusters.nextOrSame(dow))) { it.plusWeeks(1) }
                .takeWhile { YearMonth.from(it) == ym }.toList()
            when {
                ord == 0 -> all
                ord > 0 -> listOfNotNull(all.getOrNull(ord - 1))
                else -> listOfNotNull(all.getOrNull(all.size + ord))
            }
        }.map { it.dayOfMonth }.toSet()
        val days = when {
            byMonthDay.isNotEmpty() && byDay.isNotEmpty() -> byMonthDay intersect byDay
            byMonthDay.isNotEmpty() -> byMonthDay
            byDay.isNotEmpty() -> byDay
            else -> setOfNotNull(start.dayOfMonth.takeIf { it <= len })
        }
        return days.sorted().map { ym.atDay(it) }
    }

    private fun monday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    companion object {
        const val DAY_MS = 86_400_000L
        /** Enough for daily events for 270 years; a guard against rules that never match. */
        private const val MAX_PERIODS = 100_000L
        private const val MAX_OCCURRENCES = 50_000
    }
}
