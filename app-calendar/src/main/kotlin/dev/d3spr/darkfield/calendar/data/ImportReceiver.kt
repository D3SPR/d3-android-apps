package dev.d3spr.darkfield.calendar.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.d3spr.darkfield.calendar.notify.Reminders
import dev.d3spr.darkfield.calendar.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Imports over USB without opening anything on the phone:
 *
 *     adb push events.ics /sdcard/Android/data/dev.d3spr.darkfield.calendar/files/import/
 *     adb shell am broadcast -n dev.d3spr.darkfield.calendar/.data.ImportReceiver
 *
 * Each .ics there is imported and renamed to .ics.imported. Only the shell
 * can send this (the DUMP permission), so other apps can't add events.
 */
class ImportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val report = StringBuilder()
            try {
                val dir = app.getExternalFilesDir("import")
                val files = dir?.listFiles { f -> f.name.endsWith(".ics", ignoreCase = true) }.orEmpty().sortedBy { it.name }
                if (files.isEmpty()) report.append("no .ics files in $dir")
                files.forEach { f ->
                    val r = runCatching { CalendarStore.get(app).importIcs(f.readText()) }
                    r.onSuccess { f.renameTo(File(f.path + ".imported")) }
                    report.append("${f.name}: ${r.getOrElse { "failed: ${it.message}" }}\n")
                }
                Reminders.check(app)
                Widgets.refresh(app)
            } finally {
                Log.i("DarkfieldCalendar", report.toString())
                pending.resultData = report.toString().trim()
                pending.finish()
            }
        }
    }
}
