package dev.d3spr.darkfield.garage.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.d3spr.darkfield.garage.data.Due
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.data.Odometer
import dev.d3spr.darkfield.garage.data.Stage
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Once a day: ping each service item as it crosses into due-soon and again into overdue, and the odometer nudge. */
class DueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Garage.init(applicationContext)
        check(applicationContext, System.currentTimeMillis())
        return Result.success()
    }

    companion object {
        private const val NAME = "due"
        private const val ASK_EVERY_MS = 7 * 86_400_000L

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DueWorker>(1, TimeUnit.DAYS).build(),
            )
        }

        fun check(context: Context, now: Long) {
            val today = LocalDate.now().toEpochDay()
            val data = Garage.value
            for (car in data.liveCars) {
                val odometer = car.odometer.takeIf { car.hasOdometer }
                for (item in data.itemsFor(car.id)) {
                    val status = Due.status(item, odometer, today)
                    when {
                        // Done since the last ping, or the interval changed: forget what was sent.
                        status.stage < item.notified -> Garage.setNotified(item.id, status.stage)
                        status.stage > item.notified && status.stage >= Stage.SOON -> {
                            Notices.due(context, car, item, status)
                            Garage.setNotified(item.id, status.stage)
                        }
                    }
                }
                if (Odometer.shouldAsk(car, now) && now - car.odometerAskedAt >= ASK_EVERY_MS) {
                    Notices.odometer(context, car)
                    Garage.updateCar(car.id) { it.copy(odometerAskedAt = now) }
                }
            }
        }
    }
}
