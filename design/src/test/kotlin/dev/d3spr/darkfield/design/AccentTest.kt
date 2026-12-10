package dev.d3spr.darkfield.design

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import dev.d3spr.darkfield.design.components.AccentPicker
import dev.d3spr.darkfield.design.tokens.DarkfieldTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class AccentTest {
    @get:Rule val compose = createComposeRule()

    private fun shot(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(File("build/screens").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun render(choice: AccentChoice) = compose.setContent {
        DarkfieldTheme {
            Box(Modifier.fillMaxSize().background(Darkfield.colors.frame).padding(DarkfieldSpace.edge), contentAlignment = Alignment.TopCenter) {
                AccentPicker(selected = choice, onPick = {})
            }
        }
    }

    @Test fun pickerOnDefault() { render(AccentChoice()); shot("accent-default") }

    @Test fun pickerOnCustomHue() { render(AccentChoice(hue = 110f)); shot("accent-custom") }

    /**
     * The tokens' accent (`DarkfieldTokens.Colors.accent`, `@color/darkfield_accent`, launcher icons) is the
     * default pick. The sync never touches it; if the default changes, put these hexes in tokens/darkfield.json.
     */
    @Test fun tokensHoldTheDefault() {
        assertEquals("accent", DarkfieldAccent.default.accent.hex(), DarkfieldTokens.Colors.accent.hex())
        assertEquals("accentInk", DarkfieldAccent.default.ink.hex(), DarkfieldTokens.Colors.accentInk.hex())
    }

    /** Every preset fits sRGB at full weight, so none is quietly paler than the rest. */
    @Test fun presetsKeepTheirWeight() {
        for (p in DarkfieldAccent.presets) {
            val lch = Oklch.of(DarkfieldAccent.pair(p.hue).accent)
            assertEquals(p.name, 0.83f, lch.l, 0.01f)
            assertEquals(p.name, 0.09f, lch.c, 0.01f)
        }
    }

    @Test fun presetsMatchByHue() {
        assertEquals("tide", DarkfieldAccent.nameOf(AccentChoice()))
        assertEquals("reef", DarkfieldAccent.nameOf(AccentChoice(195f)))
        assertNull(DarkfieldAccent.presetOf(AccentChoice(110f)))
    }
}
