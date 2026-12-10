package dev.d3spr.darkfield.garage.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.d3spr.darkfield.garage.R
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.DueStatus
import dev.d3spr.darkfield.garage.data.Fmt
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.data.ServiceItem
import dev.d3spr.darkfield.garage.data.Stage
import dev.d3spr.darkfield.garage.obd.CodeBook
import dev.d3spr.darkfield.garage.ui.MainActivity
import dev.d3spr.darkfield.garage.ui.Tab

/** The three things worth interrupting Jack for: new codes, service coming due, and an odometer check. */
object Notices {
    const val CHANNEL_CODES = "codes"
    const val CHANNEL_DUE = "due"
    const val CHANNEL_ODOMETER = "odometer"

    fun channels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_CODES, "Trouble codes", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "The car set a new code while connected"
                },
                NotificationChannel(CHANNEL_DUE, "Service due", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Maintenance, registration, inspection and insurance coming up"
                },
                NotificationChannel(CHANNEL_ODOMETER, "Odometer check", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Now and then, what the dash says, to keep the estimate honest"
                },
            )
        )
    }

    private fun nm(context: Context) = context.getSystemService(NotificationManager::class.java)

    private fun open(context: Context, tab: Tab, request: Int): PendingIntent = PendingIntent.getActivity(
        context, request,
        Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, tab.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun base(context: Context, channel: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat_garage)
        .setAutoCancel(true)

    fun codes(context: Context, car: Car, codes: List<String>) {
        if (codes.isEmpty() || !nm(context).areNotificationsEnabled()) return
        val book = CodeBook.get(context)
        val first = codes.first()
        val title = if (codes.size == 1) "${car.name} set $first" else "${car.name} set ${codes.size} codes"
        val text = if (codes.size == 1) book.lookup(first).text
        else codes.joinToString(" · ")
        nm(context).notify(
            "codes:${car.id}".hashCode(),
            base(context, CHANNEL_CODES)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_STATUS)
                .setContentIntent(open(context, Tab.CODES, 1))
                .build(),
        )
    }

    fun due(context: Context, car: Car, item: ServiceItem, status: DueStatus) {
        if (!nm(context).areNotificationsEnabled()) return
        val fmt = Fmt(Garage.value.settings.units)
        val word = if (status.stage == Stage.OVERDUE) "overdue" else "due soon"
        val parts = buildList {
            status.milesLeft?.let { add(if (it < 0) "${fmt.distance(-it)} over" else "${fmt.distance(it)} left") }
            status.daysLeft?.let { add(Fmt.days(it)) }
        }
        nm(context).notify(
            "due:${item.id}".hashCode(),
            base(context, CHANNEL_DUE)
                .setContentTitle("${item.name} $word")
                .setContentText((listOf(car.name) + parts).joinToString(" · "))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(open(context, Tab.SERVICE, 2))
                .build(),
        )
    }

    fun odometer(context: Context, car: Car) {
        if (!nm(context).areNotificationsEnabled()) return
        val fmt = Fmt(Garage.value.settings.units)
        val text = if (car.hasOdometer) "the estimate says about ${fmt.distance(car.odometer)}; tap to correct it"
        else "tap to set it so service can count down"
        nm(context).notify(
            "odo:${car.id}".hashCode(),
            base(context, CHANNEL_ODOMETER)
                .setContentTitle("What does ${car.name}'s dash say?")
                .setContentText(text)
                .setContentIntent(open(context, Tab.SERVICE, 3))
                .build(),
        )
    }
}
