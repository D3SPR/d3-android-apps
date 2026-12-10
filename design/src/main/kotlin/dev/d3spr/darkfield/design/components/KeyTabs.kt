package dev.d3spr.darkfield.design.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace

/**
 * Bottom tabs as a row of text keys. The active one is ink with an accent
 * block under it, and the block slides to whichever key you pick.
 */
@Composable
fun KeyTabs(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: ((Int) -> Unit)? = null,
) {
    val c = Darkfield.colors
    val density = LocalDensity.current
    val spans = remember { mutableStateMapOf<Int, Pair<Dp, Dp>>() }
    val target = spans[selected]
    val x by animateDpAsState(target?.first ?: 0.dp, DarkfieldMotion.enter(), label = "x")
    val w by animateDpAsState(target?.second ?: 0.dp, DarkfieldMotion.enter(), label = "w")
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = DarkfieldSpace.bandInset)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
            tabs.forEachIndexed { i, label ->
                val on = i == selected
                val ink by animateColorAsState(if (on) c.ink else c.inkDim, DarkfieldMotion.quick(), label = "ink")
                Box(
                    Modifier
                        .then(
                            if (onLongPress == null) {
                                Modifier.selectable(on, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelect(i) }
                            } else {
                                Modifier
                                    .semantics { this.selected = on }
                                    .combinedClickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        role = Role.Tab,
                                        onLongClick = { onLongPress(i) },
                                    ) { onSelect(i) }
                            },
                        )
                        .height(DarkfieldSpace.touch)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label.uppercase(),
                        Modifier.onPlaced {
                            with(density) {
                                val parentX = it.parentLayoutCoordinates?.positionInParent()?.x ?: 0f
                                spans[i] = (parentX + it.positionInParent().x).toDp() to it.size.width.toDp()
                            }
                        },
                        color = ink,
                        style = Darkfield.type.label,
                    )
                }
            }
        }
        if (target != null) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = 10.dp)
                    .offset(x = x)
                    .width(w)
                    .height(3.dp)
                    .background(c.accent)
            )
        }
    }
}
