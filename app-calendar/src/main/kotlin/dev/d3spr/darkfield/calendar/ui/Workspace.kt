package dev.d3spr.darkfield.calendar.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.Tag
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The one screen: the month cut-out, the picked day's agenda under it, and
 * the quick add prompt at the bottom. The form and the calendars screen
 * slide over it and back.
 */
@Composable
internal fun Workspace(vm: CalendarViewModel) {
    val view by vm.view.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val text by vm.quick.collectAsStateWithLifecycle()
    val form by vm.form.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val trash by vm.store.trash.state.collectAsStateWithLifecycle()
    var calendarsOpen by rememberSaveable { mutableStateOf(false) }
    var askQuickAlert by remember { mutableStateOf(false) }
    // The picker's result lands back on the workspace, where the notice shows.
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importIcs) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri -> uri?.let(vm::exportIcs) }
    var choice by remember { mutableStateOf(QuickChoice()) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val c = Darkfield.colors
    val zone = ZoneId.systemDefault()

    val look = remember(loaded.calendars, settings) { Look(loaded.calendars, settings) }
    val bars = remember(loaded.occurrences, look) { barsByDay(loaded.occurrences, look, zone) }
    val parsed = remember(text, settings) { vm.parse(text) }
    val weekStart = vm.store.weekStart(settings)

    // Where quick add would put it, and with what alert, after the tags have had their say.
    val quickCal = loaded.calendars.firstOrNull { it.id == choice.calendar }
        ?: vm.store.pickCalendar(loaded.calendars, parsed?.calendar, settings)
    val quickReminder = if (choice.reminderSet) choice.reminder
    else parsed?.reminderMinutes ?: if (parsed?.moment == true) 0 else settings.defaultReminder.takeIf { parsed?.allDay != true }
    val problem = if (loaded.ready && quickCal == null) "no calendar to add to · make one in cals" else null

    val target = parsed?.start?.toLocalDate()
    val ghost = parsed?.let { Ghost(it.start.toLocalDate(), if (it.allDay) null else it.start, if (it.allDay) null else it.end, it.title) }
    // With the keyboard up there's only room for a week.
    val gridView = if (focused) view.copy(mode = Mode.WEEK) else view
    val days = if (gridView.mode == Mode.WEEK && !focused) {
        val start = view.selected.weekStart(weekStart)
        (0L until 7L).map { start.plusDays(it) }
    } else listOf(view.selected)

    LaunchedEffect(text.isBlank()) { if (text.isBlank()) choice = QuickChoice() }
    LaunchedEffect(notice) {
        val shown = notice ?: return@LaunchedEffect
        delay(if (shown.undo != null) 6_000 else 3_000)
        if (vm.notice.value == shown) vm.notice.value = null
    }
    BackHandler(enabled = text.isNotEmpty() || focused) {
        vm.quick.value = ""
        focusManager.clearFocus()
    }

    fun add() {
        if (vm.addQuick(text, choice.calendar, choice.reminder, choice.reminderSet) != null) {
            vm.quick.value = ""
            focusManager.clearFocus()
        }
    }

    fun toForm() {
        val draft = vm.quickDraft(text, choice.calendar, choice.reminder, choice.reminderSet) ?: return
        vm.quick.value = ""
        focusManager.clearFocus()
        vm.openNew(draft)
    }

    Box(Modifier.fillMaxSize().background(c.frame)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(start = DarkfieldSpace.edge, end = DarkfieldSpace.edge, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
        ) {
            val shownMonth = if (gridView.mode == Mode.WEEK) YearMonth.from(view.selected) else view.month
            val today = LocalDate.now()
            DarkfieldTopBar("${shownMonth.year}", strong = shownMonth.month.short(), onSettings = { calendarsOpen = true }) {
                if (view.selected != today || view.month != YearMonth.from(today)) Tag("today", onClick = vm::today)
                Text(
                    "W${view.selected.isoWeek()} · ${if (view.mode == Mode.MONTH) "month" else "week"}".uppercase(),
                    Modifier.clickable { vm.setMode(if (view.mode == Mode.MONTH) Mode.WEEK else Mode.MONTH) }.padding(vertical = 12.dp),
                    color = c.inkDim, style = Darkfield.type.band,
                )
            }
            Grid(
                gridView, weekStart, bars, target,
                onMonth = vm::showMonth, onSelect = vm::select, onMode = vm::setMode,
                modifier = Modifier.fillMaxWidth(),
            )
            Agenda(
                days, view.selected,
                eventsOf = { vm.dayOf(it, loaded, settings) },
                look, zone, ghost,
                onOpen = { vm.open(it) }, onSelect = vm::select,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            AnimatedVisibility(notice != null) {
                AnimatedContent(notice, transitionSpec = { fadeIn(DarkfieldMotion.enter()) togetherWith fadeOut(DarkfieldMotion.exit()) }, label = "notice") { n ->
                    if (n != null) Band(end = { n.undo?.let { u -> Tag("undo", onClick = { vm.restore(u) }) } }) {
                        Text(n.text.uppercase(), color = c.inkDim, style = Darkfield.type.band, maxLines = 1)
                    }
                }
            }
            QuickAdd(
                text, { vm.quick.value = it }, parsed,
                calendar = quickCal, calendarColor = quickCal?.let { look.color(it) } ?: c.inkFaint,
                reminder = quickReminder, problem = problem,
                focus = focus, onFocus = { focused = it },
                onCycleCalendar = {
                    val ids = loaded.calendars.filter { it.id !in settings.hidden }.map { it.id }
                    if (ids.isNotEmpty() && quickCal != null) choice = choice.copy(calendar = ids.after(quickCal.id))
                },
                onAskReminder = { askQuickAlert = true },
                onForm = ::toForm,
                onAdd = ::add,
            )
        }

        AnimatedVisibility(form != null, enter = slideInVertically { it / 8 } + fadeIn(DarkfieldMotion.enter()), exit = fadeOut(DarkfieldMotion.exit())) {
            // Keep the last form on screen while it fades out.
            val shown = remember { mutableStateOf(form) }
            form?.let { shown.value = it }
            shown.value?.let { f ->
                EventForm(
                    f, look, settings.defaultMinutes,
                    onSave = { d, scope -> vm.save(f, d, scope) },
                    onDelete = { scope -> vm.delete(f, scope) },
                    onClose = vm::closeForm,
                )
            }
        }
        AnimatedVisibility(calendarsOpen, enter = slideInVertically { it / 8 } + fadeIn(DarkfieldMotion.enter()), exit = slideOutVertically { it / 8 } + fadeOut(DarkfieldMotion.exit())) {
            CalendarsScreen(
                look, trash.events, weekStart,
                onSettings = vm::updateSettings,
                onRestore = { vm.restore(it) },
                onAddCalendar = vm::addCalendar,
                onEditCalendar = vm::editCalendar,
                onDeleteCalendar = vm::deleteCalendar,
                onImport = {
                    calendarsOpen = false
                    importer.launch(arrayOf("text/calendar", "text/x-vcalendar", "application/ics", "application/octet-stream", "text/plain"))
                },
                onExport = {
                    calendarsOpen = false
                    exporter.launch("darkfield-calendar-${LocalDate.now()}.ics")
                },
                onClose = { calendarsOpen = false },
            )
        }
    }
    if (askQuickAlert) AlertAsk("alert", onDismiss = { askQuickAlert = false }, allowNone = true, action = "set", start = parsed?.start) { m ->
        choice = choice.copy(reminder = m, reminderSet = true)
        askQuickAlert = false
    }
}
