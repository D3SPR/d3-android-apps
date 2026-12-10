package dev.d3spr.darkfield.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import dev.d3spr.darkfield.design.tokens.DarkfieldTokens

/**
 * Darkfield's colours on Android. The neutrals are pinned, like the frame and ink
 * on caspian. The accent is the phone's own: picked in [DarkfieldAccent], shared
 * by every Darkfield app, tide until something's picked. The accent marks what
 * you're touching.
 */
@Immutable
data class DarkfieldColors(
    val frame: Color,
    val ink: Color,
    val inkDim: Color,
    val inkFaint: Color,
    val accent: Color,
    val accentInk: Color,
    val danger: Color,
    val good: Color,
    val warn: Color,
) {
    /** The quiet band zone that sits under a cut-out: a wash of ink over the frame. */
    val zone: Color = ink.copy(alpha = 0.045f).compositeOver(frame)

    companion object {
        /** The pinned colours with the default accent. In an app, read [Darkfield.colors] instead: it has the pick. */
        val Default = with(DarkfieldTokens.Colors) {
            DarkfieldColors(
                frame = frame, ink = ink, inkDim = inkDim, inkFaint = inkFaint,
                accent = accent, accentInk = accentInk, danger = danger, good = good, warn = warn,
            )
        }
    }
}

// Not static: the accent animates when it's picked, and only what reads it should redraw.
val LocalDarkfieldColors = compositionLocalOf { DarkfieldColors.Default }

/** Shorthand for the theme's parts: `Darkfield.colors.accent`, `Darkfield.type.hero`. */
object Darkfield {
    val colors: DarkfieldColors
        @Composable @ReadOnlyComposable get() = LocalDarkfieldColors.current
    val type: DarkfieldType get() = DarkfieldType
}

/**
 * Dark only and never dynamic: the neutrals come from D3HUD's Theme.qml and
 * the accent from the Darkfield pick, not the phone's wallpaper. It also sets Darkfield's [DarkfieldScale] and keeps [content] inside the
 * safe zones; pass `safe = false` for a window that handles its own.
 */
@Composable
fun DarkfieldTheme(safe: Boolean = true, content: @Composable () -> Unit) {
    val c = pickedColors()
    val scheme = darkColorScheme(
        primary = c.accent, onPrimary = c.accentInk,
        primaryContainer = c.accent, onPrimaryContainer = c.accentInk,
        secondary = c.ink, onSecondary = c.frame,
        tertiary = c.accent, onTertiary = c.accentInk,
        background = c.frame, onBackground = c.ink,
        surface = c.frame, onSurface = c.ink,
        surfaceVariant = c.zone, onSurfaceVariant = c.inkDim,
        surfaceContainerLowest = c.frame, surfaceContainerLow = c.zone,
        surfaceContainer = c.zone, surfaceContainerHigh = c.zone, surfaceContainerHighest = c.zone,
        inverseSurface = c.ink, inverseOnSurface = c.frame, inversePrimary = c.accentInk,
        outline = c.inkFaint, outlineVariant = c.inkFaint,
        error = c.danger, onError = c.frame,
        scrim = Color.Black,
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(DarkfieldSpace.radiusTight),
        small = RoundedCornerShape(DarkfieldSpace.radiusSmall),
        medium = RoundedCornerShape(DarkfieldSpace.windowRadius),
        large = RoundedCornerShape(DarkfieldSpace.radius),
        extraLarge = RoundedCornerShape(DarkfieldSpace.radius),
    )
    DarkfieldScaled {
        CompositionLocalProvider(LocalDarkfieldColors provides c) {
            MaterialTheme(colorScheme = scheme, typography = DarkfieldType.material, shapes = shapes) {
                if (safe) DarkfieldSafeFrame(content) else content()
            }
        }
    }
}

/** [DarkfieldColors.Default] with the accent picked in [DarkfieldAccent], easing to a new pick and following a drag live. */
@Composable
private fun pickedColors(): DarkfieldColors {
    // Previews have no app to read a pick from.
    if (LocalInspectionMode.current) return DarkfieldColors.Default
    val context = LocalContext.current
    val choice by remember(context) { DarkfieldAccent.store(context).state }.collectAsState()
    val dragging by DarkfieldAccent.preview.collectAsState()
    val target = DarkfieldAccent.pair(dragging ?: choice.hue)
    val spec = if (dragging != null) snap<Color>() else DarkfieldMotion.enter<Color>()
    val accent by animateColorAsState(target.accent, spec, label = "accent")
    val ink by animateColorAsState(target.ink, spec, label = "accentInk")
    return remember(accent, ink) { DarkfieldColors.Default.with(AccentPair(accent, ink)) }
}
