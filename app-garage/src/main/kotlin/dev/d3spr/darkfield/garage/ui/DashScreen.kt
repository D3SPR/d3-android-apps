package dev.d3spr.darkfield.garage.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.Sparkline
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.Fmt
import dev.d3spr.darkfield.garage.data.Fuel
import dev.d3spr.darkfield.garage.data.GarageData
import dev.d3spr.darkfield.garage.data.PressureUnit
import dev.d3spr.darkfield.garage.link.LinkState
import dev.d3spr.darkfield.garage.link.Live
import dev.d3spr.darkfield.garage.link.Metric
import dev.d3spr.darkfield.garage.link.Reading
import dev.d3spr.darkfield.garage.obd.Tone
import dev.d3spr.darkfield.garage.obd.Verdict
import dev.d3spr.darkfield.garage.obd.Verdicts
import java.util.Locale
import kotlin.math.roundToInt
import dev.d3spr.darkfield.design.components.Hint

/** Engine readings first, then what feeds and powers it. Speed and airflow ride along when the car has them. */
private val ENGINE = listOf(Metric.COOLANT, Metric.RPM, Metric.LOAD, Metric.BOOST, Metric.IAT, Metric.MAF, Metric.SPEED)
private val SUPPLY = listOf(Metric.FUEL, Metric.TRIMS, Metric.BATTERY)

/** Above this the engine is turning on its own, not cranking. */
private const val RUNNING_RPM = 400.0

/**
 * Direction A, "Readout": what each number means before the number itself.
 * One hero sentence for the whole car, two zones of rows, and every row
 * holds its nerd mode (graph, raw replies, formula) behind a long-press.
 */
@Composable
fun DashScreen(data: GarageData, car: Car, readiness: Readiness, onGarage: () -> Unit) {
    val link by Live.state.collectAsStateWithLifecycle()
    val readings by Live.readings.collectAsStateWithLifecycle()
    val trip by Live.trip.collectAsStateWithLifecycle()
    val fmt = remember(data.settings) { Fmt(data.settings.units, data.settings.currency) }
    var nerd by rememberSaveable { mutableStateOf<Metric?>(null) }
    var linkInfo by rememberSaveable { mutableStateOf(false) }

    val mine = linkCarId(link) == car.id
    val connected = mine && link is LinkState.Connected
    val running = connected && (readings[Metric.RPM]?.value ?: 0.0) > RUNNING_RPM
    val shown = if (mine) readings else emptyMap()
    val mpg = remember(data.fills, car.id) { Fuel.average(Fuel.spans(data.fillsFor(car.id))) }

    Screen(car, onGarage, barEnd = { LinkTag(link.takeIf { mine } ?: LinkState.Idle, car, onInfo = { linkInfo = true }) }) {
        item { ReadinessBand(readiness) }

        if (car.dongleAddress == null) {
            item { NoDongle(onGarage) }
            return@Screen
        }

        item {
            val now = rememberNow(1000)
            val t = trip
            Band {
                if (running && t != null) {
                    val mins = ((now - t.start) / 60_000).coerceAtLeast(0)
                    val economy = if (t.gallons > 0.05) " · ${fmt.economy(t.miles / t.gallons)}" else ""
                    BandText("${mins}m · %.1f %s$economy".format(Locale.ROOT, fmt.miles(t.miles), fmt.distanceUnit()), strong = "driving")
                } else {
                    BandText(if (connected) "engine off" else "", strong = "parked")
                }
            }
        }

        item { Hero(link.takeIf { mine } ?: LinkState.Idle, shown, running, fmt) }

        if (shown.isNotEmpty()) {
            item {
                MetricZone("engine", ENGINE, shown, connected, running, fmt, car, mpg) { nerd = it }
            }
            item {
                MetricZone("fuel + power", SUPPLY, shown, connected, running, fmt, car, mpg) { nerd = it }
            }
            item { Hint("Hold a row for its graph and raw PID.") }
        }
    }

    nerd?.let { m ->
        val r = shown[m]
        if (r == null) nerd = null else NerdDialog(r, fmt, onDismiss = { nerd = null })
    }
    if (linkInfo) LinkDialog(link, car, onDismiss = { linkInfo = false })
}

private fun linkCarId(s: LinkState): String? = when (s) {
    is LinkState.Connected -> s.carId
    is LinkState.Connecting -> s.carId
    is LinkState.Waiting -> s.carId
    LinkState.Idle -> null
}

/** The top bar's end: a lit LIVE tag, the step being tried, or a way to try again. */
@Composable
private fun LinkTag(link: LinkState, car: Car, onInfo: () -> Unit) {
    when (link) {
        is LinkState.Connected -> Tag("● live", on = true, onClick = onInfo)
        is LinkState.Connecting -> BandText(link.step, color = Darkfield.colors.accent)
        is LinkState.Waiting -> Tag("retry", onClick = { Live.retry() }, onLongClick = onInfo)
        LinkState.Idle -> if (car.dongleAddress != null) Tag("connect", onClick = { Live.retry() })
    }
}

@Composable
private fun NoDongle(onGarage: () -> Unit) {
    CutOut(Modifier.fillMaxWidth()) {
        BandText("no dongle yet")
        Text("Plug in the ELM327", style = Darkfield.type.title, color = Darkfield.colors.ink)
        Note(
            "Pair it once and the garage connects by itself whenever the car is on. Service and fuel work without it.",
            Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        Tag("pair a dongle", on = true, onClick = onGarage)
    }
}

/** Every reading's verdict, worst first, so the hero can say the one that matters. */
private fun verdicts(readings: Map<Metric, Reading>, running: Boolean): List<Pair<Reading, Verdict>> =
    readings.values
        .map { it to verdict(it.metric, it.value, running) }
        .filter { it.second.word.isNotEmpty() }
        .sortedByDescending { it.second.tone.ordinal }

private fun verdict(m: Metric, v: Double, running: Boolean): Verdict = when (m) {
    Metric.COOLANT -> Verdicts.coolant(v)
    Metric.TRIMS -> Verdicts.trims(v)
    Metric.BATTERY -> Verdicts.battery(v, running)
    Metric.LOAD -> Verdicts.load(v)
    Metric.BOOST -> Verdicts.boost(v)
    Metric.FUEL -> Verdicts.fuel(v)
    Metric.IAT -> Verdicts.intake(v)
    Metric.RPM -> Verdicts.rpm(v)
    Metric.SPEED, Metric.MAF -> Verdict("", Tone.PLAIN)
}

/** The hero shrinks for longer words instead of wrapping mid-word. */
@Composable
private fun heroStyle(text: String): TextStyle = when {
    text.length <= 5 -> Darkfield.type.hero
    text.length <= 8 -> Darkfield.type.heroCompact
    else -> Darkfield.type.heroCompact.copy(fontSize = 40.sp)
}

@Composable
private fun Hero(link: LinkState, readings: Map<Metric, Reading>, running: Boolean, fmt: Fmt) {
    val worst = verdicts(readings, running).firstOrNull()?.takeIf { it.second.tone >= Tone.WARN }
    val (band, word, tone) = when (link) {
        is LinkState.Connected -> when {
            readings.isEmpty() -> Triple("connected · first pass", "hello", Tone.PLAIN)
            worst != null -> Triple("${worst.first.metric.label} · ${value(worst.first.metric, worst.first.value, fmt)}", worst.second.word, worst.second.tone)
            running -> Triple("every reading in range", "all good", Tone.GOOD)
            else -> Triple("ignition on · engine off", "all good", Tone.GOOD)
        }
        is LinkState.Connecting -> Triple(link.step, "linking", Tone.PLAIN)
        is LinkState.Waiting -> Triple(link.reason, "asleep", Tone.PLAIN)
        LinkState.Idle -> Triple("dongle not in range", "parked", Tone.PLAIN)
    }
    val live = link is LinkState.Connected
    CutOut(Modifier.fillMaxWidth(), marching = link is LinkState.Connecting) {
        BandText(band)
        AnimatedContent(
            word,
            transitionSpec = {
                (slideInVertically(DarkfieldMotion.enter()) { it / 3 } + fadeIn(DarkfieldMotion.enter()))
                    .togetherWith(slideOutVertically(DarkfieldMotion.exit()) { -it / 3 } + fadeOut(DarkfieldMotion.exit()))
            },
            label = "headline",
        ) { w ->
            Text(
                w, style = heroStyle(w), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (tone == Tone.PLAIN || tone == Tone.GOOD) Darkfield.colors.ink else toneColor(tone),
            )
        }
        val load = readings[Metric.LOAD]
        BlockGauge(
            ((load?.value ?: 0.0) / 100).toFloat().coerceIn(0f, 1f),
            Modifier.padding(vertical = 4.dp),
            color = if (live) Darkfield.colors.accent else Darkfield.colors.inkFaint,
            live = live && running,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(Metric.COOLANT, Metric.BATTERY, Metric.SPEED).forEach { m ->
                readings[m]?.let { Tag(value(m, it.value, fmt), on = live && m == Metric.SPEED && running) }
            }
        }
    }
}

/** A zone of rows: the verdict word in bold when there's one worth saying, the number otherwise. */
@Composable
private fun MetricZone(
    title: String,
    metrics: List<Metric>,
    readings: Map<Metric, Reading>,
    connected: Boolean,
    running: Boolean,
    fmt: Fmt,
    car: Car,
    mpg: Double?,
    onNerd: (Metric) -> Unit,
) {
    val present = metrics.mapNotNull { readings[it] }
    if (present.isEmpty()) return
    Zone(Modifier.fillMaxWidth()) {
        ZoneTitle(title)
        present.forEach { r ->
            val v = verdict(r.metric, r.value, running)
            val number = value(r.metric, r.value, fmt)
            val extra = if (r.metric == Metric.FUEL) range(r.value, car, mpg, fmt) else null
            val detail = listOfNotNull(r.metric.label, if (v.word.isEmpty()) null else number, extra).joinToString(" · ")
            DarkfieldRow(
                lead = v.word.ifEmpty { number },
                detail = detail,
                active = connected,
                leadColor = if (v.tone == Tone.PLAIN) Darkfield.colors.ink else toneColor(v.tone),
                onClick = { onNerd(r.metric) },
                onLongClick = { onNerd(r.metric) },
            ) {
                gaugeOf(r.metric, r.value)?.let {
                    BlockGauge(it, Modifier.width(64.dp), color = if (v.tone == Tone.PLAIN || v.tone == Tone.GOOD) Darkfield.colors.accent else toneColor(v.tone), cells = 6)
                }
            }
        }
    }
}

/** How far the tank goes on the car's own average, or just what's in it before there's a fill-up history. */
private fun range(pct: Double, car: Car, mpg: Double?, fmt: Fmt): String {
    val gallons = car.tankGallons * pct / 100
    return if (mpg != null && mpg > 0) "~${fmt.distance(gallons * mpg)} left" else "~${fmt.volume(gallons)} left"
}

/** Rows with a natural 0..1 scale get a little gauge. */
private fun gaugeOf(m: Metric, v: Double): Float? = when (m) {
    Metric.COOLANT -> ((v - 40) / 80).toFloat()
    Metric.LOAD, Metric.FUEL -> (v / 100).toFloat()
    Metric.RPM -> (v / 6500).toFloat()
    else -> null
}?.coerceIn(0f, 1f)

/** One metric's value in Jack's units, with the unit. */
private fun value(m: Metric, v: Double, fmt: Fmt): String = when (m) {
    Metric.COOLANT, Metric.IAT -> "${Fmt.fixed(fmt.tempValue(v))}${fmt.tempUnit()}"
    Metric.BOOST -> "${Fmt.signed(fmt.pressureValue(v), pressurePlaces(fmt))} ${fmt.pressureUnit()}"
    Metric.RPM -> "${Fmt.group(v.roundToInt())} rpm"
    Metric.SPEED -> "${Fmt.fixed(fmt.speedValue(v))} ${fmt.speedUnit()}"
    Metric.LOAD, Metric.FUEL -> "${Fmt.fixed(v)}%"
    Metric.TRIMS -> "${Fmt.signed(v)}%"
    Metric.BATTERY -> "${Fmt.fixed(v, 1)} V"
    Metric.MAF -> "${Fmt.fixed(v, 1)} g/s"
}

private fun pressurePlaces(fmt: Fmt) = when (fmt.units.pressure) {
    PressureUnit.PSI -> 1
    PressureUnit.KPA -> 0
    PressureUnit.BAR -> 2
}

/** Nerd mode: the last few minutes as a graph, the raw ELM replies, and how they turn into the number. */
@Composable
private fun NerdDialog(r: Reading, fmt: Fmt, onDismiss: () -> Unit) {
    DarkfieldDialog(r.metric.label, onDismiss, actions = { Tag("done", on = true, onClick = onDismiss) }) {
        Column(
            Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Sparkline(r.history.takeLast(32), Modifier.padding(horizontal = 6.dp))
            KeyValue("now", value(r.metric, r.value, fmt))
            r.min?.let { KeyValue("low", value(r.metric, it.toDouble(), fmt)) }
            r.max?.let { KeyValue("high", value(r.metric, it.toDouble(), fmt)) }
            KeyValue("samples", r.history.size.toString())
            KeyValue("read at", clock(r.at))
            if (r.parts.size > 1) {
                BandText("parts", Modifier.padding(top = 6.dp, start = 6.dp))
                r.parts.forEach { (name, v) -> KeyValue(name, Fmt.fixed(v, 1)) }
            }
            BandText("formula", Modifier.padding(top = 6.dp, start = 6.dp))
            Note(r.metric.formula, color = Darkfield.colors.ink)
            if (r.metric.pids.isNotEmpty()) Note(r.metric.pids.joinToString(" · ") { "pid %02X %s".format(it.code, it.unit) })
            BandText("raw", Modifier.padding(top = 6.dp, start = 6.dp))
            r.raw.forEach { Note(it, color = Darkfield.colors.ink) }
        }
    }
}

/** Which adapter, link and protocol, for when something's off. */
@Composable
private fun LinkDialog(link: LinkState, car: Car, onDismiss: () -> Unit) {
    DarkfieldDialog("link", onDismiss, actions = {
        Tag("reconnect", onClick = { Live.retry(); onDismiss() })
        Tag("done", on = true, onClick = onDismiss)
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyValue("dongle", car.dongleName ?: car.dongleAddress ?: "none")
            when (link) {
                is LinkState.Connected -> {
                    KeyValue("adapter", link.adapter)
                    KeyValue("link", link.transport.name.lowercase())
                    KeyValue("protocol", link.protocol.name)
                    if (link.detail.isNotEmpty()) Note(link.detail)
                }
                is LinkState.Waiting -> {
                    KeyValue("last try", link.reason, Darkfield.colors.warn)
                    KeyValue("next try", clock(link.retryAt))
                }
                is LinkState.Connecting -> KeyValue("now", link.step)
                LinkState.Idle -> KeyValue("now", "idle")
            }
            KeyValue("pids", car.supportedPids.size.toString())
        }
    }
}
