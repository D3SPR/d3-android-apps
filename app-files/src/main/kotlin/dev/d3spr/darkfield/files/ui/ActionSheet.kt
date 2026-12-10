package dev.d3spr.darkfield.files.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldScaled
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.design.components.Zone
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Fmt
import dev.d3spr.darkfield.files.data.Kind
import dev.d3spr.darkfield.files.data.Kinds
import dev.d3spr.darkfield.files.data.LocalTrasher

/**
 * Hold a file: its sheet. Zones, top to bottom: what it is; the everyday
 * four as tiles; what this kind of file can do (convert, extract, open as a
 * folder); and trash on its own at the bottom. Rarer things sit behind
 * "more".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(vm: FilesViewModel, e: Entry) {
    val c = Darkfield.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { vm.sheet = null },
        sheetState = state,
        containerColor = c.frame,
        contentColor = c.ink,
        scrimColor = Color.Black.copy(alpha = 0.6f),
        shape = RoundedCornerShape(topStart = DarkfieldSpace.radius, topEnd = DarkfieldSpace.radius),
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 4.dp).width(40.dp).height(4.dp).background(c.inkFaint, RoundedCornerShape(2.dp))) },
    ) {
        // The sheet is its own window, with its own density.
        DarkfieldScaled { SheetContent(vm, e) }
    }
}

/** The sheet's zones, apart from the sheet itself (screenshot tests render this directly). */
@Composable
fun SheetContent(vm: FilesViewModel, e: Entry) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = DarkfieldSpace.edge).padding(bottom = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
    ) {
        Header(e)
        if (e.loc.fs == LocalTrasher.TRASH) TrashedActions(vm, e) else Actions(vm, e)
    }
}

@Composable
private fun Header(e: Entry) {
    Zone(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KindTile(e, 56.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(e.name, color = Darkfield.colors.ink, style = Darkfield.type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                BandText(if (e.isDir) (if (e.children >= 0) Fmt.items(e.children) else "folder") else Fmt.size(e.size), strong = Kinds.tag(e))
                BandText(e.note ?: (Fmt.age(e.modified) + " · " + (e.loc.parent?.name ?: "")))
            }
        }
    }
}

@Composable
private fun Actions(vm: FilesViewModel, e: Entry) {
    val c = Darkfield.colors
    val kind = Kinds.of(e)
    val wide = vm.panes.size > 1 && vm.isWide
    var more by remember { mutableStateOf(false) }
    val marks by vm.prefs.bookmarks.state.collectAsState()

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile("⊕", if (wide) "copy →" else "copy", Modifier.weight(1f)) { if (wide) vm.toOtherPane(listOf(e), false) else vm.pickUp(listOf(e), false) }
        Tile("↦", if (wide) "move →" else "move", Modifier.weight(1f)) { if (wide) vm.toOtherPane(listOf(e), true) else vm.pickUp(listOf(e), true) }
        Tile("⌶", "rename", Modifier.weight(1f)) { vm.sheet = null; vm.dialogTarget = e; vm.dialog = Dialog.RENAME }
        Tile("↗", "share", Modifier.weight(1f)) { vm.sheet = null; vm.share(listOf(e)) }
    }

    Zone(Modifier.fillMaxWidth()) {
        when {
            e.isDir -> {
                val pinned = marks.any { it.loc == e.loc }
                ActionRow(if (pinned) "unpin" else "pin to bookmarks", "◆") { vm.toggleBookmark(e.loc) }
                ActionRow("compress", "zip 7z tar.zst") { vm.sheet = null; vm.compressDialog(listOf(e)) }
            }
            kind == Kind.ARCHIVE -> {
                ActionRow("open as folder", e.ext) { vm.openArchive(e) }
                ActionRow("extract here", "") { vm.extract(e) }
            }
            else -> ActionRow("open with…", "") { vm.sheet = null; vm.open(e, chooser = true) }
        }
        val targets = vm.convertTargets(e)
        if (targets.isNotEmpty()) {
            Band { BandText(vm.convertWhere(e), strong = "convert") }
            Row(Modifier.padding(horizontal = DarkfieldSpace.bandInset), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (t in targets) Tag(t, onClick = { vm.convert(e, t) })
            }
        }
        if (kind == Kind.PDF) ActionRow("pdf tools", "pages · marks · sign") { vm.openPdf(e) }
        ActionRow(if (more) "less" else "more", if (more) "" else "select · path · details") { more = !more }
        if (more) {
            ActionRow("select", "start picking") { vm.sheet = null; vm.pane.selected.add(e.loc) }
            ActionRow("copy path", "") { vm.copyPath(e) }
            if (!e.isDir && kind != Kind.ARCHIVE) ActionRow("compress", "zip 7z tar.zst") { vm.sheet = null; vm.compressDialog(listOf(e)) }
            if (!e.isDir) ActionRow("checksum", "sha-256") { vm.checksum(e) }
        }
    }

    // Trash on its own, set apart: it says where things go.
    Zone(Modifier.fillMaxWidth().combinedClickable(onClick = { vm.trash(listOf(e)) })) {
        Band(end = {
            BandText(
                when {
                    !e.loc.isLocal -> "${e.loc.fs.substringAfter(':')}'s trash"
                    e.isDir -> ".trash-darkfield · undo or restore"
                    else -> "android trash · 30 days"
                },
                color = c.danger.copy(alpha = 0.7f),
            )
        }) {
            Text("move to trash", color = c.danger, style = Darkfield.type.title)
        }
    }
}

@Composable
private fun TrashedActions(vm: FilesViewModel, e: Entry) {
    Zone(Modifier.fillMaxWidth()) {
        ActionRow("restore", "back where it was") { vm.restore(e) }
    }
    BandText(
        if (e.loc.path.startsWith("ms:")) "android empties its trash after 30 days" else "folders stay here until you empty them",
        Modifier.padding(horizontal = DarkfieldSpace.bandInset),
    )
}

@Composable
private fun Tile(glyph: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Darkfield.colors
    Column(
        modifier
            .aspectRatio(1f)
            .background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(glyph, color = c.accent, style = Darkfield.type.material.headlineSmall)
        BandText("", strong = label)
    }
}

@Composable
private fun ColumnScope.ActionRow(label: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = DarkfieldSpace.touch).clickable(onClick = onClick).padding(horizontal = DarkfieldSpace.bandInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = Darkfield.colors.ink, style = Darkfield.type.body)
        if (detail.isNotEmpty()) BandText(detail)
    }
}
