package dev.d3spr.darkfield.clock.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.clock.alarm.Schedule
import dev.d3spr.darkfield.clock.data.Alarm
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.data.ClockData
import dev.d3spr.darkfield.clock.data.Sound
import dev.d3spr.darkfield.clock.parse.AlarmDraft
import dev.d3spr.darkfield.clock.parse.ClockParser
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

@Composable
fun AlarmScreen(data: ClockData, readiness: Readiness, onSettings: () -> Unit = {}) {
    val now = rememberNow(15_000)
    val zone = ZoneId.systemDefault()
    val zNow = Instant.ofEpochMilli(now).atZone(zone)
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var advanced by remember { mutableStateOf<Int?>(null) }
    var quick by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val blank = { Alarm(id = -1, hour = 7, minute = 0) }

    val upcoming = data.alarms.mapNotNull { a -> Schedule.next(a, zNow)?.let { a to it } }.minByOrNull { it.second }

    Column(Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTopBar(Format.date(zNow), strong = Format.day(zNow.dayOfWeek), onSettings = onSettings, end = {
            val on = data.alarms.count { it.enabled }
            BandText(if (on == 1) "1 alarm" else "$on alarms")
        })

        readiness.problem?.let { problem ->
            Band(end = { Tag("fix", on = true, color = Darkfield.colors.warn, onClick = readiness.fix) }) {
                BandText(problem, strong = "!", color = Darkfield.colors.warn)
            }
        }

        CutOut(Modifier.fillMaxWidth().clickable { editing = upcoming?.first ?: blank() }) {
            if (upcoming != null) {
                val (a, at) = upcoming
                BandText(listOf("next", a.label.ifBlank { Format.daysLabel(a.days) }).joinToString(" · "))
                AnimatedContent(
                    Format.hhmm(at),
                    transitionSpec = {
                        (slideInVertically(DarkfieldMotion.enter()) { it / 3 } + fadeIn(DarkfieldMotion.enter()))
                            .togetherWith(slideOutVertically(DarkfieldMotion.exit()) { -it / 3 } + fadeOut(DarkfieldMotion.exit()))
                    },
                    label = "next",
                ) { Text(it, style = Darkfield.type.hero, color = Darkfield.colors.ink, maxLines = 1) }
                val when_ = if (at.toLocalDate() != zNow.toLocalDate() && at.toLocalDate() != zNow.toLocalDate().plusDays(1)) " · ${Format.dayDate(at)}" else ""
                BandText("in ${Format.until(now, at.toInstant().toEpochMilli())}$when_" + skipNote(data.alarms))
            } else {
                BandText("no alarms on")
                Text("--:--", style = Darkfield.type.hero, color = Darkfield.colors.inkFaint, maxLines = 1)
                BandText("tap here or + new to set one")
            }
        }

        Zone(Modifier.weight(1f).fillMaxWidth()) {
            ZoneTitle("all alarms", end = { NewTag({ editing = blank() }) })
            if (data.alarms.isEmpty()) {
                BandText("nothing yet", Modifier.padding(horizontal = 6.dp), color = Darkfield.colors.inkDim)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(data.alarms.sortedWith(compareBy({ it.hour }, { it.minute })), key = { it.id }) { a ->
                    DarkfieldRow(
                        lead = Format.hhmm(a.hour, a.minute),
                        detail = rowDetail(a, zNow),
                        active = a.enabled,
                        onClick = { editing = a },
                        onLongClick = { advanced = a.id },
                    ) { BlockToggle(a.enabled, { Clock.setEnabled(a.id, it) }) }
                }
            }
        }

        val draft = remember(quick, now) { ClockParser.alarm(quick, LocalDateTime.now()) }
        val add = {
            draft.toAlarm()?.takeIf { draft.complete }?.let { Clock.saveAlarm(it); quick = ""; focus.clearFocus() }
        }
        QuickAdd(quick, { quick = it }, draft.spans, placeholder = "6:30 weekdays gym", ready = draft.complete, onAdd = { add() }) {
            val a = draft.toAlarm()
            when {
                a == null -> Chip("type a time", dim = true)
                draft.passed -> Chip("${Format.hhmm(a.hour, a.minute)} already gone today", warn = true)
                else -> {
                    Chip(Format.hhmm(a.hour, a.minute), onClick = { editing = a })
                    val at = Schedule.next(a, zNow)
                    Chip(if (a.repeating) Format.daysLabel(a.days) else at?.let { whenLabel(it, zNow) } ?: "once", onClick = { editing = a })
                    if (a.label.isNotBlank()) Chip(a.label, dim = true)
                    at?.let { Chip("in ${Format.until(now, it.toInstant().toEpochMilli())}", dim = true, border = false) }
                }
            }
            if (a != null) Chip("edit ›", dim = true, border = false, onClick = { editing = a })
        }
    }

    editing?.let { a ->
        AlarmEditor(a, isNew = a.id < 0, onDismiss = { editing = null }, onSave = {
            if (a.id < 0) { quick = ""; focus.clearFocus() }
            Clock.saveAlarm(it); editing = null
        })
    }
    advanced?.let { id -> data.alarms.firstOrNull { it.id == id }?.let { AlarmAdvanced(it, data.defaultSound, zNow) { advanced = null } } }
}

private fun skipNote(alarms: List<Alarm>): String {
    val skips = alarms.mapNotNull { it.skip?.let(LocalDate::parse) }.minOrNull() ?: return ""
    return " · skip ${Format.day(skips.dayOfWeek)}"
}

private fun rowDetail(a: Alarm, now: ZonedDateTime): String {
    val parts = mutableListOf<String>()
    if (a.repeating) parts += Format.dayGlyphs(a.days)
    else parts += Schedule.next(a.copy(enabled = true), now)?.let { whenLabel(it, now) } ?: "once"
    if (a.label.isNotBlank()) parts += a.label
    a.skip?.let { parts += "skip ${Format.day(LocalDate.parse(it).dayOfWeek)}" }
    a.sound?.let { parts += "♪ ${it.name}" }
    return parts.joinToString(" ")
}

private fun whenLabel(at: ZonedDateTime, now: ZonedDateTime) = when (at.toLocalDate()) {
    now.toLocalDate() -> "today"
    now.toLocalDate().plusDays(1) -> "tomorrow"
    else -> Format.dayDate(at)
}

private fun AlarmDraft.toAlarm(): Alarm? =
    hour?.let { Alarm(id = -1, hour = it, minute = minute, days = days, label = label.take(24), date = date?.toString()) }

/** Long-press: the second level, for what you rarely change. */
@Composable
private fun AlarmAdvanced(a: Alarm, default: Sound?, now: ZonedDateTime, onDismiss: () -> Unit) {
    val ramps = listOf(0, 30, 60, 120, 300)
    var picking by remember { mutableStateOf(false) }
    fun <T> List<T>.after(v: T) = this[(indexOf(v) + 1).mod(size)]
    dev.d3spr.darkfield.design.components.DarkfieldDialog(
        title = "${Format.hhmm(a.hour, a.minute)} · ${a.label.ifBlank { Format.daysLabel(a.days) }}",
        onDismiss = onDismiss,
        actions = {
            Tag("delete", on = true, color = Darkfield.colors.danger, onClick = { Clock.deleteAlarm(a.id); onDismiss() })
            Tag("done", on = true, onClick = onDismiss)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (a.repeating) {
                val day = a.skip?.let(LocalDate::parse) ?: Schedule.nextOccurrence(a, now)
                DarkfieldRow("skip", "next one only${day?.let { " · ${Format.day(it.dayOfWeek)} ${it.dayOfMonth}" } ?: ""}") {
                    BlockToggle(a.skip != null, { Clock.toggleSkip(a.id) })
                }
            }
            DarkfieldRow("ramp", "volume rises over") {
                Tag(if (a.rampSeconds == 0) "off" else if (a.rampSeconds < 60) "${a.rampSeconds}s" else "${a.rampSeconds / 60}m", on = true, onClick = {
                    Clock.editAlarm(a.id) { it.copy(rampSeconds = ramps.after(it.rampSeconds.takeIf { s -> s in ramps } ?: 60)) }
                })
            }
            DarkfieldRow("sound", a.sound?.name ?: "default · ${soundName(default)}", onClick = { picking = true }) {
                Tag("pick", on = a.sound != null, onClick = { picking = true })
            }
            DarkfieldRow("buzz", "vibrate while ringing") {
                BlockToggle(a.vibrate, { on -> Clock.editAlarm(a.id) { it.copy(vibrate = on) } })
            }
        }
    }
    if (picking) SoundPicker(
        title = "sound · ${Format.hhmm(a.hour, a.minute)}",
        current = a.sound,
        noneLabel = "default · ${soundName(default)}",
        onPick = { s -> Clock.editAlarm(a.id) { it.copy(sound = s) } },
        onDismiss = { picking = false },
    )
}
