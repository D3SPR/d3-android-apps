package dev.d3spr.darkfield.photos.ui.search

import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import dev.d3spr.darkfield.design.components.Tag
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.photos.PhotosViewModel
import dev.d3spr.darkfield.photos.Scope
import dev.d3spr.darkfield.photos.Screen
import dev.d3spr.darkfield.photos.ui.grid.Empty
import dev.d3spr.darkfield.photos.ui.grid.Section
import dev.d3spr.darkfield.photos.ui.grid.Timeline

/** Results in place of the timeline, one card per reason they matched. */
@Composable
fun SearchResults(vm: PhotosViewModel, total: Int, contentPadding: PaddingValues) {
    val results = vm.results
    val state = rememberLazyListState()
    LaunchedEffect(results?.query) { state.scrollToItem(0) }

    Column(Modifier.fillMaxSize()) {
        // Always there, so "index now" is never more than a glance away.
        Row(
            Modifier.fillMaxWidth().padding(start = DarkfieldSpace.edge + 6.dp, end = DarkfieldSpace.edge, top = 2.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    vm.indexing -> "INDEXING ${vm.indexed} / $total"
                    vm.indexed == 0 -> "NOT INDEXED YET · NAMES ONLY"
                    vm.indexed < total -> "INDEXED ${vm.indexed} / $total · REST WHILE CHARGING"
                    else -> "INDEXED ${vm.indexed} / $total · UP TO DATE"
                },
                Modifier.weight(1f),
                color = Darkfield.colors.inkDim,
                style = Darkfield.type.band,
                maxLines = 1,
            )
            Tag(
                if (vm.indexing) "indexing" else "index now",
                on = vm.indexing,
                icon = DarkfieldIcons.Refresh,
                onClick = if (vm.indexing) null else vm::indexNow,
            )
        }
        when {
            vm.searchError != null -> Empty("search failed · ${vm.searchError}")
            results == null -> Empty("searching…")
            results.items.isEmpty() -> Empty("nothing matches")
            else -> {
                val sections = remember(results) { results.groups.map { (label, items) -> Section(label, items.size) } }
                Timeline(
                    items = results.items,
                    columns = vm.columns,
                    onColumns = { vm.columns = it },
                    selected = vm.selected,
                    onOpen = { vm.open(Screen.Viewer(Scope.Search, it.id)) },
                    onSelect = vm::toggle,
                    state = state,
                    contentPadding = contentPadding,
                    sections = sections,
                )
            }
        }
    }
}
