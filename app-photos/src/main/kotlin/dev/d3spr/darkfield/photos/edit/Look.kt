package dev.d3spr.darkfield.photos.edit

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.ln
import kotlin.math.pow

/** A filter preset: a nudge to the sliders plus toning the sliders can't do. */
class Preset(
    val name: String,
    val adjust: Adjust = Adjust(),
    val mono: Float = 0f,
    val fade: Float = 0f,
    val shadowTone: FloatArray = FloatArray(3),
    val highlightTone: FloatArray = FloatArray(3),
)

/** The colour side of an edit: sliders + filter, as one GPU shader (CPU colour matrix before Android 13). */
object Look {
    val PRESETS = listOf(
        Preset("vivid", Adjust(contrast = 0.15f, saturation = 0.3f, brightness = 0.05f)),
        Preset("vivid warm", Adjust(contrast = 0.15f, saturation = 0.25f, warmth = 0.3f)),
        Preset("vivid cool", Adjust(contrast = 0.15f, saturation = 0.25f, warmth = -0.3f)),
        Preset("dramatic", Adjust(contrast = 0.35f, highlights = -0.3f, shadows = -0.15f, saturation = -0.15f)),
        Preset("dramatic warm", Adjust(contrast = 0.35f, highlights = -0.3f, saturation = -0.1f, warmth = 0.35f)),
        Preset("dramatic cool", Adjust(contrast = 0.35f, highlights = -0.3f, saturation = -0.1f, warmth = -0.35f)),
        Preset("fade", Adjust(contrast = -0.15f, saturation = -0.2f), fade = 0.5f),
        Preset("darkfield", Adjust(contrast = 0.1f, saturation = -0.1f), shadowTone = floatArrayOf(-0.02f, 0.01f, 0.04f), highlightTone = floatArrayOf(0.04f, 0.0f, 0.03f)),
        Preset("mono", mono = 1f),
        Preset("silvertone", Adjust(contrast = 0.2f, brightness = 0.1f), mono = 1f, highlightTone = floatArrayOf(0.02f, 0.02f, 0.03f)),
        Preset("noir", Adjust(contrast = 0.5f, shadows = -0.3f, highlights = 0.1f), mono = 1f),
    )

    fun preset(name: String?): Preset? = PRESETS.firstOrNull { it.name == name }

    /** The sliders with the filter folded in, so both paths read one set of numbers. */
    private fun effective(r: Recipe): Adjust {
        val p = preset(r.filter)
        var a = r.adjust + (p?.adjust ?: Adjust()) * r.filterAmount
        // Brilliance: lift the shadows, hold the highlights, a touch of punch.
        val b = a.brilliance
        if (b != 0f) a = a + Adjust(shadows = 0.5f * b, highlights = -0.35f * b, contrast = 0.15f * b, saturation = 0.08f * b)
        return a
    }

    /** Per-channel gains for warmth (amber ↔ blue) and tint (magenta ↔ green). */
    private fun balance(a: Adjust) = floatArrayOf(
        1f + 0.18f * a.warmth + 0.06f * a.tint,
        1f - 0.10f * a.tint,
        1f - 0.18f * a.warmth + 0.06f * a.tint,
    )

    private fun stops(a: Adjust) = 1.5f * a.exposure

    /** Null when the colour side is untouched. */
    fun effect(r: Recipe, w: Float, h: Float): RenderEffect? {
        if (r.adjust == Adjust() && r.filter == null) return null
        return if (Build.VERSION.SDK_INT >= 33) shaderEffect(r, w, h) else RenderEffect.createColorFilterEffect(colorFilter(r))
    }

    @RequiresApi(33)
    private fun shaderEffect(r: Recipe, w: Float, h: Float): RenderEffect {
        val a = effective(r)
        val p = preset(r.filter)
        val k = r.filterAmount
        val s = RuntimeShader(SHADER)
        val bal = balance(a)
        s.setFloatUniform("size", w, h)
        s.setFloatUniform("exposure", stops(a))
        s.setFloatUniform("contrast", a.contrast)
        s.setFloatUniform("brightness", a.brightness)
        s.setFloatUniform("saturation", a.saturation)
        s.setFloatUniform("balance", bal[0], bal[1], bal[2])
        s.setFloatUniform("highlights", a.highlights)
        s.setFloatUniform("shadows", a.shadows)
        s.setFloatUniform("sharpness", a.sharpness.coerceAtLeast(0f))
        s.setFloatUniform("vignette", a.vignette.coerceAtLeast(0f))
        s.setFloatUniform("mono", (p?.mono ?: 0f) * k)
        s.setFloatUniform("fade", (p?.fade ?: 0f) * k)
        val st = p?.shadowTone ?: FloatArray(3); val ht = p?.highlightTone ?: FloatArray(3)
        s.setFloatUniform("shadowTone", st[0] * k, st[1] * k, st[2] * k)
        s.setFloatUniform("highlightTone", ht[0] * k, ht[1] * k, ht[2] * k)
        return RenderEffect.createRuntimeShaderEffect(s, "image")
    }

    /** Android 12: exposure, balance, contrast, brightness, saturation and mono only. */
    fun colorFilter(r: Recipe): ColorMatrixColorFilter {
        val a = effective(r)
        val m = ColorMatrix()
        val gain = 2f.pow(stops(a))
        val bal = balance(a)
        m.setScale(gain * bal[0], gain * bal[1], gain * bal[2], 1f)
        val c = 1f + 0.7f * a.contrast
        m.postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, 128f * (1 - c) + 40f * a.brightness, 0f, c, 0f, 0f, 128f * (1 - c) + 40f * a.brightness, 0f, 0f, c, 0f, 128f * (1 - c) + 40f * a.brightness, 0f, 0f, 0f, 1f, 0f)))
        val sat = ColorMatrix().apply { setSaturation((1f + a.saturation) * (1f - (preset(r.filter)?.mono ?: 0f) * r.filterAmount)) }
        m.postConcat(sat)
        return ColorMatrixColorFilter(m)
    }

    /**
     * "Auto": aim the median at mid-grey, recover clipped ends, stretch a flat
     * histogram, and neutralise a colour cast (grey world), all gently.
     */
    fun auto(small: Bitmap): Adjust {
        val px = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        val hist = IntArray(256)
        var r = 0.0; var g = 0.0; var b = 0.0
        for (p in px) {
            val pr = p shr 16 and 0xff; val pg = p shr 8 and 0xff; val pb = p and 0xff
            hist[(0.2126 * pr + 0.7152 * pg + 0.0722 * pb).toInt().coerceIn(0, 255)]++
            r += pr; g += pg; b += pb
        }
        fun pct(q: Double): Float {
            var acc = 0; val target = q * px.size
            for (i in 0..255) { acc += hist[i]; if (acc >= target) return i / 255f }
            return 1f
        }
        val lo = pct(0.02); val mid = pct(0.5); val hi = pct(0.98)
        val stops = (ln(0.45 / mid.coerceAtLeast(0.03f)) / ln(2.0)).toFloat() * 0.6f
        val spread = hi - lo
        val n = px.size.coerceAtLeast(1)
        val ar = r / n; val ag = g / n; val ab = b / n
        return Adjust(
            exposure = (stops / 1.5f).coerceIn(-0.6f, 0.6f),
            highlights = if (hi > 0.96f) -0.3f else 0f,
            shadows = if (lo < 0.04f) 0.25f else 0f,
            contrast = if (spread < 0.65f) ((0.65f - spread) * 0.8f).coerceAtMost(0.35f) else 0f,
            saturation = 0.1f,
            warmth = ((ab - ar) / 255.0 * 1.5).toFloat().coerceIn(-0.3f, 0.3f),
            tint = ((ag - (ar + ab) / 2) / 255.0 * -1.5).toFloat().coerceIn(-0.3f, 0.3f),
        )
    }

    private const val SHADER = """
uniform shader image;
uniform float2 size;
uniform float exposure;
uniform float contrast;
uniform float brightness;
uniform float saturation;
uniform float3 balance;
uniform float highlights;
uniform float shadows;
uniform float sharpness;
uniform float vignette;
uniform float mono;
uniform float fade;
uniform float3 shadowTone;
uniform float3 highlightTone;

const float3 LUMA = float3(0.2126, 0.7152, 0.0722);

half4 main(float2 p) {
    half4 src = image.eval(p);
    float a = max(float(src.a), 0.0001);
    float3 c = float3(src.rgb) / a;

    // Unsharp mask from the four neighbours.
    float3 n = float3(image.eval(p + float2(1.5, 0.0)).rgb) + float3(image.eval(p - float2(1.5, 0.0)).rgb)
             + float3(image.eval(p + float2(0.0, 1.5)).rgb) + float3(image.eval(p - float2(0.0, 1.5)).rgb);
    c += (c - n * 0.25 / a) * sharpness * 2.0;

    // Exposure and white balance in (approximately) linear light.
    float3 lin = pow(max(c, 0.0), float3(2.2)) * exp2(exposure) * balance;
    c = pow(lin, float3(1.0 / 2.2));

    // Tone on luminance, then carry the change back to colour.
    float l = max(dot(c, LUMA), 0.0001);
    float t = l;
    t += shadows * 0.28 * (1.0 - smoothstep(0.0, 0.55, t));
    t += highlights * 0.28 * smoothstep(0.45, 1.0, t);
    t = pow(max(t, 0.0), exp2(-brightness * 0.8));
    t = contrast >= 0.0 ? mix(t, smoothstep(0.0, 1.0, t), contrast) : mix(t, 0.5, -contrast * 0.45);
    c *= t / l;

    float g = dot(c, LUMA);
    c = mix(float3(g), c, 1.0 + saturation);
    c = mix(c, float3(g), mono);
    c += shadowTone * (1.0 - g) + highlightTone * g;
    c = mix(c, 0.08 + c * 0.86, fade);

    float2 uv = (p / size - 0.5) * 2.0;
    c *= 1.0 - vignette * 0.75 * smoothstep(0.45, 1.45, length(uv));

    return half4(half3(clamp(c, 0.0, 1.0) * a), src.a);
}
"""
}
