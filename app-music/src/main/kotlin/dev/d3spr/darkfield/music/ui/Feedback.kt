package dev.d3spr.darkfield.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.library.Track

/** Pops up after a dislike: an optional note on what's off. The vote already counted either way. */
@Composable
fun FeedbackDialog(track: Track, onDismiss: () -> Unit) {
    val c = Darkfield.colors
    var text by remember { mutableStateOf("") }
    val ok = text.isNotBlank()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    DarkfieldDialog("what's off? · ${track.title}", onDismiss, actions = {
        Tag("skip", onClick = onDismiss)
        Tag("save", on = ok, onClick = {
            if (ok) {
                MusicApp.instance.library.addFeedback(track, text.trim())
                onDismiss()
            }
        })
    }) {
        BasicTextField(
            text, { text = it },
            Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 240.dp)
                .background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall)).padding(12.dp)
                .focusRequester(focus),
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
        )
        Text("Down vote counted. A note is optional.", Modifier.padding(horizontal = DarkfieldSpace.bandInset), color = c.inkDim, style = Darkfield.type.hint)
    }
}
