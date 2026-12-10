package dev.d3spr.darkfield.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.pow

/**
 * How big Darkfield draws on a phone. Every dp grows by [UI]; text rides a curve
 * on top, so 10sp band text grows about a third while an 84sp hero barely
 * moves. Small things get readable without the big things getting silly.
 *
 * It's applied through [LocalDensity], so it reaches hardcoded sizes in every
 * app too, not just the tokens. Each new window (a dialog, a sheet) gets its
 * density from its own view, so wrap its content in [DarkfieldScaled].
 */
object DarkfieldScale {
    /** Every dp: paddings, touch targets, strokes, fixed sizes. */
    const val UI = 1.1f

    /** The total growth of [sp]-sized text, [UI] included. */
    fun textGrowth(sp: Float): Float = 1f + 0.32f * (10f / sp.coerceAtLeast(1f)).pow(1.11f)

    /** [sp] as Darkfield sets it, before [UI] and the phone's own font scale. */
    fun text(sp: Float): Float = if (sp <= 0f) sp else sp * textGrowth(sp) / UI
}

private class DarkfieldDensity(private val base: Density) : Density {
    override val density = base.density * DarkfieldScale.UI
    override val fontScale = base.fontScale

    override fun TextUnit.toDp(): Dp = with(base) { DarkfieldScale.text(value).sp.toDp() }

    override fun Dp.toSp(): TextUnit {
        val target = with(base) { toSp() }.value
        // Undo the curve: it's monotonic above 1sp, so a short bisection does it.
        var lo = 0f
        var hi = target.coerceAtLeast(1f) * 2f
        repeat(24) {
            val mid = (lo + hi) / 2f
            if (DarkfieldScale.text(mid) < target) lo = mid else hi = mid
        }
        return ((lo + hi) / 2f).sp
    }
}

/** Darkfield's scale for [content]. A no-op if it's already in effect. */
@Composable
fun DarkfieldScaled(content: @Composable () -> Unit) {
    val base = LocalDensity.current
    if (base is DarkfieldDensity) return content()
    val scaled = remember(base.density, base.fontScale) { DarkfieldDensity(base) }
    CompositionLocalProvider(LocalDensity provides scaled, content = content)
}

/**
 * Nothing goes under the status bar, the nav bar, the keyboard or the camera
 * cutout (which moves to a side in landscape), and nothing sits on the
 * phone's curved edge: mobius curves without reporting waterfall insets, so
 * the frame keeps its own [DarkfieldSpace.curve] in from each side. It paints
 * nothing, so the margins are the window's own background.
 */
@Composable
internal fun DarkfieldSafeFrame(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = DarkfieldSpace.curve),
    ) { content() }
}
