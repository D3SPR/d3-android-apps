package dev.d3spr.darkfield.photos.ui.grid

import dev.d3spr.darkfield.design.components.IconTag
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.AccentDialog
import dev.d3spr.darkfield.design.components.SettingsCog
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.HomeTab
import dev.d3spr.darkfield.photos.PhotosViewModel
import dev.d3spr.darkfield.photos.Scope
import dev.d3spr.darkfield.photos.Screen
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.media.MediaActions
import dev.d3spr.darkfield.photos.media.MediaStoreSource
import dev.d3spr.darkfield.photos.ui.Ground
import dev.d3spr.darkfield.photos.ui.search.Prompt
import dev.d3spr.darkfield.photos.ui.search.SearchResults

/** Home: the timeline (or albums) straight away, a workspace rather than a menu. */
@Composable
fun HomeScreen(vm: PhotosViewModel, actions: MediaActions) {
    val library by vm.library.collectAsState()
    val all = library.orEmpty()
    val albums = remember(all) { MediaStoreSource.albumsOf(all) }
    val favorites = remember(all) { all.filter { it.favorite } }
    val timeline = rememberLazyListState()
    // Whenever the library changes (something trashed or restored), recount the trash.
    LaunchedEffect(all) { vm.refreshTrash() }
    var look by remember { mutableStateOf(false) }
    if (look) AccentDialog { look = false }

    Column(Modifier.fillMaxSize().background(Ground)) {
        when {
            vm.selecting -> SelectionBar(vm, if (vm.searching) vm.results?.items.orEmpty() else all, actions, trash = false)
            vm.searching -> Header("search", back = { vm.clearSearch() })
            else -> Header("photos", onTitleLongPress = { look = true }, onSettings = { look = true }) {
                Tag("timeline", on = vm.tab == HomeTab.Timeline) { vm.tab = HomeTab.Timeline }
                Tag("albums", on = vm.tab == HomeTab.Albums) { vm.tab = HomeTab.Albums }
                if (vm.tab == HomeTab.Timeline) Tag("${vm.columns}", icon = DarkfieldIcons.Grid) { vm.columns = nextDensity(vm.columns) }
                // Recently deleted, one tap from home; the count says when there's something in it.
                val binned = vm.trash.size
                if (binned > 0) Tag("$binned", icon = DarkfieldIcons.Trash) { vm.open(Screen.Grid(Scope.Trash)) }
                else IconTag(DarkfieldIcons.Trash, "recently deleted") { vm.open(Screen.Grid(Scope.Trash)) }
            }
        }
        // Room under the last row for the floating prompt.
        val pad = PaddingValues(top = 12.dp, bottom = 112.dp)
        Box(Modifier.weight(1f)) {
            Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                when {
                    library == null -> Empty("reading library…")
                    all.isEmpty() -> Empty("no photos yet")
                    vm.searching -> SearchResults(vm, all.size, pad)
                    vm.tab == HomeTab.Timeline -> Timeline(
                        items = all,
                        columns = vm.columns,
                        onColumns = { vm.columns = it },
                        selected = vm.selected,
                        onOpen = { vm.open(Screen.Viewer(Scope.All, it.id)) },
                        onSelect = vm::toggle,
                        state = timeline,
                        contentPadding = pad,
                    )
                    else -> Albums(albums, favorites, vm.trash, onOpen = { vm.open(Screen.Grid(it)) }, contentPadding = pad)
                }
            }
            if (!vm.selecting && all.isNotEmpty()) {
                Prompt(
                    query = vm.query,
                    onQuery = { vm.query = it },
                    filters = vm.filters,
                    onFilters = { vm.filters = it },
                    onFocus = vm::prepareSearch,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(start = DarkfieldSpace.edge, end = DarkfieldSpace.edge, bottom = 18.dp),
                )
            }
        }
    }
}

/** One album, favourites, or the trash, as a timeline of its own. */
@Composable
fun ScopeScreen(vm: PhotosViewModel, scope: Scope, actions: MediaActions) {
    val library by vm.library.collectAsState()
    val items = vm.itemsFor(scope, library.orEmpty())
    val trash = scope == Scope.Trash
    val title = when (scope) {
        is Scope.Album -> scope.name
        Scope.Favorites -> "favourites"
        Scope.Trash -> "recently deleted"
        else -> "photos"
    }
    val state = rememberLazyListState()

    Column(Modifier.fillMaxSize().background(Ground)) {
        if (vm.selecting) {
            SelectionBar(vm, items, actions, trash)
        } else {
            Header(title, back = { vm.back() }) {
                Tag("${vm.columns}", icon = DarkfieldIcons.Grid) { vm.columns = nextDensity(vm.columns) }
            }
        }
        if (trash && !vm.selecting) {
            Text(
                "Android empties the trash after 30 days. Long-press to restore.",
                Modifier.padding(horizontal = DarkfieldSpace.edge + 6.dp, vertical = 4.dp),
                color = Darkfield.colors.inkDim,
                style = Darkfield.type.meta,
            )
        }
        Box(Modifier.weight(1f).navigationBarsPadding()) {
            if (items.isEmpty()) {
                Empty(if (trash) "trash is empty" else "nothing here")
            } else {
                Timeline(
                    items = items,
                    columns = vm.columns,
                    onColumns = { vm.columns = it },
                    selected = vm.selected,
                    onOpen = { vm.open(Screen.Viewer(scope, it.id)) },
                    onSelect = vm::toggle,
                    state = state,
                    contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                )
            }
        }
    }
}

private fun nextDensity(now: Int): Int {
    val steps = PhotosViewModel.DENSITIES
    val i = steps.indexOf(now)
    return steps[(i + 1) % steps.size]
}

/** The top line: a title (with a back caret when nested) and tags on the right. */
@Composable
fun Header(title: String, back: (() -> Unit)? = null, onTitleLongPress: (() -> Unit)? = null, onSettings: (() -> Unit)? = null, end: @Composable () -> Unit = {}) {
    val c = Darkfield.colors
    Row(
        Modifier
            .statusBarsPadding()
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = DarkfieldSpace.edge + 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) IconTag(DarkfieldIcons.Back, "back") { back() }
        if (onSettings != null) SettingsCog(onSettings)
        Text(
            title,
            Modifier
                .weight(1f)
                .then(if (onTitleLongPress != null) Modifier.combinedClickable(onLongClick = onTitleLongPress) {} else Modifier)
                .padding(start = if (back != null) 6.dp else 0.dp),
            color = c.ink,
            style = Darkfield.type.title.copy(fontSize = 18.sp),
            maxLines = 1,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { end() }
    }
}

/** Replaces the header while anything is selected. */
@Composable
private fun SelectionBar(vm: PhotosViewModel, items: List<Media>, actions: MediaActions, trash: Boolean) {
    val chosen = items.filter { it.id in vm.selected }
    Header("${chosen.size} selected", back = { vm.selected.clear() }) {
        if (trash) {
            Tag("restore", on = true, icon = DarkfieldIcons.Restore) { actions.restore(chosen) { vm.selected.clear(); vm.refreshTrash() } }
        } else {
            Tag("share", icon = DarkfieldIcons.Share) { actions.share(chosen) }
            Tag("love", icon = DarkfieldIcons.Heart) { actions.favorite(chosen, on = !chosen.all { it.favorite }) { vm.selected.clear() } }
            Tag("trash", icon = DarkfieldIcons.Trash) { actions.trash(chosen) { vm.selected.clear() } }
        }
    }
}

@Composable
internal fun Empty(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text.uppercase(), color = Darkfield.colors.inkDim, style = Darkfield.type.band)
    }
}
