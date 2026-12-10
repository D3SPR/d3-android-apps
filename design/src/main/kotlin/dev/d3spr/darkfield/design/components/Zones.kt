package dev.d3spr.darkfield.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace

/**
 * The quiet zone under a cut-out: a filled band, set apart by a gap rather
 * than a line. Lists and secondary controls live here.
 */
@Composable
fun Zone(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .background(Darkfield.colors.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** A line of small caps HUD text: something on the left, something on the right. */
@Composable
fun Band(
    modifier: Modifier = Modifier,
    end: @Composable RowScope.() -> Unit = {},
    start: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = DarkfieldSpace.bandInset),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically, content = start)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = end)
    }
}

/** Band text: an optional [strong] lead word in bold ink, then the rest dim. All caps. */
@Composable
fun BandText(text: String, modifier: Modifier = Modifier, strong: String? = null, color: Color = Darkfield.colors.inkDim) {
    val ink = Darkfield.colors.ink
    Text(
        buildAnnotatedString {
            if (strong != null) {
                withStyle(SpanStyle(color = ink, fontWeight = FontWeight.Bold)) { append(strong.uppercase()) }
                if (text.isNotEmpty()) append(" ")
            }
            append(text.uppercase())
        },
        modifier,
        color = color,
        style = Darkfield.type.band,
        maxLines = 1,
    )
}

/**
 * A zone's heading, the same in every app: the [title] in bold ink, an
 * optional dim [note] after it, and anything that acts on the zone at the [end].
 */
@Composable
fun ZoneTitle(
    title: String,
    modifier: Modifier = Modifier,
    note: String? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Band(modifier, end = end) { BandText(note.orEmpty(), strong = title) }
}

/**
 * A line that explains something (what a setting does, how to use a list).
 * Normal case and wrapping, so long hints read as a sentence instead of
 * getting cut off.
 */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = Darkfield.colors.inkDim, align: TextAlign? = null) {
    Text(text, modifier.padding(horizontal = DarkfieldSpace.bandInset), color = color, style = Darkfield.type.hint, textAlign = align)
}

/**
 * The app's top line: the band that sits above the cut-out, clear of the
 * status bar. Pass [onSettings] to put the settings cog in the top-left corner.
 */
@Composable
fun DarkfieldTopBar(
    title: String,
    modifier: Modifier = Modifier,
    strong: String? = null,
    onSettings: (() -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Band(modifier.statusBarsPadding().padding(top = 6.dp), end = end) {
        if (onSettings != null) SettingsCog(onSettings)
        BandText(title, strong = strong)
    }
}
