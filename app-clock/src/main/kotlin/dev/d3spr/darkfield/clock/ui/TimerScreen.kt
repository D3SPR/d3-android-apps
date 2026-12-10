package dev.d3spr.darkfield.clock.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.data.ClockData
import dev.d3spr.darkfield.clock.data.Preset
import dev.d3spr.darkfield.clock.parse.ClockParser
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimerScreen(data: ClockData, onSettings: () -> Unit = {}) {
    val anyRunning = data.timers.any { it.running }
    val now = rememberNow(if (anyRunning) 250 else 1000)
    var focus by rememberSaveable { mutableStateOf<Int?>(null) }
    var creating by remember { mutableStateOf(false) }
    var quick by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalFocusManager.current

    val timers = data.timers
    val hero = timers.firstOrNull { it.id == focus }
        ?: timers.firstOrNull { it.ringing }
        ?: timers.filter { it.running }.minByOrNull { it.endsAt!! }
        ?: timers.lastOrNull()
    val others = timers.filter { it.id != hero?.id }
    val soonest = timers.mapNotNull { it.endsAt }.minOrNull()

    Column(Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTopBar(if (timers.size == 1) "timer" else "timers", strong = "${timers.size}", onSettings = onSettings, end = {
            soonest?.let { BandText("ends ${Format.hhmm(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))}") }
        })

        CutOut(Modifier.fillMaxWidth().clickable(enabled = hero != null) { hero?.let { Clock.toggleTimer(it.id) } }) {
            if (hero != null) {
                val left = hero.remaining(now)
                val state = when { hero.ringing -> "done"; hero.running -> null; left == hero.durationMs -> "ready"; else -> "paused" }
                BandText(listOfNotNull(hero.label.ifBlank { "timer" }, state).joinToString(" · "))
                val text = Format.countdown(left)
                Text(text, style = if (text.length > 5) Darkfield.type.heroCompact else Darkfield.type.hero, color = if (hero.running) Darkfield.colors.ink else Darkfield.colors.inkDim, maxLines = 1)
                BlockGauge(hero.progress(now), Modifier.padding(vertical = 4.dp), color = if (hero.running) Darkfield.colors.accent else Darkfield.colors.inkDim, live = hero.running)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(if (hero.running) "pause" else "start", on = true, onClick = { Clock.toggleTimer(hero.id) })
                    Tag("+1:00", onClick = { Clock.addMinute(hero.id) })
                    if (!hero.running && left != hero.durationMs) Tag("reset", onClick = { Clock.resetTimer(hero.id) })
                    Tag("×", onClick = { Clock.removeTimer(hero.id); focus = null })
                }
            } else {
                BandText("no timers")
                Text("00:00", style = Darkfield.type.hero, color = Darkfield.colors.inkFaint, maxLines = 1)
                BandText("pick a preset below")
            }
        }

        Zone(Modifier.weight(1f).fillMaxWidth()) {
            if (others.isNotEmpty()) {
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(others, key = { it.id }) { t ->
                        DarkfieldRow(
                            lead = Format.countdown(t.remaining(now)),
                            detail = listOfNotNull(t.label.ifBlank { "timer" }, if (t.running) null else "paused").joinToString(" · "),
                            active = t.running,
                            onClick = { focus = t.id },
                            onLongClick = { Clock.removeTimer(t.id) },
                        ) { BlockToggle(t.running, { Clock.toggleTimer(t.id) }) }
                    }
                }
            }
            ZoneTitle("presets", end = { NewTag({ creating = true }) })
            FlowRow(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                data.presets.forEach { p ->
                    Tag(
                        listOf(Format.countdown(p.seconds * 1000L), p.label).filter { it.isNotBlank() }.joinToString(" "),
                        onClick = { Clock.startTimer(p.seconds, p.label); focus = null },
                        onLongClick = { Clock.removePreset(p) },
                    )
                }
            }
        }

        val draft = remember(quick) { ClockParser.timer(quick) }
        val ready = draft.seconds > 0
        QuickAdd(quick, { quick = it }, draft.spans, placeholder = "tea 4m", ready = ready, onAdd = {
            Clock.startTimer(draft.seconds, draft.label.take(16)); quick = ""; focus = null; keyboard.clearFocus()
        }) {
            if (!ready) Chip("type a length", dim = true)
            else {
                Chip(Format.countdown(draft.seconds * 1000L))
                if (draft.label.isNotBlank()) Chip(draft.label, dim = true)
                Chip("ends ${Format.hhmm(Instant.ofEpochMilli(now + draft.seconds * 1000L).atZone(ZoneId.systemDefault()))}", dim = true, border = false)
                Chip("+ preset", dim = true, border = false, onClick = { Clock.addPreset(Preset(draft.label.take(16), draft.seconds)); quick = ""; keyboard.clearFocus() })
            }
        }
    }

    if (creating) NewTimer(onDismiss = { creating = false })
}

/** Type a length like a microwave: digits push in from the right into HH:MM:SS. */
@Composable
private fun NewTimer(onDismiss: () -> Unit) {
    var digits by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(false) }
    val padded = digits.padStart(6, '0')
    val seconds = padded.take(2).toInt() * 3600 + padded.substring(2, 4).toInt() * 60 + padded.takeLast(2).toInt()
    val start = {
        if (seconds > 0) {
            if (keep) Clock.addPreset(Preset(label.trim(), seconds))
            Clock.startTimer(seconds, label.trim())
            onDismiss()
        }
    }
    DarkfieldDialog(
        title = "new timer",
        onDismiss = onDismiss,
        actions = {
            Tag("cancel", onClick = onDismiss)
            Tag("start", on = seconds > 0, onClick = start)
        },
    ) {
        Text(
            "${padded.take(2)}:${padded.substring(2, 4)}:${padded.takeLast(2)}",
            style = Darkfield.type.heroCompact,
            color = if (digits.isEmpty()) Darkfield.colors.inkFaint else Darkfield.colors.ink,
            maxLines = 1,
        )
        Keypad(
            onDigit = { d -> if (digits.length < 6 && !(digits.isEmpty() && d == 0)) digits += d },
            onBack = { digits = digits.dropLast(1) },
        )
        DarkfieldTextField(label, { label = it.take(16) }, placeholder = "label", onDone = start)
        DarkfieldRow("keep", "save as a preset") { BlockToggle(keep, { keep = it }) }
    }
}
