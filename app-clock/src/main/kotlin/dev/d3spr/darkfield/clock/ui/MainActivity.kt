package dev.d3spr.darkfield.clock.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.design.components.KeyTabs
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DarkfieldTheme { ClockHome() } }
    }
}

private val TABS = listOf("alarm", "timer", "watch", "world")

@Composable
private fun ClockHome() {
    val data by Clock.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val readiness = rememberReadiness()
    var look by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> AlarmScreen(data, readiness) { look = true }
                1 -> TimerScreen(data) { look = true }
                2 -> StopwatchScreen(data.stopwatch) { look = true }
                3 -> WorldScreen(data.zones) { look = true }
            }
        }
        // Long-press any tab (or the cog) for settings: accent and default sound.
        KeyTabs(TABS, tab, { tab = it }, onLongPress = { look = true })
    }
    if (look) ClockSettings { look = false }
}

/** The current time, ticking every [periodMs], aligned to the period so seconds change on the second. */
@Composable
fun rememberNow(periodMs: Long = 1000): Long {
    val now by produceState(System.currentTimeMillis(), periodMs) {
        while (true) {
            val t = System.currentTimeMillis()
            value = t
            delay(periodMs - t % periodMs)
        }
    }
    return now
}

/**
 * What stops an alarm from reaching the screen: notifications off, or (on
 * Android 14+) no full-screen permission. Rechecked whenever the app comes
 * back to the front, so returning from Settings clears the warning.
 */
class Readiness(val problem: String?, val fix: () -> Unit)

@Composable
private fun rememberReadiness(): Readiness {
    val context = LocalContext.current
    var check by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { check++; onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { check++ }
    var asked by rememberSaveable { mutableStateOf(false) }
    val needsPermission = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    // Ask once on first open; after that the warning row's FIX does it.
    LaunchedEffect(Unit) {
        if (needsPermission && !asked) { asked = true; ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    return remember(check, needsPermission) {
        val nm = context.getSystemService(NotificationManager::class.java)
        when {
            needsPermission -> Readiness("notifications off · alarms can't show") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
            !NotificationManagerCompat.from(context).areNotificationsEnabled() ->
                Readiness("notifications off · alarms can't show") { context.openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS) }
            Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent() ->
                Readiness("can't take the lock screen when ringing") { context.openSettings(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) }
            else -> Readiness(null) {}
        }
    }
}

private fun Context.openSettings(action: String) {
    val intent = Intent(action)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .apply { if (action == Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) data = Uri.parse("package:$packageName") }
    runCatching { startActivity(intent) }
}
