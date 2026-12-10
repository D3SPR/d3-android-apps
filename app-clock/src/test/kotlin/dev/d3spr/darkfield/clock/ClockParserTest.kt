package dev.d3spr.darkfield.clock

import dev.d3spr.darkfield.clock.data.DAILY
import dev.d3spr.darkfield.clock.data.WEEKDAYS
import dev.d3spr.darkfield.clock.data.WEEKENDS
import dev.d3spr.darkfield.clock.parse.ClockParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ClockParserTest {
    // Tuesday 20 Oct 2026, 20:41:10
    private val now = LocalDateTime.of(2026, 10, 20, 20, 41, 10)
    private fun alarm(s: String) = ClockParser.alarm(s, now)

    @Test fun `time, days and a label`() {
        val a = alarm("7:30 weekdays wake up")
        assertEquals(7, a.hour); assertEquals(30, a.minute)
        assertEquals(WEEKDAYS, a.days)
        assertEquals("wake up", a.label)
        assertNull(a.date)
    }

    @Test fun `am, pm and compact times`() {
        assertEquals(6 to 0, alarm("6am").let { it.hour to it.minute })
        assertEquals(18 to 15, alarm("6:15 pm").let { it.hour to it.minute })
        assertEquals(0 to 0, alarm("12am").let { it.hour to it.minute })
        assertEquals(7 to 30, alarm("0730").let { it.hour to it.minute })
        assertEquals(19 to 30, alarm("19.30").let { it.hour to it.minute })
        assertEquals(12 to 0, alarm("noon lunch").let { it.hour to it.minute })
    }

    @Test fun `a bare hour is the morning, and only counts when nothing clearer is there`() {
        assertEquals(7, alarm("gym at 7").hour)
        assertEquals("gym", alarm("gym at 7").label)
        val pills = alarm("2 pills 8am")
        assertEquals(8, pills.hour)
        assertEquals("2 pills", pills.label)
        assertEquals(22, alarm("tonight 10").hour)
    }

    @Test fun `day names, ranges and every day`() {
        assertEquals(0b0010101, alarm("6 mon wed fri").days)
        assertEquals(WEEKDAYS, alarm("6 mon-fri").days)
        assertEquals(WEEKENDS, alarm("9 sat-sun").days)
        assertEquals(DAILY, alarm("6:30 every day").days)
        assertEquals(0b0000001, alarm("7 every monday").days)
        assertEquals("", alarm("7 every monday").label)
    }

    @Test fun `tomorrow pins a one-off`() {
        val a = alarm("6am tomorrow")
        assertEquals(LocalDate.of(2026, 10, 21), a.date)
        assertTrue(a.complete)
    }

    @Test fun `in twenty minutes`() {
        val a = alarm("nap in 20m")
        assertEquals(21 to 1, a.hour to a.minute)
        assertEquals(LocalDate.of(2026, 10, 20), a.date)
        assertEquals("nap", a.label)
        assertEquals(22 to 11, alarm("in 1 hour 30 min").let { it.hour to it.minute })
        assertEquals(LocalDate.of(2026, 10, 21), alarm("in 4h").date)
    }

    @Test fun `today at a time already gone is flagged`() {
        val a = alarm("today 9am")
        assertTrue(a.passed)
        assertFalse(a.complete)
    }

    @Test fun `no time yet`() {
        val a = alarm("wake up")
        assertNull(a.hour)
        assertFalse(a.complete)
    }

    @Test fun `spans cover what was understood`() {
        val text = "7:30 weekdays wake up"
        val covered = alarm(text).spans.joinToString("|") { text.substring(it.start, it.end) }
        assertEquals("7:30|weekdays", covered)
    }

    @Test fun `timer lengths`() {
        assertEquals(240 to "tea", ClockParser.timer("tea 4m").let { it.seconds to it.label })
        assertEquals(240 to "tea", ClockParser.timer("tea for 4 min").let { it.seconds to it.label })
        assertEquals(5400, ClockParser.timer("1h30 roast").seconds)
        assertEquals(5400, ClockParser.timer("1 hour 30 minutes").seconds)
        assertEquals(150, ClockParser.timer("2:30").seconds)
        assertEquals(90, ClockParser.timer("90 sec").seconds)
        assertEquals(1800, ClockParser.timer("half an hour").seconds)
        assertEquals(540 to "eggs", ClockParser.timer("eggs 9").let { it.seconds to it.label })
        assertEquals(0, ClockParser.timer("pasta").seconds)
    }
}
