package dev.d3spr.darkfield.calendar.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.Cal
import dev.d3spr.darkfield.calendar.data.CalendarStore
import dev.d3spr.darkfield.calendar.data.Settings
import dev.d3spr.darkfield.calendar.data.TrashedEvent
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.AccentPicker
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.HoldToConfirm
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.Hint
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private val PALETTE = CalendarStore.PALETTE.map { Color(it) }

/** Stands in for the calendar being made in the edit dialog. */
private val NEW = Cal(-1, "", 0)

private val LENGTHS = listOf(15, 30, 45, 60, 90, 120)
private val WEEK_STARTS: List<Int?> = listOf(null, 7, 1, 6)

/**
 * The second level: the calendars (tap the swatch to rename, recolour or
 * delete; long-press to make one quick add's default), the few settings,
 * and the trash.
 */
@Composable
internal fun CalendarsScreen(
    look: Look,
    trash: List<TrashedEvent>,
    weekStartNow: DayOfWeek,
    onSettings: ((Settings) -> Settings) -> Unit,
    onRestore: (TrashedEvent) -> Unit,
    onAddCalendar: (String, Int) -> Unit,
    onEditCalendar: (Cal, String, Int) -> Unit,
    onDeleteCalendar: (Cal) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Darkfield.colors
    val s = look.settings
    // The calendar being edited; [NEW] for one being made.
    var editing by remember { mutableStateOf<Cal?>(null) }
    var askAlert by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    Column(
        Modifier
            .fillMaxSize()
            .background(c.frame)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = DarkfieldSpace.edge),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        DarkfieldTopBar("", strong = "calendars") { Tag("done", on = true, onClick = onClose) }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
        ) {
            CutOut(Modifier.fillMaxWidth(), contentPadding = PaddingValues(8.dp, 14.dp, 8.dp, 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = DarkfieldSpace.bandInset, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BandText(if (look.calendars.isEmpty()) "no calendars" else "on this phone", Modifier.weight(1f))
                    Tag("new", onClick = { editing = NEW })
                }
                look.calendars.forEach { cal ->
                    CalendarLine(
                        cal, look.color(cal),
                        shown = cal.id !in s.hidden,
                        isDefault = cal.id == s.defaultCalendar,
                        onShown = { on -> onSettings { it.copy(hidden = if (on) it.hidden - cal.id else it.hidden + cal.id) } },
                        onEdit = { editing = cal },
                        onDefault = { onSettings { it.copy(defaultCalendar = if (it.defaultCalendar == cal.id) null else cal.id) } },
                    )
                }
            }
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("new events")
                Setting("Alert", "before timed events", reminderLabel(s.defaultReminder)) { askAlert = true }
                Setting("Length", "when no end is given", Duration.ofMinutes(s.defaultMinutes.toLong()).short()) {
                    onSettings { it.copy(defaultMinutes = LENGTHS.after(it.defaultMinutes)) }
                }
                Setting("Week", if (s.weekStart == null) "starts as the phone does" else "starts on", weekStartNow.short()) {
                    onSettings { it.copy(weekStart = WEEK_STARTS.after(it.weekStart)) }
                }
                DarkfieldRow("Notify", "reminders for your events", active = s.notify) {
                    BlockToggle(s.notify, { on -> onSettings { it.copy(notify = on) } })
                }
            }
            AccentPicker()
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("files", note = ".ics")
                Setting("Import", "events from a file", "open", onImport)
                Setting("Export", "every calendar, one file", "save", onExport)
            }
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("trash", note = "kept ${CalendarStore.TRASH_DAYS} days")
                if (trash.isEmpty()) {
                    Hint("nothing deleted lately", Modifier.padding(vertical = 6.dp))
                }
                trash.forEach { t ->
                    val start = Instant.ofEpochMilli(t.draft.startMillis).atZone(if (t.draft.allDay) ZoneOffset.UTC else ZoneId.systemDefault())
                    val ago = Duration.between(Instant.ofEpochMilli(t.deletedAt), Instant.now()).let { if (it.toDays() > 0) "${it.toDays()}d ago" else "today" }
                    TrashLine(t.draft.title.ifBlank { "(no title)" }, "${start.toLocalDate().dateLabel()} · ${t.calendarName} · deleted $ago") { onRestore(t) }
                }
            }
            Spacer(Modifier.height(DarkfieldSpace.gap))
        }
    }
    if (askAlert) AlertAsk("default alert", onDismiss = { askAlert = false }, allowNone = true, action = "set") { m ->
        onSettings { it.copy(defaultReminder = m) }
        askAlert = false
    }
    editing?.let { cal ->
        val isNew = cal === NEW
        // A new calendar takes the first colour no other calendar has yet.
        val start = if (isNew) PALETTE.firstOrNull { p -> look.calendars.none { look.color(it) == p } } ?: PALETTE.first() else look.color(cal)
        CalendarDialog(
            cal.takeUnless { isNew }, start, canDelete = look.calendars.size > 1,
            onDismiss = { editing = null },
            onSave = { name, colour ->
                if (isNew) onAddCalendar(name, colour.toArgb()) else onEditCalendar(cal, name, colour.toArgb())
                editing = null
            },
            onDelete = { onDeleteCalendar(cal); editing = null },
        )
    }
}

@Composable
private fun CalendarLine(
    cal: Cal, colour: Color, shown: Boolean, isDefault: Boolean,
    onShown: (Boolean) -> Unit, onEdit: () -> Unit, onDefault: () -> Unit,
) {
    val c = Darkfield.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(DarkfieldSpace.touch).clickable(onClick = onEdit), contentAlignment = Alignment.Center) {
            Swatch(if (shown) colour else colour.copy(alpha = 0.3f), size = 14.dp)
        }
        Column(
            Modifier.weight(1f).combinedClickable(onLongClick = onDefault, onClick = { onShown(!shown) }),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(cal.name, color = if (shown) c.ink else c.inkFaint, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (isDefault) Text("DEFAULT", color = c.accent, style = Darkfield.type.meta)
        }
        BlockToggle(shown, onShown)
    }
}

@Composable
private fun Setting(name: String, detail: String, value: String, onCycle: () -> Unit) {
    DarkfieldRow(name, detail, onClick = onCycle) { Tag(value, onClick = onCycle) }
}

@Composable
private fun TrashLine(title: String, detail: String, onRestore: () -> Unit) {
    val c = Darkfield.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.ink, style = Darkfield.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = c.inkDim, style = Darkfield.type.hint, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Tag("restore", onClick = onRestore)
    }
}

/** Name and colour for a new calendar, or an existing one with hold-to-delete when it isn't the last. */
@Composable
private fun CalendarDialog(
    cal: Cal?, current: Color, canDelete: Boolean,
    onDismiss: () -> Unit, onSave: (String, Color) -> Unit, onDelete: () -> Unit,
) {
    var name by remember { mutableStateOf(cal?.name.orEmpty()) }
    var colour by remember { mutableStateOf(current) }
    val save = { if (name.isNotBlank()) onSave(name.trim(), colour) }
    DarkfieldDialog(
        title = if (cal == null) "new calendar" else "edit calendar",
        onDismiss = onDismiss,
        actions = { Tag(if (cal == null) "add" else "save", on = name.isNotBlank(), onClick = save) },
    ) {
        DarkfieldTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "name", onDone = save)
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = DarkfieldSpace.bandInset),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            (listOf(current) + PALETTE).distinct().forEach { col ->
                Box(
                    Modifier
                        .size(40.dp)
                        .clickable { colour = col }
                        .then(if (col == colour) Modifier.border(1.dp, Darkfield.colors.ink) else Modifier)
                        .padding(8.dp)
                        .background(col),
                )
            }
        }
        if (cal != null && canDelete) {
            HoldToConfirm("hold to delete · events to trash", onConfirm = onDelete, modifier = Modifier.fillMaxWidth())
        }
    }
}
