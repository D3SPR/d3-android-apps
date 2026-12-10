package dev.d3spr.darkfield.design

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** JetBrains Mono, the only typeface, with tabular figures everywhere. */
val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_light, FontWeight.Light),
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
    Font(R.font.jetbrains_mono_extrabold, FontWeight.ExtraBold),
)

private fun mono(size: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0, line: Double = 1.4) = TextStyle(
    fontFamily = JetBrainsMono,
    fontWeight = weight,
    fontSize = size.sp,
    letterSpacing = tracking.em,
    lineHeight = line.em,
    fontFeatureSettings = "tnum",
)

/**
 * The cut-out's type scale: one huge heavy number per screen, everything else
 * small, so the number reads first. Labels and bands are set in caps by the
 * components (Compose has no text-transform).
 */
object DarkfieldType {
    /** The number in a cut-out. */
    val hero = mono(84, FontWeight.ExtraBold, tracking = -0.07, line = 1.0)
    /** A hero that has to fit more digits (h:mm:ss, a stopwatch). */
    val heroCompact = mono(62, FontWeight.ExtraBold, tracking = -0.07, line = 1.0)
    /** A number in a list row. */
    val rowNumber = mono(15, FontWeight.Bold)
    val title = mono(15, FontWeight.Bold)
    val body = mono(13)
    val meta = mono(11, tracking = 0.08)
    /** Small caps text in the bands around a cut-out. */
    val band = mono(10, tracking = 0.14)
    /** A sentence that explains something: normal case, so it reads as words, not a label. */
    val hint = mono(12, line = 1.35)
    /** Inverted tags, tabs and buttons. */
    val label = mono(10, FontWeight.Bold, tracking = 0.16)
    /** Block gauges and sparklines: tight so the cells touch. */
    val gauge = mono(12, tracking = -0.08, line = 1.0)

    val material = Typography(
        displayLarge = hero, displayMedium = heroCompact, displaySmall = mono(36, FontWeight.Bold),
        headlineLarge = mono(28, FontWeight.Bold), headlineMedium = mono(22, FontWeight.Bold), headlineSmall = mono(18, FontWeight.Bold),
        titleLarge = mono(18, FontWeight.Bold), titleMedium = title, titleSmall = mono(13, FontWeight.Bold),
        bodyLarge = mono(15), bodyMedium = body, bodySmall = meta,
        labelLarge = mono(12, FontWeight.Bold, tracking = 0.12), labelMedium = label, labelSmall = band,
    )
}
