package dev.d3spr.darkfield.garage.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.HoldToConfirm
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.CodeRecord
import dev.d3spr.darkfield.garage.data.Fmt
import dev.d3spr.darkfield.garage.data.FreezeFrame
import dev.d3spr.darkfield.garage.data.GarageData
import dev.d3spr.darkfield.garage.link.LinkState
import dev.d3spr.darkfield.garage.link.Live
import dev.d3spr.darkfield.garage.obd.CodeBook
import dev.d3spr.darkfield.garage.obd.CodeKind
import dev.d3spr.darkfield.garage.obd.ElmException
import dev.d3spr.darkfield.garage.obd.Pids
import dev.d3spr.darkfield.garage.obd.Vin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Trouble codes: how many and what they mean in a sentence, each code with
 * the book's words and the Cruze hint, the freeze frame on a tap, and a
 * hold-to-clear that says what else a clear wipes. History and the code
 * book sit below for when the light's off.
 */
@Composable
fun CodesScreen(data: GarageData, car: Car, onGarage: () -> Unit) {
    val context = LocalContext.current
    val book = remember { CodeBook.get(context) }
    val link by Live.state.collectAsStateWithLifecycle()
    val connected = (link as? LinkState.Connected)?.carId == car.id
    val scope = rememberCoroutineScope()
    val fmt = remember(data.settings) { Fmt(data.settings.units, data.settings.currency) }

    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val records = data.codesFor(car.id)
    val active = records.filter { it.active }.sortedWith(compareBy<CodeRecord> { it.kind }.thenByDescending { it.lastSeen })
    val history = records.filter { !it.active }.sortedByDescending { it.goneAt }
    val lastScan = records.maxOfOrNull { it.lastSeen }

    fun run(what: String, block: suspend () -> String?) {
        if (busy != null) return
        busy = what
        message = null
        scope.launch {
            message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ElmException) {
                e.message
            } catch (e: Exception) {
                e.message ?: "something went wrong"
            } finally {
                busy = null
            }
        }
    }
    val scan = {
        run("reading codes") {
            val new = Live.readCodes()
            if (new.isEmpty()) "no new codes" else "new: ${new.joinToString(" · ")}"
        }
    }

    Screen(car, onGarage, barEnd = {
        when {
            busy != null -> BandText(busy!!, color = Darkfield.colors.accent)
            connected -> Tag("scan", on = true, onClick = scan)
        }
    }) {
        item {
            Band {
                BandText(
                    when {
                        lastScan != null -> "read ${Fmt.date(dayOf(lastScan), today())} ${clock(lastScan)}"
                        else -> "never read"
                    },
                    strong = "codes",
                )
            }
        }

        message?.let { m -> item { Band { BandText(m, color = Darkfield.colors.inkDim) } } }

        item { CodesHero(active, connected, lastScan != null) }

        if (active.isNotEmpty()) {
            item {
                Zone(Modifier.fillMaxWidth()) {
                    Band(end = {
                        if (connected) Tag("freeze frame", onClick = {
                            run("reading freeze frame") {
                                val f = Live.freezeFrame()
                                if (f == null) "no freeze frame stored" else { open = f.code; null }
                            }
                        })
                    }) { BandText("on now") }
                    active.forEach { r -> CodeRow(r, book, onClick = { open = r.code }) }
                }
            }
            if (connected) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HoldToConfirm("hold to clear codes", onConfirm = { confirmClear = true }, Modifier.fillMaxWidth())
                        Note("Clearing also resets the readiness monitors, so an inspection right after will fail until they've rerun (a few days of normal driving).")
                    }
                }
            }
        }

        if (history.isNotEmpty()) {
            item {
                Zone(Modifier.fillMaxWidth()) {
                    ZoneTitle("history")
                    history.take(20).forEach { r ->
                        val how = if (r.clearedByUs) "cleared" else "went away"
                        DarkfieldRow(
                            r.code,
                            "${book.lookup(r.code).text} · $how ${r.goneAt?.let { Fmt.date(dayOf(it), today()) } ?: ""}",
                            active = false,
                            onClick = { open = r.code },
                        )
                    }
                }
            }
        }

        item { VinRow(car, connected, onRead = { run("reading vin") { if (Live.readVin() == null) "the car didn't send a vin" else null } }) }

        item {
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("code book", note = "${book.size}")
                DarkfieldTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = "p0171 or \"lean\"")
                val hits = remember(query) { book.search(query, 30) }
                if (query.isNotBlank() && hits.isEmpty()) Empty("nothing matches")
                hits.forEach { e -> DarkfieldRow(e.code, e.text, onClick = { open = e.code }) }
            }
        }
    }

    open?.let { code ->
        CodeDialog(code, book, records.filter { it.code == code }, fmt, onDismiss = { open = null })
    }
    if (confirmClear) {
        DarkfieldDialog("clear ${active.size} codes?", onDismiss = { confirmClear = false }, actions = {
            Tag("keep", onClick = { confirmClear = false })
            Tag("clear", on = true, color = Darkfield.colors.danger, onClick = {
                confirmClear = false
                run("clearing") { Live.clearCodes(); "cleared · the light should go out" }
            })
        }) {
            Note("The check-engine light goes out, the freeze frame is wiped and readiness monitors start over. If the fault is still there the code will come back.")
        }
    }
}

@Composable
private fun CodesHero(active: List<CodeRecord>, connected: Boolean, everRead: Boolean) {
    val stored = active.count { it.kind == CodeKind.STORED || it.kind == CodeKind.PERMANENT }
    val pending = active.count { it.kind == CodeKind.PENDING }
    val sentence = when {
        !everRead && !connected -> "Codes are read when the dongle connects."
        active.isEmpty() -> "Nothing stored. The check-engine light should be off."
        stored == 0 -> "Only pending: the car saw something once and is watching for it again."
        pending == 0 -> if (stored == 1) "One code is stored; the light is probably on." else "$stored codes stored; the light is probably on."
        else -> "$stored stored and $pending pending."
    }
    CutOut(Modifier.fillMaxWidth()) {
        BandText(if (connected) "live" else "last read")
        Text(
            if (!everRead) "—" else active.size.toString(),
            style = Darkfield.type.hero,
            color = when {
                stored > 0 -> Darkfield.colors.danger
                pending > 0 -> Darkfield.colors.warn
                else -> Darkfield.colors.ink
            },
        )
        Note(sentence, color = Darkfield.colors.ink)
    }
}

@Composable
private fun CodeRow(r: CodeRecord, book: CodeBook, onClick: () -> Unit) {
    val e = book.lookup(r.code)
    val tone = when (r.kind) {
        CodeKind.PENDING -> Darkfield.colors.warn
        else -> Darkfield.colors.danger
    }
    DarkfieldRow(r.code, e.text, leadColor = tone, onClick = onClick) {
        Tag(r.kind.word, color = tone)
    }
}

@Composable
private fun VinRow(car: Car, connected: Boolean, onRead: () -> Unit) {
    Zone(Modifier.fillMaxWidth()) {
        ZoneTitle("vin", end = { if (connected) Tag(if (car.vin == null) "read" else "reread", onClick = onRead) })
        val vin = car.vin
        if (vin == null) {
            Empty(if (connected) "not read yet" else "read when connected")
        } else {
            DarkfieldRow(
                vin.takeLast(6),
                listOfNotNull(vin, car.year?.toString(), Vin.maker(vin)).joinToString(" · "),
                active = true,
            )
        }
    }
}

/** One code in full: words, hint, when it was seen, and the freeze frame if one was captured for it. */
@Composable
private fun CodeDialog(code: String, book: CodeBook, records: List<CodeRecord>, fmt: Fmt, onDismiss: () -> Unit) {
    val e = book.lookup(code)
    DarkfieldDialog(code, onDismiss, actions = { Tag("done", on = true, onClick = onDismiss) }) {
        Column(
            Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(e.text, style = Darkfield.type.title, color = Darkfield.colors.ink, modifier = Modifier.padding(horizontal = 6.dp))
            e.hint?.let {
                BandText("on a 1.4t cruze", Modifier.padding(top = 4.dp, start = 6.dp))
                Note(it, color = Darkfield.colors.ink)
            }
            KeyValue("area", dev.d3spr.darkfield.garage.obd.Dtc.area(code))
            records.forEach { r ->
                KeyValue("seen", "${r.kind.word} · ${Fmt.date(dayOf(r.firstSeen), today())}")
                r.goneAt?.let { KeyValue("gone", "${Fmt.date(dayOf(it), today())}${if (r.clearedByUs) " · cleared" else ""}") }
            }
            val frame = records.firstNotNullOfOrNull { it.freeze }
            if (frame != null) FreezeRows(frame, fmt)
        }
    }
}

@Composable
private fun FreezeRows(frame: FreezeFrame, fmt: Fmt) {
    Row { BandText("freeze frame · ${clock(frame.at)}", Modifier.padding(top = 6.dp, start = 6.dp)) }
    Note("What the engine was doing when the code was set.")
    frame.values.forEach { (pid, v) ->
        val p = Pids.of(pid) ?: return@forEach
        KeyValue(p.name, freezeValue(p.unit, v, fmt))
    }
}

/** Freeze-frame values in Jack's units, by the PID's SI unit. */
private fun freezeValue(unit: String, v: Double, fmt: Fmt): String = when (unit) {
    "°C" -> "${Fmt.fixed(fmt.tempValue(v))}${fmt.tempUnit()}"
    "km/h" -> "${Fmt.fixed(fmt.speedValue(v))} ${fmt.speedUnit()}"
    "kPa" -> "${Fmt.fixed(fmt.pressureValue(v), if (fmt.pressureUnit() == "kPa") 0 else 1)} ${fmt.pressureUnit()} abs"
    "rpm" -> "${Fmt.group(v.toInt())} rpm"
    "%" -> "${Fmt.fixed(v, 1)}%"
    else -> "${Fmt.fixed(v, 1)} $unit"
}
