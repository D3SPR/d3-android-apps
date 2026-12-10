package dev.d3spr.darkfield.garage.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Sparkline
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.Fmt
import dev.d3spr.darkfield.garage.data.Fuel
import dev.d3spr.darkfield.garage.data.FuelFill
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.data.GarageData
import dev.d3spr.darkfield.garage.data.newId

/**
 * Fill-ups: the car's real-world economy and cost per mile as the hero,
 * then every fill with its own MPG. New fills start from the odometer
 * estimate; a receipt is one tap into the camera app.
 */
@Composable
fun FuelScreen(data: GarageData, car: Car, onGarage: () -> Unit) {
    val context = LocalContext.current
    val fmt = remember(data.settings) { Fmt(data.settings.units, data.settings.currency) }
    val fills = data.fillsFor(car.id)
    val spans = remember(fills) { Fuel.spans(fills) }
    val byFill = spans.associateBy { it.fillId }
    val average = Fuel.average(spans)
    val perMile = Fuel.costPerMile(fills)

    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var exported by remember { mutableStateOf<String?>(null) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            exported = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(Fuel.csv(fills, car.name).toByteArray()) }
                "exported ${fills.size} fills"
            }.getOrElse { "export failed · ${it.message}" }
        }
    }

    Screen(car, onGarage, barEnd = { NewTag(onClick = { adding = true }) }) {
        item {
            CutOut(Modifier.fillMaxWidth()) {
                BandText(if (spans.isEmpty()) "economy" else "average · ${spans.size} tanks")
                Text(
                    average?.let { econNumber(it, fmt) } ?: "—",
                    style = Darkfield.type.hero,
                    color = Darkfield.colors.ink,
                )
                Note(
                    when {
                        average != null -> listOfNotNull(fmt.economyUnit(), perMile?.let { fmt.perDistance(it) }).joinToString(" · ")
                        fills.isEmpty() -> "Log a fill-up when you top off. Two full tanks make the first number."
                        else -> "One more full tank and there's a number here."
                    },
                    color = Darkfield.colors.ink,
                )
                if (spans.size >= 2) {
                    Sparkline(spans.takeLast(32).map { it.mpg.toFloat() }, Modifier.padding(top = 6.dp, start = 6.dp))
                }
            }
        }

        if (fills.isNotEmpty()) {
            item {
                val year = fills.filter { it.date >= today() - 365 }
                Band {
                    BandText(
                        "${fmt.money(year.sumOf { it.total })} · ${fmt.volume(year.sumOf { it.gallons })}",
                        strong = "last 12 mo",
                    )
                }
            }
            item {
                Zone(Modifier.fillMaxWidth()) {
                    Band(end = {
                        Tag("csv", onClick = { export.launch("${car.name.lowercase().replace(' ', '-')}-fuel.csv") })
                    }) { BandText("fill-ups") }
                    fills.asReversed().forEach { f ->
                        val mpg = byFill[f.id]
                        DarkfieldRow(
                            lead = mpg?.let { econNumber(it.mpg, fmt) } ?: if (f.full) "—" else "part",
                            detail = listOfNotNull(
                                Fmt.date(f.date, today()),
                                fmt.volume(f.gallons),
                                fmt.money(f.total),
                                fmt.distance(f.miles),
                                if (f.receipt != null) "▣" else null,
                            ).joinToString(" · "),
                            active = f.full,
                            leadColor = if (mpg != null && average != null && mpg.mpg < average * 0.85) Darkfield.colors.warn else Darkfield.colors.ink,
                            onClick = { editing = f.id },
                        )
                    }
                }
            }
            exported?.let { m -> item { Band { BandText(m) } } }
        } else {
            item { Empty("no fill-ups yet · tap new") }
        }
    }

    editing?.let { id ->
        val fill = data.fills.firstOrNull { it.id == id }
        if (fill == null) editing = null else FillDialog(fill, car, fmt, data.settings.currency, isNew = false, onDismiss = { editing = null })
    }
    if (adding) {
        val last = fills.lastOrNull()
        val start = FuelFill(
            carId = car.id,
            date = today(),
            miles = if (car.hasOdometer) car.odometer else last?.miles ?: 0.0,
            gallons = 0.0,
            total = 0.0,
        )
        FillDialog(start, car, fmt, data.settings.currency, isNew = true, onDismiss = { adding = false })
    }
}

/** The economy number alone, unit in the band: "31.4" mpg or "7.5" L/100km. */
private fun econNumber(mpg: Double, fmt: Fmt): String = fmt.economy(mpg).substringBefore(' ')

private fun receiptUri(context: Context, name: String): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", Garage.receipt(name).also { Garage.receiptsDir() })

private fun viewReceipt(context: Context, name: String) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(receiptUri(context, name), "image/jpeg")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(intent) }
}

@Composable
private fun FillDialog(fill: FuelFill, car: Car, fmt: Fmt, currency: String, isNew: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var date by rememberSaveable { mutableStateOf(isoDay(fill.date)) }
    var miles by rememberSaveable { mutableStateOf(if (fill.miles > 0) Fmt.fixed(fmt.miles(fill.miles)) else "") }
    var volume by rememberSaveable { mutableStateOf(if (fill.gallons > 0) Fmt.fixed(fmt.gallons(fill.gallons), 3) else "") }
    var total by rememberSaveable { mutableStateOf(if (fill.total > 0) Fmt.fixed(fill.total, 2) else "") }
    var full by rememberSaveable { mutableStateOf(fill.full) }
    var note by rememberSaveable { mutableStateOf(fill.note) }
    var receipt by rememberSaveable { mutableStateOf(fill.receipt) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val name = pending
        if (ok && name != null) {
            // Replacing a photo: the old one is the app's own copy, so it goes with the edit.
            receipt?.takeIf { it != fill.receipt }?.let { Garage.receipt(it).delete() }
            receipt = name
        } else if (name != null) {
            Garage.receipt(name).delete()
        }
        pending = null
    }

    val day = date.epochDay()
    val m = miles.number()?.let(fmt::toMiles)
    val g = volume.number()?.let(fmt::toGallons)
    val t = total.number()
    val ok = day != null && m != null && m > 0 && g != null && g > 0 && t != null
    val save = {
        if (ok) {
            Garage.saveFill(fill.copy(date = day, miles = m, gallons = g, total = t, full = full, note = note.trim(), receipt = receipt))
            // Filling up is a moment the dash is right in front of Jack.
            if (isNew && day == today() && !car.odometerFromCar && (m > car.odometer || !car.hasOdometer)) Garage.confirmOdometer(car.id, m)
            onDismiss()
        }
    }
    val cancel = {
        // A photo taken for a fill that never got saved shouldn't linger.
        receipt?.takeIf { it != fill.receipt }?.let { Garage.receipt(it).delete() }
        onDismiss()
    }

    DarkfieldDialog(if (isNew) "fill-up" else Fmt.date(fill.date, today()), onDismiss = cancel, actions = {
        if (!isNew) Tag("trash", color = Darkfield.colors.danger, onClick = { Garage.trashFill(fill.id); onDismiss() })
        Tag("cancel", onClick = cancel)
        Tag("save", on = ok, onClick = save)
    }) {
        Column(
            Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Field("date", date, { date = it }, placeholder = "yyyy-mm-dd")
            Field("odometer (${fmt.distanceUnit()})", miles, { miles = it }, number = true)
            Field("pumped (${fmt.volumeUnit()})", volume, { volume = it }, number = true, placeholder = "9.412")
            Field("total ($currency)", total, { total = it }, number = true, placeholder = "31.20")
            if (g != null && g > 0 && t != null && t > 0) Note("${fmt.money(t / fmt.gallons(g))}/${fmt.volumeUnit()}")
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BandText("filled to the top")
                    Note("Only full-to-full gives a real number", Modifier.padding(start = 0.dp))
                }
                BlockToggle(full, { full = it })
            }
            Field("note", note, { note = it }, placeholder = "station, grade…", onDone = save)
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BandText("receipt", Modifier.weight(1f))
                receipt?.let { r -> Tag("view", onClick = { viewReceipt(context, r) }) }
                Tag(if (receipt == null) "photo" else "retake", on = receipt == null, onClick = {
                    val name = "${fill.id}-${newId()}.jpg"
                    pending = name
                    runCatching { camera.launch(receiptUri(context, name)) }.onFailure { pending = null }
                })
            }
        }
    }
}
