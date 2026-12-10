package dev.d3spr.darkfield.calendar.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.d3spr.darkfield.calendar.data.Cal
import dev.d3spr.darkfield.calendar.data.CalendarStore
import dev.d3spr.darkfield.calendar.data.EventDraft
import dev.d3spr.darkfield.calendar.data.ImportResult
import dev.d3spr.darkfield.calendar.data.Occurrence
import dev.d3spr.darkfield.calendar.data.Scope
import dev.d3spr.darkfield.calendar.data.Settings
import dev.d3spr.darkfield.calendar.data.TrashedEvent
import dev.d3spr.darkfield.calendar.notify.Reminders
import dev.d3spr.darkfield.calendar.parse.QuickEvent
import dev.d3spr.darkfield.calendar.parse.QuickParser
import dev.d3spr.darkfield.calendar.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class Mode { MONTH, WEEK }

/** What the workspace shows: the month (or week) in view and the day picked in it. */
data class View(
    val month: YearMonth = YearMonth.now(),
    val selected: LocalDate = LocalDate.now(),
    val mode: Mode = Mode.MONTH,
)

/**
 * The full form, open on a new event or an existing one. For one occurrence
 * of a repeating event, [draft] carries that occurrence's times; saving to
 * the whole series shifts the series by however much they moved.
 */
data class Form(
    val draft: EventDraft,
    val eventId: Long? = null,
    val seriesStart: Long? = null,
    val occurrenceBegin: Long? = null,
    val occurrenceEnd: Long? = null,
    val originalRrule: String? = null,
) {
    val isNew: Boolean get() = eventId == null
    /** Saving or deleting asks "this one or all" only for an occurrence of a series. */
    val repeating: Boolean get() = originalRrule != null && occurrenceBegin != null
}

/** A line under the agenda for a few seconds after something happens, with undo when there is one. */
data class Notice(val text: String, val undo: TrashedEvent? = null, val at: Long = System.nanoTime())

/** The calendars, and the events for the months around the one in view. */
data class Loaded(
    val calendars: List<Cal> = emptyList(),
    val occurrences: List<Occurrence> = emptyList(),
    val from: LocalDate = LocalDate.MIN,
    val to: LocalDate = LocalDate.MIN,
    val ready: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(app: Application) : AndroidViewModel(app) {
    val store = CalendarStore.get(app)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    val view = MutableStateFlow(View())
    val settings: StateFlow<Settings> = store.settings.state

    /** One window, a month either side of the one in view, reloaded on any write. */
    private val window = MutableStateFlow(windowFor(View().month))

    val loaded: StateFlow<Loaded> = combine(store.repo.changes(), window) { _, w -> w }
        .mapLatest { (from, to) ->
            runCatching {
                val cals = store.repo.calendars()
                val occ = store.repo.occurrences(from.atStartOfDay(zone).toInstant(), to.atStartOfDay(zone).toInstant())
                Loaded(cals, occ, from, to, ready = true)
            }.getOrElse { Loaded(ready = true) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Loaded())

    val quick = MutableStateFlow("")
    val form = MutableStateFlow<Form?>(null)
    val notice = MutableStateFlow<Notice?>(null)

    init {
        // Catches reminders up after an update or a long time closed.
        viewModelScope.launch { Reminders.check(getApplication()) }
    }

    fun showMonth(m: YearMonth) {
        view.update { v ->
            // Keep the selection inside the month in view: today if it's there, else the 1st.
            val sel = if (YearMonth.from(v.selected) == m) v.selected
            else if (YearMonth.now() == m) LocalDate.now() else m.atDay(1)
            v.copy(month = m, selected = sel)
        }
        val w = windowFor(m)
        if (w != window.value) window.value = w
    }

    fun select(day: LocalDate) {
        // Picking a spill-over day from the next or last month turns the page to it.
        view.update { it.copy(selected = day, month = YearMonth.from(day)) }
        val w = windowFor(YearMonth.from(day))
        if (w != window.value) window.value = w
    }

    fun shiftWeek(weeks: Long) = select(view.value.selected.plusWeeks(weeks))

    fun setMode(mode: Mode) = view.update { it.copy(mode = mode, month = YearMonth.from(it.selected)) }

    fun today() {
        val t = LocalDate.now()
        view.update { it.copy(selected = t, month = YearMonth.from(t)) }
        window.value = windowFor(YearMonth.from(t))
    }

    /** The quick-add line parsed against now; null while empty. */
    fun parse(text: String): QuickEvent? =
        text.takeIf { it.isNotBlank() }?.let { QuickParser(store.quickPrefs()).parse(it, LocalDateTime.now()) }

    /** Adds the quick-add line; returns the day it landed on, or null if there's nowhere to put it. */
    fun addQuick(text: String, calendarOverride: Long?, reminderOverride: Int?, useReminderOverride: Boolean): LocalDate? {
        val q = parse(text) ?: return null
        val cals = loaded.value.calendars
        val cal = cals.firstOrNull { it.id == calendarOverride } ?: store.pickCalendar(cals, q.calendar) ?: return null
        var draft = store.draftOf(q, cal)
        if (useReminderOverride) draft = draft.copy(reminders = listOfNotNull(reminderOverride))
        write({ Notice("added to ${cal.name}") }) { store.repo.insert(draft) }
        val day = q.start.toLocalDate()
        select(day)
        return day
    }

    /** Quick add's line, as a draft for the full form. */
    fun quickDraft(text: String, calendarOverride: Long?, reminderOverride: Int?, useReminderOverride: Boolean): EventDraft? {
        val cals = loaded.value.calendars
        val q = parse(text)
        val cal = cals.firstOrNull { it.id == calendarOverride } ?: store.pickCalendar(cals, q?.calendar) ?: return null
        val draft = if (q != null) store.draftOf(q, cal) else blankDraft(view.value.selected, cal.id)
        return if (useReminderOverride) draft.copy(reminders = listOfNotNull(reminderOverride)) else draft
    }

    private fun blankDraft(day: LocalDate, calendarId: Long): EventDraft {
        val start = day.atTime(9, 0).atZone(zone)
        val s = settings.value
        return EventDraft(
            calendarId = calendarId, title = "", allDay = false,
            startMillis = start.toInstant().toEpochMilli(),
            endMillis = start.plusMinutes(s.defaultMinutes.toLong()).toInstant().toEpochMilli(),
            timeZone = zone.id, reminders = listOfNotNull(s.defaultReminder),
        )
    }

    fun openNew(draft: EventDraft) { form.value = Form(draft) }

    /** Another app's "add to calendar": the form, filled with what it sent, once calendars are known. */
    internal fun insertFrom(f: DraftFields) = viewModelScope.launch {
        val cals = runCatching { store.repo.calendars() }.getOrDefault(emptyList())
        val cal = store.pickCalendar(cals, null) ?: return@launch
        val s = settings.value
        val begin = f.begin ?: LocalDate.now().plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val (start, end) = if (f.allDay) {
            // All-day extras arrive as local or UTC midnights depending on the sender; take the local date.
            val day = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
            val last = f.end?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }?.takeIf { it.isAfter(day) } ?: day.plusDays(1)
            day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() to last.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } else begin to (f.end?.takeIf { it > begin } ?: (begin + s.defaultMinutes * 60_000L))
        form.value = Form(EventDraft(
            calendarId = cal.id, title = f.title.orEmpty(), allDay = f.allDay,
            startMillis = start, endMillis = end, timeZone = zone.id, rrule = f.rrule,
            location = f.location, description = f.description,
            reminders = listOfNotNull(s.defaultReminder.takeIf { !f.allDay }),
        ))
        select(Instant.ofEpochMilli(start).atZone(if (f.allDay) ZoneOffset.UTC else zone).toLocalDate())
    }

    fun open(o: Occurrence) = viewModelScope.launch {
        val series = store.repo.event(o.eventId) ?: return@launch
        form.value = if (series.rrule != null) Form(
            draft = series.copy(startMillis = o.begin.toEpochMilli(), endMillis = o.end.toEpochMilli()),
            eventId = o.eventId, seriesStart = series.startMillis,
            occurrenceBegin = o.begin.toEpochMilli(), occurrenceEnd = o.end.toEpochMilli(),
            originalRrule = series.rrule,
        ) else Form(series, eventId = o.eventId)
    }

    fun closeForm() { form.value = null }

    /** Saves the form; [scope] only matters for an occurrence of a series. */
    fun save(f: Form, d: EventDraft, scope: Scope) {
        form.value = null
        val id = f.eventId
        write({ Notice(if (id == null) "added" else "saved") }) {
            when {
                id == null -> store.repo.insert(d)
                !f.repeating -> store.repo.update(id, d)
                scope == Scope.THIS -> store.repo.update(id, d.copy(rrule = null), Scope.THIS, f.occurrenceBegin)
                else -> {
                    // Move the series by however far this occurrence moved.
                    val start = f.seriesStart!! + (d.startMillis - f.occurrenceBegin!!)
                    store.repo.update(id, d.copy(startMillis = start, endMillis = start + (d.endMillis - d.startMillis)))
                }
            }
        }
        select(dayOf(d))
    }

    fun delete(f: Form, scope: Scope) {
        val id = f.eventId ?: return
        form.value = null
        val calName = loaded.value.calendars.firstOrNull { it.id == f.draft.calendarId }?.name ?: ""
        write({ Notice("moved to trash", undo = store.trash.value.events.firstOrNull()) }) {
            store.delete(id, if (f.repeating) scope else Scope.ALL, f.occurrenceBegin, f.occurrenceEnd, calName)
        }
    }

    fun restore(item: TrashedEvent) {
        notice.value = null
        write({ Notice("restored") }) { store.restore(item, loaded.value.calendars) }
    }

    fun addCalendar(name: String, color: Int) =
        write({ Notice("added $name") }) { store.repo.addCalendar(name.trim(), color) }

    fun editCalendar(cal: Cal, name: String, color: Int) =
        write({ Notice("saved") }) { store.repo.updateCalendar(cal.id, name.trim().ifEmpty { cal.name }, color) }

    /** Its events go to the trash, so they can come back into another calendar. */
    fun deleteCalendar(cal: Cal) =
        write({ Notice("${cal.name} deleted · events in trash") }) { store.deleteCalendar(cal) }

    /** Adds a .ics file's events; see [CalendarStore.importIcs]. */
    fun importIcs(uri: Uri) {
        var result: ImportResult? = null
        write({
            val r = result!!
            Notice(
                listOfNotNull(
                    if (r.added == 0) "nothing new" else "imported ${r.added}",
                    r.skipped.takeIf { it > 0 }?.let { "$it already here" },
                    r.calendars.takeIf { it > 0 }?.let { "$it new calendar" + if (it > 1) "s" else "" },
                ).joinToString(" · "),
            )
        }) {
            val app = getApplication<Application>()
            val text = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { it.reader().readText() } ?: error("can't open that file")
            }
            result = store.importIcs(text)
        }
    }

    fun exportIcs(uri: Uri) = write({ Notice("exported") }) {
        val text = store.exportIcs()
        withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                ?: error("can't write there")
        }
    }

    /** A write: a notice either way, never a crash, then reminders and the widget catch up. */
    private fun write(done: () -> Notice, block: suspend () -> Unit) = viewModelScope.launch {
        runCatching { block() }
            .onSuccess { notice.value = done() }
            .onFailure { notice.value = Notice("didn't save: ${it.message ?: it.javaClass.simpleName}") }
        Reminders.check(getApplication())
        Widgets.refresh(getApplication())
    }

    private fun dayOf(d: EventDraft): LocalDate =
        Instant.ofEpochMilli(d.startMillis).atZone(if (d.allDay) ZoneOffset.UTC else zone).toLocalDate()

    fun updateSettings(transform: (Settings) -> Settings) {
        store.settings.update(transform)
        viewModelScope.launch { Widgets.refresh(getApplication()) }
    }

    /** Occurrences on [day] from calendars that aren't hidden, all-day ones first. */
    fun dayOf(day: LocalDate, l: Loaded = loaded.value, s: Settings = settings.value): List<Occurrence> =
        l.occurrences.filter { it.calendarId !in s.hidden && it.touches(day, zone) }
            .sortedWith(compareByDescending<Occurrence> { it.allDay || it.firstDay(zone).isBefore(day) }.thenBy { it.begin })

    private fun windowFor(m: YearMonth): Pair<LocalDate, LocalDate> {
        // Whole weeks, so the grid's leading and trailing days have their events too.
        val from = m.minusMonths(1).atDay(1).with(TemporalAdjusters.previousOrSame(store.weekStart()))
        val to = m.plusMonths(2).atDay(1).with(TemporalAdjusters.nextOrSame(store.weekStart())).plus(1, ChronoUnit.WEEKS)
        return from to to
    }
}
