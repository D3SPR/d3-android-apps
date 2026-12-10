package dev.d3spr.darkfield.clock

import dev.d3spr.darkfield.clock.alarm.Schedule
import dev.d3spr.darkfield.clock.data.Alarm
import dev.d3spr.darkfield.clock.data.WEEKDAYS
import dev.d3spr.darkfield.clock.ui.timeDigitAllowed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private val london = ZoneId.of("Europe/London")
    // Tuesday 20 Oct 2026, 20:41
    private val now = ZonedDateTime.of(2026, 10, 20, 20, 41, 0, 0, london)
    private val weekday = Alarm(id = 1, hour = 7, minute = 30, days = WEEKDAYS)

    @Test fun `repeating alarm rings on the next enabled day`() {
        assertEquals(ZonedDateTime.of(2026, 10, 21, 7, 30, 0, 0, london), Schedule.next(weekday, now))
    }

    @Test fun `friday evening skips the weekend`() {
        val fri = ZonedDateTime.of(2026, 10, 23, 20, 0, 0, 0, london)
        assertEquals(LocalDate.of(2026, 10, 26), Schedule.next(weekday, fri)!!.toLocalDate())
    }

    @Test fun `one-off later today rings today, earlier rings tomorrow`() {
        assertEquals(LocalDate.of(2026, 10, 20), Schedule.next(Alarm(2, 22, 0), now)!!.toLocalDate())
        assertEquals(LocalDate.of(2026, 10, 21), Schedule.next(Alarm(2, 6, 0), now)!!.toLocalDate())
    }

    @Test fun `skip next jumps one occurrence`() {
        val skipped = weekday.copy(skip = Schedule.nextOccurrence(weekday, now).toString())
        assertEquals(LocalDate.of(2026, 10, 22), Schedule.next(skipped, now)!!.toLocalDate())
    }

    @Test fun `a dated one-off waits for its day and is spent after`() {
        val fri = Alarm(4, 6, 0, date = "2026-10-23")
        assertEquals(ZonedDateTime.of(2026, 10, 23, 6, 0, 0, 0, london), Schedule.next(fri, now))
        assertNull(Schedule.next(fri.copy(date = "2026-10-20"), now))
    }

    @Test fun `disabled alarm never rings`() {
        assertNull(Schedule.next(weekday.copy(enabled = false), now))
    }

    @Test fun `a time in the spring-forward gap rings just after it`() {
        val sat = ZonedDateTime.of(2027, 3, 27, 12, 0, 0, 0, london) // clocks go 01:00 -> 02:00 on Sun 28 Mar
        val at = Schedule.next(Alarm(3, 1, 30), sat.plusHours(12))!!
        assertEquals(2, at.hour)
    }

    @Test fun `stale skip is tidied away`() {
        val old = weekday.copy(skip = "2026-10-01")
        assertNull(Schedule.tidy(old, LocalDate.of(2026, 10, 20)).skip)
    }

    @Test fun `keypad only allows real 24-hour times`() {
        assertFalse(timeDigitAllowed("", 3))
        assertFalse(timeDigitAllowed("2", 4))
        assertTrue(timeDigitAllowed("1", 9))
        assertFalse(timeDigitAllowed("07", 6))
    }
}
