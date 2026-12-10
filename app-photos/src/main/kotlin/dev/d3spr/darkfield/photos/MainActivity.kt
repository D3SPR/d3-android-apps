package dev.d3spr.darkfield.photos

import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.photos.edit.LocalEdits
import dev.d3spr.darkfield.photos.media.rememberMediaActions
import dev.d3spr.darkfield.photos.ui.editor.EditorScreen
import dev.d3spr.darkfield.photos.ui.grid.HomeScreen
import dev.d3spr.darkfield.photos.search.Indexing
import dev.d3spr.darkfield.photos.ui.grid.ScopeScreen
import dev.d3spr.darkfield.photos.ui.viewer.ViewerScreen

class MainActivity : ComponentActivity() {
    private val vm: PhotosViewModel by viewModels()
    private var access by mutableStateOf(false)

    /** Re-reads access; the moment it's granted, the newest photos start indexing. */
    private fun checkAccess() {
        val now = Access.media(this)
        if (now && !access) Indexing.starter(this)
        access = now
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        checkAccess()
        // Permission changes happen in Settings; re-check whenever we're back.
        lifecycle.addObserver(LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) checkAccess() })
        if (savedInstanceState == null) openFrom(intent)
        setContent {
            DarkfieldTheme {
                if (!access) AccessScreen { checkAccess() } else Photos(vm) { finish() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** A photo opened from another app: if it's in MediaStore, show it in its place in the library. */
    private fun openFrom(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val id = runCatching { if (uri.authority == MediaStore.AUTHORITY) uri.lastPathSegment?.toLong() else null }.getOrNull()
        vm.open(if (id != null) Screen.Viewer(Scope.All, id) else Screen.Viewer(Scope.External(uri), -1))
    }
}

@Composable
private fun Photos(vm: PhotosViewModel, finish: () -> Unit) {
    val actions = rememberMediaActions()
    val edits by vm.edits.active.collectAsState()
    AskLocationOnce()
    BackHandler { if (!vm.back()) finish() }
    CompositionLocalProvider(LocalEdits provides edits) {
        when (val s = vm.screen) {
            Screen.Home -> HomeScreen(vm, actions)
            is Screen.Grid -> ScopeScreen(vm, s.scope, actions)
            is Screen.Viewer -> ViewerScreen(vm, s.scope, s.startId, actions)
            is Screen.Editor -> EditorScreen(vm, s.media)
        }
    }
}
