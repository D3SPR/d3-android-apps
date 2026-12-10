package dev.d3spr.darkfield.photos.ui.editor

import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.photos.edit.Argb
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The dial under every slider-ish control: a strip of ticks that slides under
 * a fixed accent needle, with the value in an inverted tag above. Double-tap
 * resets; a tick of haptics marks zero.
 */
@Composable
fun Ruler(
    value: Float,
    min: Float,
    max: Float,
    onBegin: () -> Unit,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    reset: Float = 0f,
    format: (Float) -> String = ::signed,
) {
    val c = Darkfield.colors
    val haptic = LocalHapticFeedback.current
    val current by rememberUpdatedState(value)
    // The full range spans 100 ticks.
    val spacingDp = 6.dp
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            format(value),
            Modifier.background(c.accent).padding(horizontal = 8.dp, vertical = 1.dp),
            color = c.accentInk,
            style = Darkfield.type.body.copy(fontWeight = FontWeight.Bold),
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(min, max) {
                    val perPx = (max - min) / (100 * spacingDp.toPx())
                    var v = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { v = current; onBegin() },
                    ) { change, dx ->
                        change.consume()
                        val before = v
                        v = (v - dx * perPx).coerceIn(min, max)
                        // Stick to the reset point a little, and say so.
                        val snapped = if (abs(v - reset) < (max - min) * 0.01f) reset else v
                        if ((before - reset) * (v - reset) <= 0f && before != v) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onChange(snapped)
                    }
                }
                .pointerInput(reset) { detectTapGestures(onDoubleTap = { onBegin(); onChange(reset) }) },
        ) {
            val spacing = spacingDp.toPx()
            val mid = size.width / 2
            // Position of the value along the strip, in ticks from min.
            val at = (current - min) / (max - min) * 100f
            val first = floor(at - mid / spacing).toInt() - 1
            val last = (at + mid / spacing).toInt() + 1
            for (i in first..last) {
                if (i < 0 || i > 100) continue
                val x = mid + (i - at) * spacing
                val h = when { i % 10 == 0 -> 18.dp.toPx(); i % 5 == 0 -> 12.dp.toPx(); else -> 7.dp.toPx() }
                drawLine(c.inkFaint, Offset(x, size.height - h), Offset(x, size.height), strokeWidth = 1.dp.toPx())
            }
            // Where zero (the reset point) sits, marked in ink.
            val zero = mid + ((reset - min) / (max - min) * 100f - at) * spacing
            if (zero in 0f..size.width) drawLine(c.inkDim, Offset(zero, 0f), Offset(zero, 6.dp.toPx()), strokeWidth = 2.dp.toPx())
            drawLine(c.accent, Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}

fun signed(v: Float): String {
    val r = (v * 100).roundToInt()
    return when { r > 0 -> "+$r"; r < 0 -> "−${-r}"; else -> "0" }
}

/** A row of names; the chosen one in accent [brackets], like the mockup. */
@Composable
fun <T> ToolRow(
    items: List<T>,
    selected: T?,
    label: (T) -> String,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    lit: (T) -> Boolean = { false },
    icon: (T) -> ImageVector? = { null },
) {
    val c = Darkfield.colors
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val on = item == selected
            val glyph = icon(item)
            Row(
                Modifier.height(DarkfieldSpace.touch - 12.dp).clickable(role = Role.Button) { onPick(item) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // With an icon the accent alone marks the pick; plain text keeps its brackets.
                if (glyph != null) Icon(glyph, null, Modifier.size(DarkfieldIcons.Size), tint = if (on) c.accent else c.ink)
                Text(
                    if (on && glyph == null) "[${label(item)}]" else label(item),
                    color = when { on -> c.accent; lit(item) -> c.ink; else -> c.inkDim },
                    style = Darkfield.type.body,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Ink colours: Darkfield's own, plus plain black and white. */
@Composable
fun Swatches(selected: Argb, onPick: (Argb) -> Unit, modifier: Modifier = Modifier) {
    val c = Darkfield.colors
    val colors = remember(c) {
        listOf(0xffffffffL, 0xff000000L, c.accent.argb(), c.danger.argb(), c.warn.argb(), c.good.argb(), 0xffa8c8ffL)
    }
    Row(modifier.padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colors.forEach { argb ->
            val on = argb == selected
            Box(
                Modifier
                    .size(22.dp)
                    .border(if (on) 2.dp else DarkfieldSpace.hairline, if (on) c.accent else c.inkFaint)
                    .padding(if (on) 4.dp else 3.dp)
                    .background(Color(argb.toInt()))
                    .clickable(role = Role.Button) { onPick(argb) },
            )
        }
    }
}

private fun Color.argb(): Argb = (android.graphics.Color.argb(alpha, red, green, blue).toLong() and 0xffffffffL)
