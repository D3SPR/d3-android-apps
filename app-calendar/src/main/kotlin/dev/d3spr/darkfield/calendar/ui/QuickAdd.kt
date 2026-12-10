package dev.d3spr.darkfield.calendar.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.calendar.data.Cal
import dev.d3spr.darkfield.calendar.parse.QuickEvent
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag

/** What the tags have changed from the parse: a calendar, or the alert. */
internal data class QuickChoice(val calendar: Long? = null, val reminder: Int? = null, val reminderSet: Boolean = false)

/**
 * The `>` prompt at the bottom. Words the parser understood get an accent
 * underline; the tags above show what it understood, and tapping them
 * fixes it: the date or time opens the full form, the calendar cycles in
 * place, and the alert asks for one in words.
 */
@Composable
internal fun QuickAdd(
    text: String,
    onText: (String) -> Unit,
    parsed: QuickEvent?,
    calendar: Cal?,
    calendarColor: Color,
    reminder: Int?,
    problem: String?,
    focus: FocusRequester,
    onFocus: (Boolean) -> Unit,
    onCycleCalendar: () -> Unit,
    onAskReminder: () -> Unit,
    onForm: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        AnimatedVisibility(text.isNotBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (problem != null) {
                    Text(problem.uppercase(), Modifier.padding(vertical = 4.dp), color = Darkfield.colors.danger, style = Darkfield.type.label)
                } else if (parsed != null) {
                    Chip(dateText(parsed), onClick = onForm)
                    Chip(timeText(parsed), onClick = onForm)
                    parsed.rrule?.let { Chip("↻ ${repeatText(it)}", onClick = onForm) }
                    parsed.location?.let { Chip("@ $it", onClick = onForm) }
                    if (calendar != null) Chip(calendar.name, swatch = calendarColor, onClick = onCycleCalendar)
                    Chip("alert ${reminderLabel(reminder, parsed.allDay)}", dim = true, onClick = onAskReminder)
                }
                Chip("form ›", dim = true, border = false, onClick = onForm)
            }
        }
        Prompt(text, onText, parsed, focus, onFocus, onAdd)
    }
}

@Composable
private fun Prompt(text: String, onText: (String) -> Unit, parsed: QuickEvent?, focus: FocusRequester, onFocus: (Boolean) -> Unit, onAdd: () -> Unit) {
    val c = Darkfield.colors
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Row(
        Modifier.fillMaxWidth().background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(">", Modifier.padding(vertical = 6.dp), color = c.accent, style = Darkfield.type.title)
        BasicTextField(
            value = text,
            onValueChange = onText,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus)
                .onFocusChanged { onFocus(it.isFocused) }
                .semantics { contentDescription = "Quick add" }
                .drawBehind {
                    // The parser's spans, underlined in accent like the boards.
                    val l = layout ?: return@drawBehind
                    val n = l.layoutInput.text.length
                    val y = l.getLineBaseline(0) + 4.dp.toPx()
                    parsed?.spans?.forEach { s ->
                        if (s.end > n || s.start >= s.end) return@forEach
                        val left = l.getHorizontalPosition(s.start, true)
                        val right = l.getHorizontalPosition(s.end, true)
                        drawRect(c.accent, Offset(left, y), Size(right - left, 2.dp.toPx()))
                    }
                },
            singleLine = true,
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            onTextLayout = { layout = it },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onAdd() }),
            decorationBox = { inner ->
                if (text.isEmpty()) Text("dinner fri 7pm", color = c.inkDim, style = Darkfield.type.body)
                inner()
            },
        )
        if (text.isNotBlank()) Tag("add ↵", on = true, onClick = onAdd)
    }
}

/** A tag that can carry a calendar swatch; [dim] for the ones that are optional extras. */
@Composable
internal fun Chip(text: String, swatch: Color? = null, dim: Boolean = false, border: Boolean = true, onClick: (() -> Unit)? = null) {
    val c = Darkfield.colors
    Row(
        Modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .then(if (border) Modifier.border(DarkfieldSpace.hairline, c.inkFaint) else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (swatch != null) Swatch(swatch)
        Text(text.uppercase(), color = if (dim) c.inkDim else c.ink, style = Darkfield.type.label, maxLines = 1)
    }
}

private fun dateText(q: QuickEvent): String {
    val first = q.start.toLocalDate()
    val last = (if (q.allDay) q.end.minusDays(1) else q.end.minusNanos(1)).toLocalDate()
    return if (last.isAfter(first)) "${first.dateLabel()} – ${last.dateLabel()}" else first.dateLabel()
}

private fun timeText(q: QuickEvent): String {
    if (q.allDay) return "all day"
    if (q.moment) return "${hm(q.start)} reminder"
    val zone = q.zone?.let { " ${it.short()}" } ?: ""
    return "${hm(q.start)}–${hm(q.end)}$zone"
}

/** "WEEKLY", "EVERY 2 WEEKS ON MO,WE", "DAILY": enough to check the parse. */
internal fun repeatText(rrule: String): String {
    val parts = rrule.split(';').mapNotNull { p -> p.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    val freq = parts["FREQ"] ?: return "repeats"
    val n = parts["INTERVAL"]?.toIntOrNull() ?: 1
    val unit = when (freq) { "DAILY" -> "day"; "WEEKLY" -> "week"; "MONTHLY" -> "month"; "YEARLY" -> "year"; else -> freq.lowercase() }
    val base = if (n == 1) freq.lowercase() else "every $n ${unit}s"
    val on = parts["BYDAY"]?.let { if (it == "MO,TU,WE,TH,FR") " weekdays" else " on ${it.lowercase()}" } ?: ""
    val until = parts["COUNT"]?.let { " ×$it" } ?: ""
    return if (on == " weekdays" && freq == "WEEKLY" && n == 1) "weekdays" else base + on + until
}
