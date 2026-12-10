package dev.d3spr.darkfield.files

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.CutOut
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.files.ui.FilesScreen
import dev.d3spr.darkfield.files.ui.FilesViewModel
import dev.d3spr.darkfield.files.ui.PdfScreen
import dev.d3spr.darkfield.design.components.Hint
import androidx.compose.ui.text.style.TextAlign

class FilesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DarkfieldTheme {
                var granted by remember { mutableStateOf(StorageAccess.granted()) }
                LifecycleResumeEffect(Unit) {
                    granted = StorageAccess.granted()
                    onPauseOrDispose {}
                }
                if (granted) Browser() else Access()
            }
        }
    }

    @Composable
    private fun Browser() {
        val vm: FilesViewModel by viewModels()
        BoxWithConstraints {
            val wide = maxWidth >= 720.dp
            androidx.compose.runtime.SideEffect { vm.isWide = wide }
            val pdf = vm.pdf
            if (pdf != null) PdfScreen(vm, pdf) else FilesScreen(vm, onExit = { finish() })
        }
    }
}

/** First launch: one cut-out asking for All files access, with why. */
@Composable
private fun Access() {
    val c = Darkfield.colors
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(c.frame).statusBarsPadding().padding(horizontal = DarkfieldSpace.edge), verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap)) {
        DarkfieldTopBar("needs access", strong = "files")
        CutOut(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("all files", color = c.ink, style = Darkfield.type.material.displaySmall)
                    Hint(
                        "To browse, search and trash anything on mobius. Deletes always go to a trash, " +
                            "and nothing leaves the phone except to caspian or mackenzie over Tailscale.",
                        align = TextAlign.Center,
                    )
                    Tag("grant", on = true, onClick = {
                        val pkg = Uri.parse("package:${context.packageName}")
                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg)
                        runCatching { context.startActivity(intent) }
                            .onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    })
                }
            }
        }
    }
}
