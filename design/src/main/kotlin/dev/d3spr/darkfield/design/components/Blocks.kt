package dev.d3spr.darkfield.design.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import kotlinx.coroutines.delay

/** An on/off switch drawn as `[■]` / `[ ]`. The block pops in when it turns on. */
@Composable
fun BlockToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = Darkfield.colors
    val pop by animateFloatAsState(
        if (checked) 1f else 0f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pop",
    )
    val style = Darkfield.type.rowNumber
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val edge = if (checked) c.accent else c.inkFaint
        Text("[", color = edge, style = style)
        Text("■", Modifier.scale(pop), color = c.accent, style = style)
        Text("]", color = edge, style = style)
    }
}

/**
 * A gauge of block cells, `█████▒▒▒`, filling the width it's given. With
 * [live] on, the leading cell flickers like a terminal cursor.
 */
@Composable
fun BlockGauge(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = Darkfield.colors.accent,
    rest: Color = Darkfield.colors.inkFaint,
    style: TextStyle = Darkfield.type.gauge,
    live: Boolean = false,
    cells: Int? = null,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    var blink by remember { mutableStateOf(true) }
    if (live) LaunchedEffect(Unit) { while (true) { delay(DarkfieldMotion.BLINK.toLong()); blink = !blink } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // A lone cell measures without its tracking, so take the pitch from the
        // difference of two runs, and the edge it leaves over from one cell.
        val (pitch, edge) = remember(style) {
            val one = measurer.measure("█", style).size.width
            val run = measurer.measure("█".repeat(PITCH_RUN + 1), style).size.width
            val pitch = ((run - one) / PITCH_RUN.toFloat()).coerceAtLeast(1f)
            pitch to (one - pitch)
        }
        val n = cells ?: with(density) { ((maxWidth.toPx() - edge) / pitch).toInt() }.coerceAtLeast(1)
        val filled = (progress.coerceIn(0f, 1f) * n).toInt()
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = color)) {
                    append("█".repeat((filled - if (live && filled > 0) 1 else 0).coerceAtLeast(0)))
                    if (live && filled > 0) append(if (blink) "█" else "▓")
                }
                withStyle(SpanStyle(color = rest)) { append("▒".repeat(n - filled)) }
            },
            style = style,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private val SPARKS = "▁▂▃▄▅▆▇█"

/** Cells measured together to find a gauge's pitch, tracking and all. */
private const val PITCH_RUN = 16

/** A one-line sparkline of block heights, like darkfield's CPU graph. */
@Composable
fun Sparkline(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = Darkfield.colors.accent,
    style: TextStyle = Darkfield.type.title.copy(fontWeight = FontWeight.Normal),
) {
    if (values.isEmpty()) return
    val lo = values.min()
    val hi = values.max()
    val text = values.joinToString("") { v ->
        val t = if (hi > lo) (v - lo) / (hi - lo) else 0.5f
        SPARKS[(t * (SPARKS.length - 1)).toInt().coerceIn(0, SPARKS.length - 1)].toString()
    }
    Text(text, modifier, color = color, style = style, maxLines = 1)
}
