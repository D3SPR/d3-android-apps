package dev.d3spr.darkfield.calendar.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.MAX_ALERT_MINUTES
import dev.d3spr.darkfield.calendar.parse.QuickParser
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.Tag
import java.time.LocalDateTime

/**
 * Asks for an alert in words: "17 minutes before", "2 days", "at start".
 * The line under the field says what it understood before you commit.
 * [allowNone] adds a "none" for settings where no alert is a choice.
 * With the event's [start], a time like "at 12:00" or "09:30" means that time on its day.
 */
@Composable
internal fun AlertAsk(title: String, onDismiss: () -> Unit, allowNone: Boolean = false, action: String = "add", start: LocalDateTime? = null, onSet: (Int?) -> Unit) {
    var text by remember { mutableStateOf("") }
    val parser = remember { QuickParser() }
    val minutes = remember(text, start) { parser.alert(text, start) }
    // Up to four weeks before, or later the same day (Reminders looks a day past the start).
    val ok = minutes != null && minutes in -1439..MAX_ALERT_MINUTES
    val clock = minutes != null && start != null && parser.alert(text) != minutes
    val c = Darkfield.colors
    DarkfieldDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            if (allowNone) Tag("none", onClick = { onSet(null) })
            Tag(action, on = ok, onClick = { if (ok) onSet(minutes) })
        },
    ) {
        DarkfieldTextField(
            text, { text = it }, Modifier.fillMaxWidth(),
            placeholder = "17 minutes before",
            onDone = { if (ok) onSet(minutes) },
        )
        val hint = when {
            text.isBlank() && start != null -> "minutes, hours, days or weeks before · at start · or a time like 09:30"
            text.isBlank() -> "minutes, hours, days or weeks before · or at start"
            minutes == null -> if (start != null) "try 17 minutes before, 2 days, at 12:00" else "try 17 minutes before, 1h30, 2 days"
            !ok -> "up to 4 weeks before"
            clock -> "→ ${hm(start!!.minusMinutes(minutes!!.toLong()).toLocalTime())} on the day" +
                when { minutes > 0 -> " · ${reminderLabel(minutes)} before"; minutes < 0 && start.toLocalTime() != java.time.LocalTime.MIDNIGHT -> " · after it starts"; else -> "" }
            minutes == 0 -> "→ at start"
            else -> "→ ${reminderLabel(minutes)} before"
        }
        Text(
            hint.uppercase(), Modifier.padding(horizontal = DarkfieldSpace.bandInset, vertical = 4.dp),
            color = if (text.isNotBlank() && ok) c.accent else c.inkDim, style = Darkfield.type.meta,
        )
    }
}
