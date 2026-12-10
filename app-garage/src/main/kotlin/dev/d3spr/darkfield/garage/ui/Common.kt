package dev.d3spr.darkfield.garage.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.Stage
import dev.d3spr.darkfield.garage.obd.Tone
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun today(): Long = LocalDate.now().toEpochDay()

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

fun clock(ms: Long): String = CLOCK.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

/** Lenient number entry: "12,400" and " 9.8 " both parse. */
fun String.number(): Double? = trim().replace(",", "").replace(" ", "").toDoubleOrNull()

/** "2026-10-21", "10/21/2026" or "10/21" (this year). */
fun String.epochDay(): Long? {
    val t = trim()
    runCatching { return LocalDate.parse(t).toEpochDay() }
    val p = t.split('/', '-', '.').mapNotNull { it.toIntOrNull() }
    return runCatching {
        when (p.size) {
            2 -> LocalDate.of(LocalDate.now().year, p[0], p[1]).toEpochDay()
            3 -> LocalDate.of(if (p[2] < 100) 2000 + p[2] else p[2], p[0], p[1]).toEpochDay()
            else -> null
        }
    }.getOrNull()
}

fun isoDay(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

@Composable
fun toneColor(tone: Tone): Color = when (tone) {
    Tone.GOOD -> Darkfield.colors.good
    Tone.WARN -> Darkfield.colors.warn
    Tone.DANGER -> Darkfield.colors.danger
    Tone.PLAIN -> Darkfield.colors.ink
}

@Composable
fun stageColor(stage: Stage): Color = when (stage) {
    Stage.OVERDUE -> Darkfield.colors.danger
    Stage.SOON -> Darkfield.colors.warn
    Stage.OK -> Darkfield.colors.accent
    Stage.UNSET -> Darkfield.colors.inkFaint
}

/**
 * One screen: the car's name across the top (tap it for the garage sheet:
 * other cars, the dongle, units and the trash live one level down), then a
 * scrolling column of cut-outs, bands and zones with real gaps.
 */
@Composable
fun Screen(
    car: Car,
    onGarage: () -> Unit,
    barEnd: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTopBar("▾", Modifier.clickable(onClickLabel = "open garage", onClick = onGarage), strong = car.name, onSettings = onGarage, end = barEnd)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = DarkfieldSpace.gap),
            verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
            content = content,
        )
    }
}

/** Dim text for an empty list, the way the clock says "none yet". */
@Composable
fun Empty(text: String) {
    BandText(text, Modifier.padding(horizontal = 6.dp), color = Darkfield.colors.inkDim)
}

/** The warning band the clock uses: what's wrong, and a FIX tag. */
@Composable
fun ReadinessBand(readiness: Readiness) {
    val problem = readiness.problem ?: return
    Band(end = { Tag("fix", on = true, color = Darkfield.colors.warn, onClick = readiness.fix) }) {
        BandText(problem, strong = "!", color = Darkfield.colors.warn)
    }
}

/** A labelled text field for editors. */
@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    number: Boolean = false,
    onDone: (() -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BandText(label, Modifier.padding(horizontal = DarkfieldSpace.bandInset))
        DarkfieldTextField(
            value, onChange,
            placeholder = placeholder,
            onDone = onDone,
            keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text,
        )
    }
}

/** A dim note under a section, for the "why" behind a control. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = Darkfield.colors.inkDim) {
    Text(text, modifier.padding(horizontal = DarkfieldSpace.bandInset), color = color, style = Darkfield.type.meta)
}

/** A label on the left and a value on the right, for dialogs full of numbers. */
@Composable
fun KeyValue(label: String, value: String, valueColor: Color = Darkfield.colors.ink) {
    Row(
        Modifier.padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label.uppercase(), Modifier.weight(1f), color = Darkfield.colors.inkDim, style = Darkfield.type.meta)
        Text(value, color = valueColor, style = Darkfield.type.body)
    }
}
