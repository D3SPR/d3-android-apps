package dev.d3spr.darkfield.calendar.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** The furthest ahead an alert can be, in minutes: four weeks. Reminders look this far ahead. */
const val MAX_ALERT_MINUTES = 4 * 7 * 24 * 60

/** One of the app's own calendars: a name and an ARGB colour. */
data class Cal(
    val id: Long,
    val name: String,
    val color: Int,
)

/**
 * One occurrence of an event in a window: a repeating event shows up once
 * per day it lands on. [begin] and [end] are instants; an all-day
 * occurrence is stored in UTC, so use [firstDay]/[lastDay] for those.
 */
data class Occurrence(
    val instanceId: Long,
    val eventId: Long,
    val calendarId: Long,
    val title: String,
    val begin: Instant,
    val end: Instant,
    val allDay: Boolean,
    val location: String?,
    val color: Int,
    val rrule: String?,
    val timeZone: String?,
    /** Minutes before [begin] to remind; negative is after (an all-day event's "on the day at 9:00"). */
    val reminders: List<Int> = emptyList(),
) {
    val repeats: Boolean get() = !rrule.isNullOrEmpty()

    /** A reminder: one moment, no length. */
    val moment: Boolean get() = !allDay && end == begin

    /** The first local day this touches. */
    fun firstDay(zone: ZoneId): LocalDate =
        if (allDay) begin.atZone(ZoneOffset.UTC).toLocalDate() else begin.atZone(zone).toLocalDate()

    /** The last local day this touches (inclusive). */
    fun lastDay(zone: ZoneId): LocalDate {
        if (allDay) return end.atZone(ZoneOffset.UTC).toLocalDate().minusDays(1).coerceAtLeast(firstDay(zone))
        // An event ending at midnight doesn't spill into the next day.
        val last = end.minusMillis(1).atZone(zone).toLocalDate()
        return if (last.isBefore(firstDay(zone))) firstDay(zone) else last
    }

    fun touches(day: LocalDate, zone: ZoneId): Boolean = !day.isBefore(firstDay(zone)) && !day.isAfter(lastDay(zone))
}

/**
 * Everything the form edits, for a new or existing event. Timed events
 * carry instants and their own [timeZone]; all-day events carry dates.
 */
@Serializable
data class EventDraft(
    val calendarId: Long,
    val title: String,
    val allDay: Boolean,
    /** Epoch millis; for all-day, UTC midnight of the first day. */
    val startMillis: Long,
    /** Exclusive; for all-day, UTC midnight of the day after the last. */
    val endMillis: Long,
    val timeZone: String,
    val rrule: String? = null,
    val location: String? = null,
    val description: String? = null,
    val reminders: List<Int> = emptyList(),
    /** Occurrence begins (epoch millis) removed from the series. */
    val exdates: List<Long> = emptyList(),
    /** The iCalendar UID, so importing the same file twice doesn't double up; set on insert. */
    val uid: String? = null,
) {
    /** A reminder: one moment, no length. */
    val moment: Boolean get() = !allDay && endMillis == startMillis
}

/** Which occurrences of a repeating event an edit or delete touches. */
enum class Scope { THIS, ALL }
