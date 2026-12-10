package dev.d3spr.darkfield.photos.ui.search

import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.search.Filters
import kotlinx.coroutines.delay

/**
 * The `>` prompt floating over the bottom of the timeline. Filter tags rise
 * above it only while it's in use; dates and places are just typed.
 */
@Composable
fun Prompt(
    query: String,
    onQuery: (String) -> Unit,
    filters: Filters,
    onFilters: (Filters) -> Unit,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Darkfield.colors
    var focused by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    if (field.text != query) field = TextFieldValue(query, TextRange(query.length))
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val atEnd = field.selection.collapsed && field.selection.start == field.text.length

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedVisibility(focused || filters.any, enter = fadeIn(DarkfieldMotion.enter()) + slideInVertically(DarkfieldMotion.enter()) { it / 2 },
            exit = fadeOut(DarkfieldMotion.exit()) + slideOutVertically(DarkfieldMotion.exit()) { it / 2 },) {
            Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Tag("screenshots", icon = DarkfieldIcons.Phone, on = filters.screenshots) { onFilters(filters.copy(screenshots = !filters.screenshots)) }
                Tag("videos", icon = DarkfieldIcons.Video, on = filters.videos) { onFilters(filters.copy(videos = !filters.videos)) }
                Tag("has text", icon = DarkfieldIcons.Text, on = filters.text) { onFilters(filters.copy(text = !filters.text)) }
                if (query.isNotEmpty() || filters.any) Tag("clear", icon = DarkfieldIcons.Close) { onQuery(""); onFilters(Filters()); manager.clearFocus() }
            }
        }
        val shape = RoundedCornerShape(DarkfieldSpace.windowRadius)
        Row(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(c.frame, shape)
                .border(DarkfieldSpace.hairline, if (focused) c.inkDim else c.inkFaint, shape)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(">", color = c.accent, style = Darkfield.type.body.copy(fontWeight = FontWeight.Bold))
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = field,
                onValueChange = { field = it; if (it.text != query) onQuery(it.text) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .onFocusChanged { if (it.isFocused && !focused) onFocus(); focused = it.isFocused },
                singleLine = true,
                textStyle = Darkfield.type.body.copy(color = c.ink),
                // The block does the cursor's job at the end of the line; a thin caret elsewhere.
                cursorBrush = SolidColor(if (atEnd) Color.Transparent else c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }),
                decorationBox = { inner ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f, fill = false)) {
                            if (field.text.isEmpty()) Text("dog on beach, receipt, 2023…", color = c.inkDim, style = Darkfield.type.body, maxLines = 1)
                            inner()
                        }
                        if (atEnd) Block(blinking = focused)
                    }
                },
            )
        }
    }
}

/** darkfield's block cursor: solid while idle, blinking while typing. */
@Composable
private fun Block(blinking: Boolean) {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(blinking) {
        on = true
        while (blinking) { delay(DarkfieldMotion.BLINK.toLong()); on = !on }
    }
    Box(Modifier.padding(start = 1.dp).size(8.dp, 16.dp).background(if (on) Darkfield.colors.accent else Color.Transparent))
}
