package dev.d3spr.darkfield.files.ui

import android.content.Context
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.ZoneTitle
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.AccentPicker
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.files.archive.Pack
import dev.d3spr.darkfield.files.data.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.d3spr.darkfield.design.components.Hint

@Composable
fun Dialogs(vm: FilesViewModel) {
    val close = { vm.dialog = Dialog.NONE }
    when (vm.dialog) {
        Dialog.NONE -> {}
        Dialog.RENAME -> vm.dialogTarget?.let { e ->
            NameDialog("rename", e.name, "rename", onDismiss = close) { vm.rename(e, it); close() }
        }
        Dialog.NEW_FOLDER -> NameDialog("new folder in ${vm.pane.loc.name}", "", "make", onDismiss = close) { vm.newFolder(it); close() }
        Dialog.STORAGE -> StorageDialog(vm, close)
        Dialog.SORT -> SortDialog(vm, close)
        Dialog.REMOTE -> vm.editing?.let { RemoteDialog(vm, it, close) }
        Dialog.COMPRESS -> CompressDialog(vm, close)
    }
}

@Composable
private fun NameDialog(title: String, start: String, verb: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    DarkfieldDialog(title, onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag(verb, on = name.isNotBlank() && name != start, onClick = { onDone(name) })
    }) {
        DarkfieldTextField(name, { name = it }, placeholder = "name", onDone = { onDone(name) })
    }
}

/** Hold the mobius zone: every volume, and what's filling the phone. */
@Composable
private fun StorageDialog(vm: FilesViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val kinds by produceState<List<Pair<String, Long>>>(emptyList()) { value = withContext(Dispatchers.IO) { byKind(context) } }
    DarkfieldDialog("storage", onDismiss, actions = { Tag("done", onClick = onDismiss) }) {
        for (v in vm.volumes) {
            Column(Modifier.padding(horizontal = DarkfieldSpace.bandInset), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Band(end = { BandText("${Fmt.gb(v.free)} gb free") }) { BandText("${Fmt.gb(v.used)} / ${Fmt.gb(v.total)} gb", strong = v.label) }
                BlockGauge(v.fraction)
            }
        }
        val total = vm.volumes.firstOrNull()?.used ?: 1L
        if (kinds.isEmpty()) BandText("counting…", Modifier.padding(horizontal = DarkfieldSpace.bandInset))
        for ((label, bytes) in kinds) {
            Row(Modifier.fillMaxWidth().padding(horizontal = DarkfieldSpace.bandInset), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(label, Modifier.padding(end = 4.dp), color = Darkfield.colors.ink, style = Darkfield.type.body)
                BlockGauge(bytes.toFloat() / total, Modifier.weight(1f), cells = 12)
                BandText(Fmt.size(bytes))
            }
        }
    }
}

/** What's on shared storage, by kind, from MediaStore's own sizes. */
private fun byKind(context: Context): List<Pair<String, Long>> {
    val sums = LongArray(5)
    context.contentResolver.query(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
        arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.SIZE), null, null, null,
    )?.use { c ->
        while (c.moveToNext()) {
            val i = when (c.getInt(0)) {
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> 0
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> 1
                MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> 2
                MediaStore.Files.FileColumns.MEDIA_TYPE_DOCUMENT -> 3
                else -> 4
            }
            sums[i] += c.getLong(1)
        }
    }
    return listOf("photos", "video", "audio", "docs", "other").zip(sums.toList()).sortedByDescending { it.second }
}

/** Hold the last crumb: how folders are shown. */
@Composable
private fun SortDialog(vm: FilesViewModel, onDismiss: () -> Unit) {
    val s by vm.prefs.settings.state.collectAsState()
    DarkfieldDialog("view", onDismiss, actions = { Tag("done", onClick = onDismiss) }) {
        ZoneTitle("sort by")
        Row(Modifier.padding(horizontal = DarkfieldSpace.bandInset), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (k in listOf("name", "modified", "size")) Tag(k, on = s.sort == k, onClick = { vm.setSort(sort = k) })
        }
        ToggleRow("folders first", s.foldersFirst) { vm.setSort(foldersFirst = it) }
        ToggleRow("hidden files", s.showHidden) { vm.setSort(hidden = it) }
        AccentPicker()
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = DarkfieldSpace.bandInset), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Darkfield.colors.ink, style = Darkfield.type.body)
        BlockToggle(on, set)
    }
}

/** Hold a remote zone: where it is and how to log in. The password is stored sealed by the Keystore. */
@Composable
private fun RemoteDialog(vm: FilesViewModel, r: dev.d3spr.darkfield.files.data.Remote, onDismiss: () -> Unit) {
    var host by remember { mutableStateOf(r.host) }
    var user by remember { mutableStateOf(r.user) }
    var protocol by remember { mutableStateOf(r.protocol) }
    var share by remember { mutableStateOf(r.share) }
    var path by remember { mutableStateOf(r.path) }
    var password by remember { mutableStateOf("") }
    DarkfieldDialog(r.label, onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("connect", on = true, onClick = {
            vm.saveRemote(r, r.copy(host = host.trim(), user = user.trim(), protocol = protocol, port = if (protocol == "smb") 445 else 22, share = share.trim(), path = path.trim()), password)
        })
    }) {
        Row(Modifier.padding(horizontal = DarkfieldSpace.bandInset), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Tag("sftp", on = protocol == "sftp", onClick = { protocol = "sftp" })
            Tag("smb", on = protocol == "smb", onClick = { protocol = "smb" })
        }
        DarkfieldTextField(host, { host = it }, placeholder = "host")
        DarkfieldTextField(user, { user = it }, placeholder = "user")
        if (protocol == "smb") DarkfieldTextField(share, { share = it }, placeholder = "share")
        else DarkfieldTextField(path, { path = it }, placeholder = "start in (blank = home)")
        PasswordField(password, { password = it })
        Hint("Over Tailscale only. The password stays on mobius, sealed in the keystore.")
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit) {
    val c = Darkfield.colors
    Row(
        Modifier.fillMaxWidth()
            .background(c.zone, RoundedCornerShape(DarkfieldSpace.radiusSmall))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(">", color = c.accent, style = Darkfield.type.title)
        androidx.compose.foundation.text.BasicTextField(
            value, onChange, Modifier.weight(1f), singleLine = true,
            textStyle = Darkfield.type.body.copy(color = c.ink),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation('•'),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
            decorationBox = { inner ->
                if (value.isEmpty()) Text("password (blank = keep)", color = c.inkDim, style = Darkfield.type.body)
                inner()
            },
        )
    }
}

@Composable
private fun CompressDialog(vm: FilesViewModel, onDismiss: () -> Unit) {
    val items = vm.compressing
    if (items.isEmpty()) { onDismiss(); return }
    var pack by remember { mutableStateOf(Pack.ZIP) }
    var name by remember { mutableStateOf(if (items.size == 1) items[0].name.substringBeforeLast('.').ifEmpty { items[0].name } else "archive") }
    DarkfieldDialog("compress ${if (items.size == 1) items[0].name else "${items.size} items"}", onDismiss, actions = {
        Tag("cancel", onClick = onDismiss)
        Tag("make .${pack.ext}", on = true, onClick = { vm.compress(items, pack, name) })
    }) {
        Row(Modifier.padding(horizontal = DarkfieldSpace.bandInset), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in Pack.entries) Tag(p.ext, on = pack == p, onClick = { pack = p })
        }
        DarkfieldTextField(name, { name = it }, placeholder = "name")
        BandText(
            when (pack) {
                Pack.ZIP -> "opens anywhere"
                Pack.SEVEN_Z -> "smallest · slowest"
                Pack.TAR_ZST -> "fast and small · keeps permissions"
                Pack.TAR_GZ -> "the classic"
                Pack.TAR_XZ -> "small · slow"
            },
            Modifier.padding(horizontal = DarkfieldSpace.bandInset),
        )
    }
}
