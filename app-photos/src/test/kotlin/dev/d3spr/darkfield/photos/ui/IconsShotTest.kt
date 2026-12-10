package dev.d3spr.darkfield.photos.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.design.components.DarkfieldIcons
import dev.d3spr.darkfield.design.components.IconTag
import dev.d3spr.darkfield.design.components.Tag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders every icon and a few tags to build/screens/ so the paths can be eyeballed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class IconsShotTest {
    @get:Rule val compose = createComposeRule()

    private val all = with(DarkfieldIcons) {
        listOf(
            Back, Close, Check, Plus, Share, Heart, HeartFilled, Edit, Trash, Restore, History, Refresh, Undo, Redo,
            Play, Pause, Photos, Albums, Grid, Square, Phone, Video, Adjust, Crop, Filters, Markup, Rotate, Flip,
            Pen, Highlighter, Shape, Text, Signature, Loupe, Redact, Eraser,
        )
    }

    @Test fun icons() {
        compose.setContent {
            DarkfieldTheme {
                Box(Modifier.fillMaxSize().background(Darkfield.colors.frame).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            all.forEach { Icon(it, it.name, Modifier.size(40.dp), tint = Darkfield.colors.ink) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            all.forEach { Icon(it, it.name, Modifier.size(DarkfieldIcons.Size), tint = Darkfield.colors.ink) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Tag("share", icon = DarkfieldIcons.Share) {}
                            Tag("loved", icon = DarkfieldIcons.HeartFilled, tint = Darkfield.colors.accent) {}
                            Tag("restore", on = true, icon = DarkfieldIcons.Restore) {}
                            Tag("3", icon = DarkfieldIcons.Grid) {}
                            IconTag(DarkfieldIcons.Back, "back") {}
                            IconTag(DarkfieldIcons.Play, "play", on = true) {}
                        }
                    }
                }
            }
        }
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("icons.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The home header at phone width, worst case: a two-digit trash count. Checks it all fits on one line. */
    @Test fun homeHeader() {
        compose.setContent {
            DarkfieldTheme {
                Column(Modifier.background(Darkfield.colors.frame)) {
                    dev.d3spr.darkfield.photos.ui.grid.Header("photos") {
                        Tag("timeline", on = true) {}
                        Tag("albums") {}
                        Tag("4", icon = DarkfieldIcons.Grid) {}
                        Tag("12", icon = DarkfieldIcons.Trash) {}
                    }
                    dev.d3spr.darkfield.photos.ui.grid.Header("photos") {
                        Tag("timeline") {}
                        Tag("albums", on = true) {}
                        IconTag(DarkfieldIcons.Trash, "recently deleted") {}
                    }
                }
            }
        }
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("header.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
