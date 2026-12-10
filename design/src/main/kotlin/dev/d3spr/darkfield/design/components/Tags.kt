package dev.d3spr.darkfield.design.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace

/**
 * Darkfield's inverted label. [on] fills it with the accent (what you're
 * touching or what's active); off, it's a hairline box with dim text.
 * An [icon] leads the label in full ink so the row reads at a glance; [tint]
 * overrides that (a filled heart in accent, say). Tapping squeezes it a touch.
 */
@Composable
fun Tag(
    text: String,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    color: Color = Darkfield.colors.accent,
    icon: ImageVector? = null,
    tint: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) = TagBody(modifier, on, color, icon, tint, text, null, onLongClick, onClick)

/** A [Tag] that's only an icon, for actions everyone knows by shape: back, play, undo. */
@Composable
fun IconTag(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    color: Color = Darkfield.colors.accent,
    tint: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) = TagBody(modifier, on, color, icon, tint, null, description, onLongClick, onClick)

@Composable
private fun TagBody(
    modifier: Modifier,
    on: Boolean,
    color: Color,
    icon: ImageVector?,
    tint: Color?,
    text: String?,
    description: String?,
    onLongClick: (() -> Unit)?,
    onClick: (() -> Unit)?,
) {
    val c = Darkfield.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) 0.94f else 1f, DarkfieldMotion.quick(), label = "squeeze")
    val bg by animateColorAsState(if (on) color else Color.Transparent, DarkfieldMotion.quick(), label = "bg")
    val onInk = if (color == c.accent) c.accentInk else c.frame
    val fg by animateColorAsState(if (on) onInk else c.inkDim, DarkfieldMotion.quick(), label = "fg")
    val glyph by animateColorAsState(if (on) onInk else tint ?: c.ink, DarkfieldMotion.quick(), label = "glyph")
    val clickable = when {
        onClick == null && onLongClick == null -> Modifier
        else -> Modifier.combinedClickable(
            interactionSource = source, indication = null, role = Role.Button,
            onLongClick = onLongClick, onClick = { onClick?.invoke() },
        )
    }
    val target = if (onClick != null || onLongClick != null) Modifier.minimumInteractiveComponentSize() else Modifier.padding(vertical = 4.dp)
    Box(modifier.then(target).then(clickable), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .scale(squeeze)
                .background(bg)
                .then(if (on) Modifier else Modifier.border(DarkfieldSpace.hairline, c.inkFaint))
                .padding(horizontal = if (text == null) 5.dp else 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) Icon(icon, description, Modifier.size(DarkfieldIcons.Size), tint = glyph)
            if (text != null) Text(text.uppercase(), color = fg, style = Darkfield.type.label, maxLines = 1)
        }
    }
}

/**
 * The floating action, Darkfield-style: an inverted "+ NEW" tag that sits in a
 * band. Its plus turns a quarter on press.
 */
@Composable
fun NewTag(onClick: () -> Unit, modifier: Modifier = Modifier, text: String = "new") {
    val c = Darkfield.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val turn by animateFloatAsState(if (pressed) 90f else 0f, DarkfieldMotion.quick(), label = "turn")
    Box(
        modifier.minimumInteractiveComponentSize().clickable(source, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(c.accent).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("+", Modifier.graphicsLayer { rotationZ = turn }, color = c.accentInk, style = Darkfield.type.label)
            Text(" " + text.uppercase(), color = c.accentInk, style = Darkfield.type.label)
        }
    }
}
