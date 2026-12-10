package dev.d3spr.darkfield.calendar.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** "Now" is Tuesday 20 October 2026, 14:05; weeks start on Sunday. */
class QuickParserTest {
    private val now = LocalDateTime.of(2026, 10, 20, 14, 5)
    private val parser = QuickParser()
    private fun p(s: String) = parser.parse(s, now)
    private fun at(mo: Int, d: Int, h: Int, m: Int = 0, y: Int = 2026) = LocalDateTime.of(y, mo, d, h, m)
    private fun day(mo: Int, d: Int, y: Int = 2026) = LocalDateTime.of(y, mo, d, 0, 0)

    @Test fun `the two lines from the spec`() {
        p("dinner fri 7pm").run {
            assertEquals("Dinner", title)
            assertEquals(at(10, 23, 19), start)
            assertEquals(at(10, 23, 20), end)
            assertFalse(allDay)
        }
        p("dentist 3/14 10am 1h").run {
            assertEquals("Dentist", title)
            // March 14 has passed this year, so it's next year's.
            assertEquals(at(3, 14, 10, y = 2027), start)
            assertEquals(at(3, 14, 11, y = 2027), end)
        }
    }

    @Test fun `spans cover what was understood`() {
        val e = p("dinner fri 7pm")
        assertEquals(listOf(Span(7, 10, Part.DATE), Span(11, 14, Part.TIME)), e.spans)
    }

    @Test fun `no day or time is all day today`() {
        p("buy milk").run {
            assertEquals("Buy milk", title)
            assertTrue(allDay)
            assertEquals(day(10, 20), start)
            assertEquals(day(10, 21), end)
            assertFalse(whenGiven)
        }
    }

    @Test fun `a date with no time is all day`() {
        p("rent due nov 1").run {
            assertEquals("Rent due", title)
            assertTrue(allDay)
            assertEquals(day(11, 1), start)
        }
        p("trip fri to sun").run {
            assertEquals("Trip", title)
            assertTrue(allDay)
            assertEquals(day(10, 23), start)
            assertEquals(day(10, 26), end)
        }
        p("conference for 3 days on the 28th").run {
            assertEquals("Conference", title)
            assertEquals(day(10, 28), start)
            assertEquals(day(10, 31), end)
        }
    }

    @Test fun `relative days`() {
        assertEquals(at(10, 21, 9), p("call mom tomorrow 9am").start)
        assertEquals(at(10, 20, 19), p("movie tonight").start)
        assertEquals(at(10, 20, 21, 30), p("movie tonight 9:30pm").start)
        assertEquals(day(10, 23), p("bins in 3 days").start)
        assertEquals(at(10, 20, 16, 5), p("check oven in 2 hours").start)
    }

    @Test fun `weekdays and next`() {
        assertEquals(at(10, 23, 19), p("dinner on friday at 7").start)
        assertEquals(at(10, 30, 19), p("dinner next fri 7pm").start)
        assertEquals(at(10, 23, 19), p("dinner this fri 7pm").start)
        // Today's weekday is today.
        assertEquals(at(10, 20, 18), p("gym tue 6pm").start)
    }

    @Test fun `calendar dates`() {
        assertEquals(day(12, 25), p("xmas dec 25").start)
        assertEquals(day(12, 25), p("xmas 25 december").start)
        assertEquals(day(12, 25), p("xmas 25th dec").start)
        assertEquals(day(1, 2, 2027), p("thing 2027-01-02").start)
        assertEquals(day(3, 14, 2028), p("pi day mar 14 2028").start)
        assertEquals(day(10, 28), p("payday the 28th").start)
        // The 5th has passed this month: next month's.
        assertEquals(day(11, 5), p("payday on the 5th").start)
        assertEquals(day(4, 3, 2027), QuickParser(QuickPrefs(monthFirst = false)).parse("x 3/4", now).start)
    }

    @Test fun `times`() {
        assertEquals(at(10, 21, 9, 30), p("standup 9:30").start) // 09:30 passed today, so tomorrow
        assertEquals(at(10, 20, 19, 30), p("dinner 7:30").start)
        assertEquals(at(10, 21, 7, 30), p("run 07:30").start)
        assertEquals(at(10, 20, 15), p("call at 3").start)
        assertEquals(at(10, 21, 12), p("lunch tomorrow noon").start)
        assertEquals(at(10, 20, 19), p("dinner 7 pm").start)
        assertEquals(at(10, 20, 19), p("dinner 7p.m.").start)
        assertEquals(at(10, 21, 0), p("reset midnight").start)
    }

    @Test fun `time ranges`() {
        p("party sat 7-11pm").run { assertEquals(at(10, 24, 19), start); assertEquals(at(10, 24, 23), end) }
        p("brunch sun 11-1pm").run { assertEquals(at(10, 25, 11), start); assertEquals(at(10, 25, 13), end) }
        p("work fri 9-5").run { assertEquals(at(10, 23, 9), start); assertEquals(at(10, 23, 17), end) }
        p("talk fri 10am-11:30").run { assertEquals(at(10, 23, 10), start); assertEquals(at(10, 23, 11, 30), end) }
        p("gig fri 22:00-01:00").run { assertEquals(at(10, 23, 22), start); assertEquals(at(10, 24, 1), end) }
        p("meeting fri from 2 to 4").run { assertEquals("Meeting", title); assertEquals(at(10, 23, 14), start); assertEquals(at(10, 23, 16), end) }
        p("call fri 3pm until 3:45pm").run { assertEquals(at(10, 23, 15, 45), end) }
    }

    @Test fun `durations`() {
        assertEquals(at(10, 23, 20, 30), p("dinner fri 7pm 90m").end)
        assertEquals(at(10, 23, 20, 30), p("dinner fri 7pm 1h30").end)
        assertEquals(at(10, 23, 20, 30), p("dinner fri 7pm 1.5h").end)
        assertEquals(at(10, 23, 21), p("dinner fri 7pm for 2 hours").end)
        assertEquals(at(10, 23, 20), p("dinner fri 7pm for an hour").end)
        // "a day" is only a duration after "for".
        assertEquals("A day at the beach", p("a day at the beach").title)
    }

    @Test fun `repeats`() {
        p("standup every weekday 9:30am #work").run {
            assertEquals("Standup", title)
            assertEquals("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", rrule)
            assertEquals("work", calendar)
            assertEquals(at(10, 21, 9, 30), start)
        }
        p("climbing every mon and wed 7pm").run {
            assertEquals("Climbing", title)
            assertEquals("FREQ=WEEKLY;BYDAY=MO,WE", rrule)
            assertEquals(at(10, 21, 19), start)
        }
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=FR", p("payday every other fri").rrule)
        assertEquals("FREQ=MONTHLY", p("rent monthly the 1st").rrule)
        assertEquals("FREQ=YEARLY", p("mum bday every year mar 3").rrule)
        assertEquals("FREQ=DAILY", p("meds daily 8am").rrule)
        assertEquals("FREQ=WEEKLY;INTERVAL=3", p("haircut every 3 weeks sat").rrule)
        assertEquals("FREQ=WEEKLY;BYDAY=TU,TH", p("yoga every tue/thu 6pm").rrule)
        assertEquals("FREQ=WEEKLY;BYDAY=SU,SA", p("brunch every weekend").rrule)
    }

    @Test fun `location calendar reminder zone`() {
        p("climbing fri 7pm @ the wall #personal !30m").run {
            assertEquals("Climbing", title)
            assertEquals("the wall", location)
            assertEquals("personal", calendar)
            assertEquals(30, reminderMinutes)
        }
        p("dentist thu 10am remind me 1h before").run {
            assertEquals("Dentist", title)
            assertEquals(60, reminderMinutes)
        }
        p("call nyc fri 3pm est").run {
            assertEquals("Call nyc", title)
            assertEquals(ZoneId.of("America/New_York"), zone)
            assertEquals(at(10, 23, 15), start)
        }
        assertEquals("Lunch at mom's", p("lunch at mom's sat").title)
    }

    @Test fun `ordinary words stay in the title`() {
        assertEquals("I may go to the shop", p("I may go to the shop").title)
        assertEquals("Room 14 inventory", p("room 14 inventory").title)
        assertEquals("Dinner for two", p("dinner for two fri 7pm").title)
        assertNull(p("buy milk").rrule)
        assertTrue(p("trip all day sat").allDay)
    }

    @Test fun `alerts in words`() {
        assertEquals(17, parser.alert("17 minutes before"))
        assertEquals(17, parser.alert("17"))
        assertEquals(17, parser.alert("17m"))
        assertEquals(90, parser.alert("1h30"))
        assertEquals(90, parser.alert("1 hour 30 minutes before"))
        assertEquals(30, parser.alert("half an hour before"))
        assertEquals(2880, parser.alert("2 days"))
        assertEquals(10080, parser.alert("a week before"))
        assertEquals(0, parser.alert("at start"))
        assertEquals(0, parser.alert("At the time"))
        assertNull(parser.alert("banana"))
        assertNull(parser.alert("17 bananas"))
        assertNull(parser.alert(""))
    }

    @Test fun `alerts at a time on the day`() {
        val sixPm = java.time.LocalDateTime.of(2026, 11, 16, 18, 0)
        val allDay = java.time.LocalDateTime.of(2026, 11, 16, 0, 0)
        assertEquals(360, parser.alert("at 12:00", sixPm))
        assertEquals(510, parser.alert("09:30", sixPm))
        assertEquals(480, parser.alert("at 10am", sixPm))
        assertEquals(60, parser.alert("on the day at 5", sixPm))
        assertEquals(-570, parser.alert("09:30", allDay))
        assertEquals(-720, parser.alert("at 12:00", allDay))
        // Words still mean minutes before, and "at start" is still the start.
        assertEquals(12, parser.alert("12", sixPm))
        assertEquals(0, parser.alert("at start", sixPm))
        assertEquals(90, parser.alert("1h30", sixPm))
        // No event to hang it on: a time isn't an alert.
        assertNull(parser.alert("09:30"))
        assertNull(parser.alert("at 25:00", sixPm))
    }

    @Test fun `remind me with at or a bare clock time`() {
        for (line in listOf("remind me to call mum at 16:00", "remind me to call mum 16:00")) p(line).run {
            assertEquals("Call mum", title)
            assertTrue(moment)
            assertEquals(LocalDateTime.of(2026, 10, 20, 16, 0), start)
        }
        // 09:30 has passed at 14:05, so it's tomorrow's.
        assertEquals(LocalDateTime.of(2026, 10, 21, 9, 30), p("remind me to stretch 09:30").start)
    }

    @Test fun `remind me to is a reminder with no length`() {
        p("remind me to call mum at 5pm").run {
            assertEquals("Call mum", title)
            assertTrue(moment)
            assertFalse(allDay)
            assertEquals(at(10, 20, 17), start)
            assertEquals(start, end)
        }
        // Without a time there's nothing to ping at, so it stays an all-day note.
        p("remind me to buy milk fri").run {
            assertFalse(moment)
            assertTrue(allDay)
        }
        // "remind me 10 min before" is still an alert on an event.
        p("dentist fri 3pm remind me 10 min before").run {
            assertFalse(moment)
            assertEquals(10, reminderMinutes)
        }
    }
}
