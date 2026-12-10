package dev.d3spr.darkfield.calendar.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.EventDraft
import dev.d3spr.darkfield.calendar.data.Scope
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.HoldToConfirm
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private fun EventDraft.zone(): ZoneId =
    if (allDay) ZoneOffset.UTC else runCatching { ZoneId.of(timeZone) }.getOrDefault(ZoneId.systemDefault())

private fun EventDraft.start(): LocalDateTime = Instant.ofEpochMilli(startMillis).atZone(zone()).toLocalDateTime()
private fun EventDraft.end(): LocalDateTime = Instant.ofEpochMilli(endMillis).atZone(zone()).toLocalDateTime()

private fun EventDraft.withTimes(start: LocalDateTime, end: LocalDateTime): EventDraft {
    val z = zone()
    return copy(startMillis = start.atZone(z).toInstant().toEpochMilli(), endMillis = end.atZone(z).toInstant().toEpochMilli())
}

/** Moves the start and keeps the length, as every calendar does. */
private fun EventDraft.moveStart(to: LocalDateTime) = withTimes(to, to.plus(Duration.between(start(), end())))

private fun EventDraft.moveEnd(to: LocalDateTime): EventDraft {
    val min = if (allDay) start().plusDays(1) else start().plusMinutes(5)
    return withTimes(start(), if (to.isBefore(min)) min else to)
}

private fun EventDraft.setAllDay(on: Boolean, defaultMinutes: Int): EventDraft {
    if (on == allDay) return this
    return if (on) {
        val first = start().toLocalDate()
        // A timed event ending at midnight ends on the day before.
        val last = end().let { if (it.toLocalTime() == LocalTime.MIDNIGHT) it.toLocalDate().minusDays(1) else it.toLocalDate() }
        copy(allDay = true).withTimes(first.atStartOfDay(), maxOf(last, first).plusDays(1).atStartOfDay())
    } else {
        val s = start().toLocalDate().atTime(9, 0)
        copy(allDay = false, timeZone = ZoneId.systemDefault().id).withTimes(s, s.plusMinutes(defaultMinutes.toLong()))
    }
}

private enum class Kind(val label: String) { EVENT("event"), ALL_DAY("all day"), REMINDER("reminder") }

private val EventDraft.kind: Kind get() = when {
    allDay -> Kind.ALL_DAY
    moment -> Kind.REMINDER
    else -> Kind.EVENT
}

/** A reminder is one moment with no end; it alerts at its time unless told otherwise. */
private fun EventDraft.setKind(k: Kind, defaultMinutes: Int): EventDraft = when (k) {
    kind -> this
    Kind.ALL_DAY -> setAllDay(true, defaultMinutes)
    Kind.EVENT -> if (allDay) setAllDay(false, defaultMinutes) else withTimes(start(), start().plusMinutes(defaultMinutes.toLong()))
    Kind.REMINDER -> {
        val timed = if (allDay) setAllDay(false, defaultMinutes) else this
        timed.withTimes(timed.start(), timed.start()).copy(reminders = (timed.reminders + 0).distinct().sorted())
    }
}

/** The repeats the form cycles through; an event's own odd rule stays in the cycle too. */
private fun repeatOptions(current: String?): List<String?> {
    val base = listOf(null, "FREQ=DAILY", "FREQ=WEEKLY", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", "FREQ=MONTHLY", "FREQ=YEARLY")
    return if (current != null && current !in base) base + current else base
}

private enum class Pick { START_DATE, START_TIME, END_DATE, END_TIME }

/**
 * The full form, for when quick add isn't enough or to edit an event. The
 * start time is the cut-out's number; everything else sits in zones below.
 */
@Composable
internal fun EventForm(form: Form, look: Look, defaultMinutes: Int, onSave: (EventDraft, Scope) -> Unit, onDelete: (Scope) -> Unit, onClose: () -> Unit) {
    var d by remember(form) { mutableStateOf(form.draft) }
    var pick by remember { mutableStateOf<Pick?>(null) }
    var pickZone by remember { mutableStateOf(false) }
    var askAlert by remember { mutableStateOf(false) }
    // What the "this one or all?" dialog is for, once asked.
    var askScope by remember { mutableStateOf<((Scope) -> Unit)?>(null) }
    val c = Darkfield.colors
    val cal = look.cal(d.calendarId)
    BackHandler(onBack = onClose)

    fun save() {
        if (form.repeating && d.rrule == form.originalRrule) askScope = { onSave(d, it) }
        else onSave(d, Scope.ALL)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.frame)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = DarkfieldSpace.edge),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        DarkfieldTopBar(
            title = if (form.isNew) "event" else "edit",
            strong = if (form.isNew) "new" else null,
        ) {
            Tag("close", onClick = onClose)
            Tag("save", on = true, onClick = ::save)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
        ) {
            When(d, onPick = { pick = it }, onTitle = { d = d.copy(title = it) })
            Zone(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).padding(horizontal = DarkfieldSpace.bandInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Kind.entries.forEach { k -> Tag(k.label, on = d.kind == k, onClick = { d = d.setKind(k, defaultMinutes) }) }
                }
                if (!d.moment) Line("ends") {
                    val end = if (d.allDay) d.end().toLocalDate().minusDays(1) else d.end().toLocalDate()
                    Chip(end.dateLabel(), onClick = { pick = Pick.END_DATE })
                    if (!d.allDay) Chip(hm(d.end()), onClick = { pick = Pick.END_TIME })
                }
                Line("repeat") {
                    Chip(d.rrule?.let { repeatText(it) } ?: "never", onClick = {
                        val opts = repeatOptions(form.originalRrule ?: d.rrule)
                        d = d.copy(rrule = opts.after(d.rrule))
                    })
                }
                if (!d.allDay) Line("zone") {
                    Chip(d.zone().id.replace('_', ' '), onClick = { pickZone = true })
                }
            }
            Zone(Modifier.fillMaxWidth()) {
                Line("calendar") {
                    val choices = look.calendars.filter { it.id !in look.settings.hidden }
                    val cycle: () -> Unit = { d = d.copy(calendarId = choices.map { it.id }.after(d.calendarId)) }
                    Chip(cal?.name ?: "?", swatch = cal?.let { look.color(it) }, onClick = cycle.takeIf { choices.size > 1 })
                }
                Line("alerts") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Tap one to drop it; + asks for another in words.
                        d.reminders.forEach { m -> Chip("${reminderLabel(m, d.allDay)} ×", onClick = { d = d.copy(reminders = d.reminders - m) }) }
                        Chip("+", dim = true, onClick = { askAlert = true })
                    }
                }
                Field("where", d.location.orEmpty()) { d = d.copy(location = it.ifEmpty { null }) }
                Field("notes", d.description.orEmpty(), single = false) { d = d.copy(description = it.ifEmpty { null }) }
            }
            if (!form.isNew) {
                HoldToConfirm("hold to delete", onConfirm = {
                    if (form.repeating) askScope = onDelete else onDelete(Scope.ALL)
                }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(DarkfieldSpace.gap))
        }
    }

    pick?.let { p -> Picker(p, d, onDismiss = { pick = null }) { d = it; pick = null } }
    if (askAlert) AlertAsk("alert", onDismiss = { askAlert = false }, start = d.start()) { m ->
        if (m != null) d = d.copy(reminders = (d.reminders + m).distinct().sorted())
        askAlert = false
    }
    if (pickZone) ZonePicker(d.zone(), onDismiss = { pickZone = false }) { z ->
        // Same wall-clock time in the new zone, which is what changing the zone means to most people.
        val s = d.start(); val e = d.end()
        d = d.copy(timeZone = z.id).withTimes(s, e)
        pickZone = false
    }
    askScope?.let { act ->
        DarkfieldDialog(
            title = "repeating event",
            onDismiss = { askScope = null },
            actions = {
                Tag("this one", onClick = { askScope = null; act(Scope.THIS) })
                Tag("all of them", on = true, onClick = { askScope = null; act(Scope.ALL) })
            },
        ) {
            Text(
                "Just this one, or every time it repeats?",
                Modifier.padding(horizontal = DarkfieldSpace.bandInset), color = c.ink, style = Darkfield.type.body,
            )
        }
    }
}

/** The cut-out: date in the band, the start time as the number, the title under it. */
@Composable
private fun When(d: EventDraft, onPick: (Pick) -> Unit, onTitle: (String) -> Unit) {
    val c = Darkfield.colors
    val s = d.start()
    CutOut(Modifier.fillMaxWidth()) {
        Row(Modifier.clickable { onPick(Pick.START_DATE) }.padding(horizontal = DarkfieldSpace.bandInset, vertical = 4.dp)) {
            BandText(s.toLocalDate().relative(), strong = s.toLocalDate().dateLabel())
        }
        Text(
            if (d.allDay) "${s.dayOfMonth}" else hm(s),
            Modifier.clickable { onPick(if (d.allDay) Pick.START_DATE else Pick.START_TIME) }.padding(horizontal = 2.dp),
            color = c.ink, style = Darkfield.type.heroCompact,
        )
        val length = if (d.moment) "reminder" else if (d.allDay) {
            val days = Duration.between(s, d.end()).toDays()
            if (days == 1L) "all day" else "$days days"
        } else Duration.between(s, d.end()).short()
        BandText(length, Modifier.padding(horizontal = DarkfieldSpace.bandInset, vertical = 4.dp))
        BasicTextField(
            d.title, onTitle,
            Modifier.fillMaxWidth().padding(horizontal = DarkfieldSpace.bandInset, vertical = 10.dp),
            textStyle = Darkfield.type.material.titleLarge.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                if (d.title.isEmpty()) Text("Title", color = c.inkDim, style = Darkfield.type.material.titleLarge)
                inner()
            },
        )
    }
}

@Composable
private fun Line(label: String, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label.uppercase(), Modifier.widthIn(min = 72.dp), color = Darkfield.colors.inkDim, style = Darkfield.type.meta)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            content()
        }
    }
}

@Composable
private fun Field(label: String, value: String, single: Boolean = true, onChange: (String) -> Unit) {
    val c = Darkfield.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = if (single) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label.uppercase(), Modifier.widthIn(min = 72.dp).padding(top = if (single) 0.dp else 14.dp), color = c.inkDim, style = Darkfield.type.meta)
        BasicTextField(
            value, onChange,
            Modifier.weight(1f).padding(vertical = 14.dp),
            singleLine = single,
            minLines = if (single) 1 else 3,
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                if (value.isEmpty()) Text("—", color = c.inkDim, style = Darkfield.type.body)
                inner()
            },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Picker(p: Pick, d: EventDraft, onDismiss: () -> Unit, onSet: (EventDraft) -> Unit) {
    val s = d.start()
    val e = d.end()
    when (p) {
        Pick.START_DATE, Pick.END_DATE -> {
            val shown = if (p == Pick.START_DATE) s.toLocalDate()
            else if (d.allDay) e.toLocalDate().minusDays(1) else e.toLocalDate()
            val state = rememberDatePickerState(initialSelectedDateMillis = shown.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            DarkfieldDialog(
                title = if (p == Pick.START_DATE) "starts" else "ends",
                onDismiss = onDismiss,
                actions = {
                    Tag("cancel", onClick = onDismiss)
                    Tag("set", on = true, onClick = {
                        val day = state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: shown
                        onSet(
                            if (p == Pick.START_DATE) d.moveStart(day.atTime(s.toLocalTime()))
                            else if (d.allDay) d.moveEnd(day.plusDays(1).atStartOfDay())
                            else d.moveEnd(day.atTime(e.toLocalTime()))
                        )
                    })
                },
            ) {
                DatePicker(
                    state, title = null, headline = null, showModeToggle = false,
                    colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
        Pick.START_TIME, Pick.END_TIME -> {
            val t = if (p == Pick.START_TIME) s else e
            val state = rememberTimePickerState(t.hour, t.minute, is24Hour = true)
            DarkfieldDialog(
                title = if (p == Pick.START_TIME) "starts" else "ends",
                onDismiss = onDismiss,
                actions = {
                    Tag("cancel", onClick = onDismiss)
                    Tag("set", on = true, onClick = {
                        val time = LocalTime.of(state.hour, state.minute)
                        onSet(if (p == Pick.START_TIME) d.moveStart(s.toLocalDate().atTime(time)) else d.moveEnd(e.toLocalDate().atTime(time)))
                    })
                },
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { TimePicker(state) }
            }
        }
    }
}

@Composable
private fun ZonePicker(current: ZoneId, onDismiss: () -> Unit, onPick: (ZoneId) -> Unit) {
    var query by remember { mutableStateOf("") }
    val all = remember { ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted() }
    val device = ZoneId.systemDefault()
    val shown = remember(query) {
        val q = query.trim().replace(' ', '_')
        if (q.isEmpty()) listOf(device.id) + all.filter { it != device.id }
        else all.filter { it.contains(q, ignoreCase = true) }
    }
    DarkfieldDialog(title = "time zone", onDismiss = onDismiss, actions = { Tag("cancel", onClick = onDismiss) }) {
        DarkfieldTextField(query, { query = it }, placeholder = "city or region")
        LazyColumn(Modifier.fillMaxWidth().height(320.dp)) {
            items(shown, key = { it }) { id ->
                val z = ZoneId.of(id)
                val offset = z.rules.getOffset(Instant.now()).id.replace("Z", "+00:00")
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onPick(z) }.padding(horizontal = DarkfieldSpace.bandInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        id.substringAfterLast('/').replace('_', ' '), Modifier.weight(1f),
                        color = if (z == current) Darkfield.colors.accent else Darkfield.colors.ink, style = Darkfield.type.body, maxLines = 1,
                    )
                    Text(
                        (if (id == device.id) "device · " else "") + offset, color = Darkfield.colors.inkDim, style = Darkfield.type.meta,
                    )
                }
            }
        }
    }
}
