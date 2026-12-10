package dev.d3spr.darkfield.design.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace

/**
 * The hero zone: a dashed outline at the window radius, like the hole the
 * HUD cuts around the window you were using. One per screen. With [marching]
 * on (the ringing screen), the dashes travel around the edge.
 */
@Composable
fun CutOut(
    modifier: Modifier = Modifier,
    marching: Boolean = false,
    color: Color = if (marching) Darkfield.colors.accent else Darkfield.colors.inkDim,
    strokeWidth: Dp = if (marching) 1.5.dp else DarkfieldSpace.hairline,
    contentPadding: PaddingValues = PaddingValues(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val phase: State<Float>? = if (marching) {
        rememberInfiniteTransition(label = "march").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(DarkfieldMotion.MARCH, easing = LinearEasing)),
            label = "phase",
        )
    } else null
    Column(
        modifier
            .drawWithCache {
                val stroke = strokeWidth.toPx()
                val dash = DarkfieldSpace.dash.toPx()
                val radius = CornerRadius(DarkfieldSpace.windowRadius.toPx())
                val inset = Offset(stroke / 2, stroke / 2)
                val box = Size(size.width - stroke, size.height - stroke)
                val still = PathEffect.dashPathEffect(floatArrayOf(dash, dash))
                onDrawBehind {
                    val effect = phase?.let { PathEffect.dashPathEffect(floatArrayOf(dash, dash), -it.value * 2 * dash) } ?: still
                    drawRoundRect(color, inset, box, radius, Stroke(stroke, pathEffect = effect))
                }
            }
            .padding(contentPadding),
        content = content,
    )
}
