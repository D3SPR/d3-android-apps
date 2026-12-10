package dev.d3spr.darkfield.calendar.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

class RecurrenceTest {
    private val london = ZoneId.of("Europe/London")

    private fun at(date: String, time: String = "09:30") = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time)).atZone(london).toInstant().toEpochMilli()
    private fun series(start: Long, minutes: Long, rrule: String) =
        Series(start, start + minutes * 60_000, false, london.id, Rule.parse(rrule, london)!!)
    private fun days(spans: List<Span>) = spans.map { Instant.ofEpochMilli(it.begin).atZone(london).toLocalDate().toString() }
    private fun inst(date: String) = LocalDate.parse(date).atStartOfDay(london).toInstant()

    @Test fun weekdays() {
        val s = series(at("2026-10-19"), 30, "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")
        assertEquals(
            listOf("2026-10-19", "2026-10-20", "2026-10-21", "2026-10-22", "2026-10-23", "2026-10-26"),
            days(s.between(inst("2026-10-19"), inst("2026-10-27"))),
        )
    }

    @Test fun windowFarAheadSkipsStraightThere() {
        val s = series(at("2020-01-06"), 30, "FREQ=WEEKLY;BYDAY=MO")
        assertEquals(listOf("2030-01-07"), days(s.between(inst("2030-01-06"), inst("2030-01-13"))))
    }

    @Test fun wallClockHoldsAcrossDst() {
        // Clocks go back on 25 Oct 2026; 9:30 stays 9:30.
        val s = series(at("2026-10-23"), 30, "FREQ=DAILY")
        val times = s.between(inst("2026-10-23"), inst("2026-10-28")).map { Instant.ofEpochMilli(it.begin).atZone(london).toLocalTime() }
        assertEquals(List(5) { LocalTime.of(9, 30) }, times)
    }

    @Test fun countAndExdates() {
        val s = series(at("2026-10-01"), 60, "FREQ=DAILY;COUNT=4")
        assertEquals(
            listOf("2026-10-01", "2026-10-02", "2026-10-04"),
            days(s.between(inst("2026-09-01"), inst("2026-12-01"), setOf(at("2026-10-03")))),
        )
        assertEquals(at("2026-10-04") + 3_600_000, s.lastEnd())
    }

    @Test fun untilDateIsInclusive() {
        val s = series(at("2026-10-01"), 60, "FREQ=WEEKLY;UNTIL=20261015")
        assertEquals(listOf("2026-10-01", "2026-10-08", "2026-10-15"), days(s.between(inst("2026-09-01"), inst("2026-12-01"))))
    }

    @Test fun lastFridayOfTheMonth() {
        val s = series(at("2026-10-30"), 60, "FREQ=MONTHLY;BYDAY=-1FR")
        val got = s.between(inst("2026-10-01"), inst("2027-01-01")).map { Instant.ofEpochMilli(it.begin).atZone(london).toLocalDate() }
        assertEquals(listOf("2026-10-30", "2026-11-27", "2026-12-25").map(LocalDate::parse), got)
        got.forEach { assertEquals(DayOfWeek.FRIDAY, it.dayOfWeek) }
    }

    @Test fun monthlyOnThe31stSkipsShortMonths() {
        val s = series(at("2026-01-31"), 60, "FREQ=MONTHLY")
        assertEquals(listOf("2026-01-31", "2026-03-31", "2026-05-31"), days(s.between(inst("2026-01-01"), inst("2026-06-30"))))
    }

    @Test fun allDayStaysOnItsDay() {
        val start = LocalDate.parse("2026-03-14").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val s = Series(start, start + Series.DAY_MS, true, "UTC", Rule.parse("FREQ=YEARLY", ZoneOffset.UTC)!!)
        val got = s.between(Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2029-01-01T00:00:00Z"))
            .map { Instant.ofEpochMilli(it.begin).atZone(ZoneOffset.UTC).toLocalDate().toString() }
        assertEquals(listOf("2027-03-14", "2028-03-14"), got)
    }

    @Test fun endlessHasNoLastEnd() {
        assertNull(series(at("2026-10-01"), 30, "FREQ=DAILY").lastEnd())
        assertNull(Rule.parse("INTERVAL=2", london))
    }
}
