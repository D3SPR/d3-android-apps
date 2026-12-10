package dev.d3spr.darkfield.clock.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameMillis
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.data.Stopwatch
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.Sparkline
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.design.components.Hint

@Composable
fun StopwatchScreen(sw: Stopwatch, onSettings: () -> Unit = {}) {
    // Every frame while running, so the hundredths roll; idle otherwise.
    val now by produceState(System.currentTimeMillis(), sw.running) {
        value = System.currentTimeMillis()
        while (sw.running) withFrameMillis { value = System.currentTimeMillis() }
    }
    val elapsed = sw.elapsed(now)
    val laps = sw.laps
    val current = elapsed - (sw.splits.lastOrNull() ?: 0)
    val best = laps.minOrNull()
    val worst = laps.maxOrNull()
    val status = when { sw.running -> "running"; elapsed > 0 -> "paused"; else -> "ready" }

    Column(Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTopBar("", strong = status, onSettings = onSettings, end = { if (elapsed > 0) BandText("lap ${laps.size + 1}") })

        CutOut(Modifier.fillMaxWidth().clickable { Clock.toggleStopwatch() }) {
            val main = Format.elapsed(elapsed)
            Text(main, style = if (main.length > 5) Darkfield.type.heroCompact else Darkfield.type.hero, color = if (sw.running) Darkfield.colors.ink else Darkfield.colors.inkDim, maxLines = 1)
            BandText(".${Format.hundredths(elapsed)} · tap to ${if (sw.running) "pause" else "start"}")
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (sw.running) Tag("lap", on = true, onClick = { Clock.lap() })
                else if (elapsed > 0) Tag("reset", onClick = { Clock.resetStopwatch() })
            }
        }

        Zone(Modifier.weight(1f).fillMaxWidth()) {
            ZoneTitle("lap times", end = { if (laps.size >= 2) Sparkline(laps.takeLast(12).map { it.toFloat() }) })
            if (elapsed == 0L) Hint("Tap the time to start.")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (elapsed > 0) item("now") {
                    DarkfieldRow("%02d".format(laps.size + 1), Format.lap(current), leadColor = Darkfield.colors.accent) {
                        Text("now", color = Darkfield.colors.inkDim, style = Darkfield.type.meta)
                    }
                }
                items(laps.indices.reversed().toList(), key = { it }) { i ->
                    val lap = laps[i]
                    val (note, color) = when {
                        laps.size >= 2 && lap == best -> "best" to Darkfield.colors.good
                        laps.size >= 2 && lap == worst -> Format.delta(lap - best!!) to Darkfield.colors.warn
                        best != null && laps.size >= 2 -> Format.delta(lap - best) to Darkfield.colors.inkDim
                        else -> "" to Darkfield.colors.inkDim
                    }
                    DarkfieldRow("%02d".format(i + 1), Format.lap(lap), leadColor = Darkfield.colors.ink) {
                        Text(note, color = color, style = Darkfield.type.meta)
                    }
                }
            }
        }
    }
}
