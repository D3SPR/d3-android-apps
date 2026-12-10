package dev.d3spr.darkfield.calendar.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * Calendars and events in the app's own database (see [CalendarDb]). Nothing
 * here talks to Android's calendar provider, so no other app or account sees
 * or syncs these. The suspend calls run on the IO dispatcher.
 */
class CalendarRepo(context: Context) {
    private val helper = CalendarDb(context)
    private val db: SQLiteDatabase get() = helper.writableDatabase

    /** Bumped on every write; the app is the only writer, so this is the whole change feed. */
    private val version = MutableStateFlow(0L)

    /** Fires once now, then after every write. */
    fun changes(): Flow<Unit> = version.map { }

    private fun changed() = version.update { it + 1 }

    suspend fun calendars(): List<Cal> = io {
        db.rawQuery("SELECT _id, name, color FROM calendars ORDER BY position, _id", null)
            .rows { Cal(getLong(0), getString(1), getInt(2)) }
    }

    suspend fun addCalendar(name: String, color: Int): Long = io {
        val pos = db.rawQuery("SELECT COALESCE(MAX(position), -1) + 1 FROM calendars", null).rows { getInt(0) }.first()
        db.insertOrThrow("calendars", null, ContentValues().apply {
            put("name", name)
            put("color", color)
            put("position", pos)
        }).also { changed() }
    }

    suspend fun updateCalendar(id: Long, name: String, color: Int) = io {
        db.update("calendars", ContentValues().apply { put("name", name); put("color", color) }, "_id = ?", arrayOf("$id"))
        changed()
    }

    /**
     * Removes a calendar and its events. The caller trashes the events first;
     * see [CalendarStore.deleteCalendar].
     */
    suspend fun deleteCalendar(id: Long) = io {
        db.inTransaction {
            delete("events", "calendar_id = ?", arrayOf("$id"))
            delete("calendars", "_id = ?", arrayOf("$id"))
        }
        changed()
    }

    /** Occurrences overlapping `[from, to)`, repeats expanded, by start with all-day first. */
    suspend fun occurrences(from: Instant, to: Instant): List<Occurrence> = io {
        val fromMs = from.toEpochMilli()
        val toMs = to.toEpochMilli()
        val rows = db.rawQuery(
            "SELECT $EVENT_COLUMNS, e._id, c.color FROM events e JOIN calendars c ON c._id = e.calendar_id " +
                "WHERE e.start < ? AND (e.last_end IS NULL OR e.last_end >= ?)",
            arrayOf("$toMs", "$fromMs"),
        ).rows { Triple(draft(), getLong(11), getInt(12)) }
        val exdates = exdatesFor(rows.filter { it.first.rrule != null }.map { it.second })
        rows.flatMap { (d, id, color) ->
            val rule = Rule.parse(d.rrule, zoneOf(d))
            val spans = if (rule == null) {
                listOf(Span(d.startMillis, d.endMillis)).filter { it.begin < toMs && (it.end > fromMs || it.begin >= fromMs) }
            } else {
                Series(d.startMillis, d.endMillis, d.allDay, d.timeZone, rule).between(from, to, exdates[id].orEmpty())
            }
            spans.map { s ->
                Occurrence(
                    instanceId = (id shl 32) or ((s.begin / 60_000) and 0xFFFFFFFFL),
                    eventId = id,
                    calendarId = d.calendarId,
                    title = d.title.ifBlank { "(no title)" },
                    begin = Instant.ofEpochMilli(s.begin),
                    end = Instant.ofEpochMilli(s.end),
                    allDay = d.allDay,
                    location = d.location?.takeIf { it.isNotBlank() },
                    color = color,
                    rrule = d.rrule.takeIf { rule != null },
                    timeZone = d.timeZone,
                    reminders = d.reminders,
                )
            }
        }.sortedWith(compareBy<Occurrence> { it.begin }.thenByDescending { it.allDay })
    }

    /** The event as the form edits it, reminders and removed occurrences included. */
    suspend fun event(eventId: Long): EventDraft? = io {
        db.rawQuery("SELECT $EVENT_COLUMNS FROM events e WHERE e._id = ?", arrayOf("$eventId"))
            .rows { draft() }.firstOrNull()
            ?.let { it.copy(exdates = exdatesFor(listOf(eventId))[eventId].orEmpty().sorted()) }
    }

    /** Every event in a calendar (or every calendar) with its id: for the trash, and for export. */
    suspend fun events(calendarId: Long? = null): List<Pair<Long, EventDraft>> = io {
        val rows = (if (calendarId == null) db.rawQuery("SELECT $EVENT_COLUMNS, e._id FROM events e", null)
        else db.rawQuery("SELECT $EVENT_COLUMNS, e._id FROM events e WHERE e.calendar_id = ?", arrayOf("$calendarId")))
            .rows { getLong(11) to draft() }
        val ex = exdatesFor(rows.map { it.first })
        rows.map { (id, d) -> id to d.copy(exdates = ex[id].orEmpty().sorted()) }
    }

    /** Inserts a new event, with any removed occurrences it carries; returns its id. */
    suspend fun insert(d: EventDraft): Long = io {
        db.inTransaction { insertEvent(d) }.also { changed() }
    }

    /** Inserts many in one go, for imports. */
    suspend fun insertAll(drafts: List<EventDraft>) = io {
        if (drafts.isEmpty()) return@io
        db.inTransaction { drafts.forEach { insertEvent(it) } }
        changed()
    }

    /** The UIDs already here, so an import can skip what it already brought in. */
    suspend fun uids(): Set<String> = io {
        db.rawQuery("SELECT uid FROM events WHERE uid IS NOT NULL", null).rows { getString(0) }.toSet()
    }

    /**
     * Saves an edit. For a repeating event, [Scope.THIS] removes the one
     * occurrence from the series and adds it back as an event of its own;
     * [Scope.ALL] changes the whole series, moving its removed occurrences
     * along with its start.
     */
    suspend fun update(eventId: Long, d: EventDraft, scope: Scope = Scope.ALL, occurrenceBegin: Long? = null) = io {
        db.inTransaction {
            if (scope == Scope.THIS && occurrenceBegin != null) {
                addExdate(eventId, occurrenceBegin)
                insertEvent(d.copy(rrule = null, exdates = emptyList(), uid = null))
            } else {
                val old = rawQuery("SELECT start FROM events WHERE _id = ?", arrayOf("$eventId")).rows { getLong(0) }.firstOrNull()
                    ?: error("event is gone")
                val shift = d.startMillis - old
                val ex = if (d.rrule == null) emptyList() else exdatesFor(listOf(eventId))[eventId].orEmpty().map { it + shift }
                update("events", values(d), "_id = ?", arrayOf("$eventId"))
                delete("exdates", "event_id = ?", arrayOf("$eventId"))
                ex.forEach { addExdate(eventId, it) }
            }
        }
        changed()
    }

    /**
     * Removes one occurrence of a series, or the whole event. The caller
     * snapshots it into the app's trash first; see [CalendarStore.delete].
     */
    suspend fun delete(eventId: Long, scope: Scope, occurrenceBegin: Long?) = io {
        db.inTransaction {
            if (scope == Scope.THIS && occurrenceBegin != null) addExdate(eventId, occurrenceBegin)
            else delete("events", "_id = ?", arrayOf("$eventId"))
        }
        changed()
    }

    private fun SQLiteDatabase.insertEvent(d: EventDraft): Long {
        val id = insertOrThrow("events", null, values(d).apply { put("uid", d.uid ?: "${UUID.randomUUID()}@darkfield") })
        if (d.rrule != null) d.exdates.forEach { addExdate(id, it) }
        return id
    }

    private fun SQLiteDatabase.addExdate(eventId: Long, at: Long) {
        insertWithOnConflict("exdates", null, ContentValues().apply {
            put("event_id", eventId)
            put("at", at)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun exdatesFor(ids: List<Long>): Map<Long, Set<Long>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<Long, MutableSet<Long>>()
        ids.chunked(500).forEach { chunk ->
            db.rawQuery("SELECT event_id, at FROM exdates WHERE event_id IN (${chunk.joinToString(",")})", null)
                .rows { out.getOrPut(getLong(0)) { HashSet() } += getLong(1) }
        }
        return out
    }

    private fun values(d: EventDraft) = ContentValues().apply {
        put("calendar_id", d.calendarId)
        put("title", d.title)
        put("all_day", if (d.allDay) 1 else 0)
        put("start", d.startMillis)
        put("end", d.endMillis)
        // All-day events live in UTC; their days don't move with the phone's zone.
        put("tz", if (d.allDay) "UTC" else d.timeZone)
        put("rrule", d.rrule)
        put("location", d.location)
        put("description", d.description)
        put("reminders", d.reminders.distinct().sorted().joinToString(","))
        val rule = Rule.parse(d.rrule, zoneOf(d))
        if (rule == null) put("last_end", d.endMillis)
        else Series(d.startMillis, d.endMillis, d.allDay, d.timeZone, rule).lastEnd()?.let { put("last_end", it) } ?: putNull("last_end")
    }

    private fun Cursor.draft() = EventDraft(
        calendarId = getLong(0),
        title = getString(1),
        allDay = getInt(2) == 1,
        startMillis = getLong(3),
        endMillis = getLong(4),
        timeZone = getString(5),
        rrule = getString(6)?.takeIf { it.isNotBlank() },
        location = getString(7),
        description = getString(8),
        reminders = getString(9).split(',').mapNotNull { it.toIntOrNull() },
        uid = getString(10),
    )

    private fun zoneOf(d: EventDraft) =
        if (d.allDay) ZoneOffset.UTC else runCatching { java.time.ZoneId.of(d.timeZone) }.getOrDefault(java.time.ZoneId.systemDefault())

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        /** Columns 0–10 of [draft]; queries add their own after these. */
        const val EVENT_COLUMNS = "e.calendar_id, e.title, e.all_day, e.start, e.`end`, e.tz, e.rrule, e.location, e.description, e.reminders, e.uid"
    }
}

private inline fun <T> SQLiteDatabase.inTransaction(block: SQLiteDatabase.() -> T): T {
    beginTransaction()
    try {
        return block().also { setTransactionSuccessful() }
    } finally {
        endTransaction()
    }
}

private inline fun <T> Cursor.rows(read: Cursor.() -> T): List<T> =
    use { c -> buildList { while (c.moveToNext()) add(c.read()) } }
