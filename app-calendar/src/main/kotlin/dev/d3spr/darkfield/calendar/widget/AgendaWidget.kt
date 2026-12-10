package dev.d3spr.darkfield.calendar.widget

import android.content.Context
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.d3spr.darkfield.calendar.R
import dev.d3spr.darkfield.calendar.data.CalendarStore
import dev.d3spr.darkfield.calendar.data.Occurrence
import dev.d3spr.darkfield.calendar.ui.MainActivity
import dev.d3spr.darkfield.design.DarkfieldAccent
import dev.d3spr.darkfield.design.tokens.DarkfieldTokens
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private sealed interface Line {
    data class Day(val day: LocalDate, val count: Int) : Line
    data class Event(val o: Occurrence, val day: LocalDate, val color: Int, val calendar: String) : Line
}

/**
 * The home screen agenda: the next two weeks as day bands and event rows,
 * on the frame with the window radius. Text goes through a tiny RemoteViews
 * layout so it can be JetBrains Mono; Glance only offers system fonts.
 */
class AgendaWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val zone = ZoneId.systemDefault()
        val upcoming = Widgets.upcoming(context, zone)
        val store = CalendarStore.get(context)
        val cals = runCatching { store.repo.calendars() }.getOrDefault(emptyList()).associateBy { it.id }
        val lines = upcoming.take(40).groupBy { maxOf(it.firstDay(zone), LocalDate.now(zone)) }.flatMap { (day, events) ->
            listOf<Line>(Line.Day(day, events.size)) + events.map {
                Line.Event(it, day, it.color, cals[it.calendarId]?.name.orEmpty())
            }
        }
        provideContent { Content(context, lines, zone) }
    }
}

class AgendaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AgendaWidget()
}

private val C = DarkfieldTokens.Colors
private val HM = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun Content(context: Context, lines: List<Line>, zone: ZoneId) {
    val today = LocalDate.now(zone)
    Column(
        GlanceModifier
            .fillMaxSize()
            .background(C.frame)
            .cornerRadius(DarkfieldTokens.Dimens.windowRadius)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clickable(actionStartActivity(MainActivity.openDay(context, today))),
    ) {
        Row(GlanceModifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Mono(context, "${today.dayOfWeek.short()} ${today.dayOfMonth} ${today.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}".uppercase(), C.ink, 10f, bold = true)
            Spacer(GlanceModifier.width(6.dp))
            Mono(context, "AGENDA", C.inkDim, 10f)
        }
        when {
            lines.isEmpty() -> Mono(context, "NOTHING IN THE NEXT ${Widgets.DAYS} DAYS", C.inkDim, 10f)
            else -> LazyColumn(GlanceModifier.fillMaxSize()) {
                items(lines, itemId = { l ->
                    when (l) {
                        is Line.Day -> l.day.toEpochDay()
                        is Line.Event -> (l.o.instanceId shl 20) xor l.day.toEpochDay()
                    }
                }) { l ->
                    when (l) {
                        is Line.Day -> DayLine(context, l, today)
                        is Line.Event -> EventLine(context, l, zone)
                    }
                }
            }
        }
    }
}

@Composable
private fun DayLine(context: Context, l: Line.Day, today: LocalDate) {
    val label = when (l.day) { today -> "TODAY"; today.plusDays(1) -> "TOMORROW"; else -> "" }
    Row(
        GlanceModifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp)
            .clickable(actionStartActivity(MainActivity.openDay(context, l.day))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mono(context, "${l.day.dayOfWeek.short()} ${l.day.dayOfMonth}".uppercase(), if (l.day == today) DarkfieldAccent.pair(context).accent else C.ink, 10f, bold = true)
        if (label.isNotEmpty()) {
            Spacer(GlanceModifier.width(6.dp))
            Mono(context, label, C.inkDim, 10f)
        }
    }
}

@Composable
private fun EventLine(context: Context, l: Line.Event, zone: ZoneId) {
    val o = l.o
    val wholeDay = o.allDay || o.firstDay(zone).isBefore(l.day)
    val meta = listOfNotNull(
        if (o.allDay) null else if (o.moment) "REMINDER" else Duration.between(o.begin, o.end).toMinutes().let { if (it < 60) "${it}M" else if (it % 60 == 0L) "${it / 60}H" else "${it / 60}H${it % 60}" },
        l.calendar.takeIf { it.isNotEmpty() },
        o.location,
    ).joinToString(" · ").uppercase()
    Row(
        GlanceModifier.fillMaxWidth().padding(vertical = 4.dp)
            .clickable(actionStartActivity(MainActivity.openDay(context, l.day))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(GlanceModifier.width(52.dp)) {
            if (wholeDay) Mono(context, "ALL DAY", C.inkDim, 9f, bold = true)
            else Mono(context, HM.format(o.begin.atZone(zone)), C.ink, 13f, bold = true)
        }
        Column(GlanceModifier.defaultWeight()) {
            Mono(context, o.title, C.ink, 12f)
            if (meta.isNotEmpty()) Mono(context, meta, C.inkDim, 9f)
        }
        Spacer(GlanceModifier.width(8.dp))
        Box(GlanceModifier.size(7.dp).background(Color(l.color).copy(alpha = 1f))) {}
    }
}

/** One line of JetBrains Mono, through a RemoteViews TextView that names the font. */
@Composable
private fun Mono(context: Context, text: String, color: Color, sp: Float, bold: Boolean = false) {
    val rv = RemoteViews(context.packageName, if (bold) R.layout.widget_text_bold else R.layout.widget_text).apply {
        setTextViewText(R.id.text, text)
        setTextColor(R.id.text, color.toArgb())
        setTextViewTextSize(R.id.text, TypedValue.COMPLEX_UNIT_SP, sp)
    }
    AndroidRemoteViews(rv)
}

private fun java.time.DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3)
