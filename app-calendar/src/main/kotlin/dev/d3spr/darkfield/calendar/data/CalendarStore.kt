package dev.d3spr.darkfield.calendar.data

import android.content.Context
import dev.d3spr.darkfield.calendar.parse.QuickEvent
import dev.d3spr.darkfield.calendar.parse.QuickPrefs
import dev.d3spr.darkfield.core.JsonStore
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.WeekFields
import java.util.Locale

data class ImportResult(val added: Int, val skipped: Int, val calendars: Int)

/** The app's one place for its database, settings and trash. */
class CalendarStore private constructor(context: Context) {
    val repo = CalendarRepo(context)
    val settings = JsonStore(File(context.filesDir, "settings.json"), Settings.serializer()) { Settings() }
    val trash = JsonStore(File(context.filesDir, "trash.json"), Trash.serializer()) { Trash() }

    init {
        // Builds before the app kept its own database pointed at the system
        // provider's calendar ids, which mean nothing here; drop them, and
        // let trashed events restore into whichever calendar is picked.
        if (settings.value.storage < 1) {
            settings.update { it.copy(hidden = emptySet(), defaultCalendar = null, storage = 1) }
            trash.update { t -> Trash(t.events.map { it.copy(draft = it.draft.copy(calendarId = -1)) }) }
        }
    }

    fun weekStart(s: Settings = settings.value): DayOfWeek =
        s.weekStart?.let { DayOfWeek.of(it) } ?: WeekFields.of(Locale.getDefault()).firstDayOfWeek

    fun quickPrefs(s: Settings = settings.value) = QuickPrefs(
        defaultDuration = Duration.ofMinutes(s.defaultMinutes.toLong()),
        weekStart = weekStart(s),
        // Day-first everywhere except where the locale writes month first.
        monthFirst = Locale.getDefault().country in MONTH_FIRST,
    )

    /** Where a quick-add line lands: its #calendar if it names one, else the default. */
    fun pickCalendar(cals: List<Cal>, hint: String?, s: Settings = settings.value): Cal? {
        if (hint != null) {
            val h = hint.lowercase()
            cals.firstOrNull { it.name.lowercase() == h }?.let { return it }
            cals.firstOrNull { it.name.lowercase().startsWith(h) }?.let { return it }
        }
        return cals.firstOrNull { it.id == s.defaultCalendar }
            ?: cals.firstOrNull { it.id !in s.hidden }
            ?: cals.firstOrNull()
    }

    fun draftOf(q: QuickEvent, cal: Cal, s: Settings = settings.value): EventDraft {
        val zone = q.zone ?: ZoneId.systemDefault()
        val (start, end) = if (q.allDay) {
            q.start.toInstant(ZoneOffset.UTC).toEpochMilli() to q.end.toInstant(ZoneOffset.UTC).toEpochMilli()
        } else {
            q.start.atZone(zone).toInstant().toEpochMilli() to q.end.atZone(zone).toInstant().toEpochMilli()
        }
        val reminder = q.reminderMinutes ?: if (q.moment) 0 else s.defaultReminder.takeIf { !q.allDay }
        return EventDraft(
            calendarId = cal.id,
            title = q.title.ifBlank { "New event" },
            allDay = q.allDay,
            startMillis = start,
            endMillis = end,
            timeZone = zone.id,
            rrule = q.rrule,
            location = q.location,
            reminders = listOfNotNull(reminder),
        )
    }

    /** Deletes after keeping a copy in the app's trash, so it can come back. */
    suspend fun delete(eventId: Long, scope: Scope, occurrenceBegin: Long?, occurrenceEnd: Long?, calendarName: String) {
        val draft = repo.event(eventId) ?: return
        // One occurrence of a series comes back as a one-off event at that time.
        val kept = if (scope == Scope.THIS && occurrenceBegin != null && draft.rrule != null) {
            draft.copy(rrule = null, startMillis = occurrenceBegin, endMillis = occurrenceEnd ?: (occurrenceBegin + draft.endMillis - draft.startMillis))
        } else draft
        keep(listOf(kept), calendarName)
        repo.delete(eventId, scope, occurrenceBegin)
    }

    /** Deletes a calendar, its events going to the trash first. */
    suspend fun deleteCalendar(cal: Cal) {
        // A series' removed occurrences stay removed if it's restored.
        keep(repo.events(cal.id).map { it.second }, cal.name)
        repo.deleteCalendar(cal.id)
        settings.update { it.copy(hidden = it.hidden - cal.id, defaultCalendar = it.defaultCalendar.takeIf { d -> d != cal.id }) }
    }

    private fun keep(drafts: List<EventDraft>, calendarName: String) {
        if (drafts.isEmpty()) return
        val now = System.currentTimeMillis()
        trash.update { t ->
            val cutoff = now - TRASH_DAYS * 86_400_000L
            Trash((drafts.map { TrashedEvent(it, now, calendarName) } + t.events).filter { it.deletedAt > cutoff })
        }
    }

    /**
     * Adds a .ics file's events. Each category becomes a calendar (made if
     * it isn't here yet); anything already imported, by UID, is skipped.
     */
    suspend fun importIcs(text: String): ImportResult {
        val items = Ics.parse(text)
        val have = repo.uids()
        val cals = repo.calendars().toMutableList()
        var made = 0
        fun calFor(name: String?): Cal? =
            if (name == null) pickCalendar(cals, null) else cals.firstOrNull { it.name.equals(name, ignoreCase = true) }
        // A changed occurrence replaces one of its series' occurrences, so the series skips it.
        val moved = items.filter { it.recurrenceId != null }.groupBy({ it.draft.uid }, { it.recurrenceId!! })
        val drafts = mutableListOf<EventDraft>()
        var skipped = 0
        for (item in items) {
            val uid = item.draft.uid?.let { if (item.recurrenceId != null) "$it#${item.recurrenceId}" else it }
            if (uid != null && uid in have) { skipped++; continue }
            val cal = calFor(item.category) ?: run {
                val name = item.category ?: "Imported"
                val color = item.color ?: PALETTE.firstOrNull { p -> cals.none { it.color == p } } ?: PALETTE.first()
                Cal(repo.addCalendar(name, color), name, color).also { cals += it; made++ }
            }
            val ex = if (item.recurrenceId == null) moved[item.draft.uid].orEmpty() else emptyList()
            drafts += item.draft.copy(
                calendarId = cal.id, uid = uid, title = item.draft.title.ifBlank { "(no title)" },
                exdates = if (item.draft.rrule != null) (item.draft.exdates + ex).distinct().sorted() else emptyList(),
            )
        }
        repo.insertAll(drafts)
        return ImportResult(added = drafts.size, skipped = skipped, calendars = made)
    }

    /** Every calendar's events as one .ics file. */
    suspend fun exportIcs(): String = Ics.write(repo.calendars(), repo.events().map { it.second })

    suspend fun restore(item: TrashedEvent, cals: List<Cal>) {
        val target = cals.firstOrNull { it.id == item.draft.calendarId } ?: pickCalendar(cals, null) ?: return
        repo.insert(item.draft.copy(calendarId = target.id))
        trash.update { t -> Trash(t.events - item) }
    }

    companion object {
        const val TRASH_DAYS = 30

        /** Colours for calendars: soft, so they sit on the frame like Darkfield's accents. */
        val PALETTE: List<Int> = listOf(
            0xFF8EC5FF, 0xFFC9A6FF, 0xFFFFAFD3, 0xFFFF8F8F, 0xFFFFC76B,
            0xFFF5F0A0, 0xFFB8F2A0, 0xFF7FE0D4, 0xFFD5D8D2, 0xFF80857C,
        ).map { it.toInt() }
        private val MONTH_FIRST = setOf("US", "CA", "PH", "FM", "MH", "PW", "BZ")

        @Volatile private var instance: CalendarStore? = null
        fun get(context: Context): CalendarStore =
            instance ?: synchronized(this) { instance ?: CalendarStore(context.applicationContext).also { instance = it } }
    }
}
