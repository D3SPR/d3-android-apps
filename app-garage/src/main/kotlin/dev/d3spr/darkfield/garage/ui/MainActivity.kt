package dev.d3spr.darkfield.garage.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.KeyTabs
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.link.Live
import kotlinx.coroutines.delay

enum class Tab { DASH, CODES, SERVICE, FUEL }

private val TABS = listOf("dash", "codes", "service", "fuel")

class MainActivity : ComponentActivity() {
    private val tab = mutableStateOf(Tab.DASH)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) tabFrom(intent)?.let { tab.value = it }
        else savedInstanceState.getString(EXTRA_TAB)?.let { n -> Tab.entries.firstOrNull { it.name == n } }?.let { tab.value = it }
        setContent { DarkfieldTheme { Home(tab.value) { tab.value = it } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tabFrom(intent)?.let { tab.value = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_TAB, tab.value.name)
    }

    private fun tabFrom(intent: Intent?): Tab? =
        intent?.getStringExtra(EXTRA_TAB)?.let { n -> Tab.entries.firstOrNull { it.name == n } }

    companion object {
        const val EXTRA_TAB = "tab"
    }
}

@Composable
private fun Home(tab: Tab, onTab: (Tab) -> Unit) {
    val data by Garage.state.collectAsStateWithLifecycle()
    val readiness = rememberReadiness()
    var garage by rememberSaveable { mutableStateOf(false) }

    // The app being open is reason enough to hold the link; the companion
    // service holds it while the car is around and the app is closed.
    LifecycleResumeEffect(Unit) {
        val release = Live.watch()
        onPauseOrDispose { release() }
    }

    val car = data.activeCar
    if (car == null) {
        FirstCar()
        return
    }
    BackHandler(garage) { garage = false }
    if (garage) {
        GarageSheet(data, car, onClose = { garage = false })
        return
    }
    val open = { garage = true }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.DASH -> DashScreen(data, car, readiness, open)
                Tab.CODES -> CodesScreen(data, car, open)
                Tab.SERVICE -> ServiceScreen(data, car, open)
                Tab.FUEL -> FuelScreen(data, car, open)
            }
        }
        KeyTabs(TABS, tab.ordinal, { onTab(Tab.entries[it]) })
    }
}

/** No cars yet: the one question that matters, then straight into the dashboard. */
@Composable
private fun FirstCar() {
    var name by rememberSaveable { mutableStateOf("") }
    val add = { Garage.addCar(name.trim().ifEmpty { "my car" }); Unit }
    Column(
        Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        DarkfieldTopBar("", strong = "garage")
        CutOut(Modifier.fillMaxWidth()) {
            BandText("first car")
            Text("What do you drive?", style = Darkfield.type.title, color = Darkfield.colors.ink)
            Note("A name is enough. Service intervals start from sensible defaults; change them any time.", Modifier.padding(top = 4.dp))
        }
        Field("name", name, { name = it }, placeholder = "cruze", onDone = add)
        Box(Modifier.fillMaxWidth()) { Tag("add car", Modifier.align(Alignment.CenterEnd), on = true, onClick = add) }
    }
}

/** The current time, ticking every [periodMs]. */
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
 * What keeps the garage from doing its job: no nearby-devices permission
 * (can't reach the dongle) or notifications off (no due reminders).
 * Rechecked whenever the app comes back to the front.
 */
class Readiness(val problem: String?, val fix: () -> Unit)

// Notifications only became a runtime permission in 13; on 12 asking reads as a permanent "denied".
private val WANTED = listOfNotNull(
    Manifest.permission.BLUETOOTH_CONNECT,
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
)

@Composable
private fun rememberReadiness(): Readiness {
    val context = LocalContext.current
    var check by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { check++; onPauseOrDispose {} }
    var fromFix by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        check++
        if (Manifest.permission.BLUETOOTH_CONNECT in result) Live.retry()
        // Android stops showing the prompt after two refusals; send FIX to settings instead of doing nothing.
        if (fromFix && result.values.any { !it }) context.openAppDetails()
        fromFix = false
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    fun missing(p: String) = ContextCompat.checkSelfPermission(context, p) != PackageManager.PERMISSION_GRANTED
    LaunchedEffect(Unit) {
        val need = WANTED.filter(::missing)
        if (need.isNotEmpty() && !asked) { asked = true; ask.launch(need.toTypedArray()) }
    }
    return remember(check) {
        val again = { fromFix = true; ask.launch(WANTED.filter(::missing).toTypedArray()) }
        when {
            missing(Manifest.permission.BLUETOOTH_CONNECT) -> Readiness("nearby devices off · can't reach the dongle", again)
            Build.VERSION.SDK_INT >= 33 && missing(Manifest.permission.POST_NOTIFICATIONS) -> Readiness("notifications off · no due reminders", again)
            !NotificationManagerCompat.from(context).areNotificationsEnabled() ->
                Readiness("notifications off · no due reminders") { context.openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS) }
            else -> Readiness(null) {}
        }
    }
}

fun Context.openSettings(action: String) {
    runCatching { startActivity(Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
}

private fun Context.openAppDetails() {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
    if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { startActivity(intent) }
}
