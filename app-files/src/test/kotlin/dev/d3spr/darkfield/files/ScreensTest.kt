package dev.d3spr.darkfield.files

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Environment
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.isRoot
import androidx.test.core.app.ActivityScenario
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowStatFs
import java.io.File

/**
 * Renders the real screens over a fake mobius (dotfiles, a camera roll, a
 * PDF, an archive) and writes PNGs to build/screens, to check against the
 * mockups before the app meets the phone.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var home: File

    @Before
    fun setup() {
        StorageAccess.granted = { true }
        home = Environment.getExternalStorageDirectory().apply { mkdirs() }
        // 119 GB phone, 44.8 GB free.
        ShadowStatFs.registerStats(home, 29_052_734, 10_937_500, 10_937_500)

        val dot = File(home, "projects/dotfiles")
        for (d in listOf("bin", "docs", "home", "packages")) File(dot, d).mkdirs()
        for (f in listOf("bin/system-setup", "bin/ask-root", "docs/INSTALL.md", "docs/SYSTEM.md", "docs/DARKFIELD.md", "home/.zshrc", "packages/arch.txt"))
            File(dot, f).writeText("x".repeat(400))
        File(dot, ".gitignore").writeText("build/\n")
        File(dot, "CLAUDE.md").writeText("x".repeat(3100))
        File(dot, "install.sh").writeText("#!/bin/sh\n" + "x".repeat(4200))
        File(dot, "README.md").writeText("x".repeat(1800))

        File(home, "Download").mkdirs()
        File(home, "Download/dotnet-install.sh").writeText("x")
        File(home, "Documents/tax/2025").mkdirs()
        File(home, "Documents/tax/2025/invoices.pdf").writeText("%PDF-1.4")
        File(home, "Documents/mot-certificate.pdf").writeText("%PDF-1.4")
        File(home, "DCIM/Camera").mkdirs()
        val photo = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        Canvas(photo).drawRect(0f, 0f, 400f, 300f, Paint().apply { shader = LinearGradient(0f, 0f, 0f, 300f, 0xFFF6A6B8.toInt(), 0xFF1D2F36.toInt(), Shader.TileMode.CLAMP) })
        File(home, "DCIM/Camera/IMG_2041.jpg").outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        File(home, "DCIM/Camera/IMG_2040.jpg").outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ZipArchiveOutputStream(File(home, "Download/darkfield-wallpapers.zip")).use { z ->
            for (n in listOf("dunes.png", "reef.png", "night/harbour.png")) { z.putArchiveEntry(ZipArchiveEntry(n)); z.write(ByteArray(2048)); z.closeArchiveEntry() }
        }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bmp = compose.onAllNodes(isRoot())[compose.onAllNodes(isRoot()).fetchSemanticsNodes().lastIndex].captureToImage().asAndroidBitmap()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) = compose.onAllNodesWithText(text, substring = true, ignoreCase = true)[0].performClick()

    @Test
    fun screens() {
        ActivityScenario.launch(FilesActivity::class.java).use {
            waitFor("projects")
            shot("1-home")

            tap("projects"); waitFor("dotfiles")
            tap("dotfiles"); waitFor("install.sh")
            shot("2-browser")

            compose.onNodeWithText("type to find").performClick()
            compose.onAllNodesWithText("type to find")[0].performTextInput("dotins")
            runCatching {
                compose.waitUntil(20_000) { compose.onAllNodesWithText("install.sh", substring = true).fetchSemanticsNodes().size >= 1 &&
                    compose.onAllNodesWithText("0 hits").fetchSemanticsNodes().isEmpty() }
            }.onFailure { println("search wait failed: $it") }
            shot("3-search")
        }
        ActivityScenario.launch(FilesActivity::class.java).use {
            waitFor("DCIM")
            compose.onAllNodesWithText("◆ DCIM", ignoreCase = true)[0].performClick()
            waitFor("Camera"); tap("Camera"); waitFor("IMG_2041")
            compose.onAllNodesWithText("IMG_2041", substring = true)[0].performTouchInput { longClick() }
            waitFor("move to trash")
        }
        ActivityScenario.launch(FilesActivity::class.java).use {
            waitFor("Download")
            compose.onAllNodesWithText("◆ Download", ignoreCase = true)[0].performClick()
            waitFor("darkfield-wallpapers"); tap("darkfield-wallpapers.zip"); waitFor("night")
            shot("5-archive")
        }
    }
}
