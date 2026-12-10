package dev.d3spr.darkfield.design

import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.tokens.DarkfieldTokens

/**
 * Zones: separated by real gaps, never dividers. Radii come from Darkfield's
 * tokens: the cut-out uses the window radius, as the HUD's outline matches
 * niri's windows.
 */
object DarkfieldSpace {
    /** Between zones, and the screen's side gutter. */
    val gap = DarkfieldTokens.Dimens.gap
    val edge = DarkfieldTokens.Dimens.gap
    /** Inside a zone, between rows. */
    val rowGap = 10.dp
    /** Inset of band text from a zone's edge. */
    val bandInset = 6.dp

    val windowRadius = DarkfieldTokens.Dimens.windowRadius
    val radius = DarkfieldTokens.Dimens.radius
    val radiusSmall = DarkfieldTokens.Dimens.radiusSmall
    val radiusTight = 4.dp

    val hairline = 1.dp
    val dash = 5.dp
    /** Kept clear of each side, where mobius's screen curves away. */
    val curve = 8.dp
    /** Minimum touch target, even for small tags. */
    val touch = 48.dp
}
