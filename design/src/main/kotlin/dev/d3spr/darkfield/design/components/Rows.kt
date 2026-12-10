package dev.d3spr.darkfield.design.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace

/**
 * A list row in a zone: a bold number or name, its details in dim text that
 * wraps to a second line rather than getting cut off, and a control on the
 * end. Tap to open, long-press for the advanced level. Rows that are off
 * fade their lead; the details stay readable.
 */
@Composable
fun DarkfieldRow(
    lead: String,
    detail: String,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    leadColor: Color = Darkfield.colors.ink,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = Darkfield.colors
    val leadInk by animateColorAsState(if (active) leadColor else c.inkFaint, DarkfieldMotion.quick(), label = "lead")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = DarkfieldSpace.touch)
            .then(
                if (onClick != null || onLongClick != null)
                    Modifier.combinedClickable(onLongClick = onLongClick, onClick = { onClick?.invoke() })
                else Modifier
            )
            .padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(lead, Modifier.widthIn(min = 54.dp), color = leadInk, style = Darkfield.type.rowNumber, maxLines = 1)
        Text(
            detail, Modifier.weight(1f).padding(vertical = 6.dp), color = c.inkDim, style = Darkfield.type.hint,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        trailing()
    }
}
