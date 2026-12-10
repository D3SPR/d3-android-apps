package dev.d3spr.darkfield.calendar.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import dev.d3spr.darkfield.calendar.data.CalendarStore
import dev.d3spr.darkfield.calendar.data.Occurrence
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Everything outside the app that shows events: the home screen widget and the "next up" file. */
object Widgets {
    /** How far ahead the widget looks. */
    const val DAYS = 14

    suspend fun refresh(context: Context) {
        runCatching { AgendaWidget().updateAll(context) }
        runCatching { exportNext(context) }
    }

    /** The visible occurrences that haven't ended yet, from now to [DAYS] ahead. */
    suspend fun upcoming(context: Context, zone: ZoneId = ZoneId.systemDefault()): List<Occurrence> {
        val store = CalendarStore.get(context)
        val hidden = store.settings.value.hidden
        val now = Instant.now()
        val from = LocalDate.now(zone).atStartOfDay(zone).toInstant()
        val to = from.plus(DAYS.toLong(), ChronoUnit.DAYS)
        return store.repo.occurrences(from, to)
            .filter { it.calendarId !in hidden && it.end > now }
            .sortedWith(compareBy<Occurrence> { it.firstDay(zone) }.thenByDescending { it.allDay }.thenBy { it.begin })
    }

    /**
     * The next three events as JSON in the app's external files, for Darkfield
     * on caspian to pick up later (over Tailscale, by whatever syncs that
     * folder). Nothing reads it yet.
     */
    private suspend fun exportNext(context: Context) {
        val next = upcoming(context).filter { !it.allDay }.take(3)
        val store = CalendarStore.get(context)
        val cals = store.repo.calendars().associateBy { it.id }
        val out = next.map { o ->
            NextEvent(
                title = o.title, begin = o.begin.toEpochMilli(), end = o.end.toEpochMilli(),
                calendar = cals[o.calendarId]?.name.orEmpty(),
                color = String.format("#%06X", o.color and 0xFFFFFF),
                location = o.location,
            )
        }
        val dir = context.getExternalFilesDir(null) ?: return
        val file = File(dir, "next.json")
        val tmp = File(dir, "next.json.tmp")
        tmp.writeText(Json.encodeToString(NextFile.serializer(), NextFile(System.currentTimeMillis(), out)))
        tmp.renameTo(file)
    }
}

@Serializable
private data class NextFile(val updated: Long, val events: List<NextEvent>)

@Serializable
private data class NextEvent(val title: String, val begin: Long, val end: Long, val calendar: String, val color: String, val location: String?)
