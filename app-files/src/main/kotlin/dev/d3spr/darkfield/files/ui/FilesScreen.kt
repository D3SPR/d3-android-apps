package dev.d3spr.darkfield.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldMotion
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.NewTag
import dev.d3spr.darkfield.design.components.SettingsCog
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.files.data.Fmt
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.LocalTrasher
import dev.d3spr.darkfield.files.data.Remote

/** Wide enough for two panes side by side (a tablet, or mobius in landscape). */
private val TWO_PANE = 720.dp

@Composable
fun FilesScreen(vm: FilesViewModel, onExit: () -> Unit) {
    val c = Darkfield.colors
    val focus = LocalFocusManager.current
    var promptFocused by remember { mutableStateOf(false) }
    val searching = vm.query.isNotEmpty()

    BackHandler(enabled = true) {
        when {
            vm.sheet != null -> vm.sheet = null
            searching -> { vm.query = ""; focus.clearFocus() }
            promptFocused -> focus.clearFocus()
            vm.pane.selecting -> vm.pane.selected.clear()
            vm.carry != null -> vm.carry = null
            !vm.up() -> onExit()
        }
    }

    LaunchedEffect(Unit) { vm.probeRemotes() }

    BoxWithConstraints(Modifier.fillMaxSize().background(c.frame)) {
        val wide = maxWidth >= TWO_PANE
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = DarkfieldSpace.edge),
            verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
        ) {
            AnimatedVisibility(!searching && !promptFocused, enter = expandVertically(DarkfieldMotion.enter()) + fadeIn(), exit = shrinkVertically(DarkfieldMotion.exit()) + fadeOut()) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
                    Places(vm)
                    Marks(vm)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (searching) Results(vm)
                else if (wide) Row(horizontalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
                    vm.panes.forEachIndexed { i, p -> PaneView(vm, p, i == vm.active, twoPane = true, Modifier.weight(1f).fillMaxHeight()) }
                }
                else PaneView(vm, vm.pane, true, twoPane = false, Modifier.fillMaxSize())
            }

            Bottom(vm, wide)
            Prompt(vm, onFocus = { promptFocused = it })
        }
    }

    vm.sheet?.let { ActionSheet(vm, it) }
    Dialogs(vm)
}

// ---- the zones above the folder -----------------------------------------

/** Storage and the remote places, as zones: tap to go there, hold for detail. */
@Composable
private fun Places(vm: FilesViewModel) {
    val remotes by vm.prefs.remotes.state.collectAsStateWithLifecycle()
    val up = vm.remoteUp
    Row(Modifier.fillMaxWidth().height(86.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val primary = vm.volumes.firstOrNull()
        val here = vm.pane.loc
        PlaceZone(
            Modifier.weight(1.35f), primary?.label ?: "mobius", on = here.isLocal,
            onTap = { vm.go(Loc.local(vm.home)) }, onHold = { vm.dialog = Dialog.STORAGE },
        ) {
            if (primary != null) {
                BlockGauge(primary.fraction, cells = 14)
                BandText("${Fmt.gb(primary.used)} / ${Fmt.gb(primary.total)} gb")
            }
        }
        for (r in remotes.take(2)) {
            PlaceZone(
                Modifier.weight(1f), r.label, on = here.fs == r.fsId, dot = up[r.id],
                onTap = { vm.openRemote(r) }, onHold = { vm.editRemote(r) },
            ) {
                BandText(remoteStatus(r, up[r.id]))
                BandText(if (vm.hasPassword(r)) "tap to open" else "not set up")
            }
        }
    }
}

private fun remoteStatus(r: Remote, up: Boolean?) = when (up) {
    null -> "${r.protocol} · …"
    true -> "${r.protocol} · up"
    false -> "${r.protocol} · away"
}

@Composable
private fun PlaceZone(
    modifier: Modifier,
    label: String,
    on: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    dot: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val c = Darkfield.colors
    Zone(modifier.fillMaxHeight().combinedClickable(onClick = onTap, onLongClick = onHold)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (dot != null) Box(Modifier.size(6.dp).background(if (dot) c.good else c.inkFaint, CircleShape))
            BandText("", strong = label, color = if (on) c.accent else c.inkDim)
        }
        content()
    }
}

/** Bookmarks, recents and the trash, as tags in a band. Hold a bookmark to drop it. */
@Composable
private fun Marks(vm: FilesViewModel) {
    val marks by vm.prefs.bookmarks.state.collectAsStateWithLifecycle()
    val here = vm.pane.loc
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingsCog({ vm.dialog = Dialog.SORT }, Modifier.padding(start = DarkfieldSpace.bandInset))
        Tag("recent", on = here.fs == FilesViewModel.RECENT, onClick = { vm.go(Loc(FilesViewModel.RECENT, "/")) })
        for (b in marks) {
            Tag("◆ " + b.label, on = here == b.loc, onClick = { vm.go(b.loc) }, onLongClick = { vm.toggleBookmark(b.loc); vm.toast("unpinned ${b.label}") })
        }
        Tag("trash", on = here.fs == LocalTrasher.TRASH, onClick = { vm.go(Loc(LocalTrasher.TRASH, "/")) })
    }
}

// ---- a pane: crumbs over the folder in its cut-out ------------------------

@Composable
private fun PaneView(vm: FilesViewModel, p: Pane, active: Boolean, twoPane: Boolean, modifier: Modifier) {
    val c = Darkfield.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Crumbs(vm, p)
        CutOut(
            Modifier.weight(1f).fillMaxWidth().then(if (twoPane) Modifier.combinedClickable(onClick = { vm.active = vm.panes.indexOf(p) }) else Modifier),
            color = if (twoPane && active) c.accent else c.inkDim,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 8.dp),
        ) {
            Band(
                Modifier.heightIn(min = DarkfieldSpace.touch),
                end = {
                    if (vm.canWrite(p.loc) && !p.selecting) NewTag(onClick = { vm.active = vm.panes.indexOf(p); vm.dialogTarget = null; vm.dialog = Dialog.NEW_FOLDER }, text = "folder")
                },
            ) {
                val total = p.entries.filter { !it.isDir }.sumOf { it.size }
                BandText(
                    if (p.loading && p.entries.isEmpty()) "reading…" else if (total > 0) "· ${Fmt.size(total)}" else "",
                    strong = Fmt.items(p.entries.size),
                )
            }
            when {
                p.error != null -> Empty("can't open this", p.error!!)
                !p.loading && p.entries.isEmpty() -> Empty(
                    when (p.loc.fs) { LocalTrasher.TRASH -> "trash is empty"; FilesViewModel.RECENT -> "nothing opened yet"; else -> "empty folder" },
                    if (vm.carry != null) "paste here, or go somewhere else" else "",
                )
                else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = p.list) {
                    items(p.entries, key = { it.loc.toString() }) { e ->
                        FileRow(
                            e, picked = e.loc in p.selected,
                            onTap = { vm.active = vm.panes.indexOf(p); vm.tap(e, p) },
                            onHold = { vm.hold(e, p) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(title: String, detail: String) {
    val c = Darkfield.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = c.inkDim, style = Darkfield.type.title)
        if (detail.isNotEmpty()) BandText(detail)
    }
}

/** Where the pane is, as tags: tap one to jump there, hold the last for view options. */
@Composable
private fun Crumbs(vm: FilesViewModel, p: Pane) {
    val c = Darkfield.colors
    val scroll = rememberScrollState()
    val segments = crumbs(vm, p.loc)
    LaunchedEffect(p.loc) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segments.forEachIndexed { i, (label, loc) ->
            val last = i == segments.lastIndex
            if (i > 0) Text("›", color = c.inkFaint, style = Darkfield.type.meta)
            Tag(
                label, on = last,
                onClick = { if (!last) vm.go(loc, p) },
                onLongClick = { if (last) vm.dialog = Dialog.SORT else vm.toggleBookmark(loc) },
            )
        }
    }
}

private fun crumbs(vm: FilesViewModel, loc: Loc): List<Pair<String, Loc>> {
    when (loc.fs) {
        FilesViewModel.RECENT -> return listOf("recent" to loc)
        LocalTrasher.TRASH -> return listOf("trash" to loc)
    }
    if (loc.fs.startsWith("archive:")) {
        val archive = Loc.local(loc.fs.removePrefix("archive:"))
        val outside = archive.parent?.let { crumbs(vm, it) }.orEmpty()
        val inside = loc.path.trim('/').split('/').filter { it.isNotEmpty() }
        var acc = ""
        return outside + (archive.name to Loc(loc.fs, "/")) + inside.map { seg -> acc = "$acc/$seg"; seg to Loc(loc.fs, acc) }
    }
    val (rootLabel, root) = if (loc.isLocal) {
        val v = vm.volumes.firstOrNull { loc.path == it.path || loc.path.startsWith(it.path + "/") }
        (v?.label ?: "mobius") to (v?.path ?: vm.home)
    } else vm.rootOf(loc)
    val out = mutableListOf(rootLabel to Loc(loc.fs, root))
    val rest = loc.path.removePrefix(root).trim('/')
    if (rest.isNotEmpty()) {
        var acc = root.trimEnd('/')
        for (seg in rest.split('/')) {
            acc = "$acc/$seg"
            out += seg to Loc(loc.fs, acc)
        }
    }
    return out
}

// ---- search results, stacked up from the prompt like fzf -----------------

@Composable
private fun Results(vm: FilesViewModel) {
    val state by vm.index.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LaunchedEffect(vm.hits) { list.scrollToItem(0) }
    CutOut(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 8.dp)) {
        Band(end = { BandText(if (state.scanning) "scanning…" else "indexed " + Fmt.age(state.scannedAt)) }) {
            BandText("/ ${state.count} · ${vm.searchMillis} ms", strong = "${vm.hits.size}")
        }
        if (vm.hits.isEmpty()) Empty("no matches", "'exact  ^start  end$  !not")
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true) {
            items(vm.hits.size) { i ->
                val h = vm.hits[i]
                HitRow(h, current = i == 0, onTap = { vm.openHit(h) }, onHold = { vm.reveal(h) })
            }
        }
    }
}

// ---- bands under the folder: progress, undo, carrying, selection ---------

@Composable
private fun Bottom(vm: FilesViewModel, wide: Boolean) {
    val progress by vm.ops.progress.collectAsStateWithLifecycle()
    val p = progress
    val done = vm.lastDone
    val carry = vm.carry
    val pane = vm.pane
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p != null) {
            Band(end = { Tag("stop", onClick = { vm.ops.cancel() }) }) {
                val rate = if (p.bytesPerSec > 0) " · ${Fmt.size(p.bytesPerSec)}/s" else ""
                val count = if (p.itemsTotal > 1) " · ${p.items}/${p.itemsTotal}" else ""
                BandText(p.detail + count + rate, strong = p.title)
            }
            BlockGauge(p.fraction, Modifier.padding(horizontal = DarkfieldSpace.bandInset), live = true)
        } else if (done != null) {
            Band(end = { if (done.undo != null && done.error == null) Tag("undo", on = true, onClick = { vm.undo(done) }) }) {
                BandText(done.error?.let { " · $it" } ?: "", strong = done.summary)
            }
        }
        if (pane.selecting) {
            val picked = vm.selection()
            Band(end = {
                Tag("copy", onClick = { if (wide) vm.toOtherPane(picked, false) else vm.pickUp(picked, false) })
                Tag("move", onClick = { if (wide) vm.toOtherPane(picked, true) else vm.pickUp(picked, true) })
                Tag("share", onClick = { vm.share(picked) })
                Tag("trash", color = Darkfield.colors.danger, on = true, onClick = { vm.trash(picked) })
            }) {
                Text("${pane.selected.size}", color = Darkfield.colors.accent, style = Darkfield.type.rowNumber,
                    modifier = Modifier.combinedClickable(onClick = { vm.selectAll() }, onLongClick = { pane.selected.clear() }))
                Spacer(Modifier.width(6.dp))
                BandText("picked")
            }
        } else if (carry != null) {
            Band(end = {
                Tag("cancel", onClick = { vm.carry = null })
                Tag(if (carry.move) "move here" else "paste here", on = vm.canWrite(pane.loc), onClick = { vm.paste() })
            }) {
                BandText(if (carry.items.size == 1) carry.items[0].name else "${carry.items.size} items", strong = if (carry.move) "moving" else "copying")
            }
        }
    }
}

// ---- the prompt ----------------------------------------------------------

/** Darkfield's `>` prompt, always at the bottom: type anywhere to find, results stack upward. */
@Composable
private fun Prompt(vm: FilesViewModel, onFocus: (Boolean) -> Unit) {
    val c = Darkfield.colors
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall))
            .combinedClickable(onClick = { focus.requestFocus() })
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(">", color = c.accent, style = Darkfield.type.title)
        BasicTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { onFocus(it.isFocused) },
            singleLine = true,
            textStyle = Darkfield.type.material.bodyLarge.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = {
                vm.hits.firstOrNull()?.let { vm.openHit(it) }
                focusManager.clearFocus()
            }),
            decorationBox = { inner ->
                if (vm.query.isEmpty()) Text("type to find", color = c.inkDim, style = Darkfield.type.material.bodyLarge, maxLines = 1, overflow = TextOverflow.Clip)
                inner()
            },
        )
        BandText(if (vm.query.isEmpty()) Fmt.items(vm.pane.entries.size) else "${vm.hits.size} hits")
    }
}
