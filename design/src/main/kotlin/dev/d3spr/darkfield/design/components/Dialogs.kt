package dev.d3spr.darkfield.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldScaled
import dev.d3spr.darkfield.design.DarkfieldSpace

/**
 * A dialog is a cut-out floating on the frame: solid frame black, dashed
 * edge, its title in band caps, its actions as tags on the bottom right.
 */
@Composable
fun DarkfieldDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    // A dialog is its own window with its own density, so it takes Darkfield's scale again.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) { DarkfieldScaled {
        CutOut(
            modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .background(Darkfield.colors.frame, RoundedCornerShape(DarkfieldSpace.windowRadius)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
                BandText(title, Modifier.padding(horizontal = DarkfieldSpace.bandInset))
                content()
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    } }
}

/** A one-line text field with the palette's `>` prompt and an accent cursor. */
@Composable
fun DarkfieldTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    onDone: (() -> Unit)? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    /** Dots instead of letters, and no keyboard suggestions: for passwords. */
    secret: Boolean = false,
) {
    val c = Darkfield.colors
    Row(
        modifier.fillMaxWidth().background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall)).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(">", color = c.accent, style = Darkfield.type.title)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done,
                keyboardType = if (secret) KeyboardType.Password else keyboardType,
                autoCorrectEnabled = !secret,
            ),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = c.inkDim, style = Darkfield.type.body)
                inner()
            },
        )
    }
}
