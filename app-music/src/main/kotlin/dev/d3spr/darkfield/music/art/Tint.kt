package dev.d3spr.darkfield.music.art

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * The art tint: the cover's dominant hue, set at the lightness and chroma of
 * Darkfield's own accent (what matugen picked for caspian's wallpaper), so the
 * accent changes colour with the music but stays in the palette. Works in
 * OKLCH so equal numbers look equally bright across hues.
 */
object Tint {
    data class Lch(val l: Double, val c: Double, val h: Double)

    /**
     * The dominant hue of [argb] pixels in radians, or null when the art is
     * close to greyscale (then the accent stays caspian's). Each pixel votes
     * for its hue with its chroma; very dark and very light pixels count less.
     */
    fun dominantHue(argb: IntArray): Double? {
        if (argb.isEmpty()) return null
        val bins = 36
        val weight = DoubleArray(bins)
        val sx = DoubleArray(bins)
        val sy = DoubleArray(bins)
        var total = 0.0
        for (p in argb) {
            if ((p ushr 24) < 128) continue
            val lch = toLch(p)
            val w = lch.c * (1 - (2 * lch.l - 1).pow(4))
            if (w <= 0) continue
            val b = (((lch.h / (2 * Math.PI)) * bins).toInt() % bins + bins) % bins
            weight[b] += w
            sx[b] += cos(lch.h) * w
            sy[b] += sin(lch.h) * w
            total += w
        }
        if (total / argb.size < GREY) return null
        // The best bin, smoothed with its neighbours so a hue on a bin edge isn't split.
        val best = (0 until bins).maxBy { weight[(it + bins - 1) % bins] + weight[it] * 2 + weight[(it + 1) % bins] }
        var x = 0.0
        var y = 0.0
        for (d in -1..1) { val i = (best + d + bins) % bins; x += sx[i]; y += sy[i] }
        return atan2(y, x)
    }

    /** [base]'s lightness and chroma at [hue], with chroma lowered until it fits in sRGB. */
    fun retint(base: Int, hue: Double): Int {
        val b = toLch(base)
        var lo = 0.0
        var hi = b.c
        if (inGamut(Lch(b.l, hi, hue))) return fromLch(Lch(b.l, hi, hue), base ushr 24)
        repeat(20) {
            val mid = (lo + hi) / 2
            if (inGamut(Lch(b.l, mid, hue))) lo = mid else hi = mid
        }
        return fromLch(Lch(b.l, lo, hue), base ushr 24)
    }

    fun toLch(argb: Int): Lch {
        val r = lin(((argb shr 16) and 0xff) / 255.0)
        val g = lin(((argb shr 8) and 0xff) / 255.0)
        val bl = lin((argb and 0xff) / 255.0)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * bl)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * bl)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * bl)
        val okL = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val b = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        return Lch(okL, hypot(a, b), atan2(b, a))
    }

    private fun rgbOf(c: Lch): DoubleArray {
        val a = c.c * cos(c.h)
        val b = c.c * sin(c.h)
        val l = (c.l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (c.l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (c.l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun inGamut(c: Lch) = rgbOf(c).all { it in -1e-4..1.0001 }

    fun fromLch(c: Lch, alpha: Int = 0xff): Int {
        val (r, g, b) = rgbOf(c).map { (gam(it.coerceIn(0.0, 1.0)) * 255 + 0.5).toInt().coerceIn(0, 255) }
        return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lin(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    private fun gam(v: Double) = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055

    /** Average weighted chroma below this reads as black-and-white art. */
    private const val GREY = 0.018
}
