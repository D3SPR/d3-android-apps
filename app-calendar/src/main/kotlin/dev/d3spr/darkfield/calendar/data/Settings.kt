package dev.d3spr.darkfield.calendar.data

import kotlinx.serialization.Serializable

/** The app's few settings, plus which calendars are hidden. */
@Serializable
data class Settings(
    /** Where quick add puts events with no #calendar; null: the first shown one. */
    val defaultCalendar: Long? = null,
    /** Minutes before; null for no reminder on new events. */
    val defaultReminder: Int? = 15,
    val defaultMinutes: Int = 60,
    /** 1 = Monday … 7 = Sunday; null follows the phone's locale. */
    val weekStart: Int? = null,
    /** The app's own reminders; off silences them all. */
    val notify: Boolean = true,
    val hidden: Set<Long> = emptySet(),
    /** Which storage these ids refer to: 0 was the system provider, 1 the app's own database. */
    val storage: Int = 0,
)

/** A deleted event, kept for [CalendarStore.TRASH_DAYS] days so it can come back. */
@Serializable
data class TrashedEvent(
    val draft: EventDraft,
    val deletedAt: Long,
    /** The calendar's name, so the trash still reads well if the calendar goes. */
    val calendarName: String,
)

@Serializable
data class Trash(val events: List<TrashedEvent> = emptyList())
