package dev.d3spr.darkfield.clock

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.d3spr.darkfield.clock.data.Alarm
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.data.WEEKDAYS
import dev.d3spr.darkfield.clock.ring.Ring
import dev.d3spr.darkfield.clock.ring.RingActivity
import dev.d3spr.darkfield.clock.ring.Ringing
import dev.d3spr.darkfield.clock.ui.MainActivity
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the real screens to build/screens, to eyeball before mobius. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Before
    fun setup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Clock.init(app)
        if (Clock.data.alarms.isEmpty()) {
            Clock.saveAlarm(Alarm(-1, 7, 30, WEEKDAYS, "wake up"))
            Clock.saveAlarm(Alarm(-1, 9, 0, 0b1100000))
            Clock.addZone("Asia/Tokyo"); Clock.addZone("America/New_York")
        }
    }

    private fun shot(name: String, node: SemanticsNodeInteraction = compose.onAllNodes(isRoot()).onLast()) {
        compose.waitForIdle()
        val bmp = node.captureToImage().asAndroidBitmap()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun alarmQuickAdd() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithContentDescription("Quick add").performTextInput("6:30 mon-fri gym")
            shot("alarm-quick")
        }
    }

    @Test fun timerQuickAdd() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("TIMER", ignoreCase = true).performClick()
            compose.onNodeWithContentDescription("Quick add").performTextInput("tea for 4 min")
            shot("timer-quick")
        }
    }

    @Test fun worldSeconds() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("WORLD", ignoreCase = true).performClick()
            shot("world")
        }
    }

    @Test fun soundPicker() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onAllNodesWithContentDescription("settings").onFirst().performClick()
            shot("settings", compose.onAllNodes(isDialog()).onLast())
            compose.onNodeWithText("PICK", ignoreCase = true).performClick()
            compose.waitUntil(3000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().size > 1 }
            shot("sound-picker", compose.onAllNodes(isDialog()).onLast())
        }
    }

    @Test fun ringing() {
        Ringing.set(Ring(Ring.Kind.ALARM, 1, "07:30", "wake up", System.currentTimeMillis()))
        ActivityScenario.launch(RingActivity::class.java).use { shot("ring") }
        Ringing.set(null)
    }
}
