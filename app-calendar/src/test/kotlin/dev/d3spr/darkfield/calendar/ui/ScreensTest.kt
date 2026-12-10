package dev.d3spr.darkfield.calendar.ui

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.d3spr.darkfield.calendar.data.CalendarRepo
import dev.d3spr.darkfield.calendar.data.CalendarStore
import dev.d3spr.darkfield.calendar.data.EventDraft
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

/**
 * Renders the real screens over a seeded database and writes PNGs
 * to build/screens, to check them against the boards before mobius.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Before
    fun setup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { seed(CalendarStore.get(app).repo) }
    }

    /** A believable fortnight, around today so the shots always have something on. */
    private suspend fun seed(repo: CalendarRepo) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        // The database starts with Personal as calendar 1; make that Work and add the rest after it.
        repo.updateCalendar(1, "Work", 0xFF8EC5FF.toInt())
        val personal = repo.addCalendar("Personal", 0xFFC9A6FF.toInt())
        val garage = repo.addCalendar("Garage", 0xFFFFC76B.toInt())
        val fitness = repo.addCalendar("Fitness", 0xFFB8F2A0.toInt())

        fun timed(cal: Long, title: String, day: LocalDate, at: LocalTime, minutes: Long, location: String? = null, rrule: String? = null): EventDraft {
            val begin = day.atTime(at).atZone(zone).toInstant().toEpochMilli()
            return EventDraft(cal, title, false, begin, begin + minutes * 60_000, zone.id, rrule, location, reminders = listOf(10))
        }
        fun allDay(cal: Long, title: String, day: LocalDate, days: Long = 1) = EventDraft(
            cal, title, true, day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            day.plusDays(days).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), "UTC",
        )

        val firstWeekday = generateSequence(today.minusDays(40)) { it.plusDays(1) }.first { it.dayOfWeek.value <= 5 }
        listOf(
            timed(1, "Standup", firstWeekday, LocalTime.of(9, 30), 30, rrule = "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"),
            allDay(personal, "Rent due", today),
            timed(personal, "Lunch, ramen", today, LocalTime.of(12, 15), 60),
            timed(garage, "Oil change", today, LocalTime.of(17, 30), 45, "Civic"),
            timed(personal, "Climbing", today, LocalTime.of(19, 0), 120, "The Wall"),
            timed(personal, "Pick up parcel", today.plusDays(3), LocalTime.of(16, 0), 30),
            timed(fitness, "Long run", today.plusDays(4), LocalTime.of(8, 0), 90),
            timed(garage, "Tyres", today.plusDays(8), LocalTime.of(10, 0), 60, "Civic"),
            allDay(personal, "Mum's birthday", today.plusDays(11)),
            timed(fitness, "Climbing", today.minusDays(5), LocalTime.of(19, 0), 120, "The Wall"),
            timed(1, "Planning", today.minusDays(2), LocalTime.of(14, 0), 90),
            allDay(personal, "Weekend away", today.plusDays(15), days = 3),
            timed(personal, "Take the bins out", today, LocalTime.of(20, 30), 0).copy(reminders = listOf(0)),
        ).forEach { repo.insert(it) }
    }

    /** The screen, or with [dialog] just the dialog on top of it. */
    private fun shot(name: String, dialog: Boolean = false) {
        compose.waitForIdle()
        val node = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        val bmp = node.captureToImage().asAndroidBitmap()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun screens() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Climbing")
            shot("1-month")

            compose.onNodeWithText("· MONTH", substring = true).performClick()
            val today = LocalDate.now()
            waitFor("${today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3).uppercase()} ${today.dayOfMonth}")
            shot("3-week")
            compose.onNodeWithText("· WEEK", substring = true).performClick()

            compose.onNodeWithContentDescription("Quick add").performClick()
            compose.onNodeWithContentDescription("Quick add").performTextInput("dinner fri 7pm")
            waitFor("PREVIEW")
            shot("2-quick-add")
            compose.onNodeWithContentDescription("Quick add").performTextClearance()
            compose.onNodeWithContentDescription("Quick add").performTextInput("remind me to call mum at 5pm")
            waitFor("17:00 REMINDER")
            shot("2b-quick-reminder")
            compose.onNodeWithContentDescription("Quick add").performTextClearance()

            compose.onAllNodesWithText("Climbing")[0].performClick()
            waitFor("HOLD TO DELETE")
            shot("4-form")
            compose.onNodeWithText("+").performClick()
            waitFor("A TIME LIKE 09:30")
            compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("17 minutes before")
            waitFor("→ 17M BEFORE")
            shot("4b-alert", dialog = true)
            compose.onNodeWithText("ADD").performClick()
            waitFor("17M ×")
            compose.onNodeWithText("+").performClick()
            waitFor("A TIME LIKE 09:30")
            compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("09:30")
            waitFor("ON THE DAY")
            shot("4c-alert-at-time", dialog = true)
            compose.onNodeWithText("ADD").performClick()
            shot("4c-alerts")
            compose.onNodeWithText("CLOSE").performClick()

            compose.onNodeWithText("Take the bins out").performClick()
            waitFor("HOLD TO DELETE")
            shot("6-reminder")
            compose.onNodeWithText("CLOSE").performClick()

            compose.onNodeWithContentDescription("settings").performClick()
            waitFor("NEW EVENTS")
            shot("5-calendars")
            compose.onNodeWithText("Export").performScrollTo()
            shot("5b-files")
        }
    }
}
