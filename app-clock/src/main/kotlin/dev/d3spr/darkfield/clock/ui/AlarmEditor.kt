package dev.d3spr.darkfield.clock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.d3spr.darkfield.clock.data.Alarm
import dev.d3spr.darkfield.clock.data.hasDay
import dev.d3spr.darkfield.clock.data.withDay
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.Tag
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * Set an alarm by typing it: four digits on the pad fill in HH:MM. The first
 * key replaces the old time; keys that can't come next are greyed out.
 */
@Composable
fun AlarmEditor(initial: Alarm, isNew: Boolean, onDismiss: () -> Unit, onSave: (Alarm) -> Unit) {
    var digits by remember { mutableStateOf("%02d%02d".format(initial.hour, initial.minute)) }
    var fresh by remember { mutableStateOf(true) }
    var days by remember { mutableIntStateOf(initial.days) }
    var label by remember { mutableStateOf(initial.label) }
    val complete = digits.length == 4
    val save = {
        if (complete) {
            val h = digits.take(2).toInt()
            val m = digits.drop(2).toInt()
            // A skip or a one-off's date only makes sense for the schedule it was set on.
            val sameSchedule = h == initial.hour && m == initial.minute && days == initial.days
            onSave(initial.copy(hour = h, minute = m, days = days, label = label.trim(), enabled = true, skip = initial.skip.takeIf { sameSchedule }, date = initial.date.takeIf { sameSchedule }))
        }
    }

    DarkfieldDialog(
        title = if (isNew) "new alarm · ${Format.daysLabel(days)}" else "alarm · ${Format.daysLabel(days)}",
        onDismiss = onDismiss,
        actions = {
            Tag("cancel", onClick = onDismiss)
            Tag("save", on = complete, onClick = save)
        },
    ) {
        TypedDigits("__:__", digits, active = !complete)
        Keypad(
            onDigit = { d -> digits = (if (fresh) "" else digits) + d; fresh = false },
            onBack = { digits = if (fresh) "" else digits.dropLast(1); fresh = false },
            allowed = { d -> timeDigitAllowed(if (fresh) "" else digits, d) },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DayOfWeek.entries.forEach { day ->
                Tag(day.getDisplayName(TextStyle.NARROW, Locale.ENGLISH), on = days.hasDay(day), onClick = { days = days.withDay(day, !days.hasDay(day)) })
            }
        }
        if (days == 0) BandText("no days picked · rings once")
        DarkfieldTextField(label, { label = it.take(24) }, placeholder = "label", onDone = save)
    }
}

/** Can [d] come next after [sofar] in a 24-hour HHMM? */
fun timeDigitAllowed(sofar: String, d: Int): Boolean = when (sofar.length) {
    0 -> d <= 2
    1 -> if (sofar[0] == '2') d <= 3 else true
    2 -> d <= 5
    3 -> true
    else -> false
}
