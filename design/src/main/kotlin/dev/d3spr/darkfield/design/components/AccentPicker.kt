package dev.d3spr.darkfield.design.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.AccentChoice
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldAccent
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.hex

/**
 * The accent picker, wired to [DarkfieldAccent]: a pick here recolours every
 * Darkfield app on the phone, and the open app tints live while you drag. Drop
 * it into a settings screen as its own zone.
 */
@Composable
fun AccentPicker(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val choice by remember(context) { DarkfieldAccent.store(context).state }.collectAsState()
    AccentPicker(
        selected = choice,
        onPick = { DarkfieldAccent.pick(context, it) },
        modifier = modifier,
        onPreview = DarkfieldAccent::preview,
    )
}

/**
 * The picker as a dialog, for an app whose settings are a list of lines (or
 * that has no settings screen): open it from a second level.
 */
@Composable
fun AccentDialog(onDismiss: () -> Unit) {
    DarkfieldDialog("look", onDismiss, actions = { Tag("done", on = true, onClick = onDismiss) }) {
        AccentPicker()
    }
}

/**
 * The accent picker on its own: a zone with a few named hues and a hue ring
 * that opens a strip for any hue. [onPreview] gets each
 * hue mid-drag (null when the drag ends without a pick); [onPick] gets the
 * choice on a tap or a release.
 */
@Composable
fun AccentPicker(
    selected: AccentChoice,
    onPick: (AccentChoice) -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (Float?) -> Unit = {},
) {
    val preset = DarkfieldAccent.presetOf(selected)
    var dragging by remember { mutableStateOf<Float?>(null) }
    // Any hue lives a level down: the strip opens from the ring, or is open already for a custom pick.
    var strip by rememberSaveable { mutableStateOf(preset == null) }
    val shown = dragging?.let { AccentChoice(it) } ?: selected
    val shownPair = DarkfieldAccent.pair(shown)

    Zone(modifier.fillMaxWidth()) {
        ZoneTitle("accent", note = "all apps", end = { BandText(shownPair.accent.hex(), strong = DarkfieldAccent.nameOf(shown), color = shownPair.accent) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in DarkfieldAccent.presets) {
                val pair = DarkfieldAccent.pair(p.hue)
                Swatch(
                    name = p.name,
                    on = dragging == null && preset == p,
                    fill = SolidColor(pair.accent),
                    mark = pair.ink,
                ) { onPick(AccentChoice(p.hue)) }
            }
            Swatch(
                name = "any hue",
                on = dragging != null || preset == null,
                fill = Brush.sweepGradient(ring()),
                mark = Darkfield.colors.frame,
            ) { strip = !strip }
        }
        AnimatedVisibility(
            strip,
            enter = expandVertically(DarkfieldMotion.enter()) + fadeIn(DarkfieldMotion.enter()),
            exit = shrinkVertically(DarkfieldMotion.exit()) + fadeOut(DarkfieldMotion.exit()),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HueStrip(
                    hue = shown.hue,
                    onDrag = { dragging = it; onPreview(it) },
                    onDone = { hue ->
                        dragging = null
                        if (hue != null) onPick(AccentChoice(hue)) else onPreview(null)
                    },
                )
                Hint("Tap or drag the strip for any hue.")
            }
        }
    }
}

/** One tile: a filled block that gets a `■` when it's the pick, popping in like [BlockToggle]'s. */
@Composable
private fun RowScope.Swatch(name: String, on: Boolean, fill: Brush, mark: Color, onClick: () -> Unit) {
    val pop by animateFloatAsState(
        if (on) 1f else 0f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pop",
    )
    Box(
        Modifier
            .weight(1f)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(DarkfieldSpace.radiusTight))
            .background(fill)
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (pop > 0f) Text("■", Modifier.scale(pop), color = mark, style = Darkfield.type.rowNumber)
    }
}

/** Every hue at the accent's weight, left to right, with an ink thumb on [hue]. */
@Composable
private fun HueStrip(hue: Float, onDrag: (Float) -> Unit, onDone: (Float?) -> Unit) {
    val c = Darkfield.colors
    val drag by rememberUpdatedState(onDrag)
    val done by rememberUpdatedState(onDone)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(DarkfieldSpace.radiusTight))
            .background(Brush.horizontalGradient(ring()))
            .semantics { contentDescription = "hue" },
    ) {
        val width = constraints.maxWidth.toFloat()
        fun hueAt(x: Float) = (x / width).coerceIn(0f, 1f) * 360f
        var last by remember { mutableStateOf<Float?>(null) }
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .pointerInput(Unit) { detectTapGestures { done(hueAt(it.x)) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { last = hueAt(it.x); drag(last!!) },
                        onHorizontalDrag = { change, _ -> last = hueAt(change.position.x); drag(last!!) },
                        onDragEnd = { done(last); last = null },
                        onDragCancel = { done(null); last = null },
                    )
                },
        )
        val thumb = 4.dp
        Box(
            Modifier
                .offset(x = maxWidth * (hue / 360f) - thumb / 2)
                .width(thumb)
                .fillMaxHeight()
                .background(c.ink)
                .border(DarkfieldSpace.hairline, c.frame),
        )
    }
}

/** Hue stops round the colour wheel, at the accent's lightness and chroma. */
private fun ring(): List<Color> = (0..12).map { DarkfieldAccent.pair(it * 30f).accent }
