package dev.d3spr.darkfield.photos.ui.editor

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.d3spr.darkfield.photos.edit.Adjust
import dev.d3spr.darkfield.photos.edit.Argb
import dev.d3spr.darkfield.photos.edit.Knob
import dev.d3spr.darkfield.photos.edit.Recipe
import dev.d3spr.darkfield.photos.media.Media

enum class EditTab(val label: String) { Adjust("adjust"), Crop("crop"), Filters("filters"), Markup("markup") }

enum class CropTool(val label: String) { Straighten("straighten"), Vertical("vertical"), Horizontal("horizontal"), Aspect("aspect") }

enum class MarkTool(val label: String) {
    Pen("pen"), Highlighter("highlighter"), Shape("shape"), Text("text"), Signature("signature"),
    Loupe("loupe"), Redact("redact"), Eraser("eraser"),
}

/**
 * The editor's working copy. Every finished gesture is one undo step; a drag
 * calls [begin] once and then updates [recipe] live.
 */
@Stable
class EditorState(val media: Media, val saved: Recipe?) {
    private val initial = saved?.takeIf { it.active } ?: Recipe()
    var recipe by mutableStateOf(initial)
    private val undoStack = ArrayDeque<Recipe>()
    private val redoStack = ArrayDeque<Recipe>()
    private var history by mutableIntStateOf(0)

    var tab by mutableStateOf(EditTab.Adjust)
    /** Null means "auto" is the selected item in the adjust row. */
    var knob by mutableStateOf<Knob?>(Knob.Exposure)
    var cropTool by mutableStateOf(CropTool.Straighten)
    var markTool by mutableStateOf(MarkTool.Pen)
    var color by mutableStateOf<Argb>(0xffffffffL)
    var penWidth by mutableFloatStateOf(0.008f)
    var textSize by mutableFloatStateOf(0.05f)
    var redactBlack by mutableStateOf(false)
    /** Hold the photo to see the original. */
    var comparing by mutableStateOf(false)

    var image by mutableStateOf<Bitmap?>(null)
    var small by mutableStateOf<Bitmap?>(null)
    /** What the sliders were before "auto", so tapping it again undoes it. */
    var autoBefore by mutableStateOf<Adjust?>(null)

    val dirty: Boolean get() = recipe != initial
    val canUndo: Boolean get() = history >= 0 && undoStack.isNotEmpty()
    val canRedo: Boolean get() = history >= 0 && redoStack.isNotEmpty()

    /** One discrete change. */
    fun commit(next: Recipe) {
        if (next == recipe) return
        begin()
        recipe = next
    }

    /** Snapshot before a drag; the drag then writes [recipe] directly. */
    fun begin() {
        undoStack.addLast(recipe)
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
        history++
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(recipe)
        recipe = prev
        history++
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(recipe)
        recipe = next
        history++
    }

    /** What the preview shows: the original while comparing. */
    val shown: Recipe get() = if (comparing) Recipe() else recipe
}
