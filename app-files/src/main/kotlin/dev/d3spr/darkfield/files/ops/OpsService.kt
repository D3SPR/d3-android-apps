package dev.d3spr.darkfield.files.ops

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.d3spr.darkfield.files.FilesActivity
import dev.d3spr.darkfield.files.FilesApp
import dev.d3spr.darkfield.files.R
import dev.d3spr.darkfield.files.data.Fmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps a long copy or extract alive when Files goes to the background, with
 * the progress in a notification. Comes up when work is queued and stops
 * itself once the queue is empty.
 */
class OpsService : LifecycleService() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "File operations", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, ID, build(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val ops = (application as FilesApp).ops
        lifecycleScope.launch {
            ops.progress.collectLatest { p ->
                if (p == null) {
                    // Give the next queued job a moment to start before going away.
                    delay(1500)
                    stopSelf()
                } else {
                    nm.notify(ID, build(p))
                }
            }
        }
    }

    private fun build(p: Progress?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, FilesActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(p?.title ?: "Files")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (p != null) {
            val text = buildString {
                append(p.detail)
                if (p.total > 0) append(" · ${Fmt.size(p.done)} / ${Fmt.size(p.total)}")
                if (p.bytesPerSec > 0) append(" · ${Fmt.size(p.bytesPerSec)}/s")
            }
            b.setContentText(text)
            if (p.total > 0 || p.itemsTotal > 0) b.setProgress(1000, (p.fraction * 1000).toInt(), false) else b.setProgress(0, 0, true)
        }
        return b.build()
    }

    companion object {
        private const val CHANNEL = "ops"
        private const val ID = 7

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, OpsService::class.java)) }
        }
    }
}
