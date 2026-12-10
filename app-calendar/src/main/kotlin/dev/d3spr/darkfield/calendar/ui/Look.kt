package dev.d3spr.darkfield.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.Cal
import dev.d3spr.darkfield.calendar.data.Occurrence
import dev.d3spr.darkfield.calendar.data.Settings
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.util.Locale

/** Colours and words the screens share. */
internal class Look(val calendars: List<Cal>, val settings: Settings) {
    private val byId = calendars.associateBy { it.id }

    fun cal(id: Long): Cal? = byId[id]

    fun color(cal: Cal): Color = Color(cal.color).opaque()
    /** Events wear their calendar's colour, so recolouring a calendar recolours its events. */
    /** A calendar's override wins over the event's own colour, so recolouring a calendar recolours its events. */
    fun color(o: Occurrence): Color =
        Color(o.color).opaque()

    fun calName(id: Long): String = byId[id]?.name ?: ""
}

private fun Color.opaque() = copy(alpha = 1f)

/** The square that stands for a calendar everywhere: agenda rows, tags, the calendars screen. */
@Composable
internal fun Swatch(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Box(modifier.size(size).background(color))
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")
internal fun hm(t: java.time.temporal.TemporalAccessor): String = HM.format(t)

internal fun DayOfWeek.short(): String = getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3)
internal fun DayOfWeek.initial(): String = getDisplayName(TextStyle.NARROW, Locale.getDefault())
internal fun java.time.Month.short(): String = getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3)

/** "TUE 20" */
internal fun LocalDate.dayLabel(): String = "${dayOfWeek.short()} $dayOfMonth"

/** "FRI 23 OCT", with the year only when it isn't this one. */
internal fun LocalDate.dateLabel(today: LocalDate = LocalDate.now()): String =
    "${dayOfWeek.short()} $dayOfMonth ${month.short()}" + if (year != today.year) " $year" else ""

/** TODAY, TOMORROW, YESTERDAY, or nothing. */
internal fun LocalDate.relative(today: LocalDate = LocalDate.now()): String = when (this) {
    today -> "today"
    today.plusDays(1) -> "tomorrow"
    today.minusDays(1) -> "yesterday"
    else -> ""
}

internal fun LocalDate.isoWeek(): Int = get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

/** "45M", "1H", "1H30", "3D". */
internal fun Duration.short(): String {
    val m = toMinutes()
    return when {
        m < 60 -> "${m}M"
        m % 1440 == 0L -> "${m / 1440}D"
        m % 60 == 0L -> "${m / 60}H"
        else -> "${m / 60}H${"%02d".format(m % 60)}"
    }
}

/**
 * Minutes before, as an alert reads: "15M", "1H30", "2D", "AT START",
 * "9H AFTER". All-day events count from midnight starting their day, so
 * those read as a day and a time: "ON THE DAY 09:00", "1D · 18:00".
 */
internal fun reminderLabel(min: Int?, allDay: Boolean = false): String {
    if (min == null) return "none"
    if (allDay && min % 1440 != 0) {
        val days = Math.floorDiv(min + 1439, 1440)
        val time = java.time.LocalTime.MIN.plusMinutes((days * 1440L - min))
        return if (days <= 0) "on the day ${hm(time)}" else "${days}D · ${hm(time)}"
    }
    return when {
        min == 0 -> "at start"
        min < 0 -> "${Duration.ofMinutes(-min.toLong()).short()} after"
        else -> Duration.ofMinutes(min.toLong()).short()
    }
}

internal fun <T> List<T>.after(current: T): T = this[(indexOf(current) + 1).mod(size)]

/** The days of the week, starting where the week starts. */
internal fun weekDays(start: DayOfWeek): List<DayOfWeek> = (0L until 7L).map { start.plus(it) }

internal fun ZoneId.short(): String =
    getDisplayName(TextStyle.SHORT, Locale.getDefault())
