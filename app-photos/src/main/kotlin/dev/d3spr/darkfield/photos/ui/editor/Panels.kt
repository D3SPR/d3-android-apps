package dev.d3spr.darkfield.photos.ui.editor

import dev.d3spr.darkfield.design.components.IconTag
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.edit.Crop
import dev.d3spr.darkfield.photos.edit.Geometry
import dev.d3spr.darkfield.photos.edit.Knob
import dev.d3spr.darkfield.photos.edit.Look
import dev.d3spr.darkfield.photos.edit.Mark
import dev.d3spr.darkfield.photos.edit.Recipe
import dev.d3spr.darkfield.photos.ui.brackets
import kotlin.math.roundToInt

/** Every panel is the same height, so switching tabs never resizes the photo. */
private val PanelHeight = 132.dp

// --- adjust ------------------------------------------------------------------

@Composable
fun AdjustPanel(state: EditorState) {
    val items: List<Knob?> = listOf(null) + Knob.entries
    Column(Modifier.height(PanelHeight), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolRow(
            items, state.knob, label = { it?.label ?: "auto" },
            onPick = { k -> if (k == null) toggleAuto(state); state.knob = k },
            lit = { k -> if (k == null) state.autoBefore != null else state.recipe.adjust[k] != 0f },
        )
        val k = state.knob
        if (k != null) {
            Ruler(
                value = state.recipe.adjust[k], min = k.min, max = 1f,
                onBegin = state::begin,
                onChange = { v -> state.recipe = state.recipe.copy(adjust = state.recipe.adjust.with(k, v)) },
            )
        } else {
            Note(if (state.autoBefore != null) "auto applied · tap auto again to undo" else "auto undone")
        }
    }
}

private fun toggleAuto(state: EditorState) {
    val before = state.autoBefore
    if (before != null) {
        state.commit(state.recipe.copy(adjust = before))
        state.autoBefore = null
    } else {
        val small = state.small ?: return
        state.autoBefore = state.recipe.adjust
        state.commit(state.recipe.copy(adjust = Look.auto(small)))
    }
}

// --- crop --------------------------------------------------------------------

private enum class CropAction(val label: String) { Rotate("rotate"), Flip("flip"), Reset("reset") }

private val CropAction.icon get() = when (this) {
    CropAction.Rotate -> DarkfieldIcons.Rotate
    CropAction.Flip -> DarkfieldIcons.Flip
    CropAction.Reset -> DarkfieldIcons.History
}

private val MarkTool.icon get() = when (this) {
    MarkTool.Pen -> DarkfieldIcons.Pen
    MarkTool.Highlighter -> DarkfieldIcons.Highlighter
    MarkTool.Shape -> DarkfieldIcons.Shape
    MarkTool.Text -> DarkfieldIcons.Text
    MarkTool.Signature -> DarkfieldIcons.Signature
    MarkTool.Loupe -> DarkfieldIcons.Loupe
    MarkTool.Redact -> DarkfieldIcons.Redact
    MarkTool.Eraser -> DarkfieldIcons.Eraser
}

@Composable
fun CropPanel(state: EditorState) {
    val items: List<Any> = CropTool.entries + CropAction.entries
    val crop = state.recipe.crop
    Column(Modifier.height(PanelHeight), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolRow(
            items, state.cropTool,
            label = { (it as? CropTool)?.label ?: (it as CropAction).label },
            icon = { (it as? CropAction)?.icon },
            onPick = { item ->
                when (item) {
                    is CropTool -> state.cropTool = item
                    CropAction.Rotate -> state.commit(state.recipe.copy(crop = rotate(crop)))
                    CropAction.Flip -> state.commit(state.recipe.copy(crop = flip(crop)))
                    CropAction.Reset -> state.commit(state.recipe.copy(crop = Crop()))
                }
            },
            lit = { item ->
                when (item) {
                    CropTool.Straighten -> crop.straighten != 0f
                    CropTool.Vertical -> crop.vertical != 0f
                    CropTool.Horizontal -> crop.horizontal != 0f
                    CropTool.Aspect -> crop.aspect != "free"
                    else -> false
                }
            },
        )
        when (state.cropTool) {
            CropTool.Straighten -> Ruler(
                crop.straighten, -45f, 45f, state::begin,
                { v -> state.recipe = state.recipe.copy(crop = state.recipe.crop.copy(straighten = v)) },
                format = { "%.1f°".format(it) },
            )
            CropTool.Vertical -> Ruler(crop.vertical, -1f, 1f, state::begin, { v -> state.recipe = state.recipe.copy(crop = state.recipe.crop.copy(vertical = v)) })
            CropTool.Horizontal -> Ruler(crop.horizontal, -1f, 1f, state::begin, { v -> state.recipe = state.recipe.copy(crop = state.recipe.crop.copy(horizontal = v)) })
            CropTool.Aspect -> ToolRow(Geometry.ASPECTS, crop.aspect, label = { it }, onPick = { a -> state.commit(state.recipe.copy(crop = aspect(crop, a, state))) })
        }
    }
}

/** A quarter turn clockwise, carrying the crop box (and its aspect) round with it. */
private fun rotate(k: Crop) = k.copy(
    turns = (k.turns + 1) % 4,
    left = 1 - k.bottom, top = k.left, right = 1 - k.top, bottom = k.right,
    vertical = k.horizontal, horizontal = -k.vertical,
    aspect = k.aspect.split(':').takeIf { it.size == 2 }?.let { (a, b) -> "$b:$a" } ?: k.aspect,
)

/**
 * Mirror left-right as you see it. The flip happens before the turns, so on
 * a sideways photo it takes a half turn as well to come out horizontal.
 */
private fun flip(k: Crop) = k.copy(
    flip = !k.flip,
    turns = if (k.turns % 2 == 1) (k.turns + 2) % 4 else k.turns,
    left = 1 - k.right, right = 1 - k.left,
    straighten = -k.straighten, horizontal = -k.horizontal,
)

private fun aspect(k: Crop, a: String, state: EditorState): Crop {
    val img = state.image ?: return k.copy(aspect = a)
    val sideways = k.turns % 2 == 1
    val fw = (if (sideways) img.height else img.width).toFloat()
    val fh = (if (sideways) img.width else img.height).toFloat()
    val ratio = Geometry.ratio(a, fw, fh) ?: return k.copy(aspect = a)
    val box = Geometry.fit(ratio, fw, fh)
    return k.copy(aspect = a, left = box.left, top = box.top, right = box.right, bottom = box.bottom)
}

// --- filters -----------------------------------------------------------------

@Composable
fun FiltersPanel(state: EditorState) {
    val c = Darkfield.colors
    val small = state.small
    val names: List<String?> = listOf(null) + Look.PRESETS.map { it.name }
    Column(Modifier.height(PanelHeight), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            names.forEach { name ->
                val on = name == state.recipe.filter
                Column(
                    Modifier.width(48.dp).clickable(role = Role.Button) { state.commit(state.recipe.copy(filter = name, filterAmount = 1f)) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(40.dp).brackets(on, c.accent, gap = 3.dp, arm = 6.dp)) {
                        if (small != null) {
                            val look = remember(name, small) {
                                Look.effect(Recipe(filter = name), small.width.toFloat(), small.height.toFloat())?.asComposeRenderEffect()
                            }
                            Image(
                                small.asImageBitmap(), name,
                                Modifier.size(40.dp).clip(RoundedCornerShape(DarkfieldSpace.radiusTight)).graphicsLayer { renderEffect = look; clip = true },
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                    Text(name ?: "original", color = if (on) c.accent else c.inkDim, style = Darkfield.type.band, maxLines = 1)
                }
            }
        }
        if (state.recipe.filter != null) {
            Ruler(
                state.recipe.filterAmount, 0f, 1f, state::begin,
                { v -> state.recipe = state.recipe.copy(filterAmount = v) },
                reset = 1f, format = { "${(it * 100).roundToInt()}%" },
            )
        }
    }
}

// --- markup ------------------------------------------------------------------

@Composable
fun MarkupPanel(state: EditorState, onNewSignature: () -> Unit) {
    val tool = state.markTool
    Column(Modifier.height(PanelHeight), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolRow(MarkTool.entries, tool, label = { it.label }, onPick = { state.markTool = it }, icon = { it.icon })
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            when (tool) {
                MarkTool.Redact -> Row(Modifier.padding(start = 14.dp)) {
                    Tag("pixelate", icon = DarkfieldIcons.Grid, on = !state.redactBlack) { state.redactBlack = false }
                    Tag("black", icon = DarkfieldIcons.Square, on = state.redactBlack) { state.redactBlack = true }
                }
                MarkTool.Loupe -> Note("tap to add · drag to move")
                MarkTool.Eraser -> Row(Modifier.padding(start = 14.dp)) {
                    if (state.recipe.marks.isNotEmpty()) Tag("clear all", icon = DarkfieldIcons.Close) { state.commit(state.recipe.copy(marks = emptyList())) }
                }
                else -> Swatches(state.color, { state.color = it })
            }
            Spacer(Modifier.weight(1f))
            if (tool == MarkTool.Signature) Tag("new", icon = DarkfieldIcons.Plus, onClick = onNewSignature)
            IconTag(DarkfieldIcons.Undo, "undo") { state.undo() }
            IconTag(DarkfieldIcons.Redo, "redo") { state.redo() }
        }
        when (tool) {
            MarkTool.Pen, MarkTool.Highlighter, MarkTool.Shape -> Ruler(
                state.penWidth, 0.002f, 0.04f, {}, { state.penWidth = it },
                reset = 0.008f, format = { "${(it * 1000).roundToInt()}" },
            )
            MarkTool.Text -> Ruler(state.textSize, 0.02f, 0.15f, {}, { state.textSize = it }, reset = 0.05f, format = { "${(it * 1000).roundToInt()}" })
            MarkTool.Loupe -> {
                val i = state.recipe.marks.indexOfLast { it is Mark.Loupe }
                val loupe = state.recipe.marks.getOrNull(i) as? Mark.Loupe
                if (loupe != null) Ruler(
                    loupe.r, 0.05f, 0.3f, state::begin,
                    { v -> state.recipe = state.recipe.copy(marks = state.recipe.marks.toMutableList().also { it[i] = loupe.copy(r = v) }) },
                    reset = 0.12f, format = { "${(it * 100).roundToInt()}" },
                )
            }
            else -> {}
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text.uppercase(), Modifier.padding(horizontal = 18.dp, vertical = 8.dp), color = Darkfield.colors.inkDim, style = Darkfield.type.band)
}
