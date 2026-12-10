package dev.d3spr.darkfield.calendar.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import dev.d3spr.darkfield.design.DarkfieldTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private val vm: CalendarViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent { DarkfieldTheme { Workspace(vm) } }
        // Reminders need it; asked once, and the app works the same without.
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A day from a reminder or the widget, a time from another app, or another app's "add to calendar". */
    private fun handle(i: Intent?) {
        i ?: return
        val day = i.getLongExtra(EXTRA_DAY, Long.MIN_VALUE)
        if (day != Long.MIN_VALUE) { vm.select(LocalDate.ofEpochDay(day)); return }
        when (i.action) {
            Intent.ACTION_VIEW -> {
                // content://com.android.calendar/time/<millis>
                val millis = i.data?.takeIf { it.pathSegments.firstOrNull() == "time" }?.lastPathSegment?.toLongOrNull() ?: return
                vm.select(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate())
            }
            Intent.ACTION_INSERT, Intent.ACTION_EDIT -> if (i.data == null || i.data == CalendarContract.Events.CONTENT_URI) vm.insertFrom(i.toDraftFields())
        }
    }

    companion object {
        const val EXTRA_DAY = "day"

        fun openDay(context: Context, day: LocalDate): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_DAY, day.toEpochDay())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

/** What another app's "add to calendar" hands over, in CalendarContract's extras. */
internal data class DraftFields(
    val title: String?, val begin: Long?, val end: Long?, val allDay: Boolean,
    val location: String?, val description: String?, val rrule: String?,
)

private fun Intent.toDraftFields() = DraftFields(
    title = getStringExtra(CalendarContract.Events.TITLE),
    begin = getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1).takeIf { it >= 0 },
    end = getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1).takeIf { it >= 0 },
    allDay = getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false),
    location = getStringExtra(CalendarContract.Events.EVENT_LOCATION),
    description = getStringExtra(CalendarContract.Events.DESCRIPTION),
    rrule = getStringExtra(CalendarContract.Events.RRULE),
)
