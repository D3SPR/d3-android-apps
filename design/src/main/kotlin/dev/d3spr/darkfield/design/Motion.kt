package dev.d3spr.darkfield.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import dev.d3spr.darkfield.design.tokens.DarkfieldTokens

/** Darkfield's motion: things arrive with OutCubic and leave quicker with InCubic, as on caspian. */
object DarkfieldMotion {
    val fast = DarkfieldTokens.Motion.fast
    val base = DarkfieldTokens.Motion.base
    val slow = DarkfieldTokens.Motion.slow

    val OutCubic = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)
    val InCubic = CubicBezierEasing(0.32f, 0f, 0.67f, 0f)

    fun <T> enter(): FiniteAnimationSpec<T> = tween(base, easing = OutCubic)
    fun <T> exit(): FiniteAnimationSpec<T> = tween(fast, easing = InCubic)
    fun <T> quick(): FiniteAnimationSpec<T> = tween(fast, easing = OutCubic)

    /** The ringing cut-out's dashes travel one dash+gap per this many ms. */
    const val MARCH = 1000
    /** Terminal cursor blink, as darkfield's palette prompt. */
    const val BLINK = 530
}
