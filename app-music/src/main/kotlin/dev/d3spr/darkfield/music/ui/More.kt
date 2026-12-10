package dev.d3spr.darkfield.music.ui

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldTextField
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.BlockGauge
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.music.DEFAULT_FOLDERS
import dev.d3spr.darkfield.music.GainMode
import dev.d3spr.darkfield.music.library.Scanner
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.playback.Eq
import dev.d3spr.darkfield.music.scrobble.LastFm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Sheet { MORE, SETTINGS, SLEEP, EQ, SCROBBLE, PLAYLIST, FOLDERS, ACCENT }

/** Now Playing's second level. Without a [track] it is the app's settings (the library's cog). */
@Composable
fun MoreDialog(track: Track?, lib: Snapshot, model: MusicModel, nav: LibraryNav, deck: DeckState, onTrash: (Track) -> Unit = {}, open: (Sheet?) -> Unit) {
    val settings by model.settings.state.collectAsState()
    val context = LocalContext.current
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            model.settings.update { it.copy(lyricsTree = uri.toString()) }
            model.forgetLyrics()
        }
    }
    val close = { open(null) }
    DarkfieldDialog(track?.title ?: "settings", close, actions = { Tag("close", onClick = close) }) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            if (track != null) {
                SongActions(listOf(track), lib, model.player, onPlaylist = { open(Sheet.PLAYLIST) }, onDone = close)
                lib.albumByKey[track.albumKey]?.let { a -> ActionLine("go to ${a.title}") { nav.go(Route.AlbumPage(a.key)); deck.open(0); close() } }
                // Android asks to confirm, and the file sits in the system trash for 30 days.
                ActionLine("move to trash", color = Darkfield.colors.warn) { onTrash(track); close() }
            }
            if (lib.shuffleTracks.isNotEmpty()) {
                ActionLine("shuffle all songs") { model.player.play(lib.shuffleTracks, 0, shuffle = true); close() }
                ActionLine("shuffle all albums") { model.player.play(lib.albumShuffle(), 0); close() }
            }
            ActionLine("sleep timer…") { open(Sheet.SLEEP) }
            ActionLine("equalizer…") { open(Sheet.EQ) }
            ActionLine("scrobbling…") { open(Sheet.SCROBBLE) }
            ActionLine("lyrics folder…") {
                pickFolder.launch(settings.lyricsTree?.let(Uri::parse) ?: DocumentsContract.buildRootUri("com.android.externalstorage.documents", "primary"))
            }
            settings.lyricsTree?.let {
                Text(
                    "reading .lrc files from ${Uri.parse(it).lastPathSegment?.substringAfter(':')?.ifEmpty { "/" }}".uppercase(),
                    Modifier.padding(horizontal = DarkfieldSpace.bandInset), color = Darkfield.colors.inkDim, style = Darkfield.type.band,
                )
            }
            Spacer8()
            BandText("volume levelling (replaygain)", Modifier.padding(horizontal = DarkfieldSpace.bandInset))
            Row(Modifier.padding(DarkfieldSpace.bandInset), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GainMode.entries.forEach { m -> Tag(m.name.lowercase(), on = settings.gainMode == m, onClick = { model.settings.update { it.copy(gainMode = m) } }) }
            }
            ActionLine("library folders…") { open(Sheet.FOLDERS) }
            ActionLine("accent…") { open(Sheet.ACCENT) }
            ActionLine("rescan library") { model.player.rescan(); close() }
        }
    }
}

/**
 * Which folders the library reads, each with how many songs it holds now.
 * Changing them rescans; songs that leave keep their play counts for if
 * they come back.
 */
@Composable
fun FoldersDialog(lib: Snapshot, model: MusicModel, onDismiss: () -> Unit) {
    val settings by model.settings.state.collectAsState()
    val folders = settings.folders.map(Scanner::normFolder).distinct()
    fun save(f: List<String>) {
        model.settings.update { it.copy(folders = f) }
        model.player.rescan()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        // The tree's document id is "volume:relative/path", the same path MediaStore keeps.
        val path = uri?.let { Scanner.normFolder(DocumentsContract.getTreeDocumentId(it).substringAfter(':')) } ?: return@rememberLauncherForActivityResult
        if (path.isNotEmpty() && path !in folders) save(folders + path)
    }
    DarkfieldDialog("library folders", onDismiss, actions = { Tag("close", onClick = onDismiss) }) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            if (folders.isEmpty()) Text("Everything Android files as music or a podcast.", color = Darkfield.colors.inkDim, style = Darkfield.type.body)
            folders.forEach { f ->
                val n = lib.tracks.count { it.folder.startsWith(f, ignoreCase = true) }
                ItemRow("~/$f", "$n songs") { Tag("remove", onClick = { save(folders - f) }) }
            }
            ActionLine("add folder…") { pick.launch(DocumentsContract.buildRootUri("com.android.externalstorage.documents", "primary")) }
            if (folders != DEFAULT_FOLDERS) ActionLine("back to songs + podcasts") { save(DEFAULT_FOLDERS) }
        }
    }
}

@Composable
private fun Spacer8() = Box(Modifier.height(8.dp))

@Composable
fun SleepDialog(state: PlayerState, player: PlayerConnection, onDismiss: () -> Unit) {
    DarkfieldDialog("sleep timer", onDismiss, actions = {
        if (state.sleepAt > 0) Tag("off", onClick = { player.sleep(0); onDismiss() })
        Tag("close", onClick = onDismiss)
    }) {
        if (state.sleepAt > 0) SleepText(state)
        Text("When it runs out, the song playing finishes first.", color = Darkfield.colors.inkDim, style = Darkfield.type.body)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(10, 15, 30, 45, 60, 90).forEach { m -> Tag("$m min", onClick = { player.sleep(m); onDismiss() }) }
            Tag("after this song", onClick = { player.sleep(1); onDismiss() })
        }
    }
}

/**
 * The phone's equalizer as rows of block gauges: drag along a band to set
 * it. Presets are tags; touching a band switches to custom.
 */
@Composable
fun EqDialog(model: MusicModel, onDismiss: () -> Unit) {
    val info by Eq.info.collectAsState()
    val settings by model.settings.state.collectAsState()
    val eq = settings.eq
    DarkfieldDialog("equalizer", onDismiss, actions = { Tag("close", onClick = onDismiss) }) {
        val i = info
        if (i == null) {
            Text("This phone's equalizer isn't available. Play something first; it attaches to the player.", color = Darkfield.colors.inkDim, style = Darkfield.type.body)
            return@DarkfieldDialog
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BandText("on", Modifier.weight(1f), strong = "equalizer")
            BlockToggle(eq.enabled, { on -> model.settings.update { it.copy(eq = it.eq.copy(enabled = on)) } })
        }
        val levels = if (eq.preset >= 0) i.presetLevels.getOrNull(eq.preset) ?: eq.bandsMb else eq.bandsMb
        i.centersHz.forEachIndexed { b, hz ->
            val mb = levels.getOrElse(b) { 0 }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hz >= 1000) "${hz / 1000}k" else "$hz", Modifier.width(40.dp), color = Darkfield.colors.inkDim, style = Darkfield.type.meta)
                BandSlider(mb, i.minMb, i.maxMb, Modifier.weight(1f)) { v ->
                    model.settings.update { s ->
                        val base = (if (s.eq.preset >= 0) levels else s.eq.bandsMb).let { l -> List(i.centersHz.size) { l.getOrElse(it) { 0 } } }
                        s.copy(eq = s.eq.copy(enabled = true, preset = -1, bandsMb = base.toMutableList().also { it[b] = v }))
                    }
                }
                Text("%+d".format(mb / 100), Modifier.width(32.dp), color = Darkfield.colors.ink, style = Darkfield.type.meta)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Tag("flat", on = eq.preset < 0 && eq.bandsMb.all { it == 0 }, onClick = { model.settings.update { it.copy(eq = it.eq.copy(preset = -1, bandsMb = List(i.centersHz.size) { 0 })) } })
            i.presets.forEachIndexed { p, name -> Tag(name, on = eq.preset == p, onClick = { model.settings.update { it.copy(eq = it.eq.copy(enabled = true, preset = p)) } }) }
        }
    }
}

@Composable
private fun BandSlider(mb: Int, min: Int, max: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    fun at(x: Float, w: Int) = (min + (x / w).coerceIn(0f, 1f) * (max - min)).toInt() / 100 * 100
    Box(
        modifier
            .height(DarkfieldSpace.touch)
            .pointerInput(min, max) { detectTapGestures { onChange(at(it.x, size.width)) } }
            .pointerInput(min, max) { detectHorizontalDragGestures { change, _ -> change.consume(); onChange(at(change.position.x, size.width)) } },
        contentAlignment = Alignment.Center,
    ) { BlockGauge((mb - min).toFloat() / (max - min)) }
}

/** ListenBrainz and Last.fm: both off by default. Only tokens and session keys are kept, never the password. */
@Composable
fun ScrobbleDialog(model: MusicModel, onDismiss: () -> Unit) {
    val settings by model.settings.state.collectAsState()
    val s = settings.scrobble
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(s.listenBrainzToken) }
    var key by remember { mutableStateOf(s.lastFmApiKey) }
    var secret by remember { mutableStateOf(s.lastFmSecret) }
    var user by remember { mutableStateOf(s.lastFmUser) }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    fun save(f: (dev.d3spr.darkfield.music.Settings.Scrobble) -> dev.d3spr.darkfield.music.Settings.Scrobble) = model.settings.update { it.copy(scrobble = f(it.scrobble)) }

    DarkfieldDialog("scrobbling", onDismiss, actions = { Tag("close", onClick = { save { it.copy(listenBrainzToken = token.trim()) }; onDismiss() }) }) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BandText("user token from listenbrainz.org/settings", Modifier.weight(1f), strong = "listenbrainz")
                BlockToggle(s.listenBrainz, { on -> save { it.copy(listenBrainz = on, listenBrainzToken = token.trim()) } }, enabled = token.isNotBlank())
            }
            DarkfieldTextField(token, { token = it }, placeholder = "token")

            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BandText(if (s.lastFmSession.isNotBlank()) "connected as ${s.lastFmUser}" else "needs your own api key", Modifier.weight(1f), strong = "last.fm")
                BlockToggle(s.lastFm, { on -> save { it.copy(lastFm = on) } }, enabled = s.lastFmSession.isNotBlank())
            }
            if (s.lastFmSession.isBlank()) {
                DarkfieldTextField(key, { key = it }, placeholder = "api key")
                DarkfieldTextField(secret, { secret = it }, placeholder = "shared secret")
                DarkfieldTextField(user, { user = it }, placeholder = "username")
                DarkfieldTextField(password, { password = it }, placeholder = "password (used once, not kept)")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tag("connect", on = listOf(key, secret, user, password).all { it.isNotBlank() }, onClick = {
                        status = "connecting…"
                        scope.launch {
                            status = try {
                                val sk = withContext(Dispatchers.IO) { LastFm.session(key.trim(), secret.trim(), user.trim(), password) }
                                save { it.copy(lastFm = true, lastFmApiKey = key.trim(), lastFmSecret = secret.trim(), lastFmUser = user.trim(), lastFmSession = sk) }
                                password = ""
                                null
                            } catch (e: Exception) {
                                "couldn't connect: ${e.message?.take(80)}"
                            }
                        }
                    })
                    status?.let { Text(it, color = Darkfield.colors.warn, style = Darkfield.type.meta) }
                }
            } else Tag("disconnect", onClick = { save { it.copy(lastFm = false, lastFmSession = "") } })
        }
    }
}
