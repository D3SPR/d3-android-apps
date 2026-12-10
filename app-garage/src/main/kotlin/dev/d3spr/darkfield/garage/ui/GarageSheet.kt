package dev.d3spr.darkfield.garage.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.AccentPicker
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.HoldToConfirm
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.DistanceUnit
import dev.d3spr.darkfield.garage.data.Fmt
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.data.GarageData
import dev.d3spr.darkfield.garage.data.PressureUnit
import dev.d3spr.darkfield.garage.data.TempUnit
import dev.d3spr.darkfield.garage.data.Transport
import dev.d3spr.darkfield.garage.data.VolumeUnit
import dev.d3spr.darkfield.garage.link.LinkState
import dev.d3spr.darkfield.garage.link.Live
import dev.d3spr.darkfield.garage.link.Pairing

/**
 * One level down from every tab: which car, which dongle, which units, and
 * the trash. Nothing here is needed day to day, so it stays off the tabs.
 */
@Composable
fun GarageSheet(data: GarageData, car: Car, onClose: () -> Unit) {
    val context = LocalContext.current
    val fmt = remember(data.settings) { Fmt(data.settings.units, data.settings.currency) }
    val link by Live.state.collectAsStateWithLifecycle()

    var pairing by rememberSaveable { mutableStateOf<String?>(null) } // "dongle" or "trigger"
    var problem by remember { mutableStateOf<String?>(null) }
    var editCar by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var trashing by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val picked = Pairing.parse(result.data)
        val forTrigger = pairing == "trigger"
        pairing = null
        if (picked == null) return@rememberLauncherForActivityResult
        Garage.updateCar(car.id) {
            if (forTrigger) it.copy(triggerAddress = picked.address, triggerName = picked.name, triggerAssociationId = picked.associationId)
            else it.copy(
                dongleAddress = picked.address,
                dongleName = picked.name,
                associationId = picked.associationId,
                transport = if (picked.transport != Transport.AUTO) picked.transport else Transport.AUTO,
                protocol = null,
                supportedPids = emptySet(),
            )
        }
        Pairing.observe(context, picked.address, picked.associationId)
        problem = null
        Live.retry()
    }
    fun pair(which: String, everything: Boolean) {
        pairing = which
        problem = null
        Pairing.start(
            context,
            Pairing.request(trigger = which == "trigger", everything = everything),
            launch = { picker.launch(IntentSenderRequest.Builder(it).build()) },
            failed = { problem = it; pairing = null },
        )
    }

    val trash = remember(data) { Garage.trash() }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge).navigationBarsPadding().imePadding(),
        contentPadding = PaddingValues(bottom = DarkfieldSpace.gap),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        item {
            DarkfieldTopBar("▴", strong = "garage", end = { Tag("done", on = true, onClick = onClose) })
        }

        // --- cars ---------------------------------------------------------------
        item {
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("cars", end = { NewTag(onClick = { adding = true }, text = "add") })
                data.liveCars.forEach { c ->
                    val here = c.id == car.id
                    DarkfieldRow(
                        c.name,
                        listOfNotNull(
                            c.year?.toString(),
                            if (c.hasOdometer) fmt.distance(c.odometer) else null,
                            c.dongleName ?: if (c.dongleAddress == null) "no dongle" else "dongle",
                        ).joinToString(" · "),
                        active = here,
                        leadColor = if (here) Darkfield.colors.accent else Darkfield.colors.ink,
                        onClick = { if (!here) { Garage.setActive(c.id); Live.retry() } },
                        onLongClick = if (here) ({ editCar = true }) else null,
                    ) { if (here) Tag("edit", onClick = { editCar = true }) }
                }
            }
        }

        // --- dongle -------------------------------------------------------------
        item {
            val connected = (link as? LinkState.Connected)?.takeIf { it.carId == car.id }
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("dongle", note = car.name)
                if (car.dongleAddress == null) {
                    DarkfieldRow("none", "pair the obd dongle · hold to show every device", active = false) {
                        Tag("pair", on = true, onClick = { pair("dongle", false) }, onLongClick = { pair("dongle", true) })
                    }
                } else {
                    DarkfieldRow(
                        car.dongleName ?: car.dongleAddress,
                        listOfNotNull(
                            car.dongleAddress,
                            car.transport.takeIf { it != Transport.AUTO }?.name?.lowercase(),
                            if (connected != null) "connected" else null,
                        ).joinToString(" · "),
                        leadColor = if (connected != null) Darkfield.colors.good else Darkfield.colors.ink,
                    ) {
                        Tag("forget", color = Darkfield.colors.danger, onClick = {
                            Pairing.forget(context, car.dongleAddress, car.associationId)
                            Garage.updateCar(car.id) { it.copy(dongleAddress = null, dongleName = null, associationId = null, transport = Transport.AUTO) }
                            Live.retry()
                        })
                        Tag("swap", onClick = { pair("dongle", false) }, onLongClick = { pair("dongle", true) })
                    }
                }
                if (car.triggerAddress == null) {
                    DarkfieldRow("trigger", "optional · the head unit, so a classic dongle wakes when the car starts", active = false) {
                        Tag("pick", onClick = { pair("trigger", false) })
                    }
                } else {
                    DarkfieldRow(car.triggerName ?: car.triggerAddress, "trigger · wakes the garage when it connects") {
                        Tag("forget", color = Darkfield.colors.danger, onClick = {
                            Pairing.forget(context, car.triggerAddress, car.triggerAssociationId)
                            Garage.updateCar(car.id) { it.copy(triggerAddress = null, triggerName = null, triggerAssociationId = null) }
                        })
                    }
                }
                when {
                    pairing != null -> Note("pick it from the system sheet…", color = Darkfield.colors.accent)
                    problem != null -> Note(problem!!, color = Darkfield.colors.warn)
                    car.dongleAddress != null && car.transport == Transport.CLASSIC && car.triggerAddress == null ->
                        Note("Classic dongles can't be seen until something connects, so the garage wakes on its own only with a trigger, or when you open the app.")
                }
            }
        }

        // --- units --------------------------------------------------------------
        item {
            val u = data.settings.units
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("units")
                UnitRow("distance", DistanceUnit.entries, u.distance, { if (it == DistanceUnit.MI) "mi" else "km" }) { v ->
                    Garage.setSettings { it.copy(units = it.units.copy(distance = v)) }
                }
                UnitRow("temp", TempUnit.entries, u.temp, { if (it == TempUnit.C) "°c" else "°f" }) { v ->
                    Garage.setSettings { it.copy(units = it.units.copy(temp = v)) }
                }
                UnitRow("fuel", VolumeUnit.entries, u.volume, { if (it == VolumeUnit.GAL) "gal" else "l" }) { v ->
                    Garage.setSettings { it.copy(units = it.units.copy(volume = v)) }
                }
                UnitRow("pressure", PressureUnit.entries, u.pressure, { it.name.lowercase() }) { v ->
                    Garage.setSettings { it.copy(units = it.units.copy(pressure = v)) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    BandText("currency", Modifier.weight(1f))
                    listOf("$", "€", "£").forEach { sym ->
                        Tag(sym, Modifier.padding(start = 6.dp), on = data.settings.currency == sym, onClick = {
                            Garage.setSettings { it.copy(currency = sym) }
                        })
                    }
                }
            }
        }

        // --- accent -------------------------------------------------------------
        item { AccentPicker() }

        // --- trash --------------------------------------------------------------
        item {
            Zone(Modifier.fillMaxWidth()) {
                ZoneTitle("trash", note = "kept 30 days")
                if (trash.isEmpty()) Empty("empty")
                trash.forEach { t ->
                    val left = 30 - (System.currentTimeMillis() - t.at) / 86_400_000L
                    DarkfieldRow(t.label, "${t.kind.name.lowercase()} · ${Fmt.days(left.coerceAtLeast(0))} left", active = false) {
                        Tag("restore", onClick = { Garage.restore(t) })
                    }
                }
            }
        }
    }

    if (editCar) CarDialog(car, fmt, onTrash = { editCar = false; trashing = true }, onDismiss = { editCar = false })
    if (adding) NewCarDialog(onDismiss = { adding = false })
    if (trashing) {
        DarkfieldDialog("trash ${car.name}?", onDismiss = { trashing = false }, actions = {
            Tag("keep", onClick = { trashing = false })
        }) {
            Note("Its service log, fill-ups and code history go with it. It stays in the trash for 30 days.")
            HoldToConfirm("hold to trash", onConfirm = {
                Garage.trashCar(car.id)
                trashing = false
                Live.retry()
            }, Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
}

@Composable
private fun <T> UnitRow(label: String, options: List<T>, current: T, name: (T) -> String, onPick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BandText(label, Modifier.weight(1f))
        options.forEach { o ->
            Tag(name(o), Modifier.padding(start = 6.dp), on = o == current, onClick = { onPick(o) })
        }
    }
}

@Composable
private fun CarDialog(car: Car, fmt: Fmt, onTrash: () -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(car.name) }
    var year by rememberSaveable { mutableStateOf(car.year?.toString() ?: "") }
    var tank by rememberSaveable { mutableStateOf(Fmt.fixed(fmt.gallons(car.tankGallons), 1)) }
    val tankG = tank.number()?.let(fmt::toGallons)
    val y = year.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val ok = name.isNotBlank() && tankG != null && tankG > 0 && (year.isBlank() || y in 1981..2100)
    val save = {
        if (ok) {
            Garage.updateCar(car.id) { it.copy(name = name.trim(), year = y, tankGallons = tankG) }
            onDismiss()
        }
    }
    DarkfieldDialog(car.name, onDismiss, actions = {
        Tag("trash", color = Darkfield.colors.danger, onClick = onTrash)
        Tag("cancel", onClick = onDismiss)
        Tag("save", on = ok, onClick = save)
    }) {
        Field("name", name, { name = it })
        Field("year", year, { year = it }, number = true, placeholder = "2012")
        Field("tank (${fmt.volumeUnit()})", tank, { tank = it }, number = true, onDone = save)
        Note("The tank size turns the fuel level into a range on the dash.")
    }
}

@Composable
private fun NewCarDialog(onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val add = {
        if (name.isNotBlank()) {
            Garage.addCar(name.trim())
            Live.retry()
            onDismiss()
        }
    }
    DarkfieldDialog("add a car", onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("add", on = name.isNotBlank(), onClick = add)
    }) {
        Field("name", name, { name = it }, placeholder = "cruze", onDone = add)
        Note("Starts with the usual service schedule; it becomes the car you're looking at.")
    }
}
