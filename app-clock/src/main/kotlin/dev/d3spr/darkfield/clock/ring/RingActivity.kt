package dev.d3spr.darkfield.clock.ring

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.clock.ui.Format
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.HoldToConfirm
import java.time.ZonedDateTime

/**
 * The ringing screen, shown over the lock screen. The cut-out's dashes march
 * while it rings; hold the bar to stop. A timer also takes a tap for +1 min.
 */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        // Back shouldn't silently dismiss an alarm: you hold to stop it.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() {} })
        setContent {
            DarkfieldTheme {
                val ring by Ringing.current.collectAsStateWithLifecycle()
                val volume by Ringing.volume.collectAsStateWithLifecycle()
                LaunchedEffect(ring) { if (ring == null) finish() }
                ring?.let {
                    RingScreen(
                        it, volume,
                        onMore = { RingService.send(this, RingService.ACTION_MORE) },
                        onStop = { RingService.send(this, RingService.ACTION_STOP) },
                    )
                }
            }
        }
    }
}

private const val STEPS = "▁▂▃▄▅▆▇█"

@Composable
private fun RingScreen(ring: Ring, volume: Float, onMore: () -> Unit, onStop: () -> Unit) {
    val c = Darkfield.colors
    val now = remember { ZonedDateTime.now() }
    val alarm = ring.kind == Ring.Kind.ALARM
    Column(
        Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge).navigationBarsPadding().padding(bottom = DarkfieldSpace.gap),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        DarkfieldTopBar(Format.date(now), strong = Format.day(now.dayOfWeek), end = {
            BandText("volume")
            val lit = (volume * STEPS.length).toInt().coerceIn(1, STEPS.length)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = c.accent)) { append(STEPS.take(lit)) }
                    withStyle(SpanStyle(color = c.inkFaint)) { append(STEPS.drop(lit)) }
                },
                style = Darkfield.type.gauge,
            )
        })
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable(remember { MutableInteractionSource() }, null, enabled = !alarm, onClickLabel = "one more minute", onClick = onMore),
            verticalArrangement = Arrangement.Center,
        ) {
            CutOut(Modifier.fillMaxWidth(), marching = true) {
                BandText(ring.title)
                Text(if (alarm) ring.time else "00:00", style = Darkfield.type.hero, color = c.ink, maxLines = 1)
                BandText(if (alarm) "hold below to stop" else "${ring.time} done · tap for +1 min")
            }
        }
        HoldToConfirm("hold to stop", onStop)
    }
}
