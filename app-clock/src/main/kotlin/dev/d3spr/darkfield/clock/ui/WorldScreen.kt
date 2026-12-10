package dev.d3spr.darkfield.clock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import java.time.Instant
import java.time.ZoneId

@Composable
fun WorldScreen(zones: List<String>, onSettings: () -> Unit = {}) {
    val now = rememberNow(1000)
    val here = ZoneId.systemDefault()
    val instant = Instant.ofEpochMilli(now)
    val local = instant.atZone(here)
    var adding by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(horizontal = DarkfieldSpace.edge), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTopBar(Format.city(here.id), strong = "home", onSettings = onSettings, end = {
            BandText("utc" + local.offset.id.let { if (it == "Z") "" else it })
        })

        CutOut(Modifier.fillMaxWidth()) {
            BandText("${Format.day(local.dayOfWeek)} ${Format.date(local)}")
            Text(Format.hhmmss(local), style = Darkfield.type.heroCompact, color = Darkfield.colors.ink, maxLines = 1)
            BandText(if (zones.size == 1) "1 other city" else "${zones.size} other cities")
        }

        Zone(Modifier.weight(1f).fillMaxWidth()) {
            ZoneTitle("cities", end = { NewTag({ adding = true }, text = "city") })
            if (zones.isEmpty()) BandText("none yet", Modifier.padding(horizontal = 6.dp), color = Darkfield.colors.inkDim)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(zones, key = { it }) { id ->
                    val zone = runCatching { ZoneId.of(id) }.getOrNull() ?: return@items
                    val there = instant.atZone(zone)
                    val dayShift = there.toLocalDate().compareTo(local.toLocalDate())
                    val day = when { dayShift > 0 -> "tomorrow"; dayShift < 0 -> "yesterday"; else -> null }
                    // Night-time cities fade, so who's awake reads at a glance.
                    val awake = there.hour in 7..21
                    DarkfieldRow(
                        lead = Format.hhmmss(there),
                        detail = listOfNotNull(Format.city(id), Format.offset(zone, here, instant), day).joinToString(" · "),
                        active = awake,
                        onLongClick = { Clock.removeZone(id) },
                    ) { Text(if (awake) "day" else "night", color = if (awake) Darkfield.colors.inkDim else Darkfield.colors.inkFaint, style = Darkfield.type.meta) }
                }
            }
        }
    }

    if (adding) AddCity(onDismiss = { adding = false })
}

private val CITY_ZONES: List<String> by lazy {
    ZoneId.getAvailableZoneIds()
        .filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") && it.first().isUpperCase() && it.substringBefore('/') in REGIONS }
        .sortedBy { Format.city(it) }
}
private val REGIONS = setOf("Africa", "America", "Antarctica", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")

@Composable
private fun AddCity(onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList() else CITY_ZONES.filter { q in Format.city(it) || q in it.lowercase() }.take(40)
    }
    DarkfieldDialog(title = "add a city", onDismiss = onDismiss, actions = { Tag("close", onClick = onDismiss) }) {
        DarkfieldTextField(query, { query = it }, placeholder = "search, e.g. tokyo")
        LazyColumn(Modifier.heightIn(max = 280.dp)) {
            items(matches, key = { it }) { id ->
                DarkfieldRow(Format.city(id), id.substringBefore('/'), onClick = { Clock.addZone(id); onDismiss() })
            }
        }
    }
}
