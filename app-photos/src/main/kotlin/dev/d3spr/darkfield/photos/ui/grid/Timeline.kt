package dev.d3spr.darkfield.photos.ui.grid

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldColors
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.photos.PhotosViewModel
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.ui.EdgeTag
import dev.d3spr.darkfield.photos.ui.TagRise
import dev.d3spr.darkfield.photos.ui.cardSlice
import kotlinx.coroutines.launch
import java.time.format.TextStyle
import java.util.Locale

/** The timeline is a lazy column of rows; each month is one HUD card split across them. */
private sealed interface GridRow {
    val key: Any

    data class Head(val label: String, override val key: Any) : GridRow
    data class Tiles(val items: List<Media>, val start: Int, val last: Boolean, override val key: Any) : GridRow
    data class Gap(override val key: Any) : GridRow
}

/** A labelled run of [size] consecutive items: a month, or a group of search results. */
class Section(val label: String, val size: Int)

fun monthSections(items: List<Media>): List<Section> {
    val out = ArrayList<Section>()
    var i = 0
    while (i < items.size) {
        val month = items[i].month
        var end = i
        while (end < items.size && items[end].month == month) end++
        out += Section(month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " ${month.year} · ${end - i}", end - i)
        i = end
    }
    return out
}

private fun buildRows(items: List<Media>, columns: Int, sections: List<Section>): List<GridRow> {
    val rows = ArrayList<GridRow>()
    var i = 0
    for (section in sections) {
        val end = minOf(i + section.size, items.size)
        if (end <= i) continue
        if (rows.isNotEmpty()) rows += GridRow.Gap("gap-$i")
        rows += GridRow.Head(section.label, "head-$i")
        var r = i
        while (r < end) {
            val to = minOf(r + columns, end)
            rows += GridRow.Tiles(items.subList(r, to), r, to == end, "tiles-$columns-${items[r].id}")
            r = to
        }
        i = end
    }
    return rows
}

private val CardPad = 10.dp
private val TileGap = 4.dp

@Composable
fun Timeline(
    items: List<Media>,
    columns: Int,
    onColumns: (Int) -> Unit,
    selected: List<Long>,
    onOpen: (Media) -> Unit,
    onSelect: (Media) -> Unit,
    state: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** Defaults to months; [items] must be in section order. */
    sections: List<Section>? = null,
) {
    val c = Darkfield.colors
    val groups = remember(items, sections) { sections ?: monthSections(items) }
    val rows = remember(items, columns, groups) { buildRows(items, columns, groups) }
    val currentGroups by rememberUpdatedState(groups)
    val pinch = remember { Pinch(PhotosViewModel.DENSITIES) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val currentColumns by rememberUpdatedState(columns)
    val currentRows by rememberUpdatedState(rows)
    val currentItems by rememberUpdatedState(items)
    val selecting = selected.isNotEmpty()

    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val sidePx = with(density) { (DarkfieldSpace.edge + CardPad).toPx() }
        val tilePx = ((widthPx - sidePx * 2) / columns).toInt()

        // Keep the photo under the fingers in place when the density switches.
        fun step(next: Int, at: Offset) {
            val info = state.layoutInfo.visibleItemsInfo.firstOrNull { at.y >= it.offset && at.y < it.offset + it.size }
            val row = info?.let { currentRows.getOrNull(it.index) as? GridRow.Tiles }
            onColumns(next)
            if (info == null || row == null) return
            val col = ((at.x - sidePx) / ((widthPx - sidePx * 2) / currentColumns)).toInt().coerceIn(0, row.items.lastIndex)
            val index = row.start + col
            val target = buildRows(currentItems, next, currentGroups)
                .indexOfFirst { it is GridRow.Tiles && index >= it.start && index < it.start + it.items.size }
            if (target >= 0) scope.launch { state.scrollToItem(target, -info.offset) }
        }

        LazyColumn(
            state = state,
            contentPadding = contentPadding,
            modifier = with(pinch) { Modifier.fillMaxSize().pinchable(scope, { currentColumns }, ::step) },
        ) {
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                when (row) {
                    is GridRow.Gap -> Spacer(Modifier.height(14.dp))
                    is GridRow.Head -> MonthHead(row.label, c)
                    is GridRow.Tiles -> TileRow(row, columns, tilePx, c, selected, selecting, onOpen, onSelect)
                }
            }
        }
    }
}

@Composable
private fun MonthHead(label: String, c: DarkfieldColors) {
    Box(
        Modifier
            .padding(horizontal = DarkfieldSpace.edge)
            .fillMaxWidth()
            .height(TagRise * 2 + 8.dp)
            .cardSlice(c, first = true, last = false, topInset = TagRise),
    ) {
        EdgeTag(label, Modifier.padding(start = 18.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TileRow(
    row: GridRow.Tiles,
    columns: Int,
    tilePx: Int,
    c: DarkfieldColors,
    selected: List<Long>,
    selecting: Boolean,
    onOpen: (Media) -> Unit,
    onSelect: (Media) -> Unit,
) {
    Row(
        Modifier
            .padding(horizontal = DarkfieldSpace.edge)
            .fillMaxWidth()
            .cardSlice(c, first = false, last = row.last)
            .padding(start = CardPad, end = CardPad, bottom = if (row.last) CardPad else TileGap),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        row.items.forEach { m ->
            Tile(
                m, tilePx, c, m.id in selected,
                Modifier.weight(1f).combinedClickable(
                    onClick = { if (selecting) onSelect(m) else onOpen(m) },
                    onLongClick = { onSelect(m) },
                ),
            )
        }
        // Keep a month's last row the same tile size as the rest.
        repeat(columns - row.items.size) { Spacer(Modifier.weight(1f)) }
    }
}
