package dev.d3spr.darkfield.files

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldTheme
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.ui.FilesViewModel
import dev.d3spr.darkfield.files.ui.SheetContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The action sheet's zones, rendered on their own (Robolectric can't capture the sheet's window). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class SheetShotTest {
    @get:Rule val compose = createComposeRule()

    private fun shot(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(File("build/screens").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun render(vm: FilesViewModel, e: Entry) = compose.setContent {
        DarkfieldTheme { Box(Modifier.fillMaxSize().background(Darkfield.colors.frame), contentAlignment = Alignment.BottomCenter) { SheetContent(vm, e) } }
    }

    @Test fun photoSheet() {
        StorageAccess.granted = { true }
        val dir = File(Environment.getExternalStorageDirectory(), "DCIM/Camera").apply { mkdirs() }
        val f = File(dir, "IMG_2041.jpg")
        val photo = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        Canvas(photo).drawRect(0f, 0f, 400f, 300f, Paint().apply { shader = LinearGradient(0f, 0f, 0f, 300f, 0xFFF6A6B8.toInt(), 0xFF1D2F36.toInt(), Shader.TileMode.CLAMP) })
        f.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val vm = FilesViewModel(ApplicationProvider.getApplicationContext())
        render(vm, Entry(Loc.local(f.absolutePath), false, 3_800_000, System.currentTimeMillis() - 7_200_000))
        shot("4-sheet")
    }
}
