package dev.d3spr.darkfield.clock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import kotlinx.coroutines.delay

/** A 3×4 number pad. [allowed] greys out keys that can't come next. */
@Composable
fun Keypad(onDigit: (Int) -> Unit, onBack: () -> Unit, allowed: (Int) -> Boolean = { true }) {
    val rows = listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9), listOf(-2, 0, -1))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { k ->
                    val key = Modifier.weight(1f).height(46.dp)
                    when (k) {
                        -2 -> Box(key)
                        -1 -> Key("⌫", key, enabled = true, onBack)
                        else -> Key("$k", key, enabled = allowed(k)) { onDigit(k) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Key(text: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val c = Darkfield.colors
    Box(
        modifier
            .background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) c.ink else c.inkFaint, style = Darkfield.type.title)
    }
}

/**
 * Digits being typed into a fixed pattern like "__:__": typed digits in ink,
 * the slot waiting for the next one as a blinking accent block.
 */
@Composable
fun TypedDigits(pattern: String, digits: String, active: Boolean) {
    val c = Darkfield.colors
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(active) { while (active) { delay(DarkfieldMotion.BLINK.toLong()); on = !on } }
    var used = 0
    Text(
        buildAnnotatedString {
            for (ch in pattern) {
                if (ch != '_') { withStyle(SpanStyle(color = c.inkDim)) { append(ch) }; continue }
                when {
                    used < digits.length -> withStyle(SpanStyle(color = c.ink)) { append(digits[used]) }
                    used == digits.length && active -> withStyle(SpanStyle(color = if (on) c.accent else c.inkFaint)) { append("█") }
                    else -> withStyle(SpanStyle(color = c.inkFaint)) { append("0") }
                }
                used++
            }
        },
        style = Darkfield.type.heroCompact,
        maxLines = 1,
    )
}
