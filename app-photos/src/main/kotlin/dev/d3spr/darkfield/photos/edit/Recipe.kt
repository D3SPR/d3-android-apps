package dev.d3spr.darkfield.photos.edit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Everything an edit is, as data. The original file is never touched; this
 * recipe is saved beside it and replayed on top whenever the photo is shown.
 *
 * Positions (crop aside) are fractions of the source image as it's displayed
 * (EXIF rotation applied, before any edit), so marks stay attached to what
 * they were drawn on when the crop changes later.
 */
@Serializable
data class Recipe(
    val version: Int = 1,
    /** False after "revert to original": kept so the edit can be brought back. */
    val active: Boolean = true,
    val adjust: Adjust = Adjust(),
    val crop: Crop = Crop(),
    val filter: String? = null,
    val filterAmount: Float = 1f,
    val marks: List<Mark> = emptyList(),
) {
    val isIdentity: Boolean get() = adjust == Adjust() && crop == Crop() && filter == null && marks.isEmpty()
}

/** Each slider runs -1..1, 0 meaning untouched. */
@Serializable
data class Adjust(
    val exposure: Float = 0f,
    val brilliance: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val contrast: Float = 0f,
    val brightness: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val sharpness: Float = 0f,
    val vignette: Float = 0f,
) {
    operator fun get(k: Knob): Float = when (k) {
        Knob.Exposure -> exposure
        Knob.Brilliance -> brilliance
        Knob.Highlights -> highlights
        Knob.Shadows -> shadows
        Knob.Contrast -> contrast
        Knob.Brightness -> brightness
        Knob.Saturation -> saturation
        Knob.Warmth -> warmth
        Knob.Tint -> tint
        Knob.Sharpness -> sharpness
        Knob.Vignette -> vignette
    }

    fun with(k: Knob, v: Float): Adjust = when (k) {
        Knob.Exposure -> copy(exposure = v)
        Knob.Brilliance -> copy(brilliance = v)
        Knob.Highlights -> copy(highlights = v)
        Knob.Shadows -> copy(shadows = v)
        Knob.Contrast -> copy(contrast = v)
        Knob.Brightness -> copy(brightness = v)
        Knob.Saturation -> copy(saturation = v)
        Knob.Warmth -> copy(warmth = v)
        Knob.Tint -> copy(tint = v)
        Knob.Sharpness -> copy(sharpness = v)
        Knob.Vignette -> copy(vignette = v)
    }

    operator fun plus(o: Adjust) = Adjust(
        exposure + o.exposure, brilliance + o.brilliance, highlights + o.highlights, shadows + o.shadows,
        contrast + o.contrast, brightness + o.brightness, saturation + o.saturation, warmth + o.warmth,
        tint + o.tint, sharpness + o.sharpness, vignette + o.vignette,
    )

    operator fun times(k: Float) = Adjust(
        exposure * k, brilliance * k, highlights * k, shadows * k, contrast * k, brightness * k,
        saturation * k, warmth * k, tint * k, sharpness * k, vignette * k,
    )
}

/** The adjust tab's dials, in the order they appear. Sharpness and vignette can't go negative. */
enum class Knob(val label: String, val min: Float = -1f) {
    Exposure("exposure"), Brilliance("brilliance"), Highlights("highlights"), Shadows("shadows"),
    Contrast("contrast"), Brightness("brightness"), Saturation("saturation"), Warmth("warmth"),
    Tint("tint"), Sharpness("sharpness", 0f), Vignette("vignette", 0f),
}

@Serializable
data class Crop(
    /** Clockwise quarter turns, 0..3. */
    val turns: Int = 0,
    val flip: Boolean = false,
    /** Degrees, -45..45. The photo zooms just enough to keep the corners filled. */
    val straighten: Float = 0f,
    /** Keystone correction, -1..1: positive pulls the top (or right) edge in. */
    val vertical: Float = 0f,
    val horizontal: Float = 0f,
    /** The kept area, as fractions of the straightened frame. */
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    /** The aspect preset the box is locked to ("free", "original", "1:1", "4:3"…). */
    val aspect: String = "free",
) {
    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f
}

/** A colour as 0xAARRGGBB, which serialises as a plain number. */
typealias Argb = Long

@Serializable
sealed interface Mark {
    /** Pen or highlighter: a freehand line. Width is a fraction of the image's short side. */
    @Serializable @SerialName("stroke")
    data class Stroke(val points: List<Float>, val color: Argb, val width: Float, val highlighter: Boolean = false) : Mark

    /** A snapped shape. [points] are the shape's defining corners (x, y pairs). */
    @Serializable @SerialName("shape")
    data class Shape(val kind: ShapeKind, val points: List<Float>, val color: Argb, val width: Float) : Mark

    @Serializable @SerialName("text")
    data class Text(val text: String, val x: Float, val y: Float, val size: Float, val color: Argb) : Mark

    /** A saved signature placed on the photo: strokes in a unit box, scaled to [w] wide at (x, y). */
    @Serializable @SerialName("signature")
    data class Signature(val strokes: List<List<Float>>, val x: Float, val y: Float, val w: Float, val aspect: Float, val color: Argb) : Mark

    /** A round loupe magnifying what's under it. [r] is a fraction of the short side. */
    @Serializable @SerialName("loupe")
    data class Loupe(val x: Float, val y: Float, val r: Float, val zoom: Float = 2f) : Mark

    /** Hides a box: pixelated beyond reading, or blacked out. */
    @Serializable @SerialName("redact")
    data class Redact(val left: Float, val top: Float, val right: Float, val bottom: Float, val black: Boolean = false) : Mark
}

@Serializable
enum class ShapeKind { Line, Arrow, Rect, Oval, Triangle }
