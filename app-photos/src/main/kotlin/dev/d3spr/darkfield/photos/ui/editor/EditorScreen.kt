package dev.d3spr.darkfield.photos.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import dev.d3spr.darkfield.design.components.IconTag
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.PhotosViewModel
import dev.d3spr.darkfield.photos.edit.Mark
import dev.d3spr.darkfield.photos.edit.Recipe
import dev.d3spr.darkfield.photos.edit.decodeForEdit
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.ui.Ground
import dev.d3spr.darkfield.photos.ui.TagRise
import dev.d3spr.darkfield.photos.ui.grid.Empty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Loaded(val recipe: Recipe?)

/**
 * The editor, after mockup A: cancel · hint · done on top, the photo, and one
 * HUD card underneath with adjust / crop / filters / markup set into its edge.
 * Nothing is written to the photo; "done" saves the recipe beside it.
 */
@Composable
fun EditorScreen(vm: PhotosViewModel, media: Media) {
    val loaded by produceState<Loaded?>(null, media.id) { value = Loaded(vm.edits.load(media)) }
    val l = loaded
    if (l == null) {
        Box(Modifier.fillMaxSize().background(Ground)) { Empty("opening…") }
        return
    }
    val state = remember(media.id) { EditorState(media, l.recipe) }
    val context = LocalContext.current
    LaunchedEffect(media.id) {
        withContext(Dispatchers.IO) {
            val image = decodeForEdit(context, media.uri, PREVIEW_SIDE)
            state.small = Bitmap.createScaledBitmap(image, 160, (160f * image.height / image.width).toInt().coerceAtLeast(1), true)
            state.image = image
        }
    }
    val co = rememberCoroutineScope()
    var confirmDiscard by remember { mutableStateOf(false) }
    var textAt by remember { mutableStateOf<Triple<Float, Float, Mark.Text?>?>(null) }
    var signAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    fun leave() { vm.back() }
    fun cancel() { if (state.dirty) confirmDiscard = true else leave() }
    fun done() = co.launch {
        val r = state.recipe
        when {
            r.isIdentity && state.saved?.active == true -> vm.edits.revert(media)
            !r.isIdentity && (state.dirty || state.saved?.active == false) -> vm.edits.save(media, r.copy(active = true))
        }
        leave()
    }
    BackHandler { cancel() }

    Column(Modifier.fillMaxSize().background(Ground).statusBarsPadding().navigationBarsPadding().padding(horizontal = DarkfieldSpace.edge)) {
        TopLine(state, onCancel = ::cancel, onDone = { done() }, onRevert = { co.launch { vm.edits.revert(media); leave() } })
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            if (state.image == null) Empty("opening…") else Preview(
                state,
                onTextAt = { x, y, existing -> textAt = Triple(x, y, existing) },
                onSignatureAt = { x, y ->
                    val saved = Signatures.of(context).value.firstOrNull()
                    if (saved == null) signAt = x to y else state.commit(state.recipe.copy(marks = state.recipe.marks + place(saved, x, y, state)))
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        ToolCard(state, onNewSignature = { signAt = 0.5f to 0.5f })
    }

    if (confirmDiscard) {
        DarkfieldDialog("discard edits?", onDismiss = { confirmDiscard = false }, actions = {
            Tag("keep editing") { confirmDiscard = false }
            Tag("discard", on = true) { confirmDiscard = false; leave() }
        }) {
            Text("The photo is untouched either way.", color = Darkfield.colors.inkDim, style = Darkfield.type.body)
        }
    }
    textAt?.let { (x, y, existing) ->
        var text by remember(existing) { mutableStateOf(existing?.text.orEmpty()) }
        val finish = {
            val marks = state.recipe.marks.toMutableList()
            val i = existing?.let { marks.indexOf(it) } ?: -1
            when {
                text.isBlank() && i >= 0 -> marks.removeAt(i)
                text.isBlank() -> {}
                i >= 0 -> marks[i] = existing!!.copy(text = text)
                else -> marks += Mark.Text(text, x, y, state.textSize, state.color)
            }
            state.commit(state.recipe.copy(marks = marks))
            textAt = null
        }
        DarkfieldDialog("text", onDismiss = { textAt = null }, actions = { Tag("place", on = true) { finish() } }) {
            DarkfieldTextField(text, { text = it }, placeholder = "type here", onDone = finish)
        }
    }
    signAt?.let { (x, y) ->
        SignaturePad(
            onDone = { sig ->
                Signatures.of(context).update { listOf(sig) + it.take(2) }
                state.commit(state.recipe.copy(marks = state.recipe.marks + place(sig, x, y, state)))
                signAt = null
            },
            onDismiss = { signAt = null },
        )
    }
}

/** A signature a third of the photo wide, centred on the tap. */
private fun place(sig: SavedSignature, x: Float, y: Float, state: EditorState): Mark.Signature {
    val w = 0.32f
    val img = state.image
    val hFrac = if (img != null) w * img.width / sig.aspect / img.height else w / sig.aspect
    return Mark.Signature(sig.strokes, x - w / 2, y - hFrac / 2, w, sig.aspect, state.color)
}

@Composable
private fun TopLine(state: EditorState, onCancel: () -> Unit, onDone: () -> Unit, onRevert: () -> Unit) {
    val c = Darkfield.colors
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTag(DarkfieldIcons.Close, "cancel", onClick = onCancel)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            when {
                state.saved?.active == true && !state.dirty -> Tag("original", icon = DarkfieldIcons.History, onClick = onRevert)
                state.saved?.active == false && state.recipe.isIdentity -> Tag("last edit", icon = DarkfieldIcons.Restore) { state.commit(state.saved.copy(active = true)) }
                else -> Text(hint(state), color = c.inkDim, style = Darkfield.type.meta, maxLines = 1)
            }
        }
        Tag("done", on = true, icon = DarkfieldIcons.Check, onClick = onDone)
    }
}

private fun hint(state: EditorState) = when (state.tab) {
    EditTab.Crop -> "drag the corners"
    EditTab.Markup -> when (state.markTool) {
        MarkTool.Pen -> "hold at the end · snap"
        MarkTool.Shape -> "draw a shape"
        MarkTool.Text, MarkTool.Signature, MarkTool.Loupe -> "tap to place · drag to move"
        MarkTool.Redact -> "drag over it"
        MarkTool.Eraser -> "tap a mark"
        MarkTool.Highlighter -> "draw"
    }
    else -> "hold photo · compare"
}

/** The HUD card: tabs set into its top edge, the tool row, then the control. */
@Composable
private fun ToolCard(state: EditorState, onNewSignature: () -> Unit) {
    val c = Darkfield.colors
    val shape = RoundedCornerShape(DarkfieldSpace.radius)
    Box(Modifier.fillMaxWidth().padding(top = TagRise, bottom = 8.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(c.frame, shape)
                .border(DarkfieldSpace.hairline, c.inkFaint, shape)
                .padding(top = 18.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state.tab) {
                EditTab.Adjust -> AdjustPanel(state)
                EditTab.Crop -> CropPanel(state)
                EditTab.Filters -> FiltersPanel(state)
                EditTab.Markup -> MarkupPanel(state, onNewSignature)
            }
        }
        Row(Modifier.padding(start = 18.dp).offset(y = -TagRise), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EditTab.entries.forEach { t ->
                val on = t == state.tab
                Row(
                    Modifier
                        .background(if (on) c.accent else c.frame)
                        .then(if (on) Modifier else Modifier.border(DarkfieldSpace.hairline, c.inkFaint))
                        .clickable(role = Role.Tab) { state.tab = t }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(t.icon, null, Modifier.size(12.dp), tint = if (on) c.accentInk else c.ink)
                    Text(t.label.uppercase(), color = if (on) c.accentInk else c.inkDim, style = Darkfield.type.label)
                }
            }
        }
    }
}

private val EditTab.icon get() = when (this) {
    EditTab.Adjust -> DarkfieldIcons.Adjust
    EditTab.Crop -> DarkfieldIcons.Crop
    EditTab.Filters -> DarkfieldIcons.Filters
    EditTab.Markup -> DarkfieldIcons.Markup
}

private const val PREVIEW_SIDE = 2048
