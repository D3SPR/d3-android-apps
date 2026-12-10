package dev.d3spr.darkfield.clock.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.d3spr.darkfield.clock.data.ClockData
import dev.d3spr.darkfield.clock.ui.MainActivity
import java.time.ZonedDateTime

/**
 * Keeps AlarmManager in step with the store. Alarms use setAlarmClock(), the
 * one AlarmManager call that's exact, wakes the phone from Doze and shows in
 * the status bar and lock screen. Timers use exact-while-idle, so they don't
 * pose as the "next alarm".
 */
object Scheduler {
    const val ACTION_ALARM = "dev.d3spr.darkfield.clock.ALARM"
    const val ACTION_TIMER = "dev.d3spr.darkfield.clock.TIMER"
    const val EXTRA_ID = "id"

    fun sync(context: Context, before: ClockData, after: ClockData) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = ZonedDateTime.now()

        val kept = after.alarms.map { it.id }.toSet()
        before.alarms.filter { it.id !in kept }.forEach { am.cancel(alarmIntent(context, it.id)) }
        for (alarm in after.alarms) {
            val pi = alarmIntent(context, alarm.id)
            val at = Schedule.next(alarm, now)
            if (at == null) am.cancel(pi)
            else am.setAlarmClock(AlarmManager.AlarmClockInfo(at.toInstant().toEpochMilli(), showIntent(context)), pi)
        }

        val keptTimers = after.timers.map { it.id }.toSet()
        before.timers.filter { it.id !in keptTimers }.forEach { am.cancel(timerIntent(context, it.id)) }
        for (timer in after.timers) {
            val pi = timerIntent(context, timer.id)
            val end = timer.endsAt
            if (end == null || timer.ringing) am.cancel(pi)
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pi)
        }
    }

    private fun alarmIntent(context: Context, id: Int) = broadcast(context, ACTION_ALARM, id)
    private fun timerIntent(context: Context, id: Int) = broadcast(context, ACTION_TIMER, id)

    private fun broadcast(context: Context, action: String, id: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id,
        Intent(context, AlarmReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun showIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )
}
