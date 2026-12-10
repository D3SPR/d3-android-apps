package dev.d3spr.darkfield.calendar.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

class IcsTest {
    private val chicago = ZoneId.of("America/Chicago")

    /** Shaped like a Fossify Calendar export: CRLF, a category with a colour, a task. */
    private val fossify = listOf(
        "BEGIN:VCALENDAR", "PRODID:-//Fossify//NONSGML Event Calendar//EN", "VERSION:2.0",
        "BEGIN:VEVENT", "SUMMARY:Board meeting", "UID:aaa111", "X-FOSSIFY-CATEGORY-COLOR:-8704358", "CATEGORIES:Club",
        "DTSTART:20270305T160000Z", "DTEND:20270305T190000Z", "STATUS:CONFIRMED",
        "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-P7DT0H0M0S", "END:VALARM",
        "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-P14DT0H0M0S", "END:VALARM",
        "END:VEVENT",
        "BEGIN:VEVENT", "SUMMARY:Shift", "UID:bbb222", "CATEGORIES:Club",
        "DTSTART;VALUE=DATE:20261120", "DTEND;VALUE=DATE:20261121",
        "BEGIN:VALARM", "DESCRIPTION:Reminder", "ACTION:DISPLAY", "TRIGGER:-P3DT0H0M0S", "END:VALARM",
        "END:VEVENT",
        "BEGIN:VTODO", "SUMMARY:Read chapter", "UID:ccc333", "CATEGORIES:Club",
        "DTSTART;VALUE=DATE:20261108",
        "BEGIN:VALARM", "DESCRIPTION:Reminder", "ACTION:DISPLAY", "TRIGGER:P0DT9H0M0S", "END:VALARM",
        "END:VTODO",
        "END:VCALENDAR",
    ).joinToString("\r\n")

    @Test fun readsFossify() {
        val items = Ics.parse(fossify, chicago)
        assertEquals(3, items.size)

        val meeting = items[0]
        assertEquals("Board meeting", meeting.draft.title)
        assertEquals("Club", meeting.category)
        assertEquals(-8704358, meeting.color)
        assertEquals("aaa111", meeting.draft.uid)
        assertFalse(meeting.draft.allDay)
        assertEquals(Instant.parse("2027-03-05T16:00:00Z").toEpochMilli(), meeting.draft.startMillis)
        assertEquals(3 * 3_600_000L, meeting.draft.endMillis - meeting.draft.startMillis)
        assertEquals(chicago.id, meeting.draft.timeZone)
        assertEquals(listOf(7 * 1440, 14 * 1440), meeting.draft.reminders)

        val shift = items[1].draft
        assertTrue(shift.allDay)
        assertEquals(LocalDate.of(2026, 11, 20), Instant.ofEpochMilli(shift.startMillis).atZone(ZoneOffset.UTC).toLocalDate())
        assertEquals(86_400_000L, shift.endMillis - shift.startMillis)
        assertEquals(listOf(3 * 1440), shift.reminders)

        // The task is a reminder at 9:00 that day, its alarm's time.
        val task = items[2].draft
        assertTrue(task.moment)
        assertEquals(LocalDateTime.of(2026, 11, 8, 9, 0), Instant.ofEpochMilli(task.startMillis).atZone(chicago).toLocalDateTime())
        assertEquals(listOf(0), task.reminders)
    }

    @Test fun foldedLinesEscapesAndTzid() {
        val text = listOf(
            "BEGIN:VCALENDAR", "X-WR-CALNAME:Work", "BEGIN:VEVENT", "UID:x",
            "SUMMARY:Lunch\\, then a long", "  walk", "DESCRIPTION:line one\\nline two",
            "DTSTART;TZID=Europe/London:20261023T093000", "DURATION:PT45M",
            "RRULE:FREQ=WEEKLY;BYDAY=FR", "EXDATE;TZID=Europe/London:20261030T093000",
            "BEGIN:VALARM", "TRIGGER;RELATED=END:-PT5M", "END:VALARM",
            "END:VEVENT", "END:VCALENDAR",
        ).joinToString("\n")
        val e = Ics.parse(text, chicago).single()
        assertEquals("Lunch, then a long walk", e.draft.title)
        assertEquals("line one\nline two", e.draft.description)
        assertEquals("Work", e.category)
        assertEquals("Europe/London", e.draft.timeZone)
        assertEquals(45 * 60_000L, e.draft.endMillis - e.draft.startMillis)
        assertEquals("FREQ=WEEKLY;BYDAY=FR", e.draft.rrule)
        val ex = LocalDateTime.of(2026, 10, 30, 9, 30).atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        assertEquals(listOf(ex), e.draft.exdates)
        // Five minutes before the end of a 45-minute event is 40 minutes after it starts.
        assertEquals(listOf(-40), e.draft.reminders)
    }

    @Test fun skipsCancelledAndDone() {
        val text = listOf(
            "BEGIN:VCALENDAR",
            "BEGIN:VEVENT", "UID:a", "STATUS:CANCELLED", "DTSTART:20261023T093000Z", "END:VEVENT",
            "BEGIN:VTODO", "UID:b", "STATUS:COMPLETED", "DTSTART:20261023T093000Z", "END:VTODO",
            "END:VCALENDAR",
        ).joinToString("\r\n")
        assertTrue(Ics.parse(text, chicago).isEmpty())
    }

    @Test fun roundTrip() {
        val cals = listOf(Cal(1, "Work; stuff", 0xFF8EC5FF.toInt()), Cal(2, "Home", 0xFFC9A6FF.toInt()))
        val nine = LocalDateTime.of(2026, 10, 19, 9, 30).atZone(chicago).toInstant().toEpochMilli()
        val day = LocalDate.of(2026, 12, 25).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val events = listOf(
            EventDraft(1, "Standup, daily", false, nine, nine + 1_800_000, chicago.id, "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
                location = "Room 4", description = "Notes\nover lines", reminders = listOf(0, 17),
                exdates = listOf(nine + 86_400_000), uid = "s1@darkfield"),
            EventDraft(2, "Holiday", true, day, day + 2 * 86_400_000, "UTC", reminders = listOf(-540), uid = "h1@darkfield"),
            EventDraft(2, "Take the bins out " + "x".repeat(80), false, nine, nine, chicago.id, reminders = listOf(0), uid = "r1@darkfield"),
        )
        val text = Ics.write(cals, events)
        assertTrue(text.lines().all { it.removeSuffix("\r").toByteArray().size <= 75 })
        val back = Ics.parse(text, ZoneOffset.UTC)
        assertEquals(events.map { it.copy(calendarId = -1) }, back.map { it.draft })
        assertEquals(listOf("Work; stuff", "Home", "Home"), back.map { it.category })
        assertEquals(cals[0].color, back[0].color)
        assertNull(back[0].recurrenceId)
        assertEquals(LocalTime.of(9, 30), Instant.ofEpochMilli(back[0].draft.startMillis).atZone(chicago).toLocalTime())
    }
}
