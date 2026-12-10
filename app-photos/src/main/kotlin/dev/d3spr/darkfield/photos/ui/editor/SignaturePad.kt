package dev.d3spr.darkfield.photos.ui.editor

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.Tag
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** A signature drawn once and reused: strokes in a unit-wide box. */
@Serializable
data class SavedSignature(val strokes: List<List<Float>>, val aspect: Float)

object Signatures {
    @Volatile private var store: JsonStore<List<SavedSignature>>? = null

    fun of(context: Context): JsonStore<List<SavedSignature>> = store ?: synchronized(this) {
        store ?: JsonStore(File(context.filesDir, "signatures.json"), ListSerializer(SavedSignature.serializer())) { emptyList() }.also { store = it }
    }
}

/** Sign with a finger; saved for next time. */
@Composable
fun SignaturePad(onDone: (SavedSignature) -> Unit, onDismiss: () -> Unit) {
    val c = Darkfield.colors
    val strokes = remember { mutableStateListOf<List<Float>>() }
    val current = remember { mutableStateListOf<Float>() }
    DarkfieldDialog(
        title = "signature",
        onDismiss = onDismiss,
        actions = {
            Tag("clear") { strokes.clear() }
            Tag("save", on = true) { normalise(strokes)?.let(onDone) }
        },
    ) {
        Text("Sign inside the box.", color = c.inkDim, style = Darkfield.type.meta)
        Canvas(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2.4f)
                .clip(RoundedCornerShape(DarkfieldSpace.radiusSmall))
                .background(c.zone)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { current.clear(); current += it.x; current += it.y },
                        onDragEnd = { if (current.size >= 4) strokes += current.toList(); current.clear() },
                    ) { change, _ ->
                        change.consume()
                        current += change.position.x; current += change.position.y
                    }
                },
        ) {
            val ink = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            (strokes + listOf(current.toList())).forEach { s ->
                if (s.size < 4) return@forEach
                drawPath(Path().apply {
                    moveTo(s[0], s[1])
                    for (i in 2 until s.size step 2) lineTo(s[i], s[i + 1])
                }, c.ink, style = ink)
            }
        }
    }
}

/** Fit the strokes into a box one unit wide, keeping their shape. */
private fun normalise(strokes: List<List<Float>>): SavedSignature? {
    val xs = strokes.flatMap { s -> s.filterIndexed { i, _ -> i % 2 == 0 } }
    val ys = strokes.flatMap { s -> s.filterIndexed { i, _ -> i % 2 == 1 } }
    if (xs.isEmpty()) return null
    val minX = xs.min(); val minY = ys.min()
    val w = (xs.max() - minX).coerceAtLeast(1f); val h = (ys.max() - minY).coerceAtLeast(1f)
    val unit = strokes.map { s -> s.mapIndexed { i, v -> if (i % 2 == 0) (v - minX) / w else (v - minY) / h } }
    return SavedSignature(unit, w / h)
}
