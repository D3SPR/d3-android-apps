package dev.d3spr.darkfield.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.Occurrence
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Quick add's event before it's added: a dashed accent row in its day. */
internal data class Ghost(val day: LocalDate, val start: LocalDateTime?, val end: LocalDateTime?, val title: String)

/** Now, ticking on the minute. */
@Composable
internal fun rememberNow(): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            value = Instant.now()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    return now
}

/**
 * The zone under the grid: the picked day's events, or a whole week's in
 * week view, or quick add's target day with the new event dashed into it.
 */
@Composable
internal fun Agenda(
    days: List<LocalDate>,
    selected: LocalDate,
    eventsOf: (LocalDate) -> List<Occurrence>,
    look: Look,
    zone: ZoneId,
    ghost: Ghost?,
    onOpen: (Occurrence) -> Unit,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = rememberNow()
    val today = LocalDate.ofInstant(now, zone)
    Zone(modifier) {
        when {
            ghost != null -> {
                val events = eventsOf(ghost.day)
                DayBand(ghost.day, today, accent = true, end = "${events.size} → ${events.size + 1}", note = "preview")
                AgendaList {
                    dayRows(ghost.day, events, look, zone, now, ghost, onOpen)
                }
            }
            days.size == 1 -> {
                val day = days.single()
                val events = eventsOf(day)
                DayBand(day, today, accent = false, end = countLabel(events.size))
                if (events.isEmpty()) Empty() else AgendaList { dayRows(day, events, look, zone, now, null, onOpen) }
            }
            else -> {
                val state = rememberLazyListState()
                val perDay = days.map { it to eventsOf(it) }
                // Each day is a header plus its rows (or one "free" line).
                val firstIndex = perDay.runningFold(0) { acc, (day, e) -> acc + 1 + maxOf(e.size, 1) + if (hasNowLine(day, e, today)) 1 else 0 }
                LaunchedEffect(selected, days.first()) {
                    val i = days.indexOf(selected)
                    if (i >= 0) state.animateScrollToItem(firstIndex[i])
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state) {
                    perDay.forEach { (day, events) ->
                        item(key = "h$day") {
                            Box(Modifier.clickable { onSelect(day) }.padding(top = 6.dp, bottom = 2.dp)) {
                                DayBand(day, today, accent = day == selected, end = countLabel(events.size))
                            }
                        }
                        if (events.isEmpty()) item(key = "f$day") { FreeLine() }
                        else dayRows(day, events, look, zone, now, null, onOpen)
                    }
                }
            }
        }
    }
}

/** Whether a day's list has a now line in it: today, with a timed event. */
private fun hasNowLine(day: LocalDate, events: List<Occurrence>, today: LocalDate) = day == today && events.any { !it.allDay }

@Composable
private fun ColumnScope.AgendaList(content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), content = content)
}

private fun countLabel(n: Int) = when (n) { 0 -> "free"; 1 -> "1 event"; else -> "$n events" }

@Composable
private fun DayBand(day: LocalDate, today: LocalDate, accent: Boolean, end: String, note: String = day.relative(today)) {
    val c = Darkfield.colors
    Band(end = { Text(end.uppercase(), color = c.inkDim, style = Darkfield.type.band) }) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = if (accent) c.accent else c.ink, fontWeight = FontWeight.Bold)) { append(day.dayLabel().uppercase()) }
                if (note.isNotEmpty()) append(" ${note.uppercase()}")
            },
            color = c.inkDim, style = Darkfield.type.band, maxLines = 1,
        )
    }
}

@Composable
private fun ColumnScope.Empty() {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text("NOTHING ON · TYPE BELOW TO ADD", color = Darkfield.colors.inkDim, style = Darkfield.type.band)
    }
}

@Composable
private fun FreeLine() {
    Text(
        "—", Modifier.padding(horizontal = DarkfieldSpace.bandInset, vertical = 6.dp),
        color = Darkfield.colors.inkFaint, style = Darkfield.type.meta,
    )
}

/** One day's rows: all-day first, then timed, with the now line on today and the ghost in place. */
private fun LazyListScope.dayRows(
    day: LocalDate, events: List<Occurrence>, look: Look, zone: ZoneId, now: Instant, ghost: Ghost?, onOpen: (Occurrence) -> Unit,
) {
    val today = LocalDate.ofInstant(now, zone)
    val ghostAt = ghost?.start?.atZone(zone)?.toInstant()
    var nowShown = !hasNowLine(day, events, today)
    var ghostShown = ghost == null
    events.forEach { o ->
        val timed = !o.allDay && !o.firstDay(zone).isBefore(day)
        if (!ghostShown && (ghost!!.start == null || (timed && ghostAt!! < o.begin))) {
            ghostShown = true
            item(key = "ghost") { GhostRow(ghost) }
        }
        if (!nowShown && timed && o.begin > now) {
            nowShown = true
            item(key = "now$day") { NowLine(now, zone) }
        }
        item(key = "${o.instanceId}:$day") { EventRow(o, day, look, zone, now) { onOpen(o) } }
    }
    if (!ghostShown) item(key = "ghost") { GhostRow(ghost!!) }
    if (!nowShown) item(key = "now$day") { NowLine(now, zone) }
}

@Composable
private fun EventRow(o: Occurrence, day: LocalDate, look: Look, zone: ZoneId, now: Instant, onClick: () -> Unit) {
    val c = Darkfield.colors
    val first = o.firstDay(zone)
    val last = o.lastDay(zone)
    val wholeDay = o.allDay || (first.isBefore(day) && last.isAfter(day))
    val past = o.end <= now
    val meta = buildList {
        when {
            first != last -> add("day ${ChronoUnit.DAYS.between(first, day) + 1}/${ChronoUnit.DAYS.between(first, last) + 1}")
            o.moment -> add("reminder")
            !o.allDay -> add(Duration.between(o.begin, o.end).short())
        }
        add(look.calName(o.calendarId))
        o.location?.let { add(it) }
        if (o.repeats) add("↻")
    }.filter { it.isNotEmpty() }.joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).clickable(onClick = onClick).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.widthIn(min = 54.dp)) {
            when {
                wholeDay -> Tag("all day")
                first.isBefore(day) -> Lead("→${hm(o.end.atZone(zone))}", past)
                else -> Lead(hm(o.begin.atZone(zone)), past)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(o.title, color = if (past) c.inkDim else c.ink, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (meta.isNotEmpty()) Text(meta.uppercase(), color = c.inkDim, style = Darkfield.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Swatch(look.color(o))
    }
}

@Composable
private fun Lead(text: String, past: Boolean) {
    Text(text, color = if (past) Darkfield.colors.inkFaint else Darkfield.colors.ink, style = Darkfield.type.rowNumber, maxLines = 1)
}

@Composable
private fun NowLine(now: Instant, zone: ZoneId) {
    val c = Darkfield.colors
    Row(
        Modifier.fillMaxWidth().height(14.dp).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("▸ ${hm(now.atZone(zone))}", color = c.accent, style = Darkfield.type.label)
        Box(Modifier.weight(1f).height(1.dp).background(c.accent.copy(alpha = 0.6f)))
    }
}

@Composable
private fun GhostRow(g: Ghost) {
    val c = Darkfield.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(vertical = 2.dp)
            .dashed(c.accent, outset = 0.dp)
            .padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.widthIn(min = 54.dp)) {
            if (g.start == null) Tag("all day", on = true)
            else Text(hm(g.start), color = c.accent, style = Darkfield.type.rowNumber)
        }
        Text(
            g.title.ifBlank { "New event" }, Modifier.weight(1f),
            color = c.accent, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text("NEW", color = c.accent, style = Darkfield.type.label)
    }
}
