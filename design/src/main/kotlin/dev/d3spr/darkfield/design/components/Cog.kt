package dev.d3spr.darkfield.design.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import kotlin.math.cos
import kotlin.math.sin

private const val TEETH = 8

/**
 * The way into an app's settings: a small outline cog. It sits flush with
 * the band's start and keeps a full-height touch target. Each tap turns it
 * one tooth.
 */
@Composable
fun SettingsCog(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 15.dp) {
    val c = Darkfield.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var turns by remember { mutableIntStateOf(0) }
    val angle by animateFloatAsState(turns * 360f / TEETH, DarkfieldMotion.enter(), label = "cog")
    val ink by animateColorAsState(if (pressed) c.ink else c.inkDim, DarkfieldMotion.quick(), label = "cogInk")
    Box(
        modifier
            .size(width = size + 14.dp, height = DarkfieldSpace.touch)
            .semantics { contentDescription = "settings" }
            .clickable(source, indication = null, role = Role.Button) { turns++; onClick() },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.size(size).rotate(angle)) {
            val stroke = 1.5.dp.toPx()
            val outer = this.size.minDimension / 2 - stroke / 2
            val root = outer * 0.72f
            val step = 360f / TEETH
            fun at(r: Float, deg: Float) = Math.toRadians(deg.toDouble()).let {
                center.x + r * cos(it).toFloat() to center.y + r * sin(it).toFloat()
            }
            val gear = Path().apply {
                for (i in 0 until TEETH) {
                    val a = i * step - 90f
                    listOf(root to a - 13f, outer to a - 8f, outer to a + 8f, root to a + 13f).forEachIndexed { j, (r, d) ->
                        val (x, y) = at(r, d)
                        if (i == 0 && j == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                close()
            }
            drawPath(gear, ink, style = Stroke(stroke, join = StrokeJoin.Round))
            drawCircle(ink, radius = outer * 0.3f, style = Stroke(stroke))
        }
    }
}
