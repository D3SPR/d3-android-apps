package dev.d3spr.darkfield.clock

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dev.d3spr.darkfield.clock.data.Clock

class ClockApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Clock.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                // Silent at the channel level: the service plays the tone itself so it can fade it in.
                NotificationChannel(CHANNEL_RINGING, "Ringing", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Alarms and timers while they ring"
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                },
                NotificationChannel(CHANNEL_MISSED, "Missed alarms", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "An alarm rang for ten minutes without an answer"
                },
            )
        )
        // Cheap and idempotent: makes sure AlarmManager matches the store whenever the process starts.
        Clock.resync()
    }

    companion object {
        const val CHANNEL_RINGING = "ringing"
        const val CHANNEL_MISSED = "missed"
    }
}
