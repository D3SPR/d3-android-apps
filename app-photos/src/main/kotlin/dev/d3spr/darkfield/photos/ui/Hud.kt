package dev.d3spr.darkfield.photos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldColors
import dev.d3spr.darkfield.design.DarkfieldSpace

/** Photos sits on true black; cards are Darkfield's frame with a hairline edge. */
val Ground = Color.Black

/** How far a card's edge tag rises above the card. */
val TagRise = 9.dp

/**
 * A slice of one HUD card, so a long card can be split across lazy rows and
 * still read as one box. A full rounded card is drawn taller than the slice
 * and clipped to it: a middle slice shows only the sides, the first slice the
 * top corners, the last the bottom ones. [topInset] leaves room above the top
 * edge for a tag.
 */
fun Modifier.cardSlice(
    colors: DarkfieldColors,
    first: Boolean,
    last: Boolean,
    topInset: Dp = 0.dp,
    radius: Dp = DarkfieldSpace.radius,
): Modifier = drawBehind {
    val r = radius.toPx()
    val hair = DarkfieldSpace.hairline.toPx()
    val inset = if (first) topInset.toPx() else 0f
    val top = if (first) inset + hair / 2 else -r * 2
    val bottom = if (last) size.height - hair / 2 else size.height + r * 2
    val origin = Offset(hair / 2, top)
    val box = Size(size.width - hair, bottom - top)
    clipRect(0f, if (first) inset - hair else 0f, size.width, size.height) {
        drawRoundRect(colors.frame, origin, box, CornerRadius(r))
        drawRoundRect(colors.inkFaint, origin, box, CornerRadius(r), style = Stroke(hair))
    }
}

/** A whole HUD card with an optional tag set into its top edge. */
@Composable
fun HudCard(
    modifier: Modifier = Modifier,
    tag: String? = null,
    tagOn: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = Darkfield.colors
    val shape = RoundedCornerShape(DarkfieldSpace.radius)
    Box(modifier.padding(top = if (tag != null) TagRise else 0.dp)) {
        Box(
            Modifier
                .background(c.frame, shape)
                .border(DarkfieldSpace.hairline, c.inkFaint, shape)
                .padding(top = if (tag != null) TagRise else 0.dp),
            content = content,
        )
        if (tag != null) EdgeTag(tag, Modifier.padding(start = 18.dp).offset(y = -TagRise), on = tagOn)
    }
}

/**
 * A label set into a card's top edge, like the mode tags in darkfield's palette:
 * inverted accent when [on], otherwise a frame-black box that hides the card
 * line behind it.
 */
@Composable
fun EdgeTag(text: String, modifier: Modifier = Modifier, on: Boolean = false) {
    val c = Darkfield.colors
    Text(
        text.uppercase(),
        modifier
            .background(if (on) c.accent else c.frame)
            .then(if (on) Modifier else Modifier.border(DarkfieldSpace.hairline, c.inkFaint))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = if (on) c.accentInk else c.inkDim,
        style = Darkfield.type.label,
        maxLines = 1,
    )
}

/**
 * Focus brackets: four accent corners just outside an element, darkfield's mark
 * for "this one". Used on the current film-strip frame and selected tiles.
 */
fun Modifier.brackets(on: Boolean, color: Color, gap: Dp = 4.dp, arm: Dp = 8.dp, width: Dp = 2.dp): Modifier =
    if (!on) this else drawWithContent {
        drawContent()
        val g = gap.toPx()
        val a = arm.toPx()
        val w = width.toPx()
        val l = -g
        val t = -g
        val r = size.width + g
        val b = size.height + g
        fun h(x: Float, y: Float) = drawRect(color, Offset(x, y), Size(a, w))
        fun v(x: Float, y: Float) = drawRect(color, Offset(x, y), Size(w, a))
        h(l, t); v(l, t)
        h(r - a, t); v(r - w, t)
        h(l, b - w); v(l, b - a)
        h(r - a, b - w); v(r - w, b - a)
    }
