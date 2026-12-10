package dev.d3spr.darkfield.clock.ring

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.d3spr.darkfield.clock.ClockApp
import dev.d3spr.darkfield.clock.R
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.data.Sound
import dev.d3spr.darkfield.clock.ui.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.pow

/** By name, not id, so a stored uri survives rebuilds. */
fun chimeUri(context: Context): Uri = Uri.parse("android.resource://${context.packageName}/raw/darkfield_chime")

fun soundUri(context: Context, sound: Sound): Uri = if (sound.uri == Sound.CHIME) chimeUri(context) else Uri.parse(sound.uri)

/**
 * Rings an alarm or timer: a foreground service that plays the alarm tone
 * on the alarm stream, fading it in, vibrates, and posts a full-screen
 * notification that opens [RingActivity] over the lock screen. It gives up
 * after ten minutes and leaves a "missed" note.
 */
class RingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var ramp: Job? = null
    private var timeout: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Clock.init(this)
        when (intent?.action) {
            ACTION_START -> {
                val kind = Ring.Kind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: return START_NOT_STICKY)
                start(kind, intent.getIntExtra(EXTRA_ID, -1))
            }
            ACTION_MORE -> Ringing.current.value?.let { r ->
                if (r.kind == Ring.Kind.TIMER) { Clock.addMinute(r.id); finish() }
            } ?: stopIfIdle()
            ACTION_STOP -> Ringing.current.value?.let { r ->
                if (r.kind == Ring.Kind.TIMER) Clock.resetTimer(r.id)
                finish()
            } ?: stopIfIdle()
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun start(kind: Ring.Kind, id: Int) {
        val data = Clock.data
        val ring: Ring
        val rampMs: Long
        val vibrate: Boolean
        val sound: Sound?
        when (kind) {
            Ring.Kind.ALARM -> {
                val a = data.alarms.firstOrNull { it.id == id } ?: return stopIfIdle()
                ring = Ring(kind, id, Format.hhmm(a.hour, a.minute), a.label.ifBlank { Format.daysLabel(a.days) }, System.currentTimeMillis())
                rampMs = a.rampSeconds * 1000L
                vibrate = a.vibrate
                sound = a.sound ?: data.defaultSound
                Clock.alarmFired(id)
            }
            Ring.Kind.TIMER -> {
                val t = data.timers.firstOrNull { it.id == id } ?: return stopIfIdle()
                ring = Ring(kind, id, Format.countdown(t.durationMs), t.label.ifBlank { "timer" }, System.currentTimeMillis())
                rampMs = 5_000
                vibrate = true
                sound = data.defaultSound
                Clock.timerFired(id)
            }
        }
        // A second alarm while one rings takes over the screen and the sound.
        stopSound()
        goForeground(ring)
        Ringing.set(ring)
        playSound(sound, rampMs)
        if (vibrate) vibrate()
        timeout?.cancel()
        timeout = scope.launch {
            delay(TIMEOUT_MS)
            if (ring.kind == Ring.Kind.ALARM) postMissed(ring) else Clock.resetTimer(ring.id)
            finish()
        }
    }

    private fun goForeground(ring: Ring) {
        val full = PendingIntent.getActivity(
            this, 0,
            Intent(this, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, ClockApp.CHANNEL_RINGING)
            .setSmallIcon(R.drawable.ic_stat_clock)
            .setContentTitle(ring.time)
            .setContentText(ring.title)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            // No setSilent(): AndroidX does it by grouping the notification with
            // "don't alert", which also blocks the full-screen ring screen. The
            // channel is already silent; the service plays the sound itself.
            .setOnlyAlertOnce(true)
            .setContentIntent(full)
            .setFullScreenIntent(full, true)
            .apply { if (ring.kind == Ring.Kind.TIMER) addAction(0, "+1 min", serviceIntent(this@RingService, ACTION_MORE)) }
            .addAction(0, "Stop", serviceIntent(this, ACTION_STOP))
            .build()
        // systemExempted is the type for alarm apps holding USE_EXACT_ALARM;
        // mediaPlayback is the fallback if a build refuses it.
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } catch (e: Exception) {
            Log.w(TAG, "systemExempted refused, using mediaPlayback", e)
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }
    }

    private val alarmAudio = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Plays [sound], else the phone's alarm sound, else the bundled chime: whichever opens first. */
    private fun playSound(sound: Sound?, rampMs: Long) {
        val am = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(alarmAudio).build()
            .also { am.requestAudioFocus(it) }
        val system = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val mp = listOfNotNull(sound?.let { soundUri(this, it) }, system, chimeUri(this)).firstNotNullOfOrNull { uri ->
            try {
                MediaPlayer().apply {
                    setAudioAttributes(alarmAudio)
                    setWakeMode(this@RingService, PowerManager.PARTIAL_WAKE_LOCK)
                    setDataSource(this@RingService, uri)
                    isLooping = true
                    prepare()
                }
            } catch (e: Exception) {
                Log.w(TAG, "can't play $uri", e)
                null
            }
        } ?: return
        player = mp
        // Ramp in decibels, -36 dB up to full, so it sounds like a steady rise rather than a jump at the end.
        fun gain(t: Float) = 10f.pow((t - 1f) * 36f / 20f)
        if (rampMs <= 0) {
            mp.setVolume(1f, 1f); Ringing.setVolume(1f)
        } else {
            mp.setVolume(gain(0f), gain(0f)); Ringing.setVolume(0f)
        }
        mp.start()
        ramp?.cancel()
        if (rampMs > 0) ramp = scope.launch {
            val start = System.currentTimeMillis()
            while (isActive) {
                val t = ((System.currentTimeMillis() - start).toFloat() / rampMs).coerceIn(0f, 1f)
                player?.setVolume(gain(t), gain(t))
                Ringing.setVolume(t)
                if (t >= 1f) break
                delay(100)
            }
        }
    }

    private fun vibrate() {
        val v = getSystemService(VibratorManager::class.java).defaultVibrator
        val pattern = VibrationEffect.createWaveform(longArrayOf(0, 600, 900), 0)
        if (Build.VERSION.SDK_INT >= 33) v.vibrate(pattern, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") v.vibrate(pattern, alarmAudio)
    }

    private fun stopSound() {
        ramp?.cancel()
        player?.run { runCatching { stop() }; release() }
        player = null
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
        getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
    }

    private fun postMissed(ring: Ring) {
        val open = PendingIntent.getActivity(
            this, 1, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE,
        )
        val n: Notification = NotificationCompat.Builder(this, ClockApp.CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_stat_clock)
            .setContentTitle("Missed alarm ${ring.time}")
            .setContentText(ring.title)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(ring.id + MISSED_BASE, n) }
    }

    private fun finish() {
        timeout?.cancel()
        stopSound()
        Ringing.set(null)
        Ringing.setVolume(0f)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopIfIdle() {
        if (Ringing.current.value == null) stopSelf()
    }

    override fun onDestroy() {
        stopSound()
        Ringing.set(null)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RingService"
        const val ACTION_START = "dev.d3spr.darkfield.clock.ring.START"
        /** A timer's +1 min. Alarms have no snooze. */
        const val ACTION_MORE = "dev.d3spr.darkfield.clock.ring.MORE"
        const val ACTION_STOP = "dev.d3spr.darkfield.clock.ring.STOP"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_ID = "id"
        private const val NOTIFICATION_ID = 7
        private const val MISSED_BASE = 10_000
        private const val TIMEOUT_MS = 10 * 60_000L

        fun start(context: Context, kind: Ring.Kind, id: Int) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RingService::class.java).setAction(ACTION_START).putExtra(EXTRA_KIND, kind.name).putExtra(EXTRA_ID, id),
            )
        }

        /** Stop whatever's ringing (or give a timer a minute more), from the ring screen. */
        fun send(context: Context, action: String) {
            context.startService(Intent(context, RingService::class.java).setAction(action))
        }

        private fun serviceIntent(context: Context, action: String): PendingIntent = PendingIntent.getService(
            context, action.hashCode(), Intent(context, RingService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
