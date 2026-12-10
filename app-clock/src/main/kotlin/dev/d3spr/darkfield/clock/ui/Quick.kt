package dev.d3spr.darkfield.clock.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.clock.parse.Span
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag

/**
 * Calendar's quick add, for the clock: a `>` prompt along the bottom whose
 * understood words get an accent underline, and tags above it showing what
 * it made of them. Enter (or the tag) adds it.
 */
@Composable
fun QuickAdd(
    text: String,
    onText: (String) -> Unit,
    spans: List<Span>,
    placeholder: String,
    ready: Boolean,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    chips: @Composable FlowRowScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        AnimatedVisibility(text.isNotBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = chips,
            )
        }
        Prompt(text, onText, spans, placeholder, ready, onAdd)
    }
}

@Composable
private fun Prompt(text: String, onText: (String) -> Unit, spans: List<Span>, placeholder: String, ready: Boolean, onAdd: () -> Unit) {
    val c = Darkfield.colors
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Row(
        Modifier.fillMaxWidth().background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(">", Modifier.padding(vertical = 6.dp), color = c.accent, style = Darkfield.type.title)
        BasicTextField(
            value = text,
            onValueChange = onText,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "Quick add" }
                .drawBehind {
                    val l = layout ?: return@drawBehind
                    val n = l.layoutInput.text.length
                    val y = l.getLineBaseline(0) + 4.dp.toPx()
                    spans.forEach { s ->
                        if (s.end > n || s.start >= s.end) return@forEach
                        val left = l.getHorizontalPosition(s.start, true)
                        val right = l.getHorizontalPosition(s.end, true)
                        drawRect(c.accent, Offset(left, y), Size(right - left, 2.dp.toPx()))
                    }
                },
            singleLine = true,
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            onTextLayout = { layout = it },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ready) onAdd() }),
            decorationBox = { inner ->
                if (text.isEmpty()) Text(placeholder, color = c.inkDim, style = Darkfield.type.body)
                inner()
            },
        )
        if (text.isNotBlank()) Tag("add ↵", on = ready, onClick = { if (ready) onAdd() })
    }
}

/** One thing the parser understood; [dim] for the derived or optional ones. */
@Composable
fun Chip(text: String, dim: Boolean = false, border: Boolean = true, warn: Boolean = false, onClick: (() -> Unit)? = null) {
    val c = Darkfield.colors
    Text(
        text.uppercase(),
        Modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .then(if (border) Modifier.border(DarkfieldSpace.hairline, if (warn) c.danger else c.inkFaint) else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        color = when { warn -> c.danger; dim -> c.inkDim; else -> c.ink },
        style = Darkfield.type.label,
        maxLines = 1,
    )
}
