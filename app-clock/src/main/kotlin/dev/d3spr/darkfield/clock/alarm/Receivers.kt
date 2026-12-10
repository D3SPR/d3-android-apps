package dev.d3spr.darkfield.clock.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.ring.Ring
import dev.d3spr.darkfield.clock.ring.RingService

/** An alarm or timer is due: hand it to the ringing service. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Clock.init(context)
        val id = intent.getIntExtra(Scheduler.EXTRA_ID, -1)
        val kind = when (intent.action) {
            Scheduler.ACTION_ALARM -> Ring.Kind.ALARM
            Scheduler.ACTION_TIMER -> Ring.Kind.TIMER
            else -> return
        }
        RingService.start(context, kind, id)
    }
}

/**
 * AlarmManager forgets everything on reboot, and wall-clock alarms need
 * re-arming when the time or zone changes. Runs before first unlock too.
 */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Clock.init(context)
        Clock.resync()
    }
}
