package dev.d3spr.darkfield.design

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.core.deviceProtectedFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Which accent the Darkfield apps wear: one hue, picked once for every Darkfield app
 * on the phone. [at] orders picks between apps: the newest one wins.
 */
@Serializable
data class AccentChoice(val hue: Float = DarkfieldAccent.DEFAULT_HUE, val at: Long = 0L)

/** One accent pair: the accent itself and the ink that sits on it. */
@Immutable
data class AccentPair(val accent: Color, val ink: Color)

/** A named hue in the picker. */
data class AccentPreset(val name: String, val hue: Float)

/**
 * The picked accent, shared by every Darkfield app on the phone.
 *
 * - In Compose, read `Darkfield.colors.accent`; [DarkfieldTheme] follows the pick
 *   live and animates to it.
 * - Outside Compose (notifications, widgets, the in-call screen), use
 *   [colors] or [pair] with a [Context].
 * - Never read `DarkfieldTokens.Colors.accent` or `@color/darkfield_accent`
 *   directly: that's only the default, [DEFAULT_HUE], not the pick.
 *
 * Each app keeps its own copy in device-protected storage (the alarm screen
 * runs before the first unlock); [pick] pushes a new choice to the siblings
 * through [AccentProvider], and a fresh install pulls theirs once.
 */
object DarkfieldAccent {
    internal const val FILE = "darkfield-accent.json"

    /** Tide: what the apps wear until something's picked. */
    const val DEFAULT_HUE = 240f

    /** Hues sit far from danger (27°), warn (78°) and good (137°), so the accent never reads as a status. */
    val presets = listOf(
        AccentPreset("tide", DEFAULT_HUE),
        AccentPreset("reef", 195f),
        AccentPreset("kelp", 165f),
        AccentPreset("dusk", 290f),
        AccentPreset("shell", 340f),
    )

    // Every hue shares one lightness and chroma (OKLCH), so they all weigh the
    // same on the frame: a pale accent with a deep ink of the same hue on it.
    private const val ACCENT_L = 0.83f
    private const val ACCENT_C = 0.09f
    private const val INK_L = 0.31f
    private const val INK_C = 0.09f

    /** The default pair; `@color/darkfield_accent` and `DarkfieldTokens.Colors.accent` hold the same colours. */
    val default: AccentPair get() = pair(DEFAULT_HUE)

    @Volatile private var store: JsonStore<AccentChoice>? = null

    /** This process's store of the pick. One per process; safe from any thread. */
    fun store(context: Context): JsonStore<AccentChoice> = store ?: synchronized(this) {
        store ?: run {
            val app = context.applicationContext ?: context
            val file = app.deviceProtectedFile(FILE)
            val fresh = !file.exists()
            JsonStore(file, AccentChoice.serializer()) { AccentChoice() }.also {
                store = it
                if (fresh) AccentSync.pull(app, it)
            }
        }
    }

    private val _preview = MutableStateFlow<Float?>(null)

    /**
     * A hue being dragged in the picker, this process only: the theme follows
     * it straight away so the whole app tints as you drag. Null when not dragging.
     */
    val preview: StateFlow<Float?> = _preview.asStateFlow()

    fun preview(hue: Float?) { _preview.value = hue }

    /** Make [choice] the accent here and in every other installed Darkfield app. */
    fun pick(context: Context, choice: AccentChoice) {
        _preview.value = null
        val stamped = choice.copy(at = System.currentTimeMillis())
        val app = context.applicationContext ?: context
        store(context).update { stamped }
        AccentSync.repaintWidgets(app)
        AccentSync.push(app, stamped)
    }

    fun pair(hue: Float): AccentPair = AccentPair(
        accent = Oklch.color(ACCENT_L, ACCENT_C, hue),
        ink = Oklch.color(INK_L, INK_C, hue),
    )

    fun pair(choice: AccentChoice): AccentPair = pair(choice.hue)

    /** The pair picked right now, for code outside Compose. */
    fun pair(context: Context): AccentPair = pair(store(context).value)

    /** [DarkfieldColors] with the picked accent, for code outside Compose. */
    fun colors(context: Context): DarkfieldColors = DarkfieldColors.Default.with(pair(context))

    /** The preset [choice] matches, or null for a custom hue. */
    fun presetOf(choice: AccentChoice): AccentPreset? = presets.firstOrNull { abs(it.hue - choice.hue) < 0.5f }

    fun nameOf(choice: AccentChoice): String = presetOf(choice)?.name ?: "custom"
}

fun DarkfieldColors.with(pair: AccentPair): DarkfieldColors = copy(accent = pair.accent, accentInk = pair.ink)

/** "#A3C9FF" */
fun Color.hex(): String {
    val argb = (red * 255 + 0.5f).toInt() shl 16 or ((green * 255 + 0.5f).toInt() shl 8) or (blue * 255 + 0.5f).toInt()
    return "#%06X".format(argb and 0xFFFFFF)
}

/** OKLCH, the perceptual space where one lightness and chroma look equally strong at every hue. */
internal object Oklch {
    data class Lch(val l: Float, val c: Float, val h: Float)

    fun of(color: Color): Lch {
        val r = lin(color.red); val g = lin(color.green); val b = lin(color.blue)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val ll = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val h = Math.toDegrees(atan2(bb, a)).let { if (it < 0) it + 360 else it }
        return Lch(ll.toFloat(), hypot(a, bb).toFloat(), h.toFloat())
    }

    /** The sRGB colour at [l], [c], [h], easing chroma down until it fits the gamut. */
    fun color(l: Float, c: Float, h: Float): Color {
        rgb(l, c, h)?.let { return it }
        var lo = 0f
        var hi = c
        repeat(16) {
            val mid = (lo + hi) / 2f
            if (rgb(l, mid, h) != null) lo = mid else hi = mid
        }
        return rgb(l, lo, h) ?: Color.Gray
    }

    private fun rgb(l: Float, c: Float, h: Float): Color? {
        val rad = Math.toRadians(h.toDouble())
        val a = c * cos(rad); val b = c * sin(rad)
        val l3 = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m3 = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s3 = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        val r = 4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3
        val g = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3
        val bl = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3
        val e = 1e-4
        if (listOf(r, g, bl).any { it < -e || it > 1 + e }) return null
        return Color(gamma(r), gamma(g), gamma(bl))
    }

    private fun lin(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

    private fun gamma(v: Double): Float {
        val x = v.coerceIn(0.0, 1.0)
        return (if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055).toFloat()
    }
}
