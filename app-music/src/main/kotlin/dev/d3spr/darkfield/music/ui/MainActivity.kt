package dev.d3spr.darkfield.music.ui

import android.Manifest
import android.app.Activity
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.compose.ui.platform.LocalContext
import dev.d3spr.darkfield.music.library.Track
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.design.components.AccentDialog
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.KeyTabs
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.music.AlbumSort
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DarkfieldTheme { MusicRoot() } }
    }
}

private val READ = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

@Composable
private fun MusicRoot(model: MusicModel = viewModel()) {
    var allowed by remember { mutableStateOf(model.library.canRead()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        if (ok) model.library.rescanSoon(0)
    }
    LifecycleResumeEffect(Unit) {
        val now = model.library.canRead()
        if (now && !allowed) model.library.rescanSoon(0)
        allowed = now
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        if (!allowed) ask.launch(READ) else model.library.rescanSoon(0)
    }
    val state by model.player.state.collectAsStateWithLifecycle()
    TintedByArt(state.trackId) {
        Box(Modifier.fillMaxSize().background(Darkfield.colors.frame)) {
            if (!allowed) Gate { ask.launch(READ) } else Music(model)
        }
    }
}

/** The one thing to do before there's a library: let the app read the songs. */
@Composable
private fun Gate(onGrant: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(DarkfieldSpace.edge),
        verticalArrangement = Arrangement.Center,
    ) {
        CutOut(Modifier.fillMaxWidth()) {
            BandText("music", strong = "darkfield")
            Text("Songs", color = Darkfield.colors.ink, style = Darkfield.type.hero)
            Text("Music needs to read the songs on this phone. Nothing leaves it.", Modifier.padding(vertical = 12.dp), color = Darkfield.colors.inkDim, style = Darkfield.type.body)
            Tag("allow", on = true, onClick = onGrant)
        }
    }
}

/**
 * Moving a song to the system trash: Android shows its own confirm, then the
 * song leaves the queue and the library. Restorable from the Files app's
 * trash for 30 days.
 */
@Composable
private fun rememberTrash(model: MusicModel): (Track) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<Track?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val t = pending
        pending = null
        if (r.resultCode == Activity.RESULT_OK && t != null) {
            model.player.removeTrack(t.id)
            model.library.rescanSoon(0)
        }
    }
    return { t ->
        pending = t
        val request = MediaStore.createTrashRequest(context.contentResolver, listOf(t.uri), true)
        launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
    }
}

@Composable
private fun Music(model: MusicModel) {
    val libState by model.library.state.collectAsStateWithLifecycle()
    val state by model.player.state.collectAsStateWithLifecycle()
    val settings by model.settings.state.collectAsStateWithLifecycle()
    val lib = libState.snapshot
    val track = state.trackId?.let(lib.byId::get)
    val scope = rememberCoroutineScope()
    val deck = remember { DeckState(scope) }
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf<Pick.Songs?>(null) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val trash = rememberTrash(model)

    val nav = remember {
        LibraryNav(
            go = { r -> if (r == Route.Home) { stack.clear(); stack.add(Route.Home) } else if (stack.last() != r) stack.add(r) },
            pick = { pick = it as Pick.Songs },
            play = { tracks, start, shuffle -> model.player.play(tracks, start, shuffle) },
        )
    }
    val route = stack.last()

    BackHandler(enabled = deck.p.value > 0.5f) { deck.open(deck.level - 1) }
    BackHandler(enabled = deck.p.value <= 0.5f && stack.size > 1) { stack.removeAt(stack.lastIndex) }

    Box(Modifier.fillMaxSize().onSizeChanged { deck.heightPx = it.height.toFloat().coerceAtLeast(1f) }) {
        // The library: always there underneath.
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = DarkfieldSpace.edge)
                .graphicsLayer { alpha = layerAlpha(deck.p.value, 0) },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (route == Route.Home) LibraryHome(
                    lib, tab, settings.albumSort,
                    onSort = { model.settings.update { s -> s.copy(albumSort = AlbumSort.entries[(s.albumSort.ordinal + 1) % AlbumSort.entries.size]) } },
                    state = state,
                    scanning = if (libState.scanning) "reading tags ${libState.scanned}/${libState.scanTotal}" else null,
                    nav = nav,
                    onSearch = { nav.go(Route.Search) },
                    onSettings = { sheet = Sheet.SETTINGS },
                ) else Column {
                    Band(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                        Text("◀ BACK", Modifier.combinedClickable { stack.removeAt(stack.lastIndex) }.padding(vertical = 8.dp), color = Darkfield.colors.ink, style = Darkfield.type.band)
                    }
                    RoutePage(route, lib, state, nav)
                }
            }
            if (state.count > 0) MiniBar(track, state, model.player, deck)
            if (route == Route.Home) KeyTabs(TABS, tab, { tab = it }) else Spacer(Modifier.navigationBarsPadding())
        }

        val p = deck.p.value
        if (p > 0.001f) Box(Modifier.offset { IntOffset(0, ((1f - p.coerceAtMost(1f)) * deck.heightPx).roundToInt()) }.graphicsLayer { alpha = layerAlpha(p, 1) }) {
            NowPlaying(track, lib, state, model, deck, onMore = { sheet = Sheet.MORE }, onSleep = { sheet = Sheet.SLEEP }, nav = nav)
        }
        if (p > 1.001f) Box(Modifier.offset { IntOffset(0, ((2f - p) * deck.heightPx).roundToInt()) }) {
            QueueScreen(track, lib, state, model, deck)
        }
    }

    pick?.let { pk ->
        val playlist = (route as? Route.PlaylistPage)?.let { r -> lib.playlists.firstOrNull { it.id == r.id } }
        PickDialog(pk, lib, model.player, nav, playlist) { pick = null }
    }
    when (sheet) {
        Sheet.MORE -> MoreDialog(track, lib, model, nav, deck, onTrash = trash) { sheet = it }
        Sheet.SETTINGS -> MoreDialog(null, lib, model, nav, deck) { sheet = it }
        Sheet.SLEEP -> SleepDialog(state, model.player) { sheet = null }
        Sheet.EQ -> EqDialog(model) { sheet = null }
        Sheet.SCROBBLE -> ScrobbleDialog(model) { sheet = null }
        Sheet.FOLDERS -> FoldersDialog(lib, model) { sheet = null }
        Sheet.PLAYLIST -> track?.let { AddToPlaylistDialog(listOf(it), lib) { sheet = null } }
        Sheet.ACCENT -> AccentDialog { sheet = null }
        null -> {}
    }
}

