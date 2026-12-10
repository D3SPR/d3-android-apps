package dev.d3spr.darkfield.calendar.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.d3spr.darkfield.calendar.R
import dev.d3spr.darkfield.calendar.data.CalendarStore
import dev.d3spr.darkfield.calendar.data.MAX_ALERT_MINUTES
import dev.d3spr.darkfield.calendar.data.Occurrence
import dev.d3spr.darkfield.calendar.ui.MainActivity
import dev.d3spr.darkfield.calendar.widget.Widgets
import dev.d3spr.darkfield.design.DarkfieldAccent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The app's one alarm went off: post what's due and set the next one. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Reminders.ACTION) return
        Reminders.checkAsync(this, context)
    }
}

/** Alarms don't survive a reboot, and clock or zone changes move them; set them again. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Reminders.checkAsync(this, context)
}

/**
 * Reminders without a calendar provider: one AlarmManager alarm, always set
 * for the next reminder due. Each check posts everything that came due since
 * the last one, then sets the alarm again, so a missed alarm (phone off, app
 * updated) catches up on the next check instead of being lost.
 */
object Reminders {
    const val ACTION = "dev.d3spr.darkfield.calendar.REMINDER"
    private const val CHANNEL = "reminders"
    private const val PREFS = "reminders"
    private const val THROUGH = "through"
    private const val HOUR_MS = 60 * 60 * 1000L
    private const val DAY_MS = 24 * HOUR_MS
    /** Reminders found this late (the phone was off) are dropped without a notification. */
    private const val STALE_MS = DAY_MS
    /** How far ahead to look for the next alarm; past that, just check again later. */
    private const val AHEAD_MS = 62 * DAY_MS
    private const val RECHECK_MS = 60 * DAY_MS
    private val HM = DateTimeFormatter.ofPattern("HH:mm")
    private val lock = Mutex()

    internal fun checkAsync(receiver: BroadcastReceiver, context: Context) {
        val pending = receiver.goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                check(app)
                Widgets.refresh(app)
            } finally {
                pending.finish()
            }
        }
    }

    suspend fun check(context: Context) = lock.withLock {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // First run, or the clock went back: nothing before now is owed.
        val through = prefs.getLong(THROUGH, -1).takeIf { it in 0..now } ?: now
        val store = CalendarStore.get(context)
        val settings = store.settings.value

        // Alarms fall up to four weeks before their event, or a day after it starts (all-day ones
        // shift a day more for UTC), so look that much either side.
        val lead = MAX_ALERT_MINUTES * 60_000L
        val alarms = runCatching {
            store.repo.occurrences(Instant.ofEpochMilli(through - 2 * DAY_MS), Instant.ofEpochMilli(now + AHEAD_MS + lead + 2 * DAY_MS))
        }.getOrElse { emptyList() }
            .flatMap { o -> o.reminders.map { m -> Due(o, m, alarmAt(o, m)) } }
            .sortedBy { it.at }

        val post = settings.notify && NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (post) channel(context)
        alarms.filter { it.at in (through + 1)..now }.forEach { d ->
            if (post && d.o.calendarId !in settings.hidden && now - d.at < STALE_MS) notify(context, d)
        }
        prefs.edit().putLong(THROUGH, now).apply()

        val next = alarms.firstOrNull { it.at > now && it.at <= now + AHEAD_MS }?.at ?: (now + RECHECK_MS)
        schedule(context, next)
    }

    /** Timed events remind before they begin; all-day ones before local midnight starting their first day. */
    private fun alarmAt(o: Occurrence, minutes: Int): Long {
        val begin = if (o.allDay) {
            o.begin.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } else {
            o.begin.toEpochMilli()
        }
        return begin - minutes * 60_000L
    }

    private fun schedule(context: Context, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, ReminderReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun channel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Event reminders from your calendars"
            },
        )
    }

    private fun notify(context: Context, d: Due) {
        val o = d.o
        val zone = if (o.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        val start = o.begin.atZone(zone)
        val end = o.end.atZone(zone)
        val whenText = when {
            o.allDay -> "ALL DAY"
            o.moment -> HM.format(start)
            else -> "${HM.format(start)}–${HM.format(end)}"
        }
        val text = listOfNotNull(whenText, o.location?.uppercase()).joinToString(" · ")
        val id = listOf(o.eventId, o.begin.toEpochMilli(), d.minutes).hashCode()
        val open = PendingIntent.getActivity(
            context, id, MainActivity.openDay(context, start.toLocalDate()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_calendar)
            .setColor(DarkfieldAccent.pair(context).accent.toArgb())
            .setContentTitle(o.title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(if (o.allDay) d.at else o.begin.toEpochMilli())
            .setShowWhen(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify("event", id, n)
    }

    private class Due(val o: Occurrence, val minutes: Int, val at: Long)
}
