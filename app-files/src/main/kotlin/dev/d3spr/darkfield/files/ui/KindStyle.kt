package dev.d3spr.darkfield.files.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldColors
import dev.d3spr.darkfield.files.data.Kind
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Each kind of file gets its own hue so a folder can be read at a glance.
 * The hues are fixed (photos are always pink, archives always amber) so
 * they stay learnable, but their lightness and chroma come from the accent,
 * so they sit in the same palette as whatever caspian's wallpaper is.
 * Folders stay ink: they're the structure, the files are the colour.
 */
object KindColors {
    private val hues = mapOf(
        Kind.IMAGE to 350.0, Kind.VIDEO to 305.0, Kind.DOC to 255.0, Kind.APK to 210.0,
        Kind.AUDIO to 165.0, Kind.TEXT to 135.0, Kind.ARCHIVE to 85.0, Kind.PDF to 45.0,
    )
    private val cache = HashMap<Pair<Color, Kind>, Color>()

    fun of(kind: Kind, c: DarkfieldColors): Color = when (kind) {
        Kind.DIR -> c.ink
        Kind.OTHER -> c.inkDim
        else -> cache.getOrPut(c.accent to kind) {
            val (l, ch, _) = Oklch.of(c.accent)
            Oklch.color(l.coerceIn(0.76, 0.84), ch.coerceIn(0.09, 0.13), hues.getValue(kind))
        }
    }
}

@Composable @ReadOnlyComposable
fun kindColor(kind: Kind): Color = KindColors.of(kind, Darkfield.colors)

/** OKLCH, for picking hues that look equally bright. */
internal object Oklch {
    fun of(c: Color): Triple<Double, Double, Double> {
        fun lin(v: Float) = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val L = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val A = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val B = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        return Triple(L, hypot(A, B), Math.toDegrees(atan2(B, A)))
    }

    /** The colour at [l], [c], [h], pulling chroma in until it fits in sRGB. */
    fun color(l: Double, c: Double, h: Double): Color {
        var chroma = c
        while (true) {
            val rgb = rgb(l, chroma, h)
            if (rgb.all { it in -0.0001..1.0001 } || chroma <= 0.0) {
                fun enc(v: Double) = (if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055).coerceIn(0.0, 1.0).toFloat()
                return Color(enc(rgb[0]), enc(rgb[1]), enc(rgb[2]))
            }
            chroma -= 0.005
        }
    }

    private fun rgb(L: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(Math.toRadians(h)); val b = c * sin(Math.toRadians(h))
        val l = (L + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (L - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (L - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }
}

/**
 * One line-drawn icon per kind, all on a 24 grid with the same round
 * 1.7 stroke, so they read as a family next to JetBrains Mono.
 */
object KindIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
        stroke = SolidColor(Color.White), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block,
    ).build()

    private fun PathBuilder.page() {
        moveTo(6f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 21f); lineTo(6f, 21f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy); arcTo(r, r, 0f, false, false, cx + r, cy); arcTo(r, r, 0f, false, false, cx - r, cy)
    }

    val folder = icon("folder") {
        moveTo(3f, 6.5f); quadTo(3f, 5f, 4.5f, 5f); lineTo(9f, 5f); lineTo(11f, 7f); lineTo(19.5f, 7f)
        quadTo(21f, 7f, 21f, 8.5f); lineTo(21f, 17.5f); quadTo(21f, 19f, 19.5f, 19f); lineTo(4.5f, 19f); quadTo(3f, 19f, 3f, 17.5f); close()
    }
    val image = icon("image") {
        moveTo(5.5f, 4f); lineTo(18.5f, 4f); quadTo(20f, 4f, 20f, 5.5f); lineTo(20f, 18.5f); quadTo(20f, 20f, 18.5f, 20f)
        lineTo(5.5f, 20f); quadTo(4f, 20f, 4f, 18.5f); lineTo(4f, 5.5f); quadTo(4f, 4f, 5.5f, 4f); close()
        moveTo(4.5f, 17f); lineTo(9f, 11.5f); lineTo(13f, 15.5f); lineTo(15.5f, 13f); lineTo(19.5f, 17f)
        circle(15.5f, 8.5f, 1.5f)
    }
    val video = icon("video") {
        moveTo(4.5f, 5f); lineTo(19.5f, 5f); quadTo(21f, 5f, 21f, 6.5f); lineTo(21f, 17.5f); quadTo(21f, 19f, 19.5f, 19f)
        lineTo(4.5f, 19f); quadTo(3f, 19f, 3f, 17.5f); lineTo(3f, 6.5f); quadTo(3f, 5f, 4.5f, 5f); close()
        moveTo(10f, 9f); lineTo(15f, 12f); lineTo(10f, 15f); close()
    }
    val audio = icon("audio") {
        moveTo(15f, 16f); lineTo(15f, 4f); lineTo(20f, 5.5f); lineTo(20f, 8.5f); lineTo(15f, 7f)
        circle(12f, 16.5f, 3f)
    }
    val pdf = icon("pdf") {
        page()
        moveTo(9f, 3f); lineTo(9f, 9f); lineTo(10.5f, 7.8f); lineTo(12f, 9f); lineTo(12f, 3f)
        moveTo(9f, 13f); lineTo(16f, 13f); moveTo(9f, 17f); lineTo(14f, 17f)
    }
    val doc = icon("doc") {
        page()
        moveTo(9f, 11f); lineTo(16f, 11f); moveTo(9f, 14f); lineTo(16f, 14f); moveTo(9f, 17f); lineTo(13f, 17f)
    }
    val archive = icon("archive") {
        moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 8f); lineTo(3f, 8f); close()
        moveTo(4.5f, 8f); lineTo(4.5f, 20f); lineTo(19.5f, 20f); lineTo(19.5f, 8f)
        moveTo(10f, 12f); lineTo(14f, 12f)
    }
    val text = icon("text") {
        moveTo(5f, 7f); lineTo(10f, 12f); lineTo(5f, 17f)
        moveTo(12.5f, 17f); lineTo(19f, 17f)
    }
    val apk = icon("apk") {
        moveTo(12f, 3f); lineTo(20f, 7.5f); lineTo(20f, 16.5f); lineTo(12f, 21f); lineTo(4f, 16.5f); lineTo(4f, 7.5f); close()
        moveTo(4f, 7.5f); lineTo(12f, 12f); lineTo(20f, 7.5f); moveTo(12f, 12f); lineTo(12f, 21f)
    }
    val other = icon("other") { page() }

    fun of(kind: Kind) = when (kind) {
        Kind.DIR -> folder; Kind.IMAGE -> image; Kind.VIDEO -> video; Kind.AUDIO -> audio; Kind.PDF -> pdf
        Kind.DOC -> doc; Kind.ARCHIVE -> archive; Kind.TEXT -> text; Kind.APK -> apk; Kind.OTHER -> other
    }
}

@Composable
fun KindIcon(kind: Kind, tint: Color, modifier: Modifier = Modifier) =
    Image(KindIcons.of(kind), null, modifier, colorFilter = ColorFilter.tint(tint))
