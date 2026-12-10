package dev.d3spr.darkfield.garage.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.Due
import dev.d3spr.darkfield.garage.data.DueStatus
import dev.d3spr.darkfield.garage.data.Fmt
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.data.GarageData
import dev.d3spr.darkfield.garage.data.Odometer
import dev.d3spr.darkfield.garage.data.ServiceItem
import dev.d3spr.darkfield.garage.data.Stage
import kotlin.math.roundToInt
import dev.d3spr.darkfield.design.components.Hint

/**
 * Maintenance: the odometer (estimated, and how to fix it), the one thing
 * coming up next as the hero, then everything else by how soon it's due.
 * Tap a row to log it done; hold it to change the interval or trash it.
 */
@Composable
fun ServiceScreen(data: GarageData, car: Car, onGarage: () -> Unit) {
    val fmt = remember(data.settings) { Fmt(data.settings.units, data.settings.currency) }
    val today = today()
    val odo = car.odometer.takeIf { car.hasOdometer }
    val items = data.itemsFor(car.id)
        .map { it to Due.status(it, odo, today) }
        .sortedWith(compareByDescending<Pair<ServiceItem, DueStatus>> { it.second.stage.rank() }.thenByDescending { it.second.used })

    var odoDialog by rememberSaveable { mutableStateOf(false) }
    var doneFor by rememberSaveable { mutableStateOf<String?>(null) }
    var editFor by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    Screen(car, onGarage, barEnd = { NewTag(onClick = { adding = true }) }) {
        item {
            val ask = Odometer.shouldAsk(car, System.currentTimeMillis())
            Band(end = { Tag(if (car.hasOdometer) "fix" else "set", on = ask, onClick = { odoDialog = true }) }) {
                BandText(
                    when {
                        !car.hasOdometer -> "not set · service can't count miles"
                        car.odometerFromCar -> "${fmt.distance(car.odometer)} · from the car"
                        car.milesSince > 0 -> "~${fmt.distance(car.odometer)} · estimated"
                        else -> "${fmt.distance(car.odometer)} · confirmed ${Fmt.date(dayOf(car.odometerAt), today)}"
                    },
                    strong = "odo",
                    color = if (ask) Darkfield.colors.warn else Darkfield.colors.inkDim,
                )
            }
        }

        item { NextUp(items.firstOrNull { it.second.stage != Stage.UNSET }, fmt, onDone = { doneFor = it }) }

        val soon = items.filter { it.second.stage == Stage.OVERDUE || it.second.stage == Stage.SOON }
        val later = items.filter { it.second.stage == Stage.OK }
        val unset = items.filter { it.second.stage == Stage.UNSET }

        if (soon.isNotEmpty()) item { ItemZone("due soon", soon, fmt, { doneFor = it }, { editFor = it }) }
        if (later.isNotEmpty()) item { ItemZone("later", later, fmt, { doneFor = it }, { editFor = it }) }
        if (unset.isNotEmpty()) item { ItemZone("never logged", unset, fmt, { doneFor = it }, { editFor = it }) }
        if (items.isEmpty()) item { Empty("nothing tracked · tap new") }
        else item { Hint("Tap an item to log it done, hold to edit it.") }
    }

    if (odoDialog) OdometerDialog(car, fmt, onDismiss = { odoDialog = false })
    doneFor?.let { id ->
        val item = data.items.firstOrNull { it.id == id }
        if (item == null) doneFor = null else DoneDialog(item, data, car, fmt, onDismiss = { doneFor = null })
    }
    editFor?.let { id ->
        val item = data.items.firstOrNull { it.id == id }
        if (item == null) editFor = null else ItemDialog(item, fmt, isNew = false, onDismiss = { editFor = null })
    }
    if (adding) ItemDialog(ServiceItem(carId = car.id, name = ""), fmt, isNew = true, onDismiss = { adding = false })
}

/** Overdue above soon above fine; never-logged items sink. */
private fun Stage.rank() = when (this) {
    Stage.OVERDUE -> 3
    Stage.SOON -> 2
    Stage.OK -> 1
    Stage.UNSET -> 0
}

/** "1,200 mi left · 3 weeks", or "300 mi over" when it's late. */
private fun left(s: DueStatus, fmt: Fmt): String = listOfNotNull(
    s.milesLeft?.let { if (it < 0) "${fmt.distance(-it)} over" else "${fmt.distance(it)} left" },
    s.daysLeft?.let { Fmt.days(it) },
).joinToString(" · ").ifEmpty { "not logged yet" }

@Composable
private fun NextUp(next: Pair<ServiceItem, DueStatus>?, fmt: Fmt, onDone: (String) -> Unit) {
    CutOut(Modifier.fillMaxWidth()) {
        BandText("next up")
        if (next == null) {
            Text("nothing", style = Darkfield.type.hero, color = Darkfield.colors.ink)
            Note("Log the last oil change and the rest counts down from there.")
            return@CutOut
        }
        val (item, s) = next
        val word = when (s.stage) {
            Stage.OVERDUE -> "overdue"
            Stage.SOON -> "soon"
            else -> "fine"
        }
        Text(word, style = Darkfield.type.hero, color = if (s.stage == Stage.OK) Darkfield.colors.ink else stageColor(s.stage))
        Text(item.name, style = Darkfield.type.title, color = Darkfield.colors.ink, modifier = Modifier.padding(horizontal = 6.dp))
        Note(left(s, fmt))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            BlockGauge(s.used.coerceIn(0f, 1f), Modifier.weight(1f), color = stageColor(s.stage))
            Tag("done", Modifier.padding(start = 8.dp), on = s.stage != Stage.OK, onClick = { onDone(item.id) })
        }
    }
}

@Composable
private fun ItemZone(
    title: String,
    items: List<Pair<ServiceItem, DueStatus>>,
    fmt: Fmt,
    onDone: (String) -> Unit,
    onEdit: (String) -> Unit,
) {
    Zone(Modifier.fillMaxWidth()) {
        ZoneTitle(title)
        items.forEach { (item, s) ->
            val lead = when {
                s.milesLeft != null && (s.daysLeft == null || s.milesLeft / 30 < s.daysLeft) -> shortMiles(s.milesLeft, fmt)
                s.daysLeft != null -> shortDays(s.daysLeft)
                else -> "—"
            }
            DarkfieldRow(
                lead,
                "${item.name} · ${left(s, fmt)}",
                active = s.stage != Stage.UNSET,
                leadColor = if (s.stage == Stage.OK) Darkfield.colors.ink else stageColor(s.stage),
                onClick = { onDone(item.id) },
                onLongClick = { onEdit(item.id) },
            ) {
                if (s.stage != Stage.UNSET) BlockGauge(s.used.coerceIn(0f, 1f), Modifier.width(56.dp), color = stageColor(s.stage), cells = 5)
            }
        }
    }
}

/** Fits the row's number column: "1.2k", "−300", "800". */
private fun shortMiles(mi: Double, fmt: Fmt): String {
    val v = fmt.miles(mi)
    val sign = if (v < 0) "−" else ""
    val a = kotlin.math.abs(v)
    return sign + if (a >= 1000) "${Fmt.fixed(a / 1000, 1)}k" else Fmt.fixed(a)
}

private fun shortDays(d: Long): String = when {
    d < 0 -> "−${-d}d"
    d < 60 -> "${d}d"
    d < 730 -> "${(d / 30.4).roundToInt()}mo"
    else -> "${(d / 365.25).roundToInt()}y"
}

/** What the dash says. Resets the estimate; trips count up from here. */
@Composable
private fun OdometerDialog(car: Car, fmt: Fmt, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (car.hasOdometer) Fmt.fixed(fmt.miles(car.odometer)) else "") }
    val save = {
        text.number()?.let { Garage.confirmOdometer(car.id, fmt.toMiles(it)) }
        onDismiss()
    }
    DarkfieldDialog("odometer", onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("save", on = true, onClick = save)
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note(
                if (car.odometerFromCar) "The car reports its own odometer; a reading here overrides it until the next one."
                else "This Cruze doesn't report its odometer, so the garage adds up trip miles from speed. Type what the dash says now and then to keep it honest.",
            )
            Field("dash reads (${fmt.distanceUnit()})", text, { text = it }, number = true, onDone = save)
        }
    }
}

/** Log an item as done: when, at what mileage, what it cost, and for date-only items, the next due date. */
@Composable
private fun DoneDialog(item: ServiceItem, data: GarageData, car: Car, fmt: Fmt, onDismiss: () -> Unit) {
    var date by rememberSaveable { mutableStateOf(isoDay(today())) }
    var miles by rememberSaveable { mutableStateOf(if (car.hasOdometer) Fmt.fixed(fmt.miles(car.odometer)) else "") }
    var cost by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var next by rememberSaveable {
        mutableStateOf(item.dueDate?.let { isoDay(java.time.LocalDate.ofEpochDay(it).plusYears(1).toEpochDay()) } ?: "")
    }
    val day = date.epochDay()
    val nextDay = next.epochDay()
    val ok = day != null && (!item.dateOnly || nextDay != null)
    val save = {
        if (ok) {
            val m = miles.number()?.let(fmt::toMiles)
            Garage.markDone(item.id, day, m, cost.number(), note.trim(), if (item.dateOnly) nextDay else null)
            // A logged mileage is as good as a dash reading, and newer than the estimate.
            if (m != null && !car.odometerFromCar && day == today()) Garage.confirmOdometer(car.id, m)
            onDismiss()
        }
    }
    DarkfieldDialog(item.name, onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("done", on = ok, onClick = save)
    }) {
        Column(
            Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Field("date", date, { date = it }, placeholder = "yyyy-mm-dd")
            if (!item.dateOnly) Field("odometer (${fmt.distanceUnit()})", miles, { miles = it }, number = true)
            if (item.dateOnly) Field("next due", next, { next = it }, placeholder = "yyyy-mm-dd")
            Field("cost (${data.settings.currency})", cost, { cost = it }, number = true)
            Field("note", note, { note = it }, placeholder = "shop, part number…", onDone = save)
            val logs = data.logsFor(item.id).take(5)
            if (logs.isNotEmpty()) {
                BandText("before", Modifier.padding(top = 4.dp, start = 6.dp))
                logs.forEach { l ->
                    KeyValue(
                        Fmt.date(l.date, today()),
                        listOfNotNull(l.miles?.let(fmt::distance), l.cost?.let(fmt::money), l.note.ifBlank { null }).joinToString(" · ").ifEmpty { "—" },
                    )
                }
            }
        }
    }
}

/** Name and interval: miles, months, or a fixed due date for paperwork. */
@Composable
private fun ItemDialog(item: ServiceItem, fmt: Fmt, isNew: Boolean, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(item.name) }
    var miles by rememberSaveable { mutableStateOf(item.intervalMiles?.let { Fmt.fixed(fmt.miles(it.toDouble())) } ?: "") }
    var months by rememberSaveable { mutableStateOf(item.intervalMonths?.toString() ?: "") }
    var due by rememberSaveable { mutableStateOf(item.dueDate?.let(::isoDay) ?: "") }
    val m = miles.number()?.let { fmt.toMiles(it).roundToInt() }?.takeIf { it > 0 }
    val mo = months.number()?.roundToInt()?.takeIf { it > 0 }
    val d = due.epochDay()
    val ok = name.isNotBlank()
    val save = {
        if (ok) {
            Garage.saveItem(
                item.copy(
                    name = name.trim(),
                    intervalMiles = m,
                    intervalMonths = mo,
                    dueDate = if (m == null && mo == null) d else null,
                ),
            )
            onDismiss()
        }
    }
    DarkfieldDialog(if (isNew) "new item" else "edit", onDismiss, actions = {
        if (!isNew) Tag("trash", color = Darkfield.colors.danger, onClick = { Garage.trashItem(item.id); onDismiss() })
        Tag("cancel", onClick = onDismiss)
        Tag("save", on = ok, onClick = save)
    }) {
        Column(
            Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Field("name", name, { name = it }, placeholder = "spark plugs")
            Field("every (${fmt.distanceUnit()})", miles, { miles = it }, number = true, placeholder = "blank · not by distance")
            Field("every (months)", months, { months = it }, number = true, placeholder = "blank · not by time")
            if (m == null && mo == null) {
                Field("due on", due, { due = it }, placeholder = "yyyy-mm-dd")
                Note("No interval makes it a date-only item, like registration: logging it done asks for the next date.")
            } else {
                Note("Whichever comes first counts.")
            }
        }
    }
}
